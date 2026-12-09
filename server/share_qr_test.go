package main

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// 分享二维码按 id 出图:请求 URL 里只出现 id,不出现完整分享链接。
func TestShareQRByID(t *testing.T) {
	s, _, _ := newShareTestServer(t)
	if err := s.shares.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", Code: "abc123", CreatedBy: "admin"}); err != nil {
		t.Fatal(err)
	}

	for _, tc := range []struct {
		name   string
		url    string
		status int
	}{
		{"正常出图", "/api/shares/qr?id=s1&size=256", http.StatusOK},
		{"缺 id", "/api/shares/qr", http.StatusBadRequest},
		{"不存在的 id", "/api/shares/qr?id=nope", http.StatusNotFound},
	} {
		t.Run(tc.name, func(t *testing.T) {
			rec := httptest.NewRecorder()
			s.handleSharesQR(rec, httptest.NewRequest(http.MethodGet, tc.url, nil))
			if rec.Code != tc.status {
				t.Fatalf("want %d got %d: %s", tc.status, rec.Code, rec.Body.String())
			}
			if tc.status == http.StatusOK {
				if ct := rec.Header().Get("Content-Type"); ct != "image/png" {
					t.Fatalf("want image/png, got %s", ct)
				}
				if !strings.HasPrefix(rec.Body.String(), "\x89PNG") {
					t.Fatal("响应不是 PNG")
				}
			}
		})
	}
}
