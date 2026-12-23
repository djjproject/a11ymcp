package main

/*
extern void androidLog(const char* msg);
#include <stdlib.h>
*/
import "C"
import (
	"bytes"
	"context"
	"crypto/tls"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"reflect"
	"runtime/debug"
	"strings"
	"sync"
	"time"
	"unsafe"

	"tailscale.com/ipn/ipnlocal"
	"tailscale.com/tsnet"
)

type bridgeStatus struct {
	Running   bool   `json:"running"`
	State     string `json:"state"`
	AuthURL   string `json:"auth_url"`
	FunnelURL string `json:"funnel_url"`
	Error     string `json:"error"`
}

var (
	lifecycleMu  sync.Mutex
	mu           sync.Mutex
	curGen       uint64
	startDone    chan struct{}
	srv          *tsnet.Server
	httpSrv      *http.Server
	cancelFn     context.CancelFunc
	curStatus    = bridgeStatus{State: "Stopped"}
	sysDnsMu       sync.RWMutex
	sysDnsAddrs    []string
	funnelCertMu   sync.RWMutex
	funnelCertMap  = map[string]cachedTLSCert{}
)

type cachedTLSCert struct {
	cert      *tls.Certificate
	fetchedAt time.Time
}

func loadCachedFunnelCert(ctx context.Context, domain string, lb *ipnlocal.LocalBackend) (*tls.Certificate, error) {
	funnelCertMu.RLock()
	if entry, ok := funnelCertMap[domain]; ok && entry.cert != nil && time.Since(entry.fetchedAt) < 6*time.Hour {
		funnelCertMu.RUnlock()
		return entry.cert, nil
	}
	funnelCertMu.RUnlock()

	pair, err := lb.GetCertPEM(ctx, domain)
	if err != nil {
		return nil, err
	}
	c, err := tls.X509KeyPair(pair.CertPEM, pair.KeyPEM)
	if err != nil {
		return nil, err
	}
	certPtr := &c
	funnelCertMu.Lock()
	funnelCertMap[domain] = cachedTLSCert{cert: certPtr, fetchedAt: time.Now()}
	funnelCertMu.Unlock()
	return certPtr, nil
}

func alog(format string, args ...any) {
	msg := fmt.Sprintf(format, args...)
	cstr := C.CString(msg)
	C.androidLog(cstr)
	C.free(unsafe.Pointer(cstr))
}

type logWriter struct{}

func (logWriter) Write(p []byte) (int, error) {
	alog("%s", strings.TrimSpace(string(p)))
	return len(p), nil
}

func init() {
	log.SetOutput(logWriter{})
	if _, err := os.Stat("/apex/com.android.conscrypt/cacerts"); err == nil {
		_ = os.Setenv("SSL_CERT_DIR", "/apex/com.android.conscrypt/cacerts")
	}
	if _, err := os.Stat("/etc/resolv.conf"); err != nil {
		net.DefaultResolver = &net.Resolver{
			PreferGo: true,
			Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
				isTcp := strings.HasPrefix(network, "tcp")
				// Stage 1: Android system/carrier DNS servers (UDP -> TCP)
				sysDnsMu.RLock()
				sys := append([]string(nil), sysDnsAddrs...)
				sysDnsMu.RUnlock()
				for _, ip := range sys {
					target := net.JoinHostPort(ip, "53")
					d := net.Dialer{Timeout: 2 * time.Second}
					if !isTcp {
						if c, err := d.DialContext(ctx, "udp", target); err == nil {
							return c, nil
						}
					}
					if c, err := d.DialContext(ctx, "tcp", target); err == nil {
						return c, nil
					}
				}
				// Stage 2: Public DNS IPv4/IPv6 (UDP -> TCP)
				publicDns := []string{"8.8.8.8", "1.1.1.1", "2001:4860:4860::8888", "2606:4700:4700::1111"}
				for _, ip := range publicDns {
					target := net.JoinHostPort(ip, "53")
					d := net.Dialer{Timeout: 2 * time.Second}
					if !isTcp {
						if c, err := d.DialContext(ctx, "udp", target); err == nil {
							return c, nil
						}
					}
					if c, err := d.DialContext(ctx, "tcp", target); err == nil {
						return c, nil
					}
				}
				// Stage 3: DoH (DNS-over-HTTPS) pipe fallback
				clientConn, serverConn := net.Pipe()
				go serveDohPipe(serverConn, isTcp)
				return clientConn, nil
			},
		}
	}
}

