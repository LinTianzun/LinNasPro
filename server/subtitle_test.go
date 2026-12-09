package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

// TestEmbeddedSubtitleFlow 覆盖 mkv 内嵌软字幕的完整链路:
// ffprobe 探测 → /api/subtitle 列出内嵌轨 → /api/subtitle/content 抽取为 WebVTT。
// 需要 ffmpeg/ffprobe(缺失时跳过,与 transcode_test 同策略)。
func TestEmbeddedSubtitleFlow(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg,跳过内嵌字幕用例")
	}
	dir := t.TempDir()
	subPath := filepath.Join(dir, "v.zh.srt")
	subBody := "1\n00:00:01,000 --> 00:00:02,000\n你好世界\n\n2\n00:00:03,000 --> 00:00:04,000\n第二句\n\n"
	if err := os.WriteFile(subPath, []byte(subBody), 0o600); err != nil {
		t.Fatalf("写测试字幕: %v", err)
	}
	videoPath := filepath.Join(dir, "v.mkv")
	// 2 秒纯色视频 + 内嵌一条 srt 字幕轨。
	cmd := exec.Command(ff,
		"-y", "-v", "error",
		"-f", "lavfi", "-i", "color=size=64x64:duration=2",
		"-i", subPath,
		"-map", "0:v:0", "-map", "1:s:0",
		"-c:v", "libx264", "-preset", "ultrafast",
		"-c:s", "srt",
		videoPath,
	)
	out, err := cmd.CombinedOutput()
	if err != nil {
		t.Fatalf("生成测试 mkv: %v: %s", err, out)
	}

	s := &Server{cfg: &Config{DataDir: t.TempDir(), Libraries: []Library{{ID: "lib1", Name: "l", Path: dir, Enabled: true}}}}

	// 列字幕:外部 srt 与内嵌轨都应出现。
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/subtitle?vpath=/lib1/v.mkv&embedded=1", nil)
	s.handleSubtitleList(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("列字幕返回 %d: %s", rec.Code, rec.Body.String())
	}
	var tracks []subTrack
	if err := json.Unmarshal(rec.Body.Bytes(), &tracks); err != nil {
		t.Fatalf("解析字幕列表: %v", err)
	}
	var embedded *subTrack
	for i := range tracks {
		if strings.Contains(tracks[i].URL, "track=") {
			embedded = &tracks[i]
		}
	}
	if embedded == nil {
		t.Fatalf("未列出内嵌字幕轨: %+v", tracks)
	}
	if !strings.HasPrefix(embedded.URL, "/api/subtitle/content?vpath=") {
		t.Fatalf("内嵌轨 URL 形态不对: %q", embedded.URL)
	}

	// 抽取内嵌轨:输出必须是 WebVTT 且内容来自内嵌字幕。
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.mkv&track=0", nil)
	s.handleSubtitleContent(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("抽取返回 %d: %s", rec.Code, rec.Body.String())
	}
	body := rec.Body.String()
	if !strings.HasPrefix(body, "WEBVTT") {
		t.Fatalf("内嵌字幕未转成 WebVTT: %q", body)
	}
	if !strings.Contains(body, "你好世界") || !strings.Contains(body, "第二句") {
		t.Fatalf("WebVTT 内容缺失: %q", body)
	}
	if !strings.Contains(body, "-->") {
		t.Fatalf("WebVTT 缺少时间轴: %q", body)
	}

	// 非法轨道序号应 400,而不是 500/panic。
	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/subtitle/content?vpath=/lib1/v.mkv&track=abc", nil)
	s.handleSubtitleContent(rec, req)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("非法序号应返回 400,实际 %d", rec.Code)
	}
}

// TestEmbeddedSubtitleAbsent 无内嵌字幕轨的视频不应凭空多出轨道
//(探测失败/无字幕流时回退到「只有外部文件」或空列表)。
func TestEmbeddedSubtitleAbsent(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未安装 ffmpeg,跳过内嵌字幕用例")
	}
	dir := t.TempDir()
	videoPath := filepath.Join(dir, "plain.mp4")
	cmd := exec.Command(ff,
		"-y", "-v", "error",
		"-f", "lavfi", "-i", "color=size=64x64:duration=1",
		"-c:v", "libx264", "-preset", "ultrafast",
		videoPath,
	)
	if out, err := cmd.CombinedOutput(); err != nil {
		t.Fatalf("生成测试 mp4: %v: %s", err, out)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir(), Libraries: []Library{{ID: "lib1", Name: "l", Path: dir, Enabled: true}}}}
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/subtitle?vpath=/lib1/plain.mp4&embedded=1", nil)
	s.handleSubtitleList(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("列字幕返回 %d: %s", rec.Code, rec.Body.String())
	}
	var tracks []subTrack
	if err := json.Unmarshal(rec.Body.Bytes(), &tracks); err != nil {
		t.Fatalf("解析字幕列表: %v", err)
	}
	for _, tr := range tracks {
		if strings.Contains(tr.URL, "track=") {
			t.Fatalf("无内嵌字幕轨的视频不应列出内嵌轨: %+v", tracks)
		}
	}
}
