package main

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

// TestVaultTempJobSpeedEtaQueueAndList 锁住任务快照的速率/ETA/排队位次语义与
// /jobs 列表的归属隔离与排序(运行中 → 排队中 → 终态)。
func TestVaultTempJobSpeedEtaQueueAndList(t *testing.T) {
	store := &vaultTempJobStore{jobs: map[string]*vaultTempJob{}}
	now := time.Now()
	base := &vaultTempJob{id: "run", owner: "A", state: vaultTempJobRunning, total: 10_000, createdAt: now.Add(-3 * time.Second), cancel: func() {}}
	p1 := &vaultTempJob{id: "p1", owner: "A", state: vaultTempJobPending, total: 1000, createdAt: now.Add(-2 * time.Second), cancel: func() {}}
	p2 := &vaultTempJob{id: "p2", owner: "A", state: vaultTempJobPending, total: 1000, createdAt: now.Add(-1 * time.Second), cancel: func() {}}
	other := &vaultTempJob{id: "o1", owner: "B", state: vaultTempJobRunning, total: 1000, createdAt: now, cancel: func() {}}
	done := &vaultTempJob{id: "d1", owner: "A", state: vaultTempJobDone, done: 500, total: 500, finishedAt: now}
	store.jobs = map[string]*vaultTempJob{"run": base, "p1": p1, "p2": p2, "o1": other, "d1": done}

	// 排队位次:按 createdAt 排序,p1=1,p2=2
	pos := store.queuePositionsLocked()
	if pos["p1"] != 1 || pos["p2"] != 2 || pos["run"] != 0 {
		t.Fatalf("queue positions = %v, want p1=1 p2=2 (running not queued)", pos)
	}
	if v, ok := store.viewFor("p1", "A"); !ok || v.QueuePosition != 1 {
		t.Fatalf("view p1 = %+v ok=%v, want queuePosition 1", v, ok)
	}
	// 跨账号不可见
	if _, ok := store.viewFor("run", "B"); ok {
		t.Fatal("foreign owner must not see job")
	}

	// 速率/ETA:让 run 进入 running 并注入两次进度采样
	store.mu.Lock()
	base.state = vaultTempJobPending
	store.mu.Unlock()
	if !store.markRunning("run") {
		t.Fatal("markRunning should succeed")
	}
	store.mu.Lock()
	base.lastReportAt = now.Add(-1 * time.Second)
	base.lastReportBytes = 0
	base.done = 1000
	base.speedBps = 1000
	store.mu.Unlock()
	store.setProgress("run", 4000) // 1 秒内 3000 字节 → 速率 >0
	store.mu.Lock()
	v := base.viewLocked()
	store.mu.Unlock()
	if v.SpeedBps <= 0 || v.EtaSeconds <= 0 {
		t.Fatalf("running view = %+v, want speed > 0 and eta > 0", v)
	}
	if v.Percent != 40 {
		t.Fatalf("running percent = %d, want 40", v.Percent)
	}

	// 列表排序:running → pending(按位次) → 终态,且只包含 owner A
	rows := store.listFor("A", 10)
	if len(rows) != 4 {
		t.Fatalf("listFor A len = %d, want 4: %+v", len(rows), rows)
	}
	if rows[0].ID != "run" || rows[1].ID != "p1" || rows[2].ID != "p2" || rows[3].ID != "d1" {
		t.Fatalf("list order = %v, want run,p1,p2,d1", []string{rows[0].ID, rows[1].ID, rows[2].ID, rows[3].ID})
	}
	if rows[1].QueuePosition != 1 || rows[2].QueuePosition != 2 {
		t.Fatalf("pending queue positions = %d,%d, want 1,2", rows[1].QueuePosition, rows[2].QueuePosition)
	}
	for _, r := range store.listFor("B", 10) {
		if r.ID != "o1" {
			t.Fatalf("owner B list leaked foreign job %q", r.ID)
		}
	}
}

