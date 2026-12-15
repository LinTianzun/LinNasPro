package main

import (
	"encoding/json"
	"net/http"
	"testing"
	"time"
)

// waitVaultTaskDone 轮询等待保险箱任务走到终态(后台 worker 自动推进)。
func waitVaultTaskDone(t *testing.T, s *Server, id string) *vaultTask {
	t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	for time.Now().Before(deadline) {
		if tk := s.vaultTasks.get(id); tk != nil && (tk.State == vaultTaskDone || tk.State == vaultTaskFailed) {
			return tk
		}
		time.Sleep(20 * time.Millisecond)
	}
	t.Fatalf("vault task %s did not finish in time", id)
	return nil
}

// TestVaultMoveAsyncTaskReportsProgressAndCompletes 跨库移动 async=true:
// 立即返回 taskId,worker 完成后 State=done、进度到满,源删除、目标可读。
func TestVaultMoveAsyncTaskReportsProgressAndCompletes(t *testing.T) {
	libA, libB := twoWritableLibs(t)
	s := newCrossRootVaultServer(t, []Library{
		{ID: "a", Name: "A", Path: libA, Enabled: true},
		{ID: "b", Name: "B", Path: libB, Enabled: true},
	})
	withVaultTaskSupport(s)
	mustSetupVault(t, s, "async-move-pass")
	tok := mustUnlockVault(t, s, "async-move-pass")

	plain := []byte("async-move-data")
	uploadVaultFile(t, s, tok, "lib:a", "secret.txt", plain)

	rec := callVaultHandler(t, s.handleVaultMove, http.MethodPost, "/api/vault/move?vt="+tok,
		map[string]any{"paths": []string{"lib:a/secret.txt"}, "dest": "lib:b", "async": true})
	if rec.Code != http.StatusOK {
		t.Fatalf("async move status = %d; body: %s", rec.Code, rec.Body.String())
	}
	var resp struct {
		OK     bool   `json:"ok"`
		Async  bool   `json:"async"`
		TaskID string `json:"taskId"`
		Count  int    `json:"count"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode async move: %v", err)
	}
	if !resp.OK || !resp.Async || resp.TaskID == "" || resp.Count != 1 {
		t.Fatalf("unexpected async move response: %s", rec.Body.String())
	}

	task := waitVaultTaskDone(t, s, resp.TaskID)
	if task.State != vaultTaskDone {
		t.Fatalf("move task state = %s (%v), want done", task.State, task.Errors)
	}
	if task.Kind != "move" {
		t.Fatalf("move task kind = %q", task.Kind)
	}
	if task.TotalBytes != int64(len(plain)) || task.DoneBytes != task.TotalBytes {
		t.Fatalf("move task progress = %d/%d, want %d", task.DoneBytes, task.TotalBytes, len(plain))
	}
	if len(task.Items) != 1 || !task.Items[0].Done {
		t.Fatalf("move task item not done: %+v", task.Items)
	}
	if got := mustFetchVault(t, s, tok, "lib:b/secret.txt"); string(got) != string(plain) {
		t.Fatalf("moved content = %q, want %q", got, plain)
	}
	if src := fetchVaultRaw(t, s, tok, "lib:a/secret.txt"); src.Code != http.StatusNotFound {
		t.Fatalf("source still readable after async move, status = %d", src.Code)
	}
	if tk := vaultTaskAsTask(task); tk == nil || tk.Title != "移动保险箱文件 · 1 项" {
		t.Fatalf("move projection title = %v", tk)
	}
}

// TestVaultCopyAsyncTaskReportsProgressAndCompletes 跨库复制 async=true 也要有 taskId 与进度。
func TestVaultCopyAsyncTaskReportsProgressAndCompletes(t *testing.T) {
	libA, libB := twoWritableLibs(t)
	s := newCrossRootVaultServer(t, []Library{
		{ID: "a", Name: "A", Path: libA, Enabled: true},
		{ID: "b", Name: "B", Path: libB, Enabled: true},
	})
	withVaultTaskSupport(s)
	mustSetupVault(t, s, "async-copy-pass")
	tok := mustUnlockVault(t, s, "async-copy-pass")

	plain := []byte("async-copy-data")
	uploadVaultFile(t, s, tok, "lib:a", "orig.txt", plain)

	rec := callVaultHandler(t, s.handleVaultCopy, http.MethodPost, "/api/vault/copy?vt="+tok,
		map[string]any{"paths": []string{"lib:a/orig.txt"}, "dest": "lib:b", "async": true})
	if rec.Code != http.StatusOK {
		t.Fatalf("async copy status = %d; body: %s", rec.Code, rec.Body.String())
	}
	var resp struct {
		Async  bool   `json:"async"`
		TaskID string `json:"taskId"`
		Count  int    `json:"count"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode async copy: %v", err)
	}
	if !resp.Async || resp.TaskID == "" || resp.Count != 1 {
		t.Fatalf("unexpected async copy response: %s", rec.Body.String())
	}

	task := waitVaultTaskDone(t, s, resp.TaskID)
	if task.State != vaultTaskDone || task.Kind != "copy" {
		t.Fatalf("copy task = %+v", task)
	}
	if task.TotalBytes != int64(len(plain)) || task.DoneBytes != task.TotalBytes {
		t.Fatalf("copy task progress = %d/%d", task.DoneBytes, task.TotalBytes)
	}
	if got := mustFetchVault(t, s, tok, "lib:a/orig.txt"); string(got) != string(plain) {
		t.Fatalf("copy source content changed = %q", got)
	}
	if got := mustFetchVault(t, s, tok, "lib:b/orig.txt"); string(got) != string(plain) {
		t.Fatalf("copied content = %q", got)
	}
}

// TestVaultTaskMoveCopyProjectionTitles 统一任务中心投影的 title 要分得清 move/copy。
func TestVaultTaskMoveCopyProjectionTitles(t *testing.T) {
	move := &vaultTask{ID: "vtm", Kind: "move", Items: []vaultTaskItem{{Name: "a"}}}
	if got := vaultTaskAsTask(move); got == nil || got.Title != "移动保险箱文件 · 1 项" {
		t.Fatalf("move task title = %v", got)
	}
	copy := &vaultTask{ID: "vtc", Kind: "copy", Items: []vaultTaskItem{{Name: "a"}}}
	if got := vaultTaskAsTask(copy); got == nil || got.Title != "复制保险箱文件 · 1 项" {
		t.Fatalf("copy task title = %v", got)
	}
	if got := vaultTaskAsUnifiedTask(move); got == nil || got.Title != "保险箱移动(1 项)" {
		t.Fatalf("move unified title = %v", got)
	}
	if got := vaultTaskAsUnifiedTask(copy); got == nil || got.Title != "保险箱复制(1 项)" {
		t.Fatalf("copy unified title = %v", got)
	}
}
