package main

import (
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  统一任务中心(上传 / 下载 / 照片备份)
//
//  服务端是任务状态的单一真源:任务落盘到 DataDir/tasks.json,
//  按账号(owner)隔离,跨页面 / 设备 / 重启一致。前端只渲染,
//  不自行维护与后端并行的任务队列(避免双源状态分裂)。
//
//  实时更新走 GET /api/tasks/stream(SSE,复用 spaceBroker 模式);
//  客户端收到事件后 refetch 列表,不依赖推送里的完整载荷。
// ============================================================

const tasksFileName = "tasks.json"

type TaskKind string

const (
	TaskKindUpload      TaskKind = "upload"
	TaskKindDownload    TaskKind = "download"
	TaskKindPhotoBackup TaskKind = "photo_backup"
	// TaskKindVault 是保险箱导入/导出任务的投影(数据仍在 vault_tasks.json,
	// 不落进统一任务表;只是让 App 的任务中心/传输页能看到进度)。
	TaskKindVault TaskKind = "vault"
)

type TaskState string

const (
	TaskPending  TaskState = "pending"
	TaskRunning  TaskState = "running"
	TaskPaused   TaskState = "paused"
	TaskDone     TaskState = "done"
	TaskFailed   TaskState = "failed"
	TaskCanceled TaskState = "canceled"
)

func (s TaskState) terminal() bool {
	return s == TaskDone || s == TaskFailed || s == TaskCanceled
}

// Task 是统一任务中心里的一条任务。Owner 用 json:"-" 避免在 HTTP 响应里
// 泄露账号隔离键;持久化时由 taskRecord 单独写入 owner 字段。
type Task struct {
	ID         string          `json:"id"`
	Kind       TaskKind        `json:"kind"`
	State      TaskState       `json:"state"`
	Title      string          `json:"title"`
	TotalBytes int64           `json:"totalBytes"`
	DoneBytes  int64           `json:"doneBytes"`
	SpeedBps   int64           `json:"speedBps,omitempty"`
	Error      string          `json:"error,omitempty"`
	Owner      string          `json:"-"`
	Origin     string          `json:"origin,omitempty"`
	DeviceID   string          `json:"deviceId,omitempty"`
	Meta       json.RawMessage `json:"meta,omitempty"`
	CreatedAt  int64           `json:"createdAt"`
	UpdatedAt  int64           `json:"updatedAt"`
}

// taskRecord 用于落盘:在 Task 之外补一个 owner 字段。
type taskRecord struct {
	*Task
	Owner string `json:"owner"`
}

// ---- SSE 推送 ----

// taskEvent 是一条 SSE 推送。update 事件附带任务快照(client 直接更新该行,
// 不必再 GET /api/tasks 拉全量);remove 时 Task 为 nil。
type taskEvent struct {
	Type string `json:"type"` // update | remove
	ID   string `json:"id"`
	Task *Task  `json:"task,omitempty"`
}

type taskSubscriber struct {
	owner string
	ch    chan taskEvent
}

type taskBroker struct {
	mu   sync.Mutex
	subs map[*taskSubscriber]struct{}
}

func newTaskBroker() *taskBroker {
	return &taskBroker{subs: map[*taskSubscriber]struct{}{}}
}

func (b *taskBroker) subscribe(owner string) *taskSubscriber {
	sub := &taskSubscriber{owner: owner, ch: make(chan taskEvent, 32)}
	b.mu.Lock()
	b.subs[sub] = struct{}{}
	b.mu.Unlock()
	return sub
}

func (b *taskBroker) unsubscribe(sub *taskSubscriber) {
	b.mu.Lock()
	delete(b.subs, sub)
	b.mu.Unlock()
}

// publish 非阻塞广播:单个连接积压时丢弃事件,客户端重连后 refetch 补齐。
// publishAll 广播给所有在线订阅者:保险箱任务不分账号,谁在看任务中心都能收到进度。
func (b *taskBroker) publishAll(typ, id string, t *Task) {
	if b == nil {
		return
	}
	ev := taskEvent{Type: typ, ID: id}
	if typ == "update" {
		ev.Task = t
	}
	b.mu.Lock()
	targets := make([]*taskSubscriber, 0, len(b.subs))
	for sub := range b.subs {
		targets = append(targets, sub)
	}
	b.mu.Unlock()
	for _, sub := range targets {
		select {
		case sub.ch <- ev:
		default:
		}
	}
}

func (b *taskBroker) publish(owner, typ, id string, t *Task) {
	if b == nil {
		return
	}
	ev := taskEvent{Type: typ, ID: id}
	if typ == "update" {
		ev.Task = t
	}
	b.mu.Lock()
	targets := make([]*taskSubscriber, 0, len(b.subs))
	for sub := range b.subs {
		if sub.owner == owner {
			targets = append(targets, sub)
		}
	}
	b.mu.Unlock()
	for _, sub := range targets {
		select {
		case sub.ch <- ev:
		default:
		}
	}
}

// ---- 管理器 ----

// taskProgressPublishInterval 限制同一任务的进度广播频率。
// 分块上传(每 16 MiB 一次)、多选打包下载(每个条目一 次)、照片备份(每张一次)
// 都会高频回调 updateProgress;不节流时大目录下载能刷出成千上万条 SSE 帧,
// 浏览器端要逐条解析,白白占用主线程。
const taskProgressPublishInterval = 400 * time.Millisecond

// taskSpeedSample 记录上一次进度采样,用于估算瞬时速率。
type taskSpeedSample struct {
	bytes int64
	at    time.Time
	bps   float64
}

type taskManager struct {
	mu       sync.Mutex
	path     string
	tasks    map[string]*Task
	broker   *taskBroker
	lastSave int64

	// speed 由 updateProgress 维护(瞬时速率),受 mu 保护。
	speed map[string]*taskSpeedSample

	// pubMu 保护节流广播状态;独立于 mu,避免广播时长时间持有任务锁。
	pubMu   sync.Mutex
	lastPub map[string]time.Time
	pending map[string]struct{}
}

func newTaskManager(dataDir string) *taskManager {
	m := &taskManager{
		path:    filepath.Join(dataDir, tasksFileName),
		tasks:   map[string]*Task{},
		broker:  newTaskBroker(),
		speed:   map[string]*taskSpeedSample{},
		lastPub: map[string]time.Time{},
		pending: map[string]struct{}{},
	}
	m.load()
	return m
}

func (m *taskManager) load() {
	raw, err := os.ReadFile(m.path)
	if err != nil {
		return
	}
	var records []taskRecord
	if json.Unmarshal(raw, &records) != nil {
		return
	}
	now := time.Now().Unix()
	for _, rec := range records {
		if rec.Task == nil || rec.ID == "" {
			continue
		}
		t := rec.Task
		t.Owner = rec.Owner
		// 上次进程退出时正在跑的任务:重置为 pending,等待发起端重连后续跑或被清理。
		if t.State == TaskRunning {
			t.State = TaskPending
		}
		if t.CreatedAt == 0 {
			t.CreatedAt = now
		}
		m.tasks[t.ID] = t
	}
}

func (m *taskManager) saveLocked(force bool) {
	now := time.Now().Unix()
	if !force && now-m.lastSave < 2 {
		return
	}
	m.lastSave = now
	records := make([]taskRecord, 0, len(m.tasks))
	for _, t := range m.tasks {
		records = append(records, taskRecord{Task: t, Owner: t.Owner})
	}
	raw, err := json.MarshalIndent(records, "", "  ")
	if err != nil {
		return
	}
	tmp := m.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return
	}
	if err := os.Rename(tmp, m.path); err != nil {
		log.Printf("任务状态落盘失败 %s: %v", m.path, err)
	}
}

