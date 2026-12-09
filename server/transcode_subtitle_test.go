package main

import (
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

// TestStreamVideoCarriesEmbeddedSubs 覆盖转码链路:mkv 内嵌软字幕随转码进入 mp4
// (-map 0:s? -c:s mov_text),下载/外部播放器可直接显示。浏览器页内播放
// 走 /api/subtitle 的 WebVTT 轨,不依赖本用例。
func TestStreamVideoCarriesEmbeddedSubs(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg,跳过转码字幕用例")
	}
	dir := t.TempDir()
	subPath := filepath.Join(dir, "v.zh.srt")
	subBody := "1\n00:00:01,000 --> 00:00:02,000\n你好世界\n\n"
	if err := os.WriteFile(subPath, []byte(subBody), 0o600); err != nil {
		t.Fatalf("写测试字幕: %v", err)
	}
	videoPath := filepath.Join(dir, "v.mkv")
	cmd := exec.Command(ff,
		"-y", "-v", "error",
		"-f", "lavfi", "-i", "color=size=64x64:duration=2",
		"-i", subPath,
		"-map", "0:v:0", "-map", "1:s:0",
		"-c:v", "libx264", "-preset", "ultrafast",
		"-c:s", "srt",
		videoPath,
	)
	if out, err := cmd.CombinedOutput(); err != nil {
		t.Fatalf("生成测试 mkv: %v: %s", err, out)
	}
	info, err := os.Stat(videoPath)
	if err != nil {
		t.Fatalf("stat 视频: %v", err)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir(), Libraries: []Library{{ID: "lib1", Name: "l", Path: dir, Enabled: true}}}}

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/media/stream?vpath=/lib1/v.mkv", nil)
	s.streamVideo(rec, req, videoPath, info, "")
	if rec.Code != http.StatusOK {
		t.Fatalf("转码返回 %d: %s", rec.Code, rec.Body.String())
	}
	if ct := rec.Header().Get("Content-Type"); ct != "video/mp4" {
		t.Fatalf("Content-Type = %q, want video/mp4", ct)
	}
	mp4Path := filepath.Join(dir, "out.mp4")
	if err := os.WriteFile(mp4Path, rec.Body.Bytes(), 0o644); err != nil {
		t.Fatalf("落盘转码结果: %v", err)
	}
	// 转码产物必须带一条字幕流,且编码是 mov_text(mp4 标准字幕编码)。
	out, err := exec.Command(findFFprobe(), "-v", "error", "-select_streams", "s",
		"-show_entries", "stream=codec_name", "-of", "csv=p=0", mp4Path).CombinedOutput()
	if err != nil {
		t.Fatalf("探测转码产物字幕流: %v: %s", err, out)
	}
	got := strings.TrimSpace(string(out))
	if got != "mov_text" {
		t.Fatalf("转码产物字幕流 = %q, want mov_text(内嵌字幕未随转码带上)", got)
	}
}