func serveDohPipe(conn net.Conn, isTcp bool) {
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(8 * time.Second))
	var query []byte
	if isTcp {
		var lenBuf [2]byte
		if _, err := io.ReadFull(conn, lenBuf[:]); err != nil {
			return
		}
		qLen := int(lenBuf[0])<<8 | int(lenBuf[1])
		if qLen <= 0 || qLen > 4096 {
			return
		}
		query = make([]byte, qLen)
		if _, err := io.ReadFull(conn, query); err != nil {
			return
		}
	} else {
		buf := make([]byte, 4096)
		n, err := conn.Read(buf)
		if err != nil || n <= 0 {
			return
		}
		query = buf[:n]
	}

	endpoints := []struct {
		ip   string
		host string
	}{
		{"8.8.8.8", "dns.google"},
		{"1.1.1.1", "cloudflare-dns.com"},
	}
	for _, ep := range endpoints {
		tr := &http.Transport{
			DialContext: func(ctx context.Context, network, _ string) (net.Conn, error) {
				return (&net.Dialer{Timeout: 3 * time.Second}).DialContext(ctx, "tcp", net.JoinHostPort(ep.ip, "443"))
			},
			TLSClientConfig: &tls.Config{ServerName: ep.host},
		}
		hc := &http.Client{Transport: tr, Timeout: 4 * time.Second}
		req, err := http.NewRequest("POST", "https://"+ep.host+"/dns-query", bytes.NewReader(query))
		if err != nil {
			continue
		}
		req.Header.Set("Content-Type", "application/dns-message")
		req.Header.Set("Accept", "application/dns-message")
		resp, err := hc.Do(req)
		if err != nil {
			continue
		}
		respBody, err := io.ReadAll(io.LimitReader(resp.Body, 4096))
		_ = resp.Body.Close()
		if err == nil && resp.StatusCode == 200 && len(respBody) > 0 {
			if isTcp {
				out := make([]byte, 2+len(respBody))
				out[0] = byte(len(respBody) >> 8)
				out[1] = byte(len(respBody))
				copy(out[2:], respBody)
				_, _ = conn.Write(out)
			} else {
				_, _ = conn.Write(respBody)
			}
			return
		}
	}
}

//export tsnetSetSystemDns
func tsnetSetSystemDns(cDnsCsv *C.char) {
	raw := C.GoString(cDnsCsv)
	var clean []string
	for _, part := range strings.Split(raw, ",") {
		ip := strings.TrimSpace(part)
		if net.ParseIP(ip) != nil {
			clean = append(clean, ip)
		}
	}
	sysDnsMu.Lock()
	unchanged := len(sysDnsAddrs) == len(clean)
	if unchanged {
		for i := range clean {
			if sysDnsAddrs[i] != clean[i] {
				unchanged = false
				break
			}
		}
	}
	if !unchanged {
		sysDnsAddrs = clean
	}
	sysDnsMu.Unlock()
	if !unchanged {
		alog("System DNS updated (%d servers)", len(clean))
	}
}

func setErrFor(gen uint64, err error) {
	if err == nil {
		return
	}
	mu.Lock()
	defer mu.Unlock()
	if curGen != gen {
		// Ignore errors/panics from an already-superseded tsnet instance.
		alog("TS_STALE_ERROR(gen=%d, cur=%d)=%v", gen, curGen, err)
		return
	}
	alog("TS_START_ERROR=%v", err)
	curStatus.Error = err.Error()
}

