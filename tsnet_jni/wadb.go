package main

/*
#include <stdlib.h>
*/
import "C"
import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"strings"
	"time"

	"filippo.io/edwards25519"
)

const (
	adbMaxPayload = 256 * 1024
	adbCmdCNXN    = 0x4e584e43
	adbCmdOPEN    = 0x4e45504f
	adbCmdOKAY    = 0x59414b4f
	adbCmdCLSE    = 0x45534c43
	adbCmdWRTE    = 0x45545257
	adbVersion    = 0x01000001
)

// BoringSSL SPAKE25519 M and N generator points (little-endian compressed Ed25519)
var (
	spake2MBytes = [32]byte{
		0xd0, 0x48, 0x03, 0x2c, 0x6e, 0xa0, 0xb6, 0xd6,
		0x97, 0xdd, 0xc2, 0xe8, 0x6b, 0xda, 0x85, 0xa3,
		0x3a, 0xda, 0xc9, 0x20, 0xf1, 0xbf, 0x18, 0xe1,
		0xb0, 0xc6, 0xd1, 0x66, 0xa5, 0xce, 0xcd, 0xaf,
	}
	spake2NBytes = [32]byte{
		0xd3, 0xbf, 0xb5, 0x18, 0xf4, 0x4f, 0x34, 0x30,
		0xf2, 0x9d, 0x0c, 0x92, 0xaf, 0x50, 0x38, 0x65,
		0xa1, 0xed, 0x32, 0x81, 0xdc, 0x69, 0xb3, 0x5d,
		0xd8, 0x68, 0xba, 0x85, 0xf8, 0x86, 0xc4, 0xab,
	}
)

func ensureAdbKeyPair(keyDir string) (*rsa.PrivateKey, tls.Certificate, []byte, error) {
	if err := os.MkdirAll(keyDir, 0700); err != nil {
		return nil, tls.Certificate{}, nil, err
	}
	privPath := filepath.Join(keyDir, "adbkey.pem")
	certPath := filepath.Join(keyDir, "adbcert.pem")
	pubPath := filepath.Join(keyDir, "adbkey.pub")

	var priv *rsa.PrivateKey
	if raw, err := os.ReadFile(privPath); err == nil {
		if blk, _ := pem.Decode(raw); blk != nil {
			priv, _ = x509.ParsePKCS1PrivateKey(blk.Bytes)
		}
	}
	if priv == nil {
		var err error
		priv, err = rsa.GenerateKey(rand.Reader, 2048)
		if err != nil {
			return nil, tls.Certificate{}, nil, err
		}
		pemBytes := pem.EncodeToMemory(&pem.Block{
			Type:  "RSA PRIVATE KEY",
			Bytes: x509.MarshalPKCS1PrivateKey(priv),
		})
		if err := os.WriteFile(privPath, pemBytes, 0600); err != nil {
			return nil, tls.Certificate{}, nil, err
		}
		_ = os.Remove(certPath)
	}

	var certPEM []byte
	if raw, err := os.ReadFile(certPath); err == nil && len(raw) > 0 {
		certPEM = raw
	} else {
		serial, _ := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 62))
		tmpl := x509.Certificate{
			SerialNumber: serial,
			Subject:      pkix.Name{CommonName: "A11yMCP ADB"},
			NotBefore:    time.Now().Add(-24 * time.Hour),
			NotAfter:     time.Now().Add(10 * 365 * 24 * time.Hour),
			KeyUsage:     x509.KeyUsageDigitalSignature | x509.KeyUsageKeyEncipherment,
			ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageClientAuth},
		}
		der, err := x509.CreateCertificate(rand.Reader, &tmpl, &tmpl, &priv.PublicKey, priv)
		if err != nil {
			return nil, tls.Certificate{}, nil, err
		}
		certPEM = pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})
		_ = os.WriteFile(certPath, certPEM, 0600)
	}

	privPEM, _ := os.ReadFile(privPath)
	tlsCert, err := tls.X509KeyPair(certPEM, privPEM)
	if err != nil {
		return nil, tls.Certificate{}, nil, err
	}

	adbPub := encodeAdbPublicKey(&priv.PublicKey)
	_ = os.WriteFile(pubPath, adbPub, 0600)
	return priv, tlsCert, adbPub, nil
}

