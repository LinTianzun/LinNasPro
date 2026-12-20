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
	"sync"
	"testing"
	"time"
)

func postVaultTempJSON(t *testing.T, s *Server, target, owner string) (*httptest.ResponseRecorder, vaultTempJobView) {
	t.Helper()
	req := httptest.NewRequest(http.MethodPost, target, nil)
	if owner != "" {
		req.Header.Set("X-Token", owner)
	}
	rec := httptest.NewRecorder()
	s.handleVaultTemp(rec, req)
	var view vaultTempJobView
	if rec.Code == http.StatusOK {
		if err := json.Unmarshal(rec.Body.Bytes(), &view); err != nil {
			t.Fatalf("decode async export response: %v; body: %s", err, rec.Body.String())
		}
	}
	return rec, view
}

func getVaultTempStatus(t *testing.T, s *Server, tok, id, owner string) (*httptest.ResponseRecorder, vaultTempJobView) {
	t.Helper()
	req := httptest.NewRequest(http.MethodGet, "/api/vault/temp/status?id="+url.QueryEscape(id)+"&vt="+url.QueryEscape(tok), nil)
	if owner != "" {
		req.Header.Set("X-Token", owner)
	}
	rec := httptest.NewRecorder()
	s.handleVaultTempStatus(rec, req)
	var view vaultTempJobView
	if rec.Code == http.StatusOK {
		if err := json.Unmarshal(rec.Body.Bytes(), &view); err != nil {
			t.Fatalf("decode status response: %v; body: %s", err, rec.Body.String())
		}
	}
	return rec, view
}