// pruneLocked 只保留最近 keep 条终端态任务,避免任务文件无限增长。
func (m *taskManager) pruneLocked(keep int) {
	if keep <= 0 {
		keep = 200
	}
	finished := 0
	for _, t := range m.tasks {
		if t.State.terminal() {
			finished++
		}
	}
	for finished > keep {
		var oldestID string
		var oldestAt int64 = 1 << 62
		for id, t := range m.tasks {
			if t.State.terminal() && t.UpdatedAt < oldestAt {
				oldestAt = t.UpdatedAt
				oldestID = id
			}
		}
		if oldestID == "" {
			break
		}
		delete(m.tasks, oldestID)
		delete(m.speed, oldestID)
		m.forgetThrottle(oldestID)
		finished--
	}
}

func (m *taskManager) publish(owner, typ, id string) {
	// update 事件带快照:客户端可以就地更新进度条,省掉一次整个任务列表的拉取。
	// 任务已不存在(并发终态清理)时不发无意义的空 update 帧。
	if typ == "update" {
		if snapshot := m.get(owner, id); snapshot != nil {
			m.broker.publish(owner, typ, id, snapshot)
		}
		return
	}
	m.broker.publish(owner, typ, id, nil)
}

// add 创建一条任务并落盘广播。若 t.ID 为空则自动生成。返回落盘后的副本。
func (m *taskManager) add(owner string, t *Task) *Task {
	if t.ID == "" {
		t.ID = "tk" + randHex(8)
	}
	now := time.Now().Unix()
	t.Owner = owner
	if t.CreatedAt == 0 {
		t.CreatedAt = now
	}
	t.UpdatedAt = now
	if t.State == "" {
		t.State = TaskPending
	}
	m.mu.Lock()
	m.tasks[t.ID] = t
	m.pruneLocked(200)
	m.saveLocked(true)
	m.mu.Unlock()
	m.publish(owner, "update", t.ID)
	return m.get(owner, t.ID)
}