func encodeAdbPublicKey(pub *rsa.PublicKey) []byte {
	// Android RSA_KEY_SIZE = 2048 bits = 64 uint32 words
	const numWords = 64
	buf := make([]byte, 4+4+numWords*4+numWords*4+4)
	binary.LittleEndian.PutUint32(buf[0:4], numWords)

	mod := new(big.Int).Set(pub.N)
	r32 := new(big.Int).Lsh(big.NewInt(1), 32)
	n0inv := new(big.Int).ModInverse(mod, r32)
	if n0inv != nil {
		n0inv.Sub(r32, n0inv)
		n0inv.Mod(n0inv, r32)
		binary.LittleEndian.PutUint32(buf[4:8], uint32(n0inv.Uint64()))
	}

	// Little-endian modulus words
	nBytes := mod.Bytes()
	for i := 0; i < numWords*4 && i < len(nBytes); i++ {
		buf[8+i] = nBytes[len(nBytes)-1-i]
	}

	// rr = (2^2048)^2 mod N
	r := new(big.Int).Lsh(big.NewInt(1), numWords*32)
	rr := new(big.Int).Mul(r, r)
	rr.Mod(rr, mod)
	rrBytes := rr.Bytes()
	rrOff := 8 + numWords*4
	for i := 0; i < numWords*4 && i < len(rrBytes); i++ {
		buf[rrOff+i] = rrBytes[len(rrBytes)-1-i]
	}

	binary.LittleEndian.PutUint32(buf[len(buf)-4:], uint32(pub.E))
	encoded := base64.StdEncoding.EncodeToString(buf)
	return []byte(encoded + " a11ymcp@android\x00")
}

func spake2Exchange(conn net.Conn, password []byte) ([]byte, error) {
	M, err := new(edwards25519.Point).SetBytes(spake2MBytes[:])
	if err != nil {
		return nil, err
	}
	N, err := new(edwards25519.Point).SetBytes(spake2NBytes[:])
	if err != nil {
		return nil, err
	}

	var rnd [64]byte
	if _, err := rand.Read(rnd[:]); err != nil {
		return nil, err
	}
	x, err := new(edwards25519.Scalar).SetUniformBytes(rnd[:])
	if err != nil {
		return nil, err
	}

	pwHash := sha256.Sum256(password)
	var pwWide [64]byte
	copy(pwWide[:32], pwHash[:])
	pwScalar, err := new(edwards25519.Scalar).SetUniformBytes(pwWide[:])
	if err != nil {
		return nil, err
	}

	// T = x*B + w*M
	xB := new(edwards25519.Point).ScalarBaseMult(x)
	wM := new(edwards25519.Point).ScalarMult(pwScalar, M)
	T := new(edwards25519.Point).Add(xB, wM)
	ourMsg := T.Bytes()

	// Send header (version=1, type=0 SPAKE2_MSG, len=32) + ourMsg (6-byte packed header)
	hdr := make([]byte, 6)
	hdr[0] = 1
	hdr[1] = 0
	binary.BigEndian.PutUint32(hdr[2:6], uint32(len(ourMsg)))
	if _, err := conn.Write(append(hdr, ourMsg...)); err != nil {
		return nil, err
	}

	// Read peer SPAKE2_MSG 6-byte header + 32-byte point
	var peerHdr [6]byte
	if _, err := io.ReadFull(conn, peerHdr[:]); err != nil {
		return nil, err
	}
	peerLen := binary.BigEndian.Uint32(peerHdr[2:6])
	if peerLen == 0 || peerLen > 1024 {
		return nil, fmt.Errorf("invalid spake2 msg len %d", peerLen)
	}
	peerMsg := make([]byte, peerLen)
	if _, err := io.ReadFull(conn, peerMsg); err != nil {
		return nil, err
	}
	S, err := new(edwards25519.Point).SetBytes(peerMsg)
	if err != nil {
		return nil, err
	}

	// K = x * (S - w*N)
	wN := new(edwards25519.Point).ScalarMult(pwScalar, N)
	SminusWN := new(edwards25519.Point).Subtract(S, wN)
	K := new(edwards25519.Point).ScalarMult(x, SminusWN)

	// Transcript hash: SHA256(len(idA)|idA | len(idB)|idB | len(T)|T | len(S)|S | len(K)|K | len(pw)|pw)
	h := sha256.New()
	writeLenPrefixed(h, []byte("adb pair client"))
	writeLenPrefixed(h, []byte("adb pair server"))
	writeLenPrefixed(h, ourMsg)
	writeLenPrefixed(h, peerMsg)
	writeLenPrefixed(h, K.Bytes())
	writeLenPrefixed(h, password)
	return h.Sum(nil), nil
}