// TestVaultTempStartRateLimit 验证创建导出接口按登录态限流:超限回 429 + Retry-After,
// 并写入审计(且审计目标不含保险箱明文路径)。
func TestVaultTempStartRateLimit(t *testing.T) {
	s := newVaultTestServer(t)
	testTranscodeTempDir(t)
	s.audit = newAuditLog(t.TempDir())
	t.Cleanup(func() { _ = s.audit.Close() })
	vaultTempStartLimiter = newRateLimiter()
	mustSetupVault(t, s, "goodpass")
	tok, _ := unlockVault(t, s, "goodpass")
	uploadVaultFile(t, s, tok, "", "top-secret.movie.mkv", bytes.Repeat([]byte("Z"), 2048))

	owner := "ratelimit-client"
	for i := 0; i < vaultTempStartMaxPerMin; i++ {
		req := httptest.NewRequest(http.MethodPost, "/api/vault/temp?async=1&path=top-secret.movie.mkv&vt="+tok, nil)
		req.Header.Set("X-Token", owner)
		rec := httptest.NewRecorder()
		s.handleVaultTemp(rec, req)
		if rec.Code != http.StatusOK {
			t.Fatalf("request %d status = %d; body: %s", i, rec.Code, rec.Body.String())
		}
	}
	req := httptest.NewRequest(http.MethodPost, "/api/vault/temp?async=1&path=top-secret.movie.mkv&vt="+tok, nil)
	req.Header.Set("X-Token", owner)
	rec := httptest.NewRecorder()
	s.handleVaultTemp(rec, req)
	if rec.Code != http.StatusTooManyRequests {
		t.Fatalf("over-limit status = %d, want 429; body: %s", rec.Code, rec.Body.String())
	}
	if ra := rec.Header().Get("Retry-After"); ra == "" || ra == "0" {
		t.Fatalf("Retry-After = %q, want positive seconds", ra)
	}
	// 换一个登录态不受影响
	req2 := httptest.NewRequest(http.MethodPost, "/api/vault/temp?async=1&path=top-secret.movie.mkv&vt="+tok, nil)
	req2.Header.Set("X-Token", "another-client")
	rec2 := httptest.NewRecorder()
	s.handleVaultTemp(rec2, req2)
	if rec2.Code != http.StatusOK {
		t.Fatalf("other owner status = %d, want 200; body: %s", rec2.Code, rec2.Body.String())
	}

	// 审计:存在 429 记录,且目标/路径不泄露保险箱文件名
	found := false
	for _, e := range s.audit.Recent(0) {
		if e.Target != "" && strings.Contains(e.Target, "top-secret") {
			t.Fatalf("audit target leaked vault path: %+v", e)
		}
		if e.Path != "" && strings.Contains(e.Path, "top-secret") {
			t.Fatalf("audit path leaked vault path: %+v", e)
		}
		if e.Action == "vault.temp.export" && e.Status == http.StatusTooManyRequests {
			found = true
		}
	}
	if !found {
		t.Fatalf("audit missing 429 export entry: %+v", s.audit.Recent(5))
	}
}