func waitVaultTempJob(t *testing.T, s *Server, tok, id, owner string) vaultTempJobView {
	t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	var last vaultTempJobView
	for time.Now().Before(deadline) {
		rec, view := getVaultTempStatus(t, s, tok, id, owner)
		if rec.Code != http.StatusOK {
			t.Fatalf("status code = %d; body: %s", rec.Code, rec.Body.String())
		}
		last = view
		if view.State == vaultTempJobDone || view.State == vaultTempJobFailed || view.State == vaultTempJobCancelled {
			return view
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Fatalf("job %s did not finish in time; last state = %+v", id, last)
	return last
}

func waitEntriesCount(t *testing.T, want int) {
	t.Helper()
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		transcodeTemps.mu.Lock()
		n := len(transcodeTemps.entries)
		transcodeTemps.mu.Unlock()
		if n == want {
			return
		}
		time.Sleep(10 * time.Millisecond)
	}
	transcodeTemps.mu.Lock()
	n := len(transcodeTemps.entries)
	transcodeTemps.mu.Unlock()
	t.Fatalf("transcodeTemps entries = %d, want %d", n, want)
}

// TestVaultTempAsyncExportCompletesAndReuses 验证异步导出的完整链路:
// 立即返回任务 → 轮询直到 done → 临时地址可读且内容一致 → 再次请求直接复用 done 结果,
// 且别的登录令牌既看不到任务也读不到临时文件。
func TestVaultTempAsyncExportCompletesAndReuses(t *testing.T) {
	s := newVaultTestServer(t)
	dir := testTranscodeTempDir(t)
	mustSetupVault(t, s, "goodpass")
	tok, _ := unlockVault(t, s, "goodpass")

	payload := bytes.Repeat([]byte("LINNAS-ASYNC-EXPORT-"), 8192) // 160 KiB
	uploadVaultFile(t, s, tok, "", "async.mkv", payload)

	rec, view := postVaultTempJSON(t, s, "/api/vault/temp?async=1&path=async.mkv&vt="+tok, "web-session")
	if rec.Code != http.StatusOK {
		t.Fatalf("async export status = %d; body: %s", rec.Code, rec.Body.String())
	}
	if view.State != vaultTempJobPending && view.State != vaultTempJobRunning && view.State != vaultTempJobDone {
		t.Fatalf("initial state = %q, want pending/running/done", view.State)
	}
	if view.State != vaultTempJobDone {
		if view.ID == "" {
			t.Fatalf("running job missing id: %+v", view)
		}
		// 别的登录令牌不能查询任务
		if other, _ := getVaultTempStatus(t, s, tok, view.ID, "another-session"); other.Code != http.StatusNotFound {
			t.Fatalf("foreign owner status = %d, want 404", other.Code)
		}
		view = waitVaultTempJob(t, s, tok, view.ID, "web-session")
	}
	if view.State != vaultTempJobDone {
		t.Fatalf("final state = %q (%s), want done", view.State, view.Error)
	}
	if view.Percent != 100 || view.Bytes != int64(len(payload)) || view.Done != int64(len(payload)) || view.Total != int64(len(payload)) {
		t.Fatalf("final view = %+v, want 100%% / %d bytes", view, len(payload))
	}
	if !strings.HasPrefix(view.URL, "/api/temp?sid=") {
		t.Fatalf("url = %q, want /api/temp?sid=<token>", view.URL)
	}

	// 临时地址读回明文
	sid := strings.TrimPrefix(view.URL, "/api/temp?sid=")
	mreq := httptest.NewRequest(http.MethodGet, "/api/temp?sid="+sid, nil)
	mreq.Header.Set("X-Token", "web-session")
	mrec := httptest.NewRecorder()
	s.handleTempMedia(mrec, mreq)
	if mrec.Code != http.StatusOK || !bytes.Equal(mrec.Body.Bytes(), payload) {
		t.Fatalf("temp media status = %d len = %d, want 200 / %d", mrec.Code, mrec.Body.Len(), len(payload))
	}

	// 再次异步导出同一文件:直接返回 done 并复用同一 sid,不再新建任务/文件
	rec2, view2 := postVaultTempJSON(t, s, "/api/vault/temp?async=1&path=async.mkv&vt="+tok, "web-session")
	if rec2.Code != http.StatusOK || view2.State != vaultTempJobDone || view2.URL != view.URL {
		t.Fatalf("reuse response = code %d %+v, want done with url %q", rec2.Code, view2, view.URL)
	}
	if ents, _ := os.ReadDir(dir); len(ents) != 1 {
		t.Fatalf("temp dir entries = %d, want 1 (reuse must not duplicate plaintext)", len(ents))
	}
	// 已结束的任务不可被别的登录令牌取消
	creq := httptest.NewRequest(http.MethodPost, "/api/vault/temp/cancel?id="+url.QueryEscape(view.ID)+"&vt="+tok, nil)
	creq.Header.Set("X-Token", "another-session")
	crec := httptest.NewRecorder()
	s.handleVaultTempCancel(crec, creq)
	if crec.Code != http.StatusNotFound {
		t.Fatalf("foreign owner cancel = %d, want 404", crec.Code)
	}
}

// TestVaultTempAsyncDeduplicatesAndCancels 用占满并发闸门的方式让任务停在排队态,验证:
// 同一文件重复请求复用同一任务;取消会立即转 cancelled、释放临时条目并删除残片;
// 取消后放行闸门,其他文件仍能正常导出。
func TestVaultTempAsyncDeduplicatesAndCancels(t *testing.T) {
	s := newVaultTestServer(t)
	dir := testTranscodeTempDir(t)
	mustSetupVault(t, s, "goodpass")
	tok, _ := unlockVault(t, s, "goodpass")
	uploadVaultFile(t, s, tok, "", "a.mkv", bytes.Repeat([]byte("AAAA"), 4096))
	uploadVaultFile(t, s, tok, "", "b.mkv", bytes.Repeat([]byte("BBBB"), 4096))

	// 占满两个导出槽,让新任务留在 pending。
	vaultTempExportSlots <- struct{}{}
	vaultTempExportSlots <- struct{}{}
	released := false
	releaseSlots := func() {
		if !released {
			released = true
			<-vaultTempExportSlots
			<-vaultTempExportSlots
		}
	}
	defer releaseSlots()

	recA, jobA := postVaultTempJSON(t, s, "/api/vault/temp?async=1&path=a.mkv&vt="+tok, "web-session")
	if recA.Code != http.StatusOK || jobA.ID == "" || jobA.State != vaultTempJobPending {
		t.Fatalf("job A = code %d %+v, want pending with id", recA.Code, jobA)
	}
	// 同文件同 owner 重复请求 → 同一个任务
	_, jobA2 := postVaultTempJSON(t, s, "/api/vault/temp?async=1&path=a.mkv&vt="+tok, "web-session")
	if jobA2.ID != jobA.ID || jobA2.State != vaultTempJobPending {
		t.Fatalf("duplicate request = %+v, want same id %q pending", jobA2, jobA.ID)
	}
	// 不同文件各自建任务
	_, jobB := postVaultTempJSON(t, s, "/api/vault/temp?async=1&path=b.mkv&vt="+tok, "web-session")
	if jobB.ID == "" || jobB.ID == jobA.ID {
		t.Fatalf("job B = %+v, want distinct id", jobB)
	}
	waitEntriesCount(t, 2)

	// 取消任务 A
	creq := httptest.NewRequest(http.MethodPost, "/api/vault/temp/cancel?id="+url.QueryEscape(jobA.ID)+"&vt="+tok, nil)
	creq.Header.Set("X-Token", "web-session")
	crec := httptest.NewRecorder()
	s.handleVaultTempCancel(crec, creq)
	if crec.Code != http.StatusOK || !strings.Contains(crec.Body.String(), vaultTempJobCancelled) {
		t.Fatalf("cancel = %d %s, want ok/cancelled", crec.Code, crec.Body.String())
	}
	// 取消后任务查询立即是 cancelled,临时条目被释放(只剩 B)
	_, stA := getVaultTempStatus(t, s, tok, jobA.ID, "web-session")
	if stA.State != vaultTempJobCancelled {
		t.Fatalf("status after cancel = %+v, want cancelled", stA)
	}
	waitEntriesCount(t, 1)

	// 放行闸门:B 应正常导出完成;取消的 A 不应留下任何明文文件
	releaseSlots()
	doneB := waitVaultTempJob(t, s, tok, jobB.ID, "web-session")
	if doneB.State != vaultTempJobDone || doneB.Bytes != int64(4*4096) {
		t.Fatalf("job B = %+v, want done / %d bytes", doneB, 4*4096)
	}
	// 等 A 的清理协程退净后,目录里只应有 B 一个文件
	deadline := time.Now().Add(2 * time.Second)
	for {
		ents, _ := os.ReadDir(dir)
		if len(ents) <= 1 {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("temp dir still has %d files after cancel, want 1", len(ents))
		}
		time.Sleep(10 * time.Millisecond)
	}

	// 取消后再请求 A 应重新开一个新任务(旧任务终态不阻止重试)
	_, retryA := postVaultTempJSON(t, s, "/api/vault/temp?async=1&path=a.mkv&vt="+tok, "web-session")
	if retryA.ID == "" || retryA.ID == jobA.ID || retryA.State == vaultTempJobCancelled {
		t.Fatalf("retry A after cancel = %+v, want a fresh job", retryA)
	}
	doneA := waitVaultTempJob(t, s, tok, retryA.ID, "web-session")
	if doneA.State != vaultTempJobDone || doneA.Bytes != int64(4*4096) {
		t.Fatalf("retry A = %+v, want done", doneA)
	}
}

// TestVaultTempJobPercent 锁住进度快照的百分比语义:进行中按 done/total 取整且封顶 99,完成态恒为 100。
func TestVaultTempJobPercent(t *testing.T) {
	j := &vaultTempJob{id: "x", state: vaultTempJobPending, total: 1000}
	if v := j.viewLocked(); v.Percent != 0 {
		t.Fatalf("pending percent = %d, want 0", v.Percent)
	}
	j.state = vaultTempJobRunning
	j.done = 456
	if v := j.viewLocked(); v.Percent != 45 {
		t.Fatalf("running percent = %d, want 45", v.Percent)
	}
	j.done = 1000
	if v := j.viewLocked(); v.Percent != 99 {
		t.Fatalf("running percent at full = %d, want 99 (99 cap until done)", v.Percent)
	}
	j.state = vaultTempJobDone
	if v := j.viewLocked(); v.Percent != 100 {
		t.Fatalf("done percent = %d, want 100", v.Percent)
	}
	// total 未知(0)时不出现除零/荒谬值
	z := &vaultTempJob{id: "z", state: vaultTempJobRunning}
	if v := z.viewLocked(); v.Percent != 0 {
		t.Fatalf("unknown total percent = %d, want 0", v.Percent)
	}
}

// TestVaultTempAsyncConcurrencyStress 并发压力测试:同时提交 6 个不同文件的导出任务,
// 断言真正同时执行的导出数不超过闸门上限(2),且全部完成、不丢任务、不泄漏文件。
func TestVaultTempAsyncConcurrencyStress(t *testing.T) {
	s := newVaultTestServer(t)
	dir := testTranscodeTempDir(t)
	mustSetupVault(t, s, "goodpass")
	tok, _ := unlockVault(t, s, "goodpass")

	const jobs = 6
	for i := 0; i < jobs; i++ {
		name := "stress-" + string(rune('a'+i)) + ".mkv"
		uploadVaultFile(t, s, tok, "", name, bytes.Repeat([]byte{byte(i + 1)}, 64<<10))
	}

	var mu sync.Mutex
	active, maxActive := 0, 0
	vaultTempExportAfterAcquire = func() {
		mu.Lock()
		active++
		if active > maxActive {
			maxActive = active
		}
		mu.Unlock()
		time.Sleep(25 * time.Millisecond) // 拉长临界区,放大并发越界的概率
		mu.Lock()
		active--
		mu.Unlock()
	}
	t.Cleanup(func() { vaultTempExportAfterAcquire = nil })

	ids := make([]string, 0, jobs)
	for i := 0; i < jobs; i++ {
		name := "stress-" + string(rune('a'+i)) + ".mkv"
		rec, view := postVaultTempJSON(t, s, "/api/vault/temp?async=1&path="+name+"&vt="+tok, "web-session")
		if rec.Code != http.StatusOK {
			t.Fatalf("job %d start code = %d; body: %s", i, rec.Code, rec.Body.String())
		}
		if view.State == vaultTempJobDone {
			continue
		}
		if view.ID == "" {
			t.Fatalf("job %d missing id: %+v", i, view)
		}
		ids = append(ids, view.ID)
	}
	// 至少有一部分任务会真正排队(闸门只有 2 个槽)
	if len(ids) < jobs-2 {
		t.Fatalf("only %d queued jobs observed, want >= %d", len(ids), jobs-2)
	}
	for i, id := range ids {
		view := waitVaultTempJob(t, s, tok, id, "web-session")
		if view.State != vaultTempJobDone || view.Bytes != int64(64<<10) {
			t.Fatalf("job %d = %+v, want done / 64KiB", i, view)
		}
	}
	mu.Lock()
	peak := maxActive
	mu.Unlock()
	if peak < 1 {
		t.Fatalf("never observed a running export")
	}
	if peak > vaultTempExportConcurrency {
		t.Fatalf("peak concurrent exports = %d, want <= %d", peak, vaultTempExportConcurrency)
	}
	if ents, _ := os.ReadDir(dir); len(ents) != jobs {
		t.Fatalf("temp dir files = %d, want %d", len(ents), jobs)
	}
}

// TestWritePlainFileCtxCancelRemovesPartial 验证取消拷贝会返回错误并删除残片文件。
func TestWritePlainFileCtxCancelRemovesPartial(t *testing.T) {
	dst := filepath.Join(t.TempDir(), "part.media")
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	n, err := writePlainFileCtx(ctx, dst, bytes.NewReader([]byte("some data")), nil)
	if err == nil || n != 0 {
		t.Fatalf("cancelled write = (%d, %v), want (0, error)", n, err)
	}
	if _, statErr := os.Stat(dst); !os.IsNotExist(statErr) {
		t.Fatalf("partial file should be removed, stat err = %v", statErr)
	}
}