package main

import (
	"testing"
	"time"
)

// 保险箱任务要投影到统一任务中心:Web 端「移入保险箱」后手机端传输中心/首页
// 才能看到具体进度(手机端只读 /api/tasks)。

func TestVaultTaskAsTaskProjectsProgress(t *testing.T) {
	tk := &vaultTask{
		ID:         "vt1",
		Kind:       "import",
		State:      vaultTaskRunning,
		TotalBytes: 1000,
		DoneBytes:  250,
		Items: []vaultTaskItem{
			{Name: "a.mp4"},
			{Name: "b.mp4"},
			{Name: "c.mp4"},
		},
		CreatedAt: 1700000000,
		UpdatedAt: 1700000100,
	}
	got := vaultTaskAsTask(tk)
	if got == nil {
		t.Fatal("投影结果不应为 nil")
	}
	if got.Kind != TaskKindVault {
		t.Fatalf("kind = %q,want %q", got.Kind, TaskKindVault)
	}
	if got.State != TaskRunning {
		t.Fatalf("state = %q,want running", got.State)
	}
	if got.Title != "移入保险箱 · 3 项" {
		t.Fatalf("title = %q", got.Title)
	}
	if got.TotalBytes != 1000 || got.DoneBytes != 250 {
		t.Fatalf("bytes = %d/%d", got.DoneBytes, got.TotalBytes)
	}
	if got.UpdatedAt != 1700000100 {
		t.Fatalf("updatedAt = %d", got.UpdatedAt)
	}
}

func TestVaultTaskAsTaskExportUsesDirName(t *testing.T) {
	got := vaultTaskAsTask(&vaultTask{
		ID:    "vt2",
		Kind:  "export",
		Dest:  "备份/2024",
		State: vaultTaskPending,
		Items: []vaultTaskItem{{Name: "x"}},
	})
	if got == nil {
		t.Fatal("投影结果不应为 nil")
	}
	if got.Title != "导出保险箱 · 1 项 · 2024" {
		t.Fatalf("title = %q", got.Title)
	}
}

func TestVaultTaskAsTaskIgnoresEmpty(t *testing.T) {
	if vaultTaskAsTask(nil) != nil {
		t.Fatal("nil 任务不应投影")
	}
	if vaultTaskAsTask(&vaultTask{}) != nil {
		t.Fatal("没有 id 的任务不应投影")
	}
}

func TestTaskListIncludesVaultTasks(t *testing.T) {
	s := taskTestServer(t)
	s.vaultTasks = newVaultTaskManager(t.TempDir())
	s.vaultTasks.add(&vaultTask{
		ID:         "vt-import",
		Kind:       "import",
		State:      vaultTaskRunning,
		TotalBytes: 400,
		DoneBytes:  100,
		Items:      []vaultTaskItem{{Name: "a.mkv"}, {Name: "b.mkv"}},
		CreatedAt:  time.Now().Unix(),
	})
	alice := taskSession("alice")

	rec := doTaskReq(s, s.handleTaskList, "GET", "/api/tasks", "", alice)
	list := decodeTaskList(t, rec)
	if len(list) != 1 {
		t.Fatalf("应看到 1 条保险箱任务,实际 %d", len(list))
	}
	if list[0].Kind != TaskKindVault {
		t.Fatalf("kind = %q", list[0].Kind)
	}
	if list[0].DoneBytes != 100 || list[0].TotalBytes != 400 {
		t.Fatalf("进度未透出: %d/%d", list[0].DoneBytes, list[0].TotalBytes)
	}

	// 只按其它 kind 过滤时不应混进保险箱任务。
	rec = doTaskReq(s, s.handleTaskList, "GET", "/api/tasks?kind=upload", "", alice)
	if n := len(decodeTaskList(t, rec)); n != 0 {
		t.Fatalf("kind=upload 应该是 0 条,实际 %d", n)
	}
}

func TestVaultTaskRemoveFromTaskCenter(t *testing.T) {
	s := taskTestServer(t)
	s.vaultTasks = newVaultTaskManager(t.TempDir())
	s.vaultTasks.add(&vaultTask{ID: "vt-failed", Kind: "import", State: vaultTaskFailed, Errors: []string{"文件被占用"}})
	s.vaultTasks.add(&vaultTask{ID: "vt-running", Kind: "import", State: vaultTaskRunning})
	alice := taskSession("alice")

	// 失败(终端态)可移除,并从持久化记录里真正删掉。
	rec := doTaskReq(s, s.handleTaskRemove, "DELETE", "/api/tasks/remove", "vt-failed", alice)
	if rec.Code != 200 {
		t.Fatalf("失败保险箱任务应可移除,实际 %d %s", rec.Code, rec.Body.String())
	}
	if s.vaultTasks.get("vt-failed") != nil {
		t.Fatal("移除后 vault_tasks 里不应再有该任务")
	}
	if n := len(decodeTaskList(t, doTaskReq(s, s.handleTaskList, "GET", "/api/tasks", "", alice))); n != 1 {
		t.Fatalf("列表应只剩 1 条运行中任务,实际 %d", n)
	}

	// 运行中的任务不能被移除。
	rec = doTaskReq(s, s.handleTaskRemove, "DELETE", "/api/tasks/remove", "vt-running", alice)
	if rec.Code != 409 {
		t.Fatalf("运行中保险箱任务应拒绝移除(409),实际 %d %s", rec.Code, rec.Body.String())
	}
	// 再删已不存在的任务 → 404。
	rec = doTaskReq(s, s.handleTaskRemove, "DELETE", "/api/tasks/remove", "vt-failed", alice)
	if rec.Code != 404 {
		t.Fatalf("重复移除应 404,实际 %d", rec.Code)
	}
}

func TestVaultTaskPauseResumeThroughTaskCenter(t *testing.T) {
	s := taskTestServer(t)
	s.vaultTasks = newVaultTaskManager(t.TempDir())
	s.vaultTasks.add(&vaultTask{ID: "vt-p", Kind: "import", State: vaultTaskRunning})
	alice := taskSession("alice")
	rec := doTaskReq(s, s.handleTaskPause, "POST", "/api/tasks/pause", "vt-p", alice)
	if rec.Code != 200 {
		t.Fatalf("运行中保险箱任务应可暂停,实际 %d %s", rec.Code, rec.Body.String())
	}
	if got := s.vaultTasks.get("vt-p").State; got != vaultTaskPaused {
		t.Fatalf("暂停后状态 = %q", got)
	}
	rec = doTaskReq(s, s.handleTaskResume, "POST", "/api/tasks/resume", "vt-p", alice)
	if rec.Code != 200 {
		t.Fatalf("暂停的保险箱任务应可继续,实际 %d %s", rec.Code, rec.Body.String())
	}
	if got := s.vaultTasks.get("vt-p").State; got != vaultTaskPending {
		t.Fatalf("继续后状态 = %q", got)
	}
}

func TestVaultTaskPublishReachesAllOwners(t *testing.T) {
	s := taskTestServer(t)
	s.vaultTasks = newVaultTaskManager(t.TempDir())
	s.vaultTasks.start(s)
	alice := s.tasks.broker.subscribe("id:alice")
	defer s.tasks.broker.unsubscribe(alice)

	tk := &vaultTask{ID: "vt-pub", Kind: "import", State: vaultTaskRunning, TotalBytes: 10, DoneBytes: 4}
	s.vaultTasks.publish(tk)

	select {
	case ev := <-alice.ch:
		if ev.Type != "update" || ev.ID != "vt-pub" {
			t.Fatalf("事件不对: %+v", ev)
		}
		if ev.Task == nil || ev.Task.Kind != TaskKindVault {
			t.Fatalf("事件快照不对: %+v", ev.Task)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("保险箱任务进度没有广播给任务中心订阅者")
	}

	// 结束时下发 remove:保险箱行没有「清除」按钮,只能由服务端把这行撤掉。
	tk.State = vaultTaskDone
	tk.DoneBytes = tk.TotalBytes
	s.vaultTasks.publish(tk)
	select {
	case ev := <-alice.ch:
		if ev.Type != "remove" || ev.ID != "vt-pub" {
			t.Fatalf("结束事件不对: %+v", ev)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("保险箱任务结束时没有下发 remove")
	}
}