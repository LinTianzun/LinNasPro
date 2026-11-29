package main

import (
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"testing"
)

// TestVaultVideoThumbMoovAtEnd 手机录像常见 moov 在文件末尾,管道不可 seek 会失败;
// 回环 HTTP + Range 方案应能正常抽出首帧。
func TestVaultVideoThumbMoovAtEnd(t *testing.T) {
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("ffmpeg 不可用,跳过视频缩略图断言")
	}
	src := filepath.Join(t.TempDir(), "clip.mp4")
	// ffmpeg 的 mp4 封装默认把 moov 放在文件末尾(未加 +faststart)。
	cmd := exec.Command(ff, "-v", "error", "-f", "lavfi",
		"-i", "testsrc=size=320x240:rate=10:duration=2",
		"-c:v", "mpeg4", "-q:v", "5", "-y", src)
	if out, err := cmd.CombinedOutput(); err != nil {
		t.Skipf("生成测试视频失败(编码器不可用): %v %s", err, out)
	}
	data, err := os.ReadFile(src)
	if err != nil || len(data) == 0 {
		t.Fatalf("read test video: %v", err)
	}

	s := newVaultTestServer(t)
	mustSetupVault(t, s, "video-thumb")
	tok := mustUnlockVault(t, s, "video-thumb")
	uploadVaultFile(t, s, tok, "", "clip.mp4", data)

	rec := httptest.NewRecorder()
	s.handleVaultThumb(rec, httptest.NewRequest(http.MethodGet,
		"/api/vault/thumb?w=160&path=clip.mp4&vt="+tok, nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("video thumb status = %d, want 200; body: %s", rec.Code, rec.Body.String())
	}
	if ct := rec.Header().Get("Content-Type"); ct != "image/jpeg" {
		t.Fatalf("video thumb content-type = %q, want image/jpeg", ct)
	}
	if rec.Body.Len() == 0 {
		t.Fatalf("video thumb body is empty")
	}
}
