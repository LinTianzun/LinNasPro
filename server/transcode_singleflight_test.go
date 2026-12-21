package main

import (
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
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

// TestServeTranscodeCacheTouchAndHeader 验证命中缓存会刷新 mtime(LRU 保护常看文件)
// 并带 X-Transcode-Cache: hit 便于排查起播是否走了缓存。
func TestServeTranscodeCacheTouchAndHeader(t *testing.T) {
	s := &Server{cfg: &Config{DataDir: t.TempDir()}}
	final := filepath.Join(s.cfg.DataDir, "transcode", "touch.mp4")
	if err := os.MkdirAll(filepath.Dir(final), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(final, []byte("mp4-bytes"), 0o644); err != nil {
		t.Fatal(err)
	}
	old := time.Now().Add(-48 * time.Hour)
	if err := os.Chtimes(final, old, old); err != nil {
		t.Fatal(err)
	}
	rec := httptest.NewRecorder()
	r := httptest.NewRequest(http.MethodGet, "/api/stream?vpath=/lib1/x.avi", nil)
	if !s.serveTranscodeCache(rec, r, final) {
		t.Fatal("缓存文件存在应命中")
	}
	if got := rec.Header().Get("X-Transcode-Cache"); got != "hit" {
		t.Fatalf("X-Transcode-Cache = %q, want hit", got)
	}
	st, err := os.Stat(final)
	if err != nil {
		t.Fatal(err)
	}
	if time.Since(st.ModTime()) > time.Minute {
		t.Fatalf("cache hit should refresh mtime, got %v", st.ModTime())
	}
}

// TestStreamTranscodeLowLatencyArgs 验证转码输出带低延迟参数:
// 每 2 秒强制关键帧 + 每包立即刷出,减少起播与拖动后的等待,也避免管道缓冲。
func TestStreamTranscodeLowLatencyArgs(t *testing.T) {
	s, libDir := newStreamSourceTestServer(t)
	clip := filepath.Join(libDir, "clip.avi")
	if err := os.WriteFile(clip, []byte("fake-avi"), 0o644); err != nil {
		t.Fatal(err)
	}
	ffDir := t.TempDir()
	orig := streamFFmpeg
	streamFFmpeg = func() string { return writeFakeStreamFFmpeg(t, ffDir) }
	t.Cleanup(func() { streamFFmpeg = orig })

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/stream?vpath="+url.QueryEscape("/lib1/clip.avi"), nil)
	s.handleStream(rec, req)
	b, err := os.ReadFile(filepath.Join(ffDir, "args.log"))
	if err != nil {
		t.Fatalf("假 ffmpeg 未被调用: %v", err)
	}
	args := string(b)
	for _, want := range []string{"-flush_packets 1", "-force_key_frames expr:gte(t,n_forced*2)"} {
		if !strings.Contains(args, want) {
			t.Fatalf("ffmpeg 参数缺少 %q: %s", want, args)
		}
	}
}

// TestStreamTranscodeCleansStalePartFile 验证上次异常残留的 .part 不会导致本次缓存写入被跳过:
// 生产者拿权后应截断复用 .part,失败时清掉残片,而不是把 O_EXCL 失败当作「不写缓存」默默放弃。
func TestStreamTranscodeCleansStalePartFile(t *testing.T) {
	s, libDir := newStreamSourceTestServer(t)
	clip := filepath.Join(libDir, "clip.avi")
	if err := os.WriteFile(clip, []byte("fake-avi"), 0o644); err != nil {
		t.Fatal(err)
	}
	st, err := os.Stat(clip)
	if err != nil {
		t.Fatal(err)
	}
	req := httptest.NewRequest(http.MethodGet, "/api/stream?vpath="+url.QueryEscape("/lib1/clip.avi"), nil)
	qp, _ := s.resolveStreamProfile(req)
	key := buildCacheKeyV4(clip, st.ModTime().UnixNano(), st.Size(), "", qp)
	dir := filepath.Join(s.cfg.DataDir, "transcode")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		t.Fatal(err)
	}
	part := filepath.Join(dir, key+".mp4.part")
	if err := os.WriteFile(part, []byte("stale-leftover"), 0o644); err != nil {
		t.Fatal(err)
	}
	ffDir := t.TempDir()
	orig := streamFFmpeg
	streamFFmpeg = func() string { return writeFakeStreamFFmpeg(t, ffDir) }
	t.Cleanup(func() { streamFFmpeg = orig })

	rec := httptest.NewRecorder()
	s.handleStream(rec, req)
	if _, err := os.Stat(part); !os.IsNotExist(err) {
		ents, _ := os.ReadDir(dir)
		names := make([]string, 0, len(ents))
		for _, e := range ents {
			names = append(names, e.Name())
		}
		t.Fatalf("stale .part should be cleaned after failed transcode, key=%s part=%s stat err = %v; dir=%v", key, part, err, names)
	}
}