func (m *taskManager) get(owner, id string) *Task {
	m.mu.Lock()
	defer m.mu.Unlock()
	t, ok := m.tasks[id]
	if !ok || t.Owner != owner {
		return nil
	}
	cp := *t
	if t.Meta != nil {
		cp.Meta = append(json.RawMessage(nil), t.Meta...)
	}
	return &cp
}

// snapshot 返回 owner 的任务(按创建时间倒序);kind 为空表示不过滤。
func (m *taskManager) snapshot(owner string, kind TaskKind) []*Task {
	m.mu.Lock()
	out := make([]*Task, 0, len(m.tasks))
	for _, t := range m.tasks {
		if t.Owner != owner {
			continue
		}
		if kind != "" && t.Kind != kind {
			continue
		}
		cp := *t
		if t.Meta != nil {
			cp.Meta = append(json.RawMessage(nil), t.Meta...)
		}
		out = append(out, &cp)
	}
	m.mu.Unlock()
	// 倒序:创建时间新的在前,时间相同按 ID 稳定排序。
	for i := 1; i < len(out); i++ {
		for j := i; j > 0; j-- {
			a, b := out[j], out[j-1]
			if a.CreatedAt > b.CreatedAt || (a.CreatedAt == b.CreatedAt && a.ID < b.ID) {
				out[j], out[j-1] = out[j-1], out[j]
			} else {
				break
			}
		}
	}
	return out
}

// updateProgress 更新已完成字节(自动钳制到 [0, TotalBytes]),估算瞬时速率,
// 并按 taskProgressPublishInterval 节流广播(末尾那一次一定会补发,不会丢最终值)。
func (m *taskManager) updateProgress(owner, id string, done int64) {
	m.mu.Lock()
	t, ok := m.tasks[id]
	if !ok || t.Owner != owner {
		m.mu.Unlock()
		return
	}
	if done < 0 {
		done = 0
	}
	if t.TotalBytes > 0 && done > t.TotalBytes {
		done = t.TotalBytes
	}
	t.DoneBytes = done
	t.UpdatedAt = time.Now().Unix()
	m.sampleSpeedLocked(id, t, done)
	m.saveLocked(false)
	m.mu.Unlock()
	m.publishThrottled(owner, id)
}

