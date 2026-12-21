package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"sync"
	"testing"
	"time"
)

// 真实并发压测:多路 /api/stream 转码 + 保险箱异步导出同时进行(真实 ffmpeg,非替身)。
// 默认跳过(避免拖慢 CI 与无 ffmpeg 环境);设置 LINNAS_STRESS=1 运行:
//
//	$env:LINNAS_STRESS='1'; cd server; go test -run TestStressPlaybackTranscodeAndVaultExport -count=1 -v .
//
// 观测项:每路转码首字节延迟(TTFB)、总耗时、导出耗时与速率、失败数;
// 结果记录在 docs/PERF_STRESS_2026-12.md。
func TestStressPlaybackTranscodeAndVaultExport(t *testing.T) {
	if os.Getenv("LINNAS_STRESS") == "" {
		t.Skip("设置 LINNAS_STRESS=1 运行真实 ffmpeg 并发压测")
	}
	ff := findFFmpeg()
	if ff == "" {
		t.Skip("未找到 ffmpeg,跳过真实并发压测")
	}
	s := newVaultTestServer(t)
	s.playGauge = &activityGauge{}
	s.cfg.TranscodeCacheMB = 512
	testTranscodeTempDir(t)
	mustSetupVault(t, s, "goodpass")
	tok, _ := unlockVault(t, s, "goodpass")

	libDir := s.cfg.Libraries[0].Path
	baseClip := makeStressClip(t, ff, libDir, "clip-src.avi", 6)
	clipBytes, err := os.ReadFile(baseClip)
	if err != nil {
		t.Fatalf("read base clip: %v", err)
	}
	clips := []string{baseClip}
	for _, name := range []string{"clip-b.avi", "clip-c.avi"} {
		p := filepath.Join(libDir, name)
		if err := os.WriteFile(p, clipBytes, 0o644); err != nil {
			t.Fatal(err)
		}
		clips = append(clips, p)
	}

	// 先预热编码器探测(首次探测要跑一段测试编码),让三路转码在闸门打开后立刻真正开始,
// 否则探测耗时会让导出先跑完,压不到「播放转码 + 后台导出」重叠的场景。
	_ = pickVideoEncoder(ff)

	const exportCount = 3
	// 16 MiB × 3:在播放转码进行时导出每 512KiB 让路 25ms,足以覆盖整个转码过程,
	// 真实验证并发重叠下的吞吐与无失败。
	const exportSize = 16 << 20
	for i := 0; i < exportCount; i++ {
		name := fmt.Sprintf("stress-%d.mkv", i)
		payload := bytes.Repeat([]byte{byte('A' + i)}, exportSize)
		uploadVaultFile(t, s, tok, "", name, payload)
	}

	type streamResult struct {
		name    string
		status  int
		bytes   int64
		ttfbMs  int64
		totalMs int64
		err     error
		head    []byte
	}
	type exportResult struct {
		name     string
		state    string
		bytes    int64
		elapsed  time.Duration
		speedBps int64
		err      error
	}

	var wg sync.WaitGroup
	startGate := make(chan struct{})
	streams := make([]streamResult, len(clips))
	exports := make([]exportResult, exportCount)
	owner := "stress-client"

	for i := range clips {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			vp := fmt.Sprintf("/lib1/%s", filepath.Base(clips[i]))
			req := httptest.NewRequest(http.MethodGet, "/api/stream?vpath="+url.QueryEscape(vp)+"&t=1", nil)
			tw := newStreamProbeWriter()
			<-startGate
			t0 := time.Now()
			s.handleStream(tw, req)
			total := time.Since(t0)
			status, n, first, head := tw.snapshot()
			ttfb := int64(-1)
			if !first.IsZero() {
				ttfb = first.Sub(t0).Milliseconds()
			}
			streams[i] = streamResult{
				name: filepath.Base(clips[i]), status: status, bytes: n, ttfbMs: ttfb,
				totalMs: total.Milliseconds(), head: head,
			}
		}(i)
	}

	for i := 0; i < exportCount; i++ {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			name := fmt.Sprintf("stress-%d.mkv", i)
			<-startGate
			// 让转码流先进入 active 状态(ffmpeg 起进程后 activePlaybackStreams 才 +1),
			// 导出随后启动,确保两种高 IO 负载真正重叠。
			time.Sleep(200 * time.Millisecond)
			start := time.Now()
			job, done, err := startAndWaitExport(s, tok, name, owner, 2*time.Minute)
			res := exportResult{name: name, elapsed: time.Since(start)}
			if err != nil {
				res.err = err
				exports[i] = res
				return
			}
			res.state = done.State
			res.bytes = done.Bytes
			res.speedBps = int64(float64(done.Bytes) / time.Since(start).Seconds())
			_ = job
			exports[i] = res
		}(i)
	}

	wallStart := time.Now()
	close(startGate)
	wg.Wait()
	wall := time.Since(wallStart)

	failed := 0
	for _, r := range streams {
		t.Logf("[stream] %s status=%d bytes=%d ttfb=%dms total=%dms", r.name, r.status, r.bytes, r.ttfbMs, r.totalMs)
		if r.status != http.StatusOK || r.bytes <= 0 || !bytes.Contains(r.head, []byte("ftyp")) {
			t.Errorf("stream %s failed: status=%d bytes=%d head=%q", r.name, r.status, r.bytes, string(r.head))
			failed++
		}
	}
	for _, r := range exports {
		t.Logf("[export] %s state=%s bytes=%d elapsed=%dms avg=%.1f MB/s err=%v",
			r.name, r.state, r.bytes, r.elapsed.Milliseconds(), float64(r.speedBps)/(1024*1024), r.err)
		if r.err != nil || r.state != vaultTempJobDone || r.bytes != exportSize {
			t.Errorf("export %s failed: %+v", r.name, r)
			failed++
		}
	}
	t.Logf("[summary] streams=%d exports=%d wall=%dms failed=%d", len(streams), len(exports), wall.Milliseconds(), failed)
	if failed > 0 {
		t.Fatalf("%d concurrent operations failed", failed)
	}
}