func writeLenPrefixed(w io.Writer, b []byte) {
	var lb [8]byte
	binary.LittleEndian.PutUint64(lb[:], uint64(len(b)))
	_, _ = w.Write(lb[:])
	_, _ = w.Write(b)
}

//export wadbPair
func wadbPair(cKeyDir *C.char, cHost *C.char, cPort C.int, cCode *C.char) *C.char {
	keyDir := C.GoString(cKeyDir)
	host := C.GoString(cHost)
	port := int(cPort)
	code := strings.TrimSpace(C.GoString(cCode))

	_, tlsCert, adbPub, err := ensureAdbKeyPair(keyDir)
	if err != nil {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": err.Error()})
		return C.CString(string(b))
	}

	dialer := &net.Dialer{Timeout: 8 * time.Second}
	conn, err := tls.DialWithDialer(dialer, "tcp", fmt.Sprintf("%s:%d", host, port), &tls.Config{
		Certificates:       []tls.Certificate{tlsCert},
		InsecureSkipVerify: true,
		MinVersion:         tls.VersionTLS13,
	})
	if err != nil {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": err.Error()})
		return C.CString(string(b))
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(15 * time.Second))

	cs := conn.ConnectionState()
	km, err := cs.ExportKeyingMaterial("adb-label", nil, 64)
	if err != nil {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": "ExportKeyingMaterial: " + err.Error()})
		return C.CString(string(b))
	}
	pw := append([]byte(code), km...)
	sharedKey, err := spake2Exchange(conn, pw)
	if err != nil {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": "SPAKE2: " + err.Error()})
		return C.CString(string(b))
	}

	// Encrypt PeerInfo (8192 bytes: type=0 RSA_PUB_KEY + adbPub) with AES-128-GCM
	aesKey := sharedKey[:16]
	block, err := aes.NewCipher(aesKey)
	if err != nil {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": err.Error()})
		return C.CString(string(b))
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": err.Error()})
		return C.CString(string(b))
	}
	peerInfo := make([]byte, 8192)
	peerInfo[0] = 0 // ADB_RSA_PUB_KEY
	copy(peerInfo[1:], adbPub)

	nonce := make([]byte, gcm.NonceSize())
	encrypted := gcm.Seal(nil, nonce, peerInfo, nil)

	hdr := make([]byte, 6)
	hdr[0] = 1
	hdr[1] = 1 // PEER_INFO
	binary.BigEndian.PutUint32(hdr[2:6], uint32(len(encrypted)))
	if _, err := conn.Write(append(hdr, encrypted...)); err != nil {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": err.Error()})
		return C.CString(string(b))
	}

	var respHdr [6]byte
	if _, err := io.ReadFull(conn, respHdr[:]); err != nil {
		b, _ := json.Marshal(map[string]any{"ok": false, "error": "pair ack failed: " + err.Error()})
		return C.CString(string(b))
	}
	respLen := binary.BigEndian.Uint32(respHdr[2:6])
	if respLen > 0 && respLen <= 65536 {
		buf := make([]byte, respLen)
		_, _ = io.ReadFull(conn, buf)
	}

	b, _ := json.Marshal(map[string]any{"ok": true})
	return C.CString(string(b))
}