//export tsnetStart
func tsnetStart(cStateDir, cHostname, cAuthKey, cTargetUrl *C.char, useFunnel C.int) *C.char {
	stateDir := C.GoString(cStateDir)
	hostname := C.GoString(cHostname)
	authKey := C.GoString(cAuthKey)
	targetUrl := C.GoString(cTargetUrl)
	funnel := useFunnel != 0

	if hostname == "" {
		hostname = "a11y-mcp"
	}
	if targetUrl == "" {
		targetUrl = "http://127.0.0.1:8765"
	}
	if stateDir != "" {
		_ = os.MkdirAll(stateDir, 0o700)
		_ = os.Setenv("HOME", stateDir)
		_ = os.Setenv("TMPDIR", stateDir)
		_ = os.Setenv("XDG_CONFIG_HOME", stateDir)
		_ = os.Setenv("XDG_CACHE_HOME", stateDir)
	}

	targetParsed, err := url.Parse(targetUrl)
	if err != nil {
		return C.CString(err.Error())
	}

	lifecycleMu.Lock()
	tsnetStopLocked()

	mu.Lock()
	curGen++
	myGen := curGen
	ctx, cancel := context.WithCancel(context.Background())
	cancelFn = cancel
	doneCh := make(chan struct{})
	startDone = doneCh
	srv = &tsnet.Server{
		Hostname: hostname,
		Dir:      stateDir,
		AuthKey:  authKey,
		Logf: func(format string, args ...any) {
			alog(format, args...)
		},
	}
	curStatus = bridgeStatus{Running: true, State: "Starting"}
	localSrv := srv
	mu.Unlock()
	lifecycleMu.Unlock()

	go func() {
		var doneOnce sync.Once
		markStartDone := func() {
			doneOnce.Do(func() { close(doneCh) })
		}
		defer func() {
			markStartDone()
			if r := recover(); r != nil {
				err := fmt.Errorf("panic: %v\n%s", r, string(debug.Stack()))
				setErrFor(myGen, err)
			}
		}()

		alog("Starting tsnet (gen=%d, host=%s, funnel=%v, dir=%s)", myGen, hostname, funnel, stateDir)
		startErr := localSrv.Start()
		markStartDone()
		if startErr != nil {
			setErrFor(myGen, startErr)
			return
		}
		if ctx.Err() != nil {
			return
		}
		lc, err := localSrv.LocalClient()
		if err != nil {
			setErrFor(myGen, err)
			return
		}

		go func() {
			defer func() {
				if r := recover(); r != nil {
					alog("status panic: %v", r)
				}
			}()
			ticker := time.NewTicker(1 * time.Second)
			defer ticker.Stop()
			certWarmed := false
			for {
				select {
				case <-ctx.Done():
					return
				case <-ticker.C:
					st, err := lc.Status(ctx)
					if err != nil {
						continue
					}
					mu.Lock()
					if curGen != myGen {
						mu.Unlock()
						return
					}
					curStatus.State = st.BackendState
					curStatus.AuthURL = st.AuthURL
					var dns string
					if st.Self != nil && st.Self.DNSName != "" {
						dns = strings.TrimSuffix(st.Self.DNSName, ".")
						curStatus.FunnelURL = "https://" + dns
					}
					mu.Unlock()
					if funnel && !certWarmed && st.BackendState == "Running" && dns != "" {
						certWarmed = true
						// Pre-warm and cache parsed TLS cert in memory so external HTTPS handshakes are instant.
						v := reflect.ValueOf(localSrv).Elem().FieldByName("lb")
						if v.IsValid() {
							lb := reflect.NewAt(v.Type(), unsafe.Pointer(v.UnsafeAddr())).Elem().Interface().(*ipnlocal.LocalBackend)
							if lb != nil {
								go func(domain string) {
									if _, perr := loadCachedFunnelCert(ctx, domain, lb); perr != nil {
										alog("cert prewarm(%s): %v", domain, perr)
									} else {
										alog("cert cached/ready for %s", domain)
									}
								}(dns)
							}
						}
					}
				}
			}
		}()

		var ln net.Listener
		if funnel {
			tlsConf := &tls.Config{
				GetCertificate: func(chi *tls.ClientHelloInfo) (*tls.Certificate, error) {
					if chi != nil && chi.ServerName != "" {
						v := reflect.ValueOf(localSrv).Elem().FieldByName("lb")
						if v.IsValid() {
							lb := reflect.NewAt(v.Type(), unsafe.Pointer(v.UnsafeAddr())).Elem().Interface().(*ipnlocal.LocalBackend)
							if lb != nil {
								c, err := loadCachedFunnelCert(context.Background(), chi.ServerName, lb)
								if err == nil {
									return c, nil
								}
								setErrFor(myGen, fmt.Errorf("GetCertPEM(%s): %w", chi.ServerName, err))
								return nil, err
							}
						}
					}
					cert, err := lc.GetCertificate(chi)
					if err != nil {
						setErrFor(myGen, fmt.Errorf("GetCertificate(%s): %w", chi.ServerName, err))
					}
					return cert, err
				},
			}
			ln, err = localSrv.ListenFunnel("tcp", ":443", tsnet.FunnelTLSConfig(tlsConf))
		} else {
			ln, err = localSrv.ListenTLS("tcp", ":443")
		}
		if err != nil {
			setErrFor(myGen, err)
			return
		}

		proxy := httputil.NewSingleHostReverseProxy(targetParsed)
		proxy.FlushInterval = -1
		proxy.Transport = &http.Transport{
			MaxIdleConns:        64,
			MaxIdleConnsPerHost: 32,
			IdleConnTimeout:     90 * time.Second,
			DisableCompression:  true,
			ForceAttemptHTTP2:   false,
		}
		hs := &http.Server{
			Handler:           proxy,
			ReadHeaderTimeout: 15 * time.Second,
			IdleTimeout:       120 * time.Second,
		}
		mu.Lock()
		if curGen != myGen {
			mu.Unlock()
			_ = ln.Close()
			return
		}
		httpSrv = hs
		mu.Unlock()

		if err := hs.Serve(ln); err != nil && err != http.ErrServerClosed {
			setErrFor(myGen, err)
		}
	}()

	return C.CString("")
}

