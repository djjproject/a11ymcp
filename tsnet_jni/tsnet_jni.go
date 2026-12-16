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
	mu        sync.Mutex
	srv       *tsnet.Server
	httpSrv   *http.Server
	cancelFn  context.CancelFunc
	curStatus = bridgeStatus{State: "Stopped"}
)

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
				d := net.Dialer{Timeout: 5 * time.Second}
				return d.DialContext(ctx, "udp", "1.1.1.1:53")
			},
		}
	}
}

func setErr(err error) {
	if err != nil {
		alog("ERR: %v", err)
	}
	mu.Lock()
	defer mu.Unlock()
	if err != nil {
		curStatus.Error = err.Error()
	}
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

	tsnetStop()

	targetParsed, err := url.Parse(targetUrl)
	if err != nil {
		return C.CString(err.Error())
	}

	mu.Lock()
	ctx, cancel := context.WithCancel(context.Background())
	cancelFn = cancel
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

	go func() {
		defer func() {
			if r := recover(); r != nil {
				err := fmt.Errorf("panic: %v\n%s", r, string(debug.Stack()))
				setErr(err)
			}
		}()

		alog("Starting tsnet (host=%s, funnel=%v, dir=%s)", hostname, funnel, stateDir)
		if err := localSrv.Start(); err != nil {
			setErr(err)
			return
		}
		lc, err := localSrv.LocalClient()
		if err != nil {
			setErr(err)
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
						// Pre-warm/cache TLS cert once in background so first external HTTPS call is instant.
						v := reflect.ValueOf(localSrv).Elem().FieldByName("lb")
						if v.IsValid() {
							lb := reflect.NewAt(v.Type(), unsafe.Pointer(v.UnsafeAddr())).Elem().Interface().(*ipnlocal.LocalBackend)
							if lb != nil {
								go func(domain string) {
									if _, perr := lb.GetCertPEM(ctx, domain); perr != nil {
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
								pair, err := lb.GetCertPEM(context.Background(), chi.ServerName)
								if err == nil {
									c, kerr := tls.X509KeyPair(pair.CertPEM, pair.KeyPEM)
									if kerr == nil {
										return &c, nil
									}
									err = kerr
								}
								setErr(fmt.Errorf("GetCertPEM(%s): %w", chi.ServerName, err))
								return nil, err
							}
						}
					}
					cert, err := lc.GetCertificate(chi)
					if err != nil {
						setErr(fmt.Errorf("GetCertificate(%s): %w", chi.ServerName, err))
					}
					return cert, err
				},
			}
			ln, err = localSrv.ListenFunnel("tcp", ":443", tsnet.FunnelTLSConfig(tlsConf))
		} else {
			ln, err = localSrv.ListenTLS("tcp", ":443")
		}
		if err != nil {
			setErr(err)
			return
		}

		proxy := httputil.NewSingleHostReverseProxy(targetParsed)
		hs := &http.Server{Handler: proxy}
		mu.Lock()
		httpSrv = hs
		mu.Unlock()

		if err := hs.Serve(ln); err != nil && err != http.ErrServerClosed {
			setErr(err)
		}
	}()

	return C.CString("")
}

//export tsnetStop
func tsnetStop() {
	mu.Lock()
	c := cancelFn
	hs := httpSrv
	s := srv
	cancelFn = nil
	httpSrv = nil
	srv = nil
	curStatus = bridgeStatus{Running: false, State: "Stopped"}
	mu.Unlock()

	if c != nil {
		c()
	}
	if hs != nil {
		_ = hs.Close()
	}
	if s != nil {
		_ = s.Close()
	}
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