// sampleSpeedLocked 由相邻两次进度采样估算速率并做指数平滑。
// 采样间隔小于 200 ms 时直接跳过,避免分块极小时把速率算成尖峰。
func (m *taskManager) sampleSpeedLocked(id string, t *Task, done int64) {
	now := time.Now()
	prev := m.speed[id]
	if prev == nil {
		m.speed[id] = &taskSpeedSample{bytes: done, at: now}
		return
	}
	elapsed := now.Sub(prev.at)
	if elapsed < 200*time.Millisecond {
		return
	}
	bps := float64(done-prev.bytes) / elapsed.Seconds()
	if bps < 0 {
		bps = 0
	}
	if prev.bps > 0 {
		// 旧值权重更高:分块大小不均时不会让显示速率来回跳。
		bps = prev.bps*0.6 + bps*0.4
	}
	prev.bytes = done
	prev.at = now
	prev.bps = bps
	t.SpeedBps = int64(bps)
}

// publishThrottled 节流广播进度;被压下的那一次用尾部定时器补发。
func (m *taskManager) publishThrottled(owner, id string) {
	m.pubMu.Lock()
	now := time.Now()
	if last, ok := m.lastPub[id]; ok {
		if wait := taskProgressPublishInterval - now.Sub(last); wait > 0 {
			if _, scheduled := m.pending[id]; !scheduled {
				m.pending[id] = struct{}{}
				time.AfterFunc(wait, func() { m.flushPublish(owner, id) })
			}
			m.pubMu.Unlock()
			return
		}
	}
	m.lastPub[id] = now
	m.pubMu.Unlock()
	m.publish(owner, "update", id)
}

func (m *taskManager) flushPublish(owner, id string) {
	m.pubMu.Lock()
	delete(m.pending, id)
	m.lastPub[id] = time.Now()
	m.pubMu.Unlock()
	m.publish(owner, "update", id)
}

// forgetThrottle 清掉某任务的节流状态(任务结束 / 被删除后不再需要)。
func (m *taskManager) forgetThrottle(id string) {
	m.pubMu.Lock()
	delete(m.lastPub, id)
	delete(m.pending, id)
	m.pubMu.Unlock()
}

// resetSpeedLocked 清空速率采样(任务结束时调用,避免把「已经在跑」的旧样本
// 用到下一次重跑上)。
func (m *taskManager) resetSpeedLocked(id string) {
	delete(m.speed, id)
}

// setTitle 更新任务标题(如设备改名后同步备份任务名),仅标题变化时落盘。
func (m *taskManager) setTitle(owner, id, title string) {
	if title == "" {
		return
	}
	m.mu.Lock()
	t, ok := m.tasks[id]
	if !ok || t.Owner != owner || t.Title == title {
		m.mu.Unlock()
		return
	}
	t.Title = title
	t.UpdatedAt = time.Now().Unix()
	m.saveLocked(true)
	m.mu.Unlock()
}

// setMeta 更新任务 meta(如 zip 完成后回填下载 url)并强制落盘广播。
func (m *taskManager) setMeta(owner, id string, meta json.RawMessage) {
	m.mu.Lock()
	t, ok := m.tasks[id]
	if !ok || t.Owner != owner {
		m.mu.Unlock()
		return
	}
	t.Meta = meta
	t.UpdatedAt = time.Now().Unix()
	m.saveLocked(true)
	m.mu.Unlock()
	m.publish(owner, "update", id)
}

// updateTotal 更新任务总字节数(zip 生成前置扫描后回填)。强制广播。
func (m *taskManager) updateTotal(owner, id string, total int64) {
	m.mu.Lock()
	t, ok := m.tasks[id]
	if !ok || t.Owner != owner {
		m.mu.Unlock()
		return
	}
	if total < 0 {
		total = 0
	}
	t.TotalBytes = total
	t.UpdatedAt = time.Now().Unix()
	m.saveLocked(true)
	m.mu.Unlock()
	m.publish(owner, "update", id)
}