func writeAdbPacket(w io.Writer, cmd, arg0, arg1 uint32, payload []byte) error {
	hdr := make([]byte, 24)
	binary.LittleEndian.PutUint32(hdr[0:4], cmd)
	binary.LittleEndian.PutUint32(hdr[4:8], arg0)
	binary.LittleEndian.PutUint32(hdr[8:12], arg1)
	binary.LittleEndian.PutUint32(hdr[12:16], uint32(len(payload)))
	var sum uint32
	for _, b := range payload {
		sum += uint32(b)
	}
	binary.LittleEndian.PutUint32(hdr[16:20], sum)
	binary.LittleEndian.PutUint32(hdr[20:24], cmd^0xffffffff)
	if _, err := w.Write(hdr); err != nil {
		return err
	}
	if len(payload) > 0 {
		_, err := w.Write(payload)
		return err
	}
	return nil
}

func readAdbPacket(r io.Reader) (cmd, arg0, arg1 uint32, payload []byte, err error) {
	var hdr [24]byte
	if _, err = io.ReadFull(r, hdr[:]); err != nil {
		return
	}
	cmd = binary.LittleEndian.Uint32(hdr[0:4])
	arg0 = binary.LittleEndian.Uint32(hdr[4:8])
	arg1 = binary.LittleEndian.Uint32(hdr[8:12])
	length := binary.LittleEndian.Uint32(hdr[12:16])
	if length > adbMaxPayload*4 {
		err = errors.New("adb payload too large")
		return
	}
	if length > 0 {
		payload = make([]byte, length)
		if _, err = io.ReadFull(r, payload); err != nil {
			return
		}
	}
	return
}

//export wadbExec
func wadbExec(cKeyDir *C.char, cHost *C.char, cPort C.int, cCmd *C.char) *C.char {
	keyDir := C.GoString(cKeyDir)
	host := C.GoString(cHost)
	port := int(cPort)
	shellCmd := C.GoString(cCmd)

	_, tlsCert, _, err := ensureAdbKeyPair(keyDir)
	if err != nil {
		b, _ := json.Marshal(map[string]any{"exit": -1, "stderr": err.Error()})
		return C.CString(string(b))
	}

	dialer := &net.Dialer{Timeout: 6 * time.Second}
	conn, err := tls.DialWithDialer(dialer, "tcp", fmt.Sprintf("%s:%d", host, port), &tls.Config{
		Certificates:       []tls.Certificate{tlsCert},
		InsecureSkipVerify: true,
		MinVersion:         tls.VersionTLS13,
	})
	if err != nil {
		b, _ := json.Marshal(map[string]any{"exit": -1, "stderr": err.Error()})
		return C.CString(string(b))
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(20 * time.Second))

	if err := writeAdbPacket(conn, adbCmdCNXN, adbVersion, adbMaxPayload, []byte("host::features=shell_v2,cmd\x00")); err != nil {
		b, _ := json.Marshal(map[string]any{"exit": -1, "stderr": err.Error()})
		return C.CString(string(b))
	}
	cmd, _, _, _, err := readAdbPacket(conn)
	if err != nil || cmd != adbCmdCNXN {
		b, _ := json.Marshal(map[string]any{"exit": -1, "stderr": "ADB CNXN failed"})
		return C.CString(string(b))
	}

	localId := uint32(1)
	if err := writeAdbPacket(conn, adbCmdOPEN, localId, 0, []byte("shell:"+shellCmd+"\x00")); err != nil {
		b, _ := json.Marshal(map[string]any{"exit": -1, "stderr": err.Error()})
		return C.CString(string(b))
	}

	var outBuf bytes.Buffer
	var remoteId uint32
	for {
		c, a0, _, pl, rErr := readAdbPacket(conn)
		if rErr != nil {
			break
		}
		if c == adbCmdOKAY {
			remoteId = a0
		} else if c == adbCmdWRTE {
			outBuf.Write(pl)
			_ = writeAdbPacket(conn, adbCmdOKAY, localId, remoteId, nil)
		} else if c == adbCmdCLSE {
			_ = writeAdbPacket(conn, adbCmdCLSE, localId, remoteId, nil)
			break
		}
	}

	b, _ := json.Marshal(map[string]any{"exit": 0, "stdout": outBuf.String()})
	return C.CString(string(b))
}
