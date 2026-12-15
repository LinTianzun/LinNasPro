package main

// P1-2 回归：后补媒体 / 辅助读接口的 excluded / inTrash 守卫。
// 改前 4 处只查 inVault（缺 excluded + inTrash）：handleThumb / handleVideoFrame /
// handleStream / handleSubtitleList；info / size 有 inVault + excluded，只缺 inTrash。
// 改后全部走统一的 resolveReadable，这里按 4+2 分层断言。

import (
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"testing"
)

func writeReadableGuardFile(t *testing.T, root, rel string) {
	t.Helper()
	p := filepath.Join(root, filepath.FromSlash(rel))
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		t.Fatalf("mkdir: %v", err)
	}
	if err := os.WriteFile(p, []byte("x"), 0o644); err != nil {
		t.Fatalf("write: %v", err)
	}
}

func newReadableGuardServer(t *testing.T) *Server {
	t.Helper()
	libDir := t.TempDir()
	writeReadableGuardFile(t, libDir, "正常/ok.mp4")
	writeReadableGuardFile(t, libDir, "excluded/secret.mp4")
	writeReadableGuardFile(t, libDir, ".linNasTrash/old.mp4")
	return &Server{
		cfg: &Config{
			DataDir: t.TempDir(),
			Libraries: []Library{{
				ID: "lib1", Name: "lib", Path: libDir, Enabled: true,
				Exclude: []string{"excluded"},
			}},
		},
		playGauge: &activityGauge{},
	}
}

func guardGet(s *Server, h func(http.ResponseWriter, *http.Request), rawURL string) *httptest.ResponseRecorder {
	rec := httptest.NewRecorder()
	h(rec, httptest.NewRequest(http.MethodGet, rawURL, nil))
	return rec
}

// 4 处「缺双守卫」的 handler：excluded 与 inTrash 都必须 403。
func TestReadableGuardDoubleMissingHandlers(t *testing.T) {
	s := newReadableGuardServer(t)
	cases := []struct {
		name string
		h    func(http.ResponseWriter, *http.Request)
		url  string
	}{
		{"thumb", s.handleThumb, "/api/thumb?vpath="},
		{"video-frame", s.handleVideoFrame, "/api/video/frame?t=1&vpath="},
		{"stream", s.handleStream, "/api/stream?vpath="},
		{"subtitle-list", s.handleSubtitleList, "/api/subtitle?vpath="},
		{"subtitle-content", s.handleSubtitleContent, "/api/subtitle/content?vpath="},
	}
	denied := []string{"/lib1/excluded/secret.mp4", "/lib1/.linNasTrash/old.mp4"}
	for _, c := range cases {
		for _, vp := range denied {
			rec := guardGet(s, c.h, c.url+url.QueryEscape(vp))
			if rec.Code != http.StatusForbidden {
				t.Errorf("%s %s => %d, want 403 (body=%s)", c.name, vp, rec.Code, rec.Body.String())
			}
		}
	}
}

// 2 处「只缺 inTrash」的 handler：inTrash 必须 403（excluded 原本就 403）。
func TestReadableGuardInfoSizeTrash(t *testing.T) {
	s := newReadableGuardServer(t)
	cases := []struct {
		name string
		h    func(http.ResponseWriter, *http.Request)
		url  string
	}{
		{"info", s.handleInfo, "/api/info?vpath="},
		{"size", s.handleSize, "/api/size?vpath="},
	}
	for _, c := range cases {
		for _, vp := range []string{"/lib1/.linNasTrash/old.mp4", "/lib1/excluded/secret.mp4"} {
			rec := guardGet(s, c.h, c.url+url.QueryEscape(vp))
			if rec.Code != http.StatusForbidden {
				t.Errorf("%s %s => %d, want 403 (body=%s)", c.name, vp, rec.Code, rec.Body.String())
			}
		}
	}
}

// resolveReadable 的直接分层：通过 / 三类守卫 / 非法路径。
func TestResolveReadableGuardOrder(t *testing.T) {
	s := newReadableGuardServer(t)
	if _, _, status, msg := s.resolveReadable("/lib1/正常/ok.mp4"); status != 0 {
		t.Fatalf("normal path should pass, got status=%d msg=%q", status, msg)
	}
	denied := map[string]int{
		"/lib1/excluded/secret.mp4":  http.StatusForbidden,
		"/lib1/.linNasTrash/old.mp4": http.StatusForbidden,
		"/lib9/nope.mp4":             http.StatusBadRequest,
	}
	for vp, want := range denied {
		if _, _, status, _ := s.resolveReadable(vp); status != want {
			t.Errorf("resolveReadable(%q) status=%d, want %d", vp, status, want)
		}
	}
}

// 通过守卫后 info/size 的常规路径仍可用（没被误伤）。
func TestReadableGuardNormalPathStillWorks(t *testing.T) {
	s := newReadableGuardServer(t)
	cases := []struct {
		name string
		h    func(http.ResponseWriter, *http.Request)
		url  string
	}{
		{"info", s.handleInfo, "/api/info?vpath="},
		{"size", s.handleSize, "/api/size?vpath="},
	}
	for _, c := range cases {
		rec := guardGet(s, c.h, c.url+url.QueryEscape("/lib1/正常/ok.mp4"))
		if rec.Code == http.StatusForbidden {
			t.Errorf("%s normal path => 403 (body=%s)", c.name, rec.Body.String())
		}
		if rec.Code != http.StatusOK {
			t.Errorf("%s normal path => %d, want 200 (body=%s)", c.name, rec.Code, rec.Body.String())
		}
	}
}