// setState 切换状态并强制落盘广播。err 仅在 failed 时有意义。
func (m *taskManager) setState(owner, id string, st TaskState, err string) bool {
	m.mu.Lock()
	t, ok := m.tasks[id]
	if !ok || t.Owner != owner {
		m.mu.Unlock()
		return false
	}
	t.State = st
	if st != TaskFailed {
		t.Error = ""
	} else if err != "" {
		t.Error = err
	}
	t.UpdatedAt = time.Now().Unix()
	if st.terminal() {
		// 终态:速率归零、采样与节流状态一并清掉(重跑时从头开始)。
		t.SpeedBps = 0
		m.resetSpeedLocked(id)
	}
	m.saveLocked(true)
	m.mu.Unlock()
	if st.terminal() {
		m.forgetThrottle(id)
	}
	m.publish(owner, "update", id)
	return true
}

// remove 删除一条终端态任务。非终端态拒绝(调用方应先 cancel)。
func (m *taskManager) remove(owner, id string) bool {
	m.mu.Lock()
	t, ok := m.tasks[id]
	if !ok || t.Owner != owner {
		m.mu.Unlock()
		return false
	}
	if !t.State.terminal() {
		m.mu.Unlock()
		return false
	}
	delete(m.tasks, id)
	m.resetSpeedLocked(id)
	m.saveLocked(true)
	m.mu.Unlock()
	m.forgetThrottle(id)
	m.publish(owner, "remove", id)
	return true
}

// findByUploadID 供上传侧把 uploadSession 与任务关联(Phase 2)。
func (m *taskManager) findByUploadID(owner, uploadID string) *Task {
	m.mu.Lock()
	defer m.mu.Unlock()
	for _, t := range m.tasks {
		if t.Owner != owner || t.Kind != TaskKindUpload {
			continue
		}
		var meta struct {
			UploadID string `json:"uploadId"`
		}
		if json.Unmarshal(t.Meta, &meta) == nil && meta.UploadID == uploadID {
			cp := *t
			return &cp
		}
	}
	return nil
}

// ---- HTTP handlers ----

