package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"
)

func taskTestServer(t *testing.T) *Server {
	t.Helper()
	return NewServer(&Config{DataDir: t.TempDir()})
}

func taskSession(id string) *Session {
	return &Session{UserID: id, Username: id, Role: "user"}
}

// doTaskReq 直接调用 handler 并注入用户上下文(绕开中间件;路由/鉴权接线由 route_test 覆盖)。
func doTaskReq(s *Server, h http.HandlerFunc, method, path, id string, user *Session) *httptest.ResponseRecorder {
	// 控制类接口用 ?id= 传参(与 /api/shares?id= 同风格),不再用路径参数。
	if id != "" {
		sep := "?"
		if strings.Contains(path, "?") {
			sep = "&"
		}
		path = path + sep + "id=" + url.QueryEscape(id)
	}
	req := httptest.NewRequest(method, path, nil)
	if user != nil {
		req = req.WithContext(withUser(req.Context(), user))
	}
	rec := httptest.NewRecorder()
	h(rec, req)
	return rec
}

func decodeTaskList(t *testing.T, rec *httptest.ResponseRecorder) []*Task {
	t.Helper()
	var out struct {
		Tasks []*Task `json:"tasks"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("响应不是合法 JSON: %v body=%s", err, rec.Body.String())
	}
	return out.Tasks
}

func TestTaskManagerStateTransitions(t *testing.T) {
	m := newTaskManager(t.TempDir())
	tk := m.add("id:alice", &Task{Kind: TaskKindUpload, Title: "a", State: TaskRunning})

	// running → paused
	if !m.setState("id:alice", tk.ID, TaskPaused, "") {
		t.Fatal("pause 应成功")
	}
	if got := m.get("id:alice", tk.ID).State; got != TaskPaused {
		t.Fatalf("状态应为 paused,实际 %s", got)
	}
	// paused → pending(resume)
	m.setState("id:alice", tk.ID, TaskPending, "")
	// failed → pending(retry)
	m.setState("id:alice", tk.ID, TaskFailed, "boom")
	if got := m.get("id:alice", tk.ID); got.Error != "boom" {
		t.Fatalf("failed 应保留错误,实际 %q", got.Error)
	}
	m.setState("id:alice", tk.ID, TaskPending, "") // retry 清错
	if got := m.get("id:alice", tk.ID); got.Error != "" {
		t.Fatalf("retry 后错误应清空,实际 %q", got.Error)
	}
	// done 是终端态
	m.setState("id:alice", tk.ID, TaskDone, "")
	if !m.get("id:alice", tk.ID).State.terminal() {
		t.Fatal("done 应为终端态")
	}
}

func TestTaskManagerPersistenceAndCrashRecovery(t *testing.T) {
	dir := t.TempDir()
	m1 := newTaskManager(dir)
	// running 任务:进程重启后应降级为 pending
	run := m1.add("id:alice", &Task{Kind: TaskKindUpload, Title: "running", State: TaskRunning})
	// done 任务:重启后保持 done
	done := m1.add("id:alice", &Task{Kind: TaskKindDownload, Title: "done", State: TaskDone})
	_ = done

	// 模拟重启:新建 manager 指向同一目录
	m2 := newTaskManager(dir)
	if got := m2.get("id:alice", run.ID).State; got != TaskPending {
		t.Fatalf("崩溃恢复后 running 应降级为 pending,实际 %s", got)
	}
	if got := m2.get("id:alice", done.ID).State; got != TaskDone {
		t.Fatalf("done 应持久化保持,实际 %s", got)
	}
}

func TestTaskManagerOwnerIsolation(t *testing.T) {
	m := newTaskManager(t.TempDir())
	tk := m.add("id:alice", &Task{Kind: TaskKindUpload, Title: "secret"})

	// bob 看不到也动不了 alice 的任务
	if len(m.snapshot("id:bob", "")) != 0 {
		t.Fatal("bob 不应看到 alice 的任务")
	}
	if m.get("id:bob", tk.ID) != nil {
		t.Fatal("bob get 应返回 nil")
	}
	if m.setState("id:bob", tk.ID, TaskCanceled, "") {
		t.Fatal("bob setState 应失败")
	}
	if m.remove("id:bob", tk.ID) {
		t.Fatal("bob remove 应失败")
	}
	m.updateProgress("id:bob", tk.ID, 999)
	if got := m.get("id:alice", tk.ID).DoneBytes; got != 0 {
		t.Fatalf("bob 的进度更新不应生效,实际 %d", got)
	}
	// alice 自己仍能操作
	if !m.setState("id:alice", tk.ID, TaskCanceled, "") {
		t.Fatal("alice setState 应成功")
	}
}

func TestTaskManagerRemoveOnlyTerminal(t *testing.T) {
	m := newTaskManager(t.TempDir())
	tk := m.add("id:alice", &Task{Kind: TaskKindUpload, State: TaskRunning})
	if m.remove("id:alice", tk.ID) {
		t.Fatal("非终端态不可移除")
	}
	m.setState("id:alice", tk.ID, TaskCanceled, "")
	if !m.remove("id:alice", tk.ID) {
		t.Fatal("终端态应可移除")
	}
	if m.get("id:alice", tk.ID) != nil {
		t.Fatal("移除后应不存在")
	}
}

func TestTaskManagerPruneKeepsRecentFinished(t *testing.T) {
	m := newTaskManager(t.TempDir())
	for i := 0; i < 210; i++ {
		m.add("id:alice", &Task{Kind: TaskKindUpload, State: TaskDone})
		// 让时间戳有差异,避免全部相同导致排序/裁剪不稳定
		time.Sleep(time.Millisecond)
	}
	got := m.snapshot("id:alice", "")
	if len(got) > 200 {
		t.Fatalf("终端态应裁剪到 200 条以内,实际 %d", len(got))
	}
}

func TestTaskManagerProgressClamp(t *testing.T) {
	m := newTaskManager(t.TempDir())
	tk := m.add("id:alice", &Task{Kind: TaskKindUpload, TotalBytes: 100})
	m.updateProgress("id:alice", tk.ID, 150)
	if got := m.get("id:alice", tk.ID).DoneBytes; got != 100 {
		t.Fatalf("进度应钳制到 total,实际 %d", got)
	}
	m.updateProgress("id:alice", tk.ID, -5)
	if got := m.get("id:alice", tk.ID).DoneBytes; got != 0 {
		t.Fatalf("负进度应钳制到 0,实际 %d", got)
	}
}

func TestTaskBrokerScopedAndNonBlocking(t *testing.T) {
	b := newTaskBroker()
	a := b.subscribe("id:alice")
	defer b.unsubscribe(a)
	// 填满 alice 的缓冲(32),再发一条应被丢弃而不阻塞发布者
	for i := 0; i < 40; i++ {
		done := make(chan struct{})
		go func() { b.publish("id:alice", "update", "x", &Task{ID: "x"}); close(done) }()
		select {
		case <-done:
		case <-time.After(time.Second):
			t.Fatal("publish 在订阅者缓冲满时阻塞了")
		}
	}
	// bob 的事件不应发给 alice
	b.publish("id:bob", "update", "bob-only", &Task{ID: "bob-only"})
	// 排空 alice 通道,确认没有 bob-only
	got := 0
	for {
		select {
		case ev := <-a.ch:
			if ev.ID == "bob-only" {
				t.Fatal("alice 收到了 bob 的事件")
			}
			got++
		default:
			goto drained
		}
	}
drained:
	if got == 0 {
		t.Fatal("alice 应至少收到自己的事件")
	}
}

func TestTaskHandlersListIsolation(t *testing.T) {
	s := taskTestServer(t)
	alice := taskSession("alice")
	bob := taskSession("bob")
	s.tasks.add("id:alice", &Task{Kind: TaskKindUpload, Title: "a1"})

	rec := doTaskReq(s, s.handleTaskList, "GET", "/api/tasks", "", alice)
	if len(decodeTaskList(t, rec)) != 1 {
		t.Fatalf("alice 应看到 1 条,实际 %d", len(decodeTaskList(t, rec)))
	}
	rec = doTaskReq(s, s.handleTaskList, "GET", "/api/tasks", "", bob)
	if len(decodeTaskList(t, rec)) != 0 {
		t.Fatalf("bob 应看到 0 条,实际 %d", len(decodeTaskList(t, rec)))
	}
}

func TestTaskHandlersPauseResumeCancelRemove(t *testing.T) {
	s := taskTestServer(t)
	alice := taskSession("alice")
	bob := taskSession("bob")
	tk := s.tasks.add("id:alice", &Task{Kind: TaskKindUpload, State: TaskPending})

	// bob 越权操作 → 404
	rec := doTaskReq(s, s.handleTaskPause, "POST", "/api/tasks/pause", tk.ID, bob)
	if rec.Code != http.StatusNotFound {
		t.Fatalf("越权 pause 应 404,实际 %d", rec.Code)
	}

	// pending → pause 成功
	rec = doTaskReq(s, s.handleTaskPause, "POST", "/api/tasks/pause", tk.ID, alice)
	if rec.Code != http.StatusOK {
		t.Fatalf("pause 应 200,实际 %d %s", rec.Code, rec.Body.String())
	}
	// 已 paused 再 pause → 409
	rec = doTaskReq(s, s.handleTaskPause, "POST", "/api/tasks/pause", tk.ID, alice)
	if rec.Code != http.StatusConflict {
		t.Fatalf("重复 pause 应 409,实际 %d", rec.Code)
	}
	// resume → 200
	rec = doTaskReq(s, s.handleTaskResume, "POST", "/api/tasks/resume", tk.ID, alice)
	if rec.Code != http.StatusOK || s.tasks.get("id:alice", tk.ID).State != TaskPending {
		t.Fatalf("resume 应回到 pending,实际 %d", rec.Code)
	}
	// cancel → 200 canceled
	rec = doTaskReq(s, s.handleTaskCancel, "POST", "/api/tasks/cancel", tk.ID, alice)
	if rec.Code != http.StatusOK || s.tasks.get("id:alice", tk.ID).State != TaskCanceled {
		t.Fatalf("cancel 失败: %d", rec.Code)
	}
	// 终端态再 cancel → 幂等 200
	rec = doTaskReq(s, s.handleTaskCancel, "POST", "/api/tasks/cancel", tk.ID, alice)
	if rec.Code != http.StatusOK {
		t.Fatalf("终端态 cancel 应幂等 200,实际 %d", rec.Code)
	}
	// remove 终端态 → 200
	rec = doTaskReq(s, s.handleTaskRemove, "DELETE", "/api/tasks/remove", tk.ID, alice)
	if rec.Code != http.StatusOK {
		t.Fatalf("remove 应 200,实际 %d", rec.Code)
	}
	// 移除后 get → 404
	rec = doTaskReq(s, s.handleTaskGet, "GET", "/api/tasks/get", tk.ID, alice)
	if rec.Code != http.StatusNotFound {
		t.Fatalf("移除后 get 应 404,实际 %d", rec.Code)
	}
}

func TestTaskHandlerRemoveNonTerminalRejected(t *testing.T) {
	s := taskTestServer(t)
	alice := taskSession("alice")
	tk := s.tasks.add("id:alice", &Task{Kind: TaskKindUpload, State: TaskRunning})
	rec := doTaskReq(s, s.handleTaskRemove, "DELETE", "/api/tasks/remove", tk.ID, alice)
	if rec.Code != http.StatusConflict {
		t.Fatalf("非终端态 remove 应 409,实际 %d", rec.Code)
	}
}

func TestTaskHandlerStreamDeliversUpdate(t *testing.T) {
	s := taskTestServer(t)
	alice := taskSession("alice")

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	req := httptest.NewRequest("GET", "/api/tasks/stream", nil).WithContext(ctx)
	req = req.WithContext(withUser(req.Context(), alice))
	w := newSSERecorder()
	done := make(chan struct{})
	go func() {
		defer close(done)
		s.handleTaskStream(w, req)
	}()
	waitSSE(t, w, "retry: 3000")

	s.tasks.add("id:alice", &Task{Kind: TaskKindUpload, Title: "live"})
	// update 帧必须带任务快照(客户端据此就地更新进度行,不再整表 refetch)。
	waitSSE(t, w, `"task":{"id":"tk`)

	cancel()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("取消后 SSE 处理未退出")
	}
}

// drainTaskEvents 取走订阅通道里当前已排队的事件(非阻塞)。
func drainTaskEvents(ch chan taskEvent) []taskEvent {
	var out []taskEvent
	for {
		select {
		case ev := <-ch:
			out = append(out, ev)
		default:
			return out
		}
	}
}

// 分块上传 / 多选打包下载会高频调用 updateProgress;广播必须被合并,
// 否则一次大目录下载就能刷出成千上万条 SSE 帧。
func TestTaskProgressPublishThrottled(t *testing.T) {
	m := newTaskManager(t.TempDir())
	sub := m.broker.subscribe("id:alice")
	defer m.broker.unsubscribe(sub)
	tk := m.add("id:alice", &Task{Kind: TaskKindUpload, TotalBytes: 10000})
	drainTaskEvents(sub.ch) // add 自己会广播一条

	for i := 0; i < 200; i++ {
		m.updateProgress("id:alice", tk.ID, int64(i+1))
	}
	// 窗口内的第一次立即发出,其余 199 次被压成一次尾部补发。
	if got := drainTaskEvents(sub.ch); len(got) > 1 {
		t.Fatalf("节流窗口内广播了 %d 条,应至多 1 条", len(got))
	}
	select {
	case <-sub.ch:
	case <-time.After(3 * time.Second):
		t.Fatal("节流窗口结束后应补发一次进度广播(否则前端停在旧进度)")
	}
	// 被压下的只是广播,内存状态必须始终是最新值。
	if got := m.get("id:alice", tk.ID).DoneBytes; got != 200 {
		t.Fatalf("DoneBytes = %d, want 200", got)
	}
}

// 速率由相邻两次进度采样算出(此前 updateSpeed 是死代码,SpeedBps 永远是 0)。
func TestTaskProgressReportsSpeed(t *testing.T) {
	m := newTaskManager(t.TempDir())
	tk := m.add("id:alice", &Task{Kind: TaskKindUpload, TotalBytes: 1 << 20})
	m.updateProgress("id:alice", tk.ID, 0)
	time.Sleep(250 * time.Millisecond)
	m.updateProgress("id:alice", tk.ID, 100000)
	got := m.get("id:alice", tk.ID).SpeedBps
	if got <= 0 {
		t.Fatalf("SpeedBps = %d, 应大于 0", got)
	}
	// 100000 B / 0.25 s ≈ 400 KB/s,允许调度抖动但不应离谱。
	if got > 5<<20 {
		t.Fatalf("SpeedBps = %d, 明显超出采样区间", got)
	}
}

// 任务进入终态后速率清零、采样与节流状态一并回收,重跑时从零开始。
func TestTaskTerminalResetsSpeed(t *testing.T) {
	m := newTaskManager(t.TempDir())
	tk := m.add("id:alice", &Task{Kind: TaskKindUpload, TotalBytes: 1 << 20})
	m.updateProgress("id:alice", tk.ID, 0)
	time.Sleep(250 * time.Millisecond)
	m.updateProgress("id:alice", tk.ID, 1<<19)
	if m.get("id:alice", tk.ID).SpeedBps <= 0 {
		t.Fatal("前置条件:应已算出速率")
	}
	if !m.setState("id:alice", tk.ID, TaskDone, "") {
		t.Fatal("setState 应成功")
	}
	if got := m.get("id:alice", tk.ID).SpeedBps; got != 0 {
		t.Fatalf("终态 SpeedBps = %d, want 0", got)
	}
	m.mu.Lock()
	_, hasSample := m.speed[tk.ID]
	m.mu.Unlock()
	if hasSample {
		t.Fatal("终态应清掉速率采样")
	}
	m.pubMu.Lock()
	_, hasPub := m.lastPub[tk.ID]
	_, hasPending := m.pending[tk.ID]
	m.pubMu.Unlock()
	if hasPub || hasPending {
		t.Fatal("终态应清掉节流状态")
	}
}

// TestTaskManagerPublishSkipsMissingTask 任务已被并发清理后再来一次 update
// (例如 remove 与进度推送交错)时,不应广播一条 task 为 nil 的无意义帧。
func TestTaskManagerPublishSkipsMissingTask(t *testing.T) {
	m := newTaskManager(t.TempDir())
	b := m.broker
	sub := b.subscribe("id:bob")
	t.Cleanup(func() { b.unsubscribe(sub) })

	tk := m.add("id:bob", &Task{Kind: TaskKindUpload, Title: "t", State: TaskRunning})
	m.publish("id:bob", "update", tk.ID)
	select {
	case ev := <-sub.ch:
		if ev.Task == nil {
			t.Fatalf("任务存在时 update 帧应带快照,实际 nil")
		}
	default:
		t.Fatal("任务存在时应收到 update 帧")
	}

	m.setState("id:bob", tk.ID, TaskDone, "")
	m.remove("id:bob", tk.ID)
	// remove 本身会广播一帧,先把队列取空再验证 update 不再入队。
drain:
	for {
		select {
		case <-sub.ch:
			continue
		default:
			break drain
		}
	}
	m.publish("id:bob", "update", tk.ID)
	select {
	case ev := <-sub.ch:
		t.Fatalf("任务已不存在,不应再广播 update 帧: %+v", ev)
	default:
	}
	// remove 帧照常广播。
	m.publish("id:bob", "remove", tk.ID)
	select {
	case ev := <-sub.ch:
		if ev.Type != "remove" || ev.Task != nil {
			t.Fatalf("remove 帧格式不对: %+v", ev)
		}
	default:
		t.Fatal("remove 帧应照常广播")
	}
}
