package main

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestSafeAuditQueryStripsCredentials(t *testing.T) {
	r := httptest.NewRequest(http.MethodPost,
		"/api/delete?vpath=%2Flib1%2Fa.txt&token=supersecret&note=keep", nil)
	got := safeAuditQuery(r)
	if strings.Contains(got, "supersecret") || strings.Contains(got, "token=") {
		t.Fatalf("audit query still contains token: %q", got)
	}
	if !strings.Contains(got, "vpath=") || !strings.Contains(got, "note=keep") {
		t.Fatalf("audit query lost non-sensitive fields: %q", got)
	}
}

func TestSafeAuditQueryStripsVaultToken(t *testing.T) {
	// 保险箱流式直链只能走 ?vt=(<img>/<video>/下载无法自定义头),
	// vt 与 token 同属凭据,审计日志不得落盘。
	r := httptest.NewRequest(http.MethodGet,
		"/api/vault/raw?path=%2Flib1%2Fclip.mp4&vt=abc123def456", nil)
	got := safeAuditQuery(r)
	if strings.Contains(got, "abc123def456") || strings.Contains(got, "vt=") {
		t.Fatalf("audit query still contains vault token: %q", got)
	}
	if !strings.Contains(got, "path=") {
		t.Fatalf("audit query lost non-sensitive fields: %q", got)
	}
}

func TestClientIPTrustsForwardedOnlyFromLoopback(t *testing.T) {
	cases := []struct {
		name       string
		remoteAddr string
		forwarded  string
		want       string
	}{
		{"lan client cannot spoof", "192.168.1.10:12345", "1.2.3.4, 5.6.7.8", "192.168.1.10"},
		{"local proxy is trusted", "127.0.0.1:12345", "1.2.3.4, 5.6.7.8", "1.2.3.4"},
		{"no header uses remote", "192.168.1.10:12345", "", "192.168.1.10"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			r := httptest.NewRequest(http.MethodGet, "/api/ls", nil)
			r.RemoteAddr = tc.remoteAddr
			if tc.forwarded != "" {
				r.Header.Set("X-Forwarded-For", tc.forwarded)
			}
			if got := clientIP(r); got != tc.want {
				t.Fatalf("clientIP() = %q, want %q", got, tc.want)
			}
		})
	}
}