func tsnetStopLocked() {
	mu.Lock()
	curGen++
	c := cancelFn
	hs := httpSrv
	s := srv
	done := startDone
	cancelFn = nil
	httpSrv = nil
	srv = nil
	startDone = nil
	curStatus = bridgeStatus{Running: false, State: "Stopped"}
	mu.Unlock()

	if c != nil {
		c()
	}
	if hs != nil {
		_ = hs.Close()
	}
	if done != nil {
		// Wait for in-flight tsnet.Server.Start() to finish before Close()
		// to avoid racing with eventbus.Bus initialization (nil map panic).
		timer := time.NewTimer(5 * time.Second)
		select {
		case <-done:
		case <-timer.C:
			alog("tsnetStop: timed out waiting for previous Start() to settle")
		}
		timer.Stop()
	}
	if s != nil {
		func() {
			defer func() {
				if r := recover(); r != nil {
					alog("tsnetStop Close panic recovered: %v", r)
				}
			}()
			_ = s.Close()
		}()
	}
}

//export tsnetStop
func tsnetStop() {
	lifecycleMu.Lock()
	defer lifecycleMu.Unlock()
	tsnetStopLocked()
}

//export tsnetGetStatus
func tsnetGetStatus() *C.char {
	mu.Lock()
	b, _ := json.Marshal(curStatus)
	mu.Unlock()
	return C.CString(string(b))
}

func isLoopbackHost(host string) bool {
	h := strings.TrimSpace(strings.ToLower(host))
	if h == "" || h == "localhost" || h == "0.0.0.0" || h == "::" || h == "::1" {
		return true
	}
	if ip := net.ParseIP(h); ip != nil {
		return ip.IsLoopback() || ip.IsUnspecified()
	}
	if ips, err := net.LookupIP(h); err == nil {
		for _, ip := range ips {
			if ip.IsLoopback() || ip.IsUnspecified() {
				return true
			}
		}
	}
	return false
}

func isTailnetHost(host string) bool {
	h := strings.TrimSpace(strings.ToLower(host))
	if strings.HasSuffix(h, ".ts.net") {
		return true
	}
	if ip := net.ParseIP(h); ip != nil {
		if ip4 := ip.To4(); ip4 != nil {
			// 100.64.0.0/10
			return ip4[0] == 100 && ip4[1] >= 64 && ip4[1] <= 127
		}
		// fd7a:115c:a1e0::/48
		return len(ip) == 16 && ip[0] == 0xfd && ip[1] == 0x7a && ip[2] == 0x11 && ip[3] == 0x5c
	}
	return false
}

//export tsnetSendWebhook
func tsnetSendWebhook(cUrl *C.char, cBody *C.char, cHeadersJson *C.char) *C.char {
	rawUrl := C.GoString(cUrl)
	body := C.GoString(cBody)
	headersJson := C.GoString(cHeadersJson)

	u, err := url.Parse(rawUrl)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": "invalid webhook url"})
		return C.CString(string(b))
	}
	host := u.Hostname()
	if isLoopbackHost(host) {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": "loopback/local host blocked"})
		return C.CString(string(b))
	}

	mu.Lock()
	s := srv
	mu.Unlock()

	var client *http.Client
	if s != nil && isTailnetHost(host) {
		client = s.HTTPClient()
	} else {
		client = &http.Client{}
	}
	clientCopy := *client
	clientCopy.Timeout = 8 * time.Second
	clientCopy.CheckRedirect = func(req *http.Request, via []*http.Request) error {
		return http.ErrUseLastResponse
	}

	req, err := http.NewRequest(http.MethodPost, rawUrl, bytes.NewBufferString(body))
	if err != nil {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": err.Error()})
		return C.CString(string(b))
	}
	req.Header.Set("Content-Type", "application/json; charset=utf-8")
	if headersJson != "" {
		var hdrs map[string]string
		if json.Unmarshal([]byte(headersJson), &hdrs) == nil {
			for k, v := range hdrs {
				req.Header.Set(k, v)
			}
		}
	}

	resp, err := clientCopy.Do(req)
	if err != nil {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": err.Error()})
		return C.CString(string(b))
	}
	defer resp.Body.Close()
	_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 4096))

	ok := resp.StatusCode >= 200 && resp.StatusCode < 300
	b, _ := json.Marshal(map[string]any{"ok": ok, "status": resp.StatusCode})
	return C.CString(string(b))
}

func main() {}
