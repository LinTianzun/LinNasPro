package main

import (
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestServeTranscodeCacheHit(t *testing.T) {
	s := &Server{cfg: &Config{DataDir: t.TempDir()}}
	final := filepath.Join(s.cfg.DataDir, "transcode", "abc.mp4")
	if err := os.MkdirAll(filepath.Dir(final), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(final, []byte("mp4-bytes"), 0o644); err != nil {
		t.Fatal(err)
	}
	rec := httptest.NewRecorder()
	r := httptest.NewRequest(http.MethodGet, "/api/media/stream/x.mp4", nil)
	if !s.serveTranscodeCache(rec, r, final) {
		t.Fatal("缓存文件存在应命中")
	}
	if rec.Code != 200 || rec.Body.String() != "mp4-bytes" {
		t.Fatalf("命中响应异常: code=%d body=%q", rec.Code, rec.Body.String())
	}
	rec2 := httptest.NewRecorder()
	if s.serveTranscodeCache(rec2, r, filepath.Join(s.cfg.DataDir, "missing.mp4")) {
		t.Fatal("缺失文件不应命中")
	}
}

// acquireTranscodeOrCache:已有进行中 → 等待;完成后缓存落盘 → 直接服务;
// 超时 → 自行接管(登记覆盖)。
func TestAcquireTranscodeOrCacheLifecycle(t *testing.T) {
	old := transcodeWaitMax
	transcodeWaitMax = 60 * time.Millisecond
	defer func() { transcodeWaitMax = old }()
	s := &Server{cfg: &Config{DataDir: t.TempDir()}}
	key := "k1"
	// 进行中且永不结束 → 超时接管
	transcodeMu.Lock()
	transcodeInflight[key] = &transcodeCall{done: make(chan struct{})}
	transcodeMu.Unlock()
	rec := httptest.NewRecorder()
	r := httptest.NewRequest(http.MethodGet, "/x", nil)
	if s.acquireTranscodeOrCache(rec, r, key, filepath.Join(s.cfg.DataDir, "nope.mp4")) {
		t.Fatal("无缓存文件不应服务")
	}
	transcodeMu.Lock()
	tookOver := transcodeInflight[key]
	starter := transcodeInflight[key]
	transcodeMu.Unlock()
	if tookOver == nil || starter == nil {
		t.Fatal("超时应接管登记")
	}
	// 生产者完成 + 缓存存在 → 直接服务
	final := filepath.Join(s.cfg.DataDir, "done.mp4")
	if err := os.WriteFile(final, []byte("z"), 0o644); err != nil {
		t.Fatal(err)
	}
	transcodeMu.Lock()
	transcodeInflight[key] = &transcodeCall{done: make(chan struct{})}
		var doneCall = transcodeInflight[key]
	transcodeMu.Unlock()
	close(doneCall.done)
	rec2 := httptest.NewRecorder()
	if !s.acquireTranscodeOrCache(rec2, r, key, final) {
		t.Fatal("生产者完成后缓存应命中")
	}
	if rec2.Body.String() != "z" {
		t.Fatalf("服务内容异常: %q", rec2.Body.String())
	}
}
