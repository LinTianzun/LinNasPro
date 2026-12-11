package main

import (
	"context"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"
)

// TestFlowLimiterPaces 令牌桶必须真的把写入按速率摊开,而不是一次性放行。
func TestFlowLimiterPaces(t *testing.T) {
	var f flowLimiter
	rate := int64(1024 * 1024) // 1MB/s
	block := 64 << 10          // 64KB → 每块约 62ms
	start := time.Now()
	for i := 0; i < 4; i++ {
		if err := f.take(context.Background(), rate, block); err != nil {
			t.Fatalf("take: %v", err)
		}
	}
	elapsed := time.Since(start)
	// 4×64KB @1MB/s ≈ 250ms;放宽下界避免计时抖动,上界防「根本没限」。
	if elapsed < 120*time.Millisecond {
		t.Fatalf("限速没生效: 4×64KB @1MB/s 只用了 %v", elapsed)
	}
	if elapsed > 2*time.Second {
		t.Fatalf("限速过慢: %v", elapsed)
	}
}

// TestFlowLimiterUnlimited 速率 0 表示不限,必须立即放行。
func TestFlowLimiterUnlimited(t *testing.T) {
	var f flowLimiter
	start := time.Now()
	for i := 0; i < 100; i++ {
		_ = f.take(context.Background(), 0, 64<<10)
	}
	if d := time.Since(start); d > 100*time.Millisecond {
		t.Fatalf("不限速时不应等待,实际 %v", d)
	}
}

// TestEffLimitDuringPlayback 播放中把设定限速压到 30%;未设限速时用 2MB/s 兜底;
// 开关关闭时不受播放影响。
func TestEffLimitDuringPlayback(t *testing.T) {
	s := &Server{cfg: &Config{UploadLimitKBps: 1000, DownloadLimitKBps: 2000, ThrottleDuringPlayback: true}, playGauge: &activityGauge{}}

	if got := s.effLimitBps(false); got != 1000*1024 {
		t.Fatalf("空闲时上传限速 = %d, want %d", got, 1000*1024)
	}
	s.playGauge.inc()
	if got := s.effLimitBps(true); got != 2000*1024*30/100 {
		t.Fatalf("播放中下载限速 = %d, want 30%% of 2000KB/s", got)
	}

	// 未设限速 + 播放中 → 兜底 2MB/s
	s.cfg.UploadLimitKBps = 0
	if got := s.effLimitBps(false); got != playbackFallbackBps {
		t.Fatalf("播放中未设限速应兜底 %d, got %d", playbackFallbackBps, got)
	}

	// 关掉自动降速 → 回到原值(0 = 不限)
	s.cfg.ThrottleDuringPlayback = false
	if got := s.effLimitBps(false); got != 0 {
		t.Fatalf("关闭开关后应为 0(不限), got %d", got)
	}
}

// TestDynGateRespectsLimit 并发闸门到达上限后必须等待,释放后放行。
func TestDynGateRespectsLimit(t *testing.T) {
	g := newDynGate()
	ctx := context.Background()
	if err := g.acquire(ctx, 2); err != nil {
		t.Fatal(err)
	}
	if err := g.acquire(ctx, 2); err != nil {
		t.Fatal(err)
	}
	waitCtx, cancel := context.WithTimeout(ctx, 40*time.Millisecond)
	defer cancel()
	if err := g.acquire(waitCtx, 2); err == nil {
		t.Fatal("超过并发上限仍拿到了名额")
	}
	g.release()
	if err := g.acquire(ctx, 2); err != nil {
		t.Fatalf("释放后应能拿到名额: %v", err)
	}
}

// TestTransferDefaults 新装与老配置都要拿到「上传3/下载3/播放降速开」的默认值。
func TestTransferDefaults(t *testing.T) {
	dir := t.TempDir()
	cfg, err := LoadConfig(dir)
	if err != nil {
		t.Fatal(err)
	}
	if cfg.MaxUploads != 3 || cfg.MaxDownloads != 3 || !cfg.ThrottleDuringPlayback {
		t.Fatalf("新装默认值不对: %+v", cfg)
	}

	// 老配置:只有 port,没有任何传输字段
	legacy := t.TempDir()
	if err := os.WriteFile(filepath.Join(legacy, configFileName), []byte(`{"port":52780}`), 0o600); err != nil {
		t.Fatal(err)
	}
	cfg2, err := LoadConfig(legacy)
	if err != nil {
		t.Fatal(err)
	}
	if cfg2.MaxUploads != 3 || cfg2.MaxDownloads != 3 || !cfg2.ThrottleDuringPlayback {
		t.Fatalf("老配置迁移默认值不对: %+v", cfg2)
	}

	// 用户显式关掉自动降速必须保留
	explicit := t.TempDir()
	if err := os.WriteFile(filepath.Join(explicit, configFileName), []byte(`{"port":52780,"throttleDuringPlayback":false,"uploadLimitKBps":512}`), 0o600); err != nil {
		t.Fatal(err)
	}
	cfg3, err := LoadConfig(explicit)
	if err != nil {
		t.Fatal(err)
	}
	if cfg3.ThrottleDuringPlayback {
		t.Fatal("显式关闭的 throttleDuringPlayback 被覆盖成 true")
	}
	if cfg3.UploadLimitKBps != 512 {
		t.Fatalf("uploadLimitKBps = %d, want 512", cfg3.UploadLimitKBps)
	}
}

// TestThrottleRoundTrip 设置页保存后再读回来必须一致(落盘字段名正确、不丢值)。
func TestThrottleRoundTrip(t *testing.T) {
	dir := t.TempDir()
	cfg, err := LoadConfig(dir)
	if err != nil {
		t.Fatal(err)
	}
	cfg.MaxUploads = 5
	cfg.MaxDownloads = 2
	cfg.UploadLimitKBps = 800
	cfg.DownloadLimitKBps = 0
	cfg.ThrottleDuringPlayback = false
	if err := cfg.SaveConfig(); err != nil {
		t.Fatal(err)
	}
	got, err := LoadConfig(dir)
	if err != nil {
		t.Fatal(err)
	}
	if got.MaxUploads != 5 || got.MaxDownloads != 2 || got.UploadLimitKBps != 800 ||
		got.DownloadLimitKBps != 0 || got.ThrottleDuringPlayback {
		t.Fatalf("往返后配置不一致: %+v", got)
	}
}

// TestWrapDownloadSkipsPlayback 播放流不套限速器,普通下载在设了限速时套上。
func TestWrapDownloadSkipsPlayback(t *testing.T) {
	s := &Server{cfg: &Config{DownloadLimitKBps: 100}, playGauge: &activityGauge{}, downFlow: &flowLimiter{}}
	rr := httptest.NewRecorder()

	req := httptest.NewRequest("GET", "/api/raw?vpath=/lib1/a.mp4", nil)
	if _, ok := s.wrapDownload(rr, req).(*throttleResponseWriter); !ok {
		t.Fatal("普通下载应被限速包装")
	}

	req2 := httptest.NewRequest("GET", "/api/stream?vpath=/lib1/a.mp4", nil)
	req2 = req2.WithContext(withSkipThrottle(req2.Context()))
	if _, ok := s.wrapDownload(rr, req2).(*throttleResponseWriter); ok {
		t.Fatal("播放流不应被限速包装")
	}

	// 未设限速时也不包装
	s.cfg.DownloadLimitKBps = 0
	req3 := httptest.NewRequest("GET", "/api/raw?vpath=/lib1/a.mp4", nil)
	if _, ok := s.wrapDownload(rr, req3).(*throttleResponseWriter); ok {
		t.Fatal("未设限速时不应包装")
	}
}