// makeStressClip 用真实 ffmpeg 生成一个 640x360 的 AVI 测试片段(强制走 /api/stream 转码)。
func makeStressClip(t *testing.T, ff, dir, name string, seconds int) string {
	t.Helper()
	out := filepath.Join(dir, name)
	cmd := exec.Command(ff, "-v", "error", "-y",
		"-f", "lavfi", "-i", "testsrc2=size=640x360:rate=24",
		"-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
		"-t", strconv.Itoa(seconds),
		"-c:v", "mpeg4", "-q:v", "6", "-c:a", "mp3", "-shortest", out)
	if b, err := cmd.CombinedOutput(); err != nil {
		t.Skipf("ffmpeg 生成压测素材失败,跳过: %v %s", err, b)
	}
	return out
}

type streamProbeWriter struct {
	mu      sync.Mutex
	hdr     http.Header
	status  int
	bytes   int64
	firstAt time.Time
	head    []byte
}

func newStreamProbeWriter() *streamProbeWriter {
	return &streamProbeWriter{hdr: make(http.Header)}
}

func (w *streamProbeWriter) Header() http.Header { return w.hdr }

func (w *streamProbeWriter) WriteHeader(code int) {
	w.mu.Lock()
	if w.status == 0 {
		w.status = code
	}
	w.mu.Unlock()
}

func (w *streamProbeWriter) Write(p []byte) (int, error) {
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.status == 0 {
		w.status = http.StatusOK
	}
	if w.firstAt.IsZero() {
		w.firstAt = time.Now()
	}
	w.bytes += int64(len(p))
	if len(w.head) < 256 {
		n := 256 - len(w.head)
		if n > len(p) {
			n = len(p)
		}
		w.head = append(w.head, p[:n]...)
	}
	return len(p), nil
}

func (w *streamProbeWriter) Flush() {}

func (w *streamProbeWriter) snapshot() (status int, n int64, first time.Time, head []byte) {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.status, w.bytes, w.firstAt, append([]byte(nil), w.head...)
}

// startAndWaitExport 直接调用 handler 发起异步导出并轮询到终态(可在 goroutine 中使用,不调用 t.Fatal)。
func startAndWaitExport(s *Server, vt, path, owner string, timeout time.Duration) (string, vaultTempJobView, error) {
	req := httptest.NewRequest(http.MethodPost,
		"/api/vault/temp?async=1&path="+url.QueryEscape(path)+"&vt="+url.QueryEscape(vt), nil)
	req.Header.Set("X-Token", owner)
	rec := httptest.NewRecorder()
	s.handleVaultTemp(rec, req)
	if rec.Code != http.StatusOK {
		return "", vaultTempJobView{}, fmt.Errorf("start code=%d body=%s", rec.Code, rec.Body.String())
	}
	var view vaultTempJobView
	if err := json.Unmarshal(rec.Body.Bytes(), &view); err != nil {
		return "", vaultTempJobView{}, err
	}
	if view.State == vaultTempJobDone {
		return "", view, nil
	}
	if view.ID == "" {
		return "", vaultTempJobView{}, fmt.Errorf("missing job id: %+v", view)
	}
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		time.Sleep(20 * time.Millisecond)
		sreq := httptest.NewRequest(http.MethodGet,
			"/api/vault/temp/status?id="+url.QueryEscape(view.ID)+"&vt="+url.QueryEscape(vt), nil)
		sreq.Header.Set("X-Token", owner)
		srec := httptest.NewRecorder()
		s.handleVaultTempStatus(srec, sreq)
		if srec.Code != http.StatusOK {
			return view.ID, vaultTempJobView{}, fmt.Errorf("status code=%d body=%s", srec.Code, srec.Body.String())
		}
		var st vaultTempJobView
		if err := json.Unmarshal(srec.Body.Bytes(), &st); err != nil {
			return view.ID, vaultTempJobView{}, err
		}
		switch st.State {
		case vaultTempJobDone:
			return view.ID, st, nil
		case vaultTempJobFailed, vaultTempJobCancelled:
			return view.ID, st, fmt.Errorf("job ended %s: %s", st.State, st.Error)
		}
	}
	return view.ID, vaultTempJobView{}, fmt.Errorf("timeout waiting for job %s", view.ID)
}

var _ io.Writer = (*streamProbeWriter)(nil)