func listVaultTempJobs(t *testing.T, s *Server, vt, owner string) []vaultTempJobView {
	t.Helper()
	req := httptest.NewRequest(http.MethodGet, "/api/vault/temp/jobs?vt="+url.QueryEscape(vt), nil)
	req.Header.Set("X-Token", owner)
	rec := httptest.NewRecorder()
	s.handleVaultTempJobs(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("jobs list status = %d; body: %s", rec.Code, rec.Body.String())
	}
	var out struct {
		Jobs []vaultTempJobView `json:"jobs"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode jobs list: %v; body: %s", err, rec.Body.String())
	}
	return out.Jobs
}

// TestVaultTempJobsListIsolationAndAudit 验证 /api/vault/temp/jobs 只返回自己的任务,
// 并且启动 / 取消都会写审计(目标只带任务号,不带路径)。
func TestVaultTempJobsListIsolationAndAudit(t *testing.T) {
	s := newVaultTestServer(t)
	testTranscodeTempDir(t)
	s.audit = newAuditLog(t.TempDir())
	t.Cleanup(func() { _ = s.audit.Close() })
	mustSetupVault(t, s, "goodpass")
	tok, _ := unlockVault(t, s, "goodpass")
	uploadVaultFile(t, s, tok, "", "clip.mkv", bytes.Repeat([]byte("Q"), 4096))

	_, job := postVaultTempJSON(t, s, "/api/vault/temp?async=1&path=clip.mkv&vt="+tok, "owner-a")
	if job.ID == "" && job.State != vaultTempJobDone {
		t.Fatalf("start job = %+v, want id or done", job)
	}
	if job.State != vaultTempJobDone {
		waitVaultTempJob(t, s, tok, job.ID, "owner-a")
	}
	aJobs := listVaultTempJobs(t, s, tok, "owner-a")
	if len(aJobs) != 1 || aJobs[0].State != vaultTempJobDone {
		t.Fatalf("owner-a jobs = %+v, want 1 done job", aJobs)
	}
	if bJobs := listVaultTempJobs(t, s, tok, "owner-b"); len(bJobs) != 0 {
		t.Fatalf("owner-b jobs = %+v, want empty", bJobs)
	}

	// 取消(即使是已结束任务也返回当前状态并写审计)
	creq := httptest.NewRequest(http.MethodPost, "/api/vault/temp/cancel?id="+url.QueryEscape(job.ID)+"&vt="+tok, nil)
	creq.Header.Set("X-Token", "owner-a")
	crec := httptest.NewRecorder()
	s.handleVaultTempCancel(crec, creq)
	if crec.Code != http.StatusOK {
		t.Fatalf("cancel status = %d; body: %s", crec.Code, crec.Body.String())
	}
	startAudit, cancelAudit := false, false
	for _, e := range s.audit.Recent(0) {
		if strings.Contains(e.Target, "clip.mkv") {
			t.Fatalf("audit target leaked path: %+v", e)
		}
		if e.Action == "vault.temp.export" && e.Status == http.StatusOK {
			startAudit = true
		}
		if e.Action == "vault.temp.cancel" && e.Status == http.StatusOK {
			cancelAudit = true
		}
	}
	if !startAudit || !cancelAudit {
		t.Fatalf("audit missing entries: start=%v cancel=%v (%+v)", startAudit, cancelAudit, s.audit.Recent(10))
	}
}

// TestVaultTempSweepStaleJobsAndOrphans 验证异常占用收尾:
// 排队超时 / 运行无进度超时的任务被标记失败并取消;未登记的超时残片被擦除,新鲜文件保留。
func TestVaultTempSweepStaleJobsAndOrphans(t *testing.T) {
	dir := testTranscodeTempDir(t)
	now := time.Now()
	vaultTempJobs.cancelAll()

	var cancelledPending, cancelledRunning int32
	pending := &vaultTempJob{id: "stale-pending", owner: "o", state: vaultTempJobPending, createdAt: now.Add(-vaultTempPendingMax - time.Minute), cancel: func() { atomic.AddInt32(&cancelledPending, 1) }}
	running := &vaultTempJob{id: "stale-running", owner: "o", state: vaultTempJobRunning, total: 100, createdAt: now.Add(-time.Hour), startedAt: now.Add(-time.Hour), lastReportAt: now.Add(-vaultTempRunningMax - time.Minute), cancel: func() { atomic.AddInt32(&cancelledRunning, 1) }}
	fresh := &vaultTempJob{id: "fresh", owner: "o", state: vaultTempJobPending, createdAt: now, cancel: func() {}}
	vaultTempJobs.add(pending)
	vaultTempJobs.add(running)
	vaultTempJobs.add(fresh)

	cancels, _ := vaultTempJobs.sweepStale(now)
	for _, c := range cancels {
		c()
	}
	for _, id := range []string{"stale-pending", "stale-running"} {
		v, ok := vaultTempJobs.viewFor(id, "o")
		if !ok || v.State != vaultTempJobFailed || v.Error == "" {
			t.Fatalf("job %s after sweep = %+v ok=%v, want failed with error", id, v, ok)
		}
	}
	if v, _ := vaultTempJobs.viewFor("fresh", "o"); v.State != vaultTempJobPending {
		t.Fatalf("fresh job changed to %+v, want pending", v)
	}
	if atomic.LoadInt32(&cancelledPending) != 1 || atomic.LoadInt32(&cancelledRunning) != 1 {
		t.Fatalf("cancel calls = %d/%d, want 1/1", cancelledPending, cancelledRunning)
	}

	// 孤儿残片:老文件应被擦除,新文件保留,已登记条目保留
	oldOrphan := filepath.Join(dir, "old-orphan.media")
	freshOrphan := filepath.Join(dir, "fresh-orphan.media")
	if err := os.MkdirAll(dir, 0o700); err != nil {
		t.Fatal(err)
	}
	for _, p := range []string{oldOrphan, freshOrphan} {
		if err := os.WriteFile(p, []byte("plaintext"), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	oldTime := now.Add(-vaultTempOrphanMaxAge - time.Hour)
	if err := os.Chtimes(oldOrphan, oldTime, oldTime); err != nil {
		t.Fatal(err)
	}
	removed := transcodeTemps.sweepOrphans(now)
	if removed != 1 {
		t.Fatalf("sweepOrphans removed = %d, want 1", removed)
	}
	if _, err := os.Stat(oldOrphan); !os.IsNotExist(err) {
		t.Fatalf("old orphan still exists: %v", err)
	}
	if _, err := os.Stat(freshOrphan); err != nil {
		t.Fatalf("fresh orphan should be kept: %v", err)
	}
}

// TestWritePlainFileCtxYieldsDuringPlayback 验证播放转码进行中时,后台导出在块之间主动让路。
func TestWritePlainFileCtxYieldsDuringPlayback(t *testing.T) {
	oldDelay := vaultExportYieldDelay
	vaultExportYieldDelay = 25 * time.Millisecond
	t.Cleanup(func() { vaultExportYieldDelay = oldDelay })
	atomic.AddInt64(&activePlaybackStreams, 1)
	t.Cleanup(func() { atomic.AddInt64(&activePlaybackStreams, -1) })

	dst := filepath.Join(t.TempDir(), "yield.media")
	payload := bytes.Repeat([]byte("Y"), 2<<20) // 2 MiB → 4 次 512KiB 块
	start := time.Now()
	n, err := writePlainFileCtx(context.Background(), dst, bytes.NewReader(payload), nil)
	elapsed := time.Since(start)
	if err != nil || n != int64(len(payload)) {
		t.Fatalf("writePlainFileCtx = (%d, %v), want (%d, nil)", n, err, len(payload))
	}
	if elapsed < 80*time.Millisecond {
		t.Fatalf("elapsed = %v, want >= 80ms (should yield while playback transcode active)", elapsed)
	}
}