// GET /api/tasks?kind=
func (s *Server) handleTaskList(w http.ResponseWriter, r *http.Request) {
	owner := playbackUserKey(r)
	kind := TaskKind(r.URL.Query().Get("kind"))
	tasks := s.tasks.snapshot(owner, kind)
	for _, t := range tasks {
		if t.Kind == TaskKindPhotoBackup {
			t.Title = s.backupDisplayName(t.Owner, t.DeviceID, t.Title)
		}
	}
	out := s.filterOutHiddenTasks(tasks)
	// 保险箱导入/导出不在统一任务表里:投影一份,手机端传输中心与首页才看得到
	// Web 端「移入保险箱」的进度。
	if s.vaultTasks != nil && (kind == "" || kind == TaskKindVault) {
		for _, vt := range s.vaultTasks.snapshot() {
			if t := vaultTaskAsTask(vt); t != nil {
				out = append(out, t)
			}
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{"tasks": out})
}

// GET /api/tasks/get?id=
func (s *Server) handleTaskGet(w http.ResponseWriter, r *http.Request) {
	owner := playbackUserKey(r)
	id := r.URL.Query().Get("id")
	t := s.tasks.get(owner, id)
	if t != nil && t.Kind == TaskKindPhotoBackup {
		t.Title = s.backupDisplayName(t.Owner, t.DeviceID, t.Title)
	}
	if t == nil && strings.HasPrefix(id, "vt") {
		// 保险箱导入/导出任务不在统一任务表里:从保险箱任务管理器映射出来,
		// 让任务中心也能展示 Web 端「移入保险箱」的进度。
		if vt := s.vaultTasks.get(id); vt != nil {
			writeJSON(w, http.StatusOK, vaultTaskAsUnifiedTask(vt))
			return
		}
	}
	if t == nil {
		writeErr(w, http.StatusNotFound, "任务不存在")
		return
	}
	writeJSON(w, http.StatusOK, t)
}

func (s *Server) taskOwned(owner, id string) (*Task, bool) {
	t := s.tasks.get(owner, id)
	return t, t != nil
}

// POST /api/tasks/pause?id=
func (s *Server) handleTaskPause(w http.ResponseWriter, r *http.Request) {
	owner := playbackUserKey(r)
	t, ok := s.taskOwned(owner, r.URL.Query().Get("id"))
	if !ok {
		id := r.URL.Query().Get("id")
		if strings.HasPrefix(id, "vt") && s.vaultTasks != nil {
			if vt := s.vaultTasks.get(id); vt != nil {
				if vt.State != vaultTaskRunning && vt.State != vaultTaskPending {
					writeErr(w, http.StatusConflict, "当前状态不可暂停: "+vt.State)
					return
				}
				if s.vaultTasks.pause(id) {
					writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
					return
				}
				writeErr(w, http.StatusConflict, "无法暂停该任务")
				return
			}
		}
		writeErr(w, http.StatusNotFound, "任务不存在")
		return
	}
	if t.State != TaskPending && t.State != TaskRunning {
		writeErr(w, http.StatusConflict, "当前状态不可暂停: "+string(t.State))
		return
	}
	if !s.beforeTaskPause(t) {
		writeErr(w, http.StatusConflict, "无法暂停该任务")
		return
	}
	s.tasks.setState(owner, t.ID, TaskPaused, "")
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

// POST /api/tasks/resume?id= (failed → pending 即重试)
func (s *Server) handleTaskResume(w http.ResponseWriter, r *http.Request) {
	owner := playbackUserKey(r)
	t, ok := s.taskOwned(owner, r.URL.Query().Get("id"))
	if !ok {
		id := r.URL.Query().Get("id")
		if strings.HasPrefix(id, "vt") && s.vaultTasks != nil {
			if vt := s.vaultTasks.get(id); vt != nil {
				if vt.State == vaultTaskFailed {
					writeErr(w, http.StatusConflict, "保险箱任务失败后不支持直接重试，请重新发起")
					return
				}
				if s.vaultTasks.resume(id) {
					writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
					return
				}
				writeErr(w, http.StatusConflict, "当前状态不可恢复: "+vt.State)
				return
			}
		}
		writeErr(w, http.StatusNotFound, "任务不存在")
		return
	}
	if t.State != TaskPaused && t.State != TaskFailed {
		writeErr(w, http.StatusConflict, "当前状态不可恢复: "+string(t.State))
		return
	}
	if !s.beforeTaskResume(t) {
		writeErr(w, http.StatusConflict, "无法恢复该任务")
		return
	}
	s.tasks.setState(owner, t.ID, TaskPending, "")
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

// POST /api/tasks/cancel?id=
func (s *Server) handleTaskCancel(w http.ResponseWriter, r *http.Request) {
	owner := playbackUserKey(r)
	t, ok := s.taskOwned(owner, r.URL.Query().Get("id"))
	if !ok {
		id := r.URL.Query().Get("id")
		if strings.HasPrefix(id, "vt") && s.vaultTasks != nil {
			if vt := s.vaultTasks.get(id); vt != nil {
				if TaskState(vt.State).terminal() {
					writeJSON(w, http.StatusOK, map[string]bool{"ok": true}) // 幂等
					return
				}
				writeErr(w, http.StatusConflict, "保险箱任务暂不支持取消，可先暂停")
				return
			}
		}
		writeErr(w, http.StatusNotFound, "任务不存在")
		return
	}
	if t.State.terminal() {
		writeJSON(w, http.StatusOK, map[string]bool{"ok": true}) // 幂等
		return
	}
	s.beforeTaskCancel(t)
	s.tasks.setState(owner, t.ID, TaskCanceled, "")
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

// DELETE /api/tasks/remove?id= —— 仅终端态可移除
func (s *Server) handleTaskRemove(w http.ResponseWriter, r *http.Request) {
	owner := playbackUserKey(r)
	id := r.URL.Query().Get("id")
	t := s.tasks.get(owner, id)
	if t == nil && s.vaultTasks != nil && strings.HasPrefix(id, "vt") {
		// 保险箱任务投影也展示在任务中心,完成/失败后允许从列表移除(同时删掉 vault_tasks.json 里的记录)。
		vt := s.vaultTasks.get(id)
		if vt == nil {
			writeErr(w, http.StatusNotFound, "任务不存在")
			return
		}
		if vt.State != vaultTaskDone && vt.State != vaultTaskFailed {
			writeErr(w, http.StatusConflict, "请等待任务结束再移除")
			return
		}
		if !s.vaultTasks.remove(id) {
			writeErr(w, http.StatusNotFound, "任务不存在")
			return
		}
		s.tasks.broker.publishAll("remove", id, nil)
		writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
		return
	}
	if t == nil {
		writeErr(w, http.StatusNotFound, "任务不存在")
		return
	}
	if !t.State.terminal() {
		writeErr(w, http.StatusConflict, "请先取消任务再移除")
		return
	}
	s.tasks.remove(owner, id)
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

// GET /api/tasks/stream —— SSE 实时推送 update / remove 事件。
func (s *Server) handleTaskStream(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		writeErr(w, http.StatusInternalServerError, "服务器不支持流式响应")
		return
	}
	owner := playbackUserKey(r)
	sub := s.tasks.broker.subscribe(owner)
	defer s.tasks.broker.unsubscribe(sub)

	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache, no-transform")
	w.Header().Set("Connection", "keep-alive")
	w.Header().Set("X-Accel-Buffering", "no")
	w.WriteHeader(http.StatusOK)
	fmt.Fprint(w, "retry: 3000\n\n")
	flusher.Flush()

	heartbeat := time.NewTicker(20 * time.Second)
	defer heartbeat.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case ev := <-sub.ch:
			payload, err := json.Marshal(ev)
			if err != nil {
				continue
			}
			fmt.Fprintf(w, "event: task\ndata: %s\n\n", payload)
			flusher.Flush()
		case <-heartbeat.C:
			fmt.Fprint(w, ": ping\n\n")
			flusher.Flush()
		}
	}
}

// ---- kind 专属钩子(默认空实现,各 Phase 在对应文件里覆盖行为) ----
//
// beforeTaskPause/Resume/Cancel 在状态切换前执行 kind 相关的副作用
// (例如上传:置位 uploadSession.Paused;照片备份:写 device.Control)。
// 返回 false 表示拒绝本次操作(已写错误响应由调用方处理)。
// 这些是 Server 的方法,允许在 upload.go / backup_prefs.go / downloads.go
// 里通过 switch 实现,保持 tasks.go 通用无依赖。

func (s *Server) beforeTaskPause(t *Task) bool  { return s.taskKindHook(t, "pause") }
func (s *Server) beforeTaskResume(t *Task) bool { return s.taskKindHook(t, "resume") }
func (s *Server) beforeTaskCancel(t *Task)      { s.taskKindHook(t, "cancel") }

// taskKindHook 分派到对应 kind 的副作用钩子。钩子在 NewServer 里注册
// (各 kind 文件提供实现),未注册时默认放行。这样 tasks.go 保持通用、
// 无 kind 依赖,也避免同包内重复声明方法。
func (s *Server) taskKindHook(t *Task, action string) bool {
	if s.taskHooks == nil {
		return true
	}
	if fn, ok := s.taskHooks[t.Kind]; ok && fn != nil {
		return fn(t, action)
	}
	return true
}
