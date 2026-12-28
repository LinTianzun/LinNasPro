package main

import (
	"encoding/json"
	"fmt"
	"io/fs"
	"log"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

// ============================================================
//  保险箱导入 / 导出任务队列(可持久化、可续跑)
//
//  导入/导出不再一次性阻塞请求:创建任务后立即返回 taskId,
//  后台逐个搬运条目并按字节更新进度;任务状态落盘到
//  DataDir/vault_tasks.json,服务重启或 App 断开后仍能继续。
//  任务只在保险箱处于解锁状态(内存里有 VMK)时推进;解锁后会自动唤醒。
// ============================================================

const vaultTaskFile = "vault_tasks.json"

const (
	vaultTaskPending = "pending"
	vaultTaskRunning = "running"
	vaultTaskPaused  = "paused"
	vaultTaskDone    = "done"
	vaultTaskFailed  = "failed"
)

type vaultTaskItem struct {
	Source string `json:"source"` // import: 存储库虚拟路径;export: 保险箱相对路径
	Name   string `json:"name"`
	Size   int64  `json:"size"`
	Done   bool   `json:"done"`
}

type vaultTask struct {
	ID         string          `json:"id"`
	Kind       string          `json:"kind"` // import | export | move | copy
	Dest       string          `json:"dest"`
	SeriesUser string          `json:"seriesUser,omitempty"` // 异步 move 的系列归属(来自 X-Series-User / 登录名)
	State      string          `json:"state"`
	Items      []vaultTaskItem `json:"items"`
	TotalBytes int64           `json:"totalBytes"`
	DoneBytes  int64           `json:"doneBytes"`
	Errors     []string        `json:"errors,omitempty"`
	Skipped    int             `json:"skipped,omitempty"` // 去重跳过的条目数(不算失败)
	CreatedAt  int64           `json:"createdAt"`
	UpdatedAt  int64           `json:"updatedAt"`
}

type vaultTaskManager struct {
	mu       sync.Mutex
	path     string
	tasks    []*vaultTask
	wake     chan struct{}
	once     sync.Once
	lastSave int64
	// srv 用于把保险箱任务的进度广播给统一任务中心的 SSE 订阅者
	// (手机端传输中心/首页因此能看到 Web 端「移入保险箱」的进度)。
	srv *Server
	// lastPub 是上次广播的纳秒时间,用来给 addBytes 这种高频回调节流。
	lastPub int64
}

func newVaultTaskManager(dataDir string) *vaultTaskManager {
	m := &vaultTaskManager{
		path: filepath.Join(dataDir, vaultTaskFile),
		wake: make(chan struct{}, 1),
	}
	m.load()
	return m
}

func (m *vaultTaskManager) load() {
	raw, err := os.ReadFile(m.path)
	if err != nil {
		return
	}
	var doc struct {
		Tasks []*vaultTask `json:"tasks"`
	}
	if json.Unmarshal(raw, &doc) != nil {
		return
	}
	for _, t := range doc.Tasks {
		if t == nil || t.ID == "" {
			continue
		}
		// 上次进程退出时正在跑的任务:恢复为待处理,由后台重新续跑。
		if t.State == vaultTaskRunning {
			t.State = vaultTaskPending
		}
		m.tasks = append(m.tasks, t)
	}
}

func (m *vaultTaskManager) saveLocked(force bool) {
	now := time.Now().Unix()
	if !force && now-m.lastSave < 2 {
		return
	}
	m.lastSave = now
	raw, err := json.MarshalIndent(map[string]any{"tasks": m.tasks}, "", "  ")
	if err != nil {
		return
	}
	tmp := m.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return
	}
	if err := os.Rename(tmp, m.path); err != nil {
		log.Printf("保险箱任务落盘失败 %s: %v", m.path, err)
	}
}

func (m *vaultTaskManager) add(t *vaultTask) {
	m.mu.Lock()
	m.tasks = append(m.tasks, t)
	m.pruneLocked()
	m.saveLocked(true)
	m.mu.Unlock()
	m.notify()
	m.publish(t)
}

// pruneLocked 只保留最近 40 条任务,避免任务文件无限增长。
func (m *vaultTaskManager) pruneLocked() {
	const keep = 40
	finished := 0
	for _, t := range m.tasks {
		if t.State == vaultTaskDone || t.State == vaultTaskFailed {
			finished++
		}
	}
	for finished > keep {
		for i, t := range m.tasks {
			if t.State == vaultTaskDone || t.State == vaultTaskFailed {
				m.tasks = append(m.tasks[:i], m.tasks[i+1:]...)
				finished--
				break
			}
		}
	}
}

func (m *vaultTaskManager) notify() {
	select {
	case m.wake <- struct{}{}:
	default:
	}
}

// vaultTaskAsTask 把保险箱任务投影成统一任务中心的一条。
// 只读快照,不改任务状态;任务中心里这类行的 kind 是 "vault"。
func vaultTaskAsTask(t *vaultTask) *Task {
	if t == nil || t.ID == "" {
		return nil
	}
	title := "移入保险箱"
	switch t.Kind {
	case "export":
		title = "导出保险箱"
	case "move":
		title = "移动保险箱文件"
	case "copy":
		title = "复制保险箱文件"
	}
	if n := len(t.Items); n > 0 {
		title = fmt.Sprintf("%s · %d 项", title, n)
	}
	if t.Dest != "" && t.Kind == "export" {
		title = fmt.Sprintf("%s · %s", title, path.Base(t.Dest))
	}
	return &Task{
		ID:         t.ID,
		Kind:       TaskKindVault,
		State:      TaskState(t.State),
		Title:      title,
		TotalBytes: t.TotalBytes,
		DoneBytes:  t.DoneBytes,
		Error:      strings.Join(t.Errors, "；"),
		CreatedAt:  t.CreatedAt,
		UpdatedAt:  t.UpdatedAt,
	}
}

// publish 把任务的最新进度推给所有在线订阅者(保险箱任务不分账号,用广播)。
// running 状态的高频 addBytes 最多每秒推一次,状态变化(排队/完成/失败)立即推。
func (m *vaultTaskManager) publish(t *vaultTask) {
	if m == nil || t == nil {
		return
	}
	m.mu.Lock()
	srv := m.srv
	if srv == nil || srv.tasks == nil {
		m.mu.Unlock()
		return
	}
	now := time.Now().UnixNano()
	if t.State == vaultTaskRunning && now-m.lastPub < int64(time.Second) {
		m.mu.Unlock()
		return
	}
	m.lastPub = now
	cp := *t
	cp.Items = append([]vaultTaskItem(nil), t.Items...)
	cp.Errors = append([]string(nil), t.Errors...)
	m.mu.Unlock()
	// 保险箱任务没有「清除」按钮(行上没有行动),结束时直接让手机端把这行移除,
	// 否则完成/失败的行会一直挂在传输中心里直到下次整表刷新。
	if cp.State == vaultTaskDone || cp.State == vaultTaskFailed {
		srv.tasks.broker.publishAll("remove", cp.ID, nil)
		return
	}
	srv.tasks.broker.publishAll("update", cp.ID, vaultTaskAsTask(&cp))
}

func (m *vaultTaskManager) snapshot() []*vaultTask {
	m.mu.Lock()
	defer m.mu.Unlock()
	out := make([]*vaultTask, 0, len(m.tasks))
	for _, t := range m.tasks {
		cp := *t
		cp.Items = append([]vaultTaskItem(nil), t.Items...)
		cp.Errors = append([]string(nil), t.Errors...)
		out = append(out, &cp)
	}
	return out
}

func (m *vaultTaskManager) get(id string) *vaultTask {
	m.mu.Lock()
	defer m.mu.Unlock()
	for _, t := range m.tasks {
		if t.ID == id {
			cp := *t
			cp.Items = append([]vaultTaskItem(nil), t.Items...)
			cp.Errors = append([]string(nil), t.Errors...)
			return &cp
		}
	}
	return nil
}

// remove 删除一条已经结束(完成/失败)的保险箱任务记录并落盘。
// 进行中/暂停的任务不允许删除,避免后台协程继续持有已被删掉的条目。
func (m *vaultTaskManager) remove(id string) bool {
	m.mu.Lock()
	idx := -1
	for i, t := range m.tasks {
		if t.ID == id && (t.State == vaultTaskDone || t.State == vaultTaskFailed) {
			idx = i
			break
		}
	}
	if idx < 0 {
		m.mu.Unlock()
		return false
	}
	m.tasks = append(m.tasks[:idx], m.tasks[idx+1:]...)
	m.saveLocked(true)
	m.mu.Unlock()
	return true
}

// vaultTaskAsUnifiedTask 把保险箱任务映射成统一任务中心的 Task 结构,
// 让 /api/tasks/get?id=vt… 也能被任务中心展示(前端无需知道保险箱令牌)。
func vaultTaskAsUnifiedTask(t *vaultTask) *Task {
	errs := ""
	if len(t.Errors) > 0 {
		errs = strings.Join(t.Errors, "; ")
	}
	title := "保险箱导入"
	switch t.Kind {
	case "export":
		title = "保险箱导出"
	case "move":
		title = "保险箱移动"
	case "copy":
		title = "保险箱复制"
	}
	meta, _ := json.Marshal(map[string]any{
		"vault": true, "dest": t.Dest, "skipped": t.Skipped,
	})
	return &Task{
		ID:         t.ID,
		Kind:       "upload",
		State:      TaskState(t.State),
		Title:      fmt.Sprintf("%s(%d 项)", title, len(t.Items)),
		TotalBytes: t.TotalBytes,
		DoneBytes:  t.DoneBytes,
		Error:      errs,
		Origin:     "保险箱",
		Meta:       meta,
		CreatedAt:  t.CreatedAt,
		UpdatedAt:  t.UpdatedAt,
	}
}

// claimNext 原子地把第一个待办任务标记为 running(避免多个协程/请求重复执行同一任务)。
func (m *vaultTaskManager) claimNext() *vaultTask {
	m.mu.Lock()
	for _, t := range m.tasks {
		if t.State == vaultTaskPending {
			t.State = vaultTaskRunning
			t.UpdatedAt = time.Now().Unix()
			m.saveLocked(true)
			m.mu.Unlock()
			m.publish(t)
			return t
		}
	}
	m.mu.Unlock()
	return nil
}

func (m *vaultTaskManager) addBytes(t *vaultTask, n int64) {
	m.mu.Lock()
	t.DoneBytes += n
	t.UpdatedAt = time.Now().Unix()
	m.saveLocked(false)
	m.mu.Unlock()
	m.publish(t)
}

// isPaused 在锁内读取任务状态,避免与 pause()/resume() 并发写 State 产生数据竞争。
func (m *vaultTaskManager) isPaused(t *vaultTask) bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return t.State == vaultTaskPaused
}

func (m *vaultTaskManager) itemDone(t *vaultTask, idx int) {
	m.mu.Lock()
	t.Items[idx].Done = true
	t.UpdatedAt = time.Now().Unix()
	// 大任务(成百上千个小文件)不逐项强制落盘,交给 2 秒节流和 finish 时的强制保存,
	// 否则每导出一个文件就重写一遍包含全部条目的 vault_tasks.json,大量文件时会拖慢导出。
	m.saveLocked(len(t.Items) <= 200)
	m.mu.Unlock()
	m.publish(t)
}

func (m *vaultTaskManager) addError(t *vaultTask, msg string) {
	m.mu.Lock()
	t.Errors = append(t.Errors, msg)
	t.UpdatedAt = time.Now().Unix()
	m.saveLocked(len(t.Items) <= 200)
	m.mu.Unlock()
	m.publish(t)
}

func (m *vaultTaskManager) finish(t *vaultTask, failed bool) {
	m.mu.Lock()
	t.State = vaultTaskDone
	if failed {
		t.State = vaultTaskFailed
	}
	if t.DoneBytes > t.TotalBytes {
		t.DoneBytes = t.TotalBytes
	}
	t.UpdatedAt = time.Now().Unix()
	m.saveLocked(true)
	m.mu.Unlock()
	m.publish(t)
}

// start 启动后台任务协程(每个 Server 只启动一次)。
func (m *vaultTaskManager) start(s *Server) {
	m.mu.Lock()
	m.srv = s
	m.mu.Unlock()
	m.once.Do(func() {
		go func() {
			for {
				worked := false
				for s.processVaultTask() {
					worked = true
				}
				if worked {
					continue
				}
				select {
				case <-m.wake:
				case <-time.After(30 * time.Second):
				}
			}
		}()
	})
}

// processVaultTask 处理一个待办任务;返回 false 表示当前没有可推进的任务
// (没任务,或保险箱未解锁)。调用方负责循环。
func (s *Server) processVaultTask() bool {
	m := s.vaultTasks
	if m == nil {
		return false
	}
	t := m.claimNext()
	if t == nil {
		return false
	}
	mk, ok := vaultAnyKey()
	if !ok {
		// 未解锁:任务退回待处理,等解锁时再唤醒。
		m.release(t)
		return false
	}
	defer zeroKeyBytes(mk)
	s.runVaultTask(t, mk)
	return true
}

// pause 暂停正在跑的任务:在当前条目完成后停下,剩余条目保持未完成。
func (m *vaultTaskManager) pause(id string) bool {
	m.mu.Lock()
	var found *vaultTask
	for _, t := range m.tasks {
		if t.ID == id && t.State == vaultTaskRunning {
			t.State = vaultTaskPaused
			t.UpdatedAt = time.Now().Unix()
			found = t
			break
		}
	}
	if found != nil {
		m.saveLocked(true)
	}
	m.mu.Unlock()
	if found != nil {
		m.publish(found)
		return true
	}
	return false
}

// resume 把暂停的任务放回待处理并唤醒后台队列,从断点续跑。
func (m *vaultTaskManager) resume(id string) bool {
	m.mu.Lock()
	var found *vaultTask
	for _, t := range m.tasks {
		if t.ID == id && t.State == vaultTaskPaused {
			t.State = vaultTaskPending
			t.UpdatedAt = time.Now().Unix()
			found = t
		}
	}
	if found != nil {
		m.saveLocked(true)
	}
	m.mu.Unlock()
	if found != nil {
		m.notify()
		m.publish(found)
		return true
	}
	return false
}

// release 把任务放回待处理(例如当前没有解锁会话时)。
func (m *vaultTaskManager) release(t *vaultTask) {
	m.mu.Lock()
	if t.State == vaultTaskRunning {
		t.State = vaultTaskPending
	}
	t.UpdatedAt = time.Now().Unix()
	m.saveLocked(true)
	m.mu.Unlock()
	m.publish(t)
}

func (s *Server) runVaultTask(t *vaultTask, mk []byte) {
	switch t.Kind {
	case "import":
		s.runVaultImportTask(t, mk)
	case "export":
		s.runVaultExportTask(t, mk)
	case "move":
		s.runVaultMoveTask(t, mk)
	case "copy":
		s.runVaultCopyTask(t, mk)
	default:
		s.vaultTasks.finish(t, true)
	}
}

func (s *Server) runVaultImportTask(t *vaultTask, mk []byte) {
	// 导入搬运期间不让自动加密扫描:跨盘复制中的明文文件还不是完整状态。
	atomic.AddInt32(&vaultImportActive, 1)
	defer atomic.AddInt32(&vaultImportActive, -1)
	// Dest 为空 = 按每个条目的源存储库落到它自己的保险箱根(多根模式)。
	fixedDest := ""
	if t.Dest != "" {
		abs, derr := s.vaultAbs(t.Dest)
		if derr != nil {
			s.vaultTasks.addError(t, "目标文件夹无效")
			s.vaultTasks.finish(t, true)
			return
		}
		if err := os.MkdirAll(abs, 0o755); err != nil {
			s.vaultTasks.addError(t, "创建目录失败: "+err.Error())
			s.vaultTasks.finish(t, true)
			return
		}
		fixedDest = abs
	}
	// 去重预扫描:整个保险箱里已存在同名同大小的条目时跳过(全局查重),
	// 避免同一文件导入到不同目录也产生重复。
	existing := s.vaultExistingMap("", mk)
	var changes []IndexChange
	removedDirs := map[string]struct{}{}
	for i := range t.Items {
		if t.Items[i].Done {
			continue
		}
		// 暂停:在条目边界停下,剩余条目保持未完成,「继续」后从断点续跑。
		if s.vaultTasks.isPaused(t) {
			return
		}
		it := &t.Items[i]
		if vaultIsDuplicate(existing, it.Name, it.Size) {
			// 只有「同名且同大小」才算重复;同名的另一个文件是合法新文件,不能静默跳过。
			s.vaultTasks.itemDone(t, i)
			t.Skipped++
			s.vaultTasks.addError(t, it.Name+": 已存在,跳过")
			continue
		}
		lib, abs, rerr := s.cfg.Resolve(it.Source)
		if rerr != nil {
			s.vaultTasks.addError(t, it.Name+": "+rerr.Error())
			s.vaultTasks.itemDone(t, i)
			continue
		}
		if lib.ReadOnly {
			s.vaultTasks.addError(t, it.Name+": 源存储库为只读: "+lib.Name)
			s.vaultTasks.itemDone(t, i)
			continue
		}
		if _, serr := os.Stat(abs); serr != nil {
			// 源已不在(上次已搬完或用户已删除):按完成处理,避免任务卡死。
			s.vaultTasks.addBytes(t, it.Size)
			s.vaultTasks.itemDone(t, i)
			continue
		}
		itemDest := fixedDest
		if itemDest == "" {
			root, ok := s.vaultRootForLibPath(lib.Path)
			if !ok {
				s.vaultTasks.addError(t, it.Name+": 该存储库未启用保险箱: "+lib.Name)
				s.vaultTasks.itemDone(t, i)
				continue
			}
			if err := os.MkdirAll(root.Dir, 0o755); err != nil {
				s.vaultTasks.addError(t, it.Name+": 创建目录失败: "+err.Error())
				s.vaultTasks.itemDone(t, i)
				continue
			}
			itemDest = root.Dir
		}
		before := t.DoneBytes
		_, merr := s.vaultMovePlainIntoVault(abs, itemDest, mk, func(n int64) {
			s.vaultTasks.addBytes(t, n)
		})
		if merr != nil {
			// 失败时把本次已计的部分还回去,保持进度可信。
			s.vaultTasks.addBytes(t, before-t.DoneBytes)
			s.vaultTasks.addError(t, it.Name+": "+merr.Error())
			s.vaultTasks.itemDone(t, i)
			continue
		}
		changes = append(changes, IndexChange{Remove: it.Source})
		existing[vaultBaseDisplay(it.Name)] = append(existing[vaultBaseDisplay(it.Name)], it.Size)
		removedDirs[filepath.Dir(abs)] = struct{}{}
		s.vaultTasks.itemDone(t, i)
	}
	if len(removedDirs) > 0 {
		dirs := make([]string, 0, len(removedDirs))
		for d := range removedDirs {
			dirs = append(dirs, d)
		}
		invalidateDirCache(dirs...)
	}
	if len(changes) > 0 {
		s.indexUpdate(changes...)
	}
	for _, dir := range s.vaultDirsAll() {
		s.hideVaultTree(dir)
	}
	// 去重跳过不是失败:只有真正的错误才把任务标成 failed。
	realErrs := len(t.Errors) - t.Skipped
	if realErrs < 0 {
		realErrs = 0
	}
	s.vaultTasks.finish(t, realErrs > 0)
	// 搬入的是明文,立刻唤醒后台加密把它改写成 .lvault。
	s.kickVaultAutoEncrypt()
}

func (s *Server) runVaultExportTask(t *vaultTask, mk []byte) {
	lib, destAbs, status, msg := s.resolveWritable(t.Dest)
	if status != 0 {
		s.vaultTasks.addError(t, "目标目录无效: "+msg)
		s.vaultTasks.finish(t, true)
		return
	}
	if lib.ReadOnly {
		s.vaultTasks.addError(t, "目标存储库为只读")
		s.vaultTasks.finish(t, true)
		return
	}
	if info, serr := os.Stat(destAbs); serr != nil || !info.IsDir() {
		s.vaultTasks.addError(t, "目标目录不存在")
		s.vaultTasks.finish(t, true)
		return
	}
	var changes []IndexChange
	for i := range t.Items {
		if t.Items[i].Done {
			continue
		}
		if s.vaultTasks.isPaused(t) {
			return
		}
		it := &t.Items[i]
		src, _, _, lerr := s.vaultLookup(it.Source, mk)
		if lerr != nil {
			// 区分两种情况:源所在库/根当前不可解析(库被移除/禁用)→ 明确报错并让任务失败;
			// 只有根能解析、文件确实不在了,才按「上次已导出完成」计进度跳过。
			if _, _, rerr := s.vaultResolve(it.Source); rerr != nil {
				s.vaultTasks.addError(t, it.Name+": 源存储库不可用,未导出")
				s.vaultTasks.itemDone(t, i)
				continue
			}
			s.vaultTasks.addBytes(t, it.Size)
			s.vaultTasks.itemDone(t, i)
			continue
		}
		before := t.DoneBytes
		dst, xerr := s.vaultExportOneProgress(mk, src, destAbs, func(n int64) {
			s.vaultTasks.addBytes(t, n)
		})
		if xerr != nil {
			s.vaultTasks.addBytes(t, before-t.DoneBytes)
			s.vaultTasks.addError(t, it.Name+": "+xerr.Error())
			s.vaultTasks.itemDone(t, i)
			continue
		}
		changes = append(changes, IndexChange{Add: VirtualPath(lib, dst)})
		s.vaultTasks.itemDone(t, i)
	}
	if len(changes) > 0 {
		invalidateDirCache(destAbs)
		s.indexUpdate(changes...)
	}
	s.vaultTasks.finish(t, len(t.Errors) > 0)
}

// runVaultMoveTask 是异步「移动(换存储库)」任务:逐项走 handleVaultMove 的同一套
// 逻辑(跨盘 movePathCrossDevice 自动退化为复制+校验+删源),按项累计进度。
func (s *Server) runVaultMoveTask(t *vaultTask, mk []byte) {
	destAbs, derr := s.vaultDestAbs(t.Dest)
	if derr != nil {
		s.vaultTasks.addError(t, "目标文件夹无效")
		s.vaultTasks.finish(t, true)
		return
	}
	for i := range t.Items {
		if t.Items[i].Done {
			continue
		}
		if s.vaultTasks.isPaused(t) {
			return
		}
		it := &t.Items[i]
		abs, encrypted, disp, err := s.vaultLookup(it.Source, mk)
		if err != nil || s.isVaultRootAbs(abs) {
			s.vaultTasks.addError(t, it.Name+": 文件不存在")
			s.vaultTasks.itemDone(t, i)
			continue
		}
		if filepath.Clean(abs) == filepath.Clean(destAbs) || withinRoot(abs, destAbs) {
			s.vaultTasks.addError(t, disp+": 不能移动到自身内部")
			s.vaultTasks.itemDone(t, i)
			continue
		}
		info, serr := os.Stat(abs)
		if serr != nil {
			s.vaultTasks.addError(t, disp+": 文件不存在")
			s.vaultTasks.itemDone(t, i)
			continue
		}
		newAbs, merr := s.movePathCrossDevice(mk, abs, destAbs, encrypted, info.IsDir())
		if merr != nil {
			s.vaultTasks.addError(t, disp+": 移动失败: "+merr.Error())
			s.vaultTasks.itemDone(t, i)
			continue
		}
		s.rewriteSeriesAfterMoveFor(t.SeriesUser, it.Source, s.vaultEntryRel(mk, newAbs))
		s.vaultTasks.addBytes(t, it.Size)
		s.vaultTasks.itemDone(t, i)
	}
	s.vaultTasks.finish(t, len(t.Errors) > 0)
}

// runVaultCopyTask 是异步「复制」任务:逐项复制目录树/文件并累计进度。
func (s *Server) runVaultCopyTask(t *vaultTask, mk []byte) {
	destAbs, derr := s.vaultDestAbs(t.Dest)
	if derr != nil {
		s.vaultTasks.addError(t, "目标文件夹无效")
		s.vaultTasks.finish(t, true)
		return
	}
	for i := range t.Items {
		if t.Items[i].Done {
			continue
		}
		if s.vaultTasks.isPaused(t) {
			return
		}
		it := &t.Items[i]
		abs, encrypted, disp, err := s.vaultLookup(it.Source, mk)
		if err != nil || s.isVaultRootAbs(abs) {
			s.vaultTasks.addError(t, it.Name+": 文件不存在")
			s.vaultTasks.itemDone(t, i)
			continue
		}
		info, serr := os.Stat(abs)
		if serr != nil {
			s.vaultTasks.addError(t, disp+": 文件不存在")
			s.vaultTasks.itemDone(t, i)
			continue
		}
		if info.IsDir() {
			if withinRoot(abs, destAbs) {
				s.vaultTasks.addError(t, disp+": 不能复制到自身内部")
				s.vaultTasks.itemDone(t, i)
				continue
			}
			newDir, rerr := s.copyVaultTree(mk, abs, destAbs)
			if rerr != nil {
				s.vaultTasks.addError(t, disp+": 复制失败: "+rerr.Error())
				s.vaultTasks.itemDone(t, i)
				continue
			}
			_ = s.vaultRekeyTree(mk, newDir)
		} else if _, rerr := s.copyVaultFileAs(mk, abs, destAbs, disp, encrypted); rerr != nil {
			s.vaultTasks.addError(t, disp+": 复制失败: "+rerr.Error())
			s.vaultTasks.itemDone(t, i)
			continue
		}
		s.vaultTasks.addBytes(t, it.Size)
		s.vaultTasks.itemDone(t, i)
	}
	s.vaultTasks.finish(t, len(t.Errors) > 0)
}

// enqueueVaultImport 把存储库里的文件/文件夹加入导入队列(不带父目录链)。
// vaultExistingMap 递归扫描整个保险箱(vaultDir 根,含所有子目录),
// 收集「显示名 -> 明文大小」,供导入去重:同名同大小的条目按「已存在」跳过。
// 全局而非仅目标目录——同一文件导入到不同目录时同样会重复,
// 用户曾因此在根目录与子目录各存了一份。
func (s *Server) vaultExistingMap(destAbs string, mk []byte) map[string][]int64 {
	out := map[string][]int64{}
	roots := s.vaultDirsAll()
	if len(roots) == 0 {
		return out
	}
	walk := func(p string, d fs.DirEntry, werr error) error {
		if werr != nil || d.IsDir() {
			return nil
		}
		info, ierr := d.Info()
		if ierr != nil {
			return nil
		}
		size := info.Size()
		if isEncryptedContainer(p) {
			if h, herr := vaultContainerHeader(p); herr == nil {
				size = h.PlainSize
			}
		}
		if disp, _, _ := vaultEntryInfo(mk, p, d.Name(), info); disp != "" {
			// 按「去掉 (1)/(2) 这类去重后缀」的基础名归组:同名文件导入时会被改名为
			// dup (1).txt 之类,去重必须仍能认出它是同一个名字。
			base := vaultBaseDisplay(disp)
			out[base] = append(out[base], size)
		}
		return nil
	}
	for _, root := range roots {
		_ = filepath.WalkDir(root, walk)
	}
	return out
}

func (s *Server) enqueueVaultImport(vpaths []string, dest string) *vaultTask {
	t := &vaultTask{
		ID:        "vt" + randHex(8),
		Kind:      "import",
		Dest:      dest,
		State:     vaultTaskPending,
		CreatedAt: time.Now().Unix(),
		UpdatedAt: time.Now().Unix(),
	}
	for _, vp := range vpaths {
		name := vaultVPathBase(vp)
		item := vaultTaskItem{Source: vp, Name: name}
		if _, abs, err := s.cfg.Resolve(vp); err == nil {
			if info, serr := os.Stat(abs); serr == nil {
				if info.IsDir() {
					item.Size = dirPlainBytes(abs)
				} else {
					item.Size = info.Size()
				}
			}
		}
		t.Items = append(t.Items, item)
		t.TotalBytes += item.Size
	}
	return t
}

// enqueueVaultExport 把保险箱里的条目加入导出队列。
func (s *Server) enqueueVaultExport(rels []string, dest string, mk []byte) *vaultTask {
	t := &vaultTask{
		ID:        "vt" + randHex(8),
		Kind:      "export",
		Dest:      dest,
		State:     vaultTaskPending,
		CreatedAt: time.Now().Unix(),
		UpdatedAt: time.Now().Unix(),
	}
	for _, rel := range rels {
		item := vaultTaskItem{Source: rel, Name: vaultRelBase(rel)}
		if abs, _, _, err := s.vaultLookup(rel, mk); err == nil {
			if info, serr := os.Stat(abs); serr == nil {
				if info.IsDir() {
					item.Size = vaultTreePlainBytes(mk, abs)
				} else if isEncryptedContainer(abs) {
					if h, herr := vaultContainerHeader(abs); herr == nil {
						item.Size = h.PlainSize
					}
				} else {
					item.Size = info.Size()
				}
			}
		}
		t.Items = append(t.Items, item)
		t.TotalBytes += item.Size
	}
	return t
}

// vaultRelTaskSize 计算一个保险箱相对路径条目的明文字节数(与导出任务同一口径)。
func (s *Server) vaultRelTaskSize(mk []byte, rel string) int64 {
	abs, _, _, err := s.vaultLookup(rel, mk)
	if err != nil {
		return 0
	}
	info, serr := os.Stat(abs)
	if serr != nil {
		return 0
	}
	if info.IsDir() {
		return vaultTreePlainBytes(mk, abs)
	}
	if isEncryptedContainer(abs) {
		if h, herr := vaultContainerHeader(abs); herr == nil {
			return h.PlainSize
		}
	}
	return info.Size()
}

// enqueueVaultRelTask 为 move / copy 建一条待办任务(与 import/export 同一队列)。
func (s *Server) enqueueVaultRelTask(kind string, rels []string, dest string, mk []byte) *vaultTask {
	t := &vaultTask{
		ID:        "vt" + randHex(8),
		Kind:      kind,
		Dest:      dest,
		State:     vaultTaskPending,
		CreatedAt: time.Now().Unix(),
		UpdatedAt: time.Now().Unix(),
	}
	for _, rel := range rels {
		item := vaultTaskItem{Source: rel, Name: vaultRelBase(rel), Size: s.vaultRelTaskSize(mk, rel)}
		t.Items = append(t.Items, item)
		t.TotalBytes += item.Size
	}
	return t
}

// enqueueVaultMove 把保险箱里的条目加入移动(换存储库)队列。
func (s *Server) enqueueVaultMove(rels []string, dest string, mk []byte, seriesUser string) *vaultTask {
	t := s.enqueueVaultRelTask("move", rels, dest, mk)
	t.SeriesUser = seriesUser
	return t
}

// enqueueVaultCopy 把保险箱里的条目加入复制队列。
func (s *Server) enqueueVaultCopy(rels []string, dest string, mk []byte) *vaultTask {
	return s.enqueueVaultRelTask("copy", rels, dest, mk)
}

func vaultVPathBase(vp string) string {
	vp = strings.TrimRight(strings.ReplaceAll(vp, "\\", "/"), "/")
	if i := strings.LastIndex(vp, "/"); i >= 0 {
		return vp[i+1:]
	}
	return vp
}

func vaultRelBase(rel string) string {
	rel = strings.TrimRight(strings.ReplaceAll(rel, "\\", "/"), "/")
	if i := strings.LastIndex(rel, "/"); i >= 0 {
		return rel[i+1:]
	}
	return rel
}

// vaultTreePlainBytes 统计保险箱目录里的明文总字节数。
func vaultTreePlainBytes(mk []byte, root string) int64 {
	var total int64
	_ = filepath.WalkDir(root, func(p string, d os.DirEntry, err error) error {
		if err != nil || d.IsDir() {
			return nil
		}
		if isEncryptedContainer(p) {
			if h, herr := vaultContainerHeader(p); herr == nil {
				total += h.PlainSize
			}
			return nil
		}
		if info, ierr := d.Info(); ierr == nil {
			total += info.Size()
		}
		return nil
	})
	return total
}

// ---- HTTP 接口 ----

// handleVaultTaskList GET /api/vault/tasks
func (s *Server) handleVaultTaskList(w http.ResponseWriter, r *http.Request) {
	if !vaultAuthed(r) {
		writeErr(w, 401, "保险箱未解锁")
		return
	}
	if s.vaultTasks == nil {
		writeJSON(w, 200, map[string]any{"tasks": []any{}})
		return
	}
	writeJSON(w, 200, map[string]any{"tasks": s.vaultTasks.snapshot()})
}

// handleVaultTaskGet GET /api/vault/task?id=
func (s *Server) handleVaultTaskGet(w http.ResponseWriter, r *http.Request) {
	if !vaultAuthed(r) {
		writeErr(w, 401, "保险箱未解锁")
		return
	}
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	if s.vaultTasks == nil {
		writeErr(w, 404, "任务不存在")
		return
	}
	t := s.vaultTasks.get(id)
	if t == nil {
		writeErr(w, 404, "任务不存在")
		return
	}
	writeJSON(w, 200, t)
}

// ---- 后台自动加密 ----

var vaultEncryptMu sync.Mutex

// vaultImportActive 大于 0 表示有导入任务正在把明文搬进保险箱;
// 自动加密会暂缓,避免把跨盘复制中的半成品当完整文件加密。
var vaultImportActive int32

// kickVaultAutoEncrypt 启动后台自动加密协程并立即触发一轮(非阻塞)。
func (s *Server) kickVaultAutoEncrypt() {
	if s.vaultEncryptCh == nil {
		return
	}
	s.vaultEncryptOnce.Do(func() {
		go func() {
			ticker := time.NewTicker(10 * time.Minute)
			defer ticker.Stop()
			for {
				s.vaultAutoEncryptPass()
				select {
				case <-s.vaultEncryptCh:
				case <-ticker.C:
				}
			}
		}()
	})
	select {
	case s.vaultEncryptCh <- struct{}{}:
	default:
	}
}

// vaultAutoEncryptPass 把保险箱里的明文文件(导入快速路径 / 旧版本遗留)改写为 .lvault 容器。
// 没有解锁会话时直接跳过——VMK 只在内存里,未解锁无法加密。
func (s *Server) vaultAutoEncryptPass() {
	if atomic.LoadInt32(&vaultImportActive) > 0 {
		return
	}
	if !vaultEncryptMu.TryLock() {
		return
	}
	defer vaultEncryptMu.Unlock()
	mk, ok := vaultAnyKey()
	if !ok {
		return
	}
	defer zeroKeyBytes(mk)
	m, err := s.scanVaultMigration(mk)
	if err != nil || len(m.files) == 0 {
		return
	}
	done := 0
	for _, f := range m.files {
		if err := s.migrateVaultFile(mk, f); err != nil {
			log.Printf("保险箱自动加密失败 %s: %v", f.display, err)
			continue
		}
		done++
	}
	if done > 0 {
		s.hideVaultTree(s.vaultDir())
		log.Printf("保险箱自动加密: %d 个文件已转为加密容器", done)
	}
}

// handleVaultTaskPause POST /api/vault/tasks/pause {id}
// 暂停正在跑的保险箱导入/导出:当前条目完成后停下,「继续」后从断点续跑。
func (s *Server) handleVaultTaskPause(w http.ResponseWriter, r *http.Request) {
	if !vaultAuthed(r) {
		writeErr(w, 401, "保险箱未解锁")
		return
	}
	var req struct {
		ID string `json:"id"`
	}
	_ = readJSON(r, &req)
	if req.ID == "" {
		req.ID = r.URL.Query().Get("id")
	}
	if s.vaultTasks == nil || !s.vaultTasks.pause(req.ID) {
		writeErr(w, 404, "任务不存在或不在运行中")
		return
	}
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// handleVaultTaskResume POST /api/vault/tasks/resume {id}
func (s *Server) handleVaultTaskResume(w http.ResponseWriter, r *http.Request) {
	if !vaultAuthed(r) {
		writeErr(w, 401, "保险箱未解锁")
		return
	}
	var req struct {
		ID string `json:"id"`
	}
	_ = readJSON(r, &req)
	if req.ID == "" {
		req.ID = r.URL.Query().Get("id")
	}
	if s.vaultTasks == nil || !s.vaultTasks.resume(req.ID) {
		writeErr(w, 404, "任务不存在或未暂停")
		return
	}
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// vaultBaseDisplay 去掉「 (1)」「 (2)」这类自动去重后缀:dup (1).txt -> dup.txt。
func vaultBaseDisplay(display string) string {
	ext := filepath.Ext(display)
	stem := strings.TrimSuffix(display, ext)
	if i := strings.LastIndex(stem, " ("); i > 0 && strings.HasSuffix(stem, ")") {
		mid := stem[i+2 : len(stem)-1]
		if mid != "" && strings.Trim(mid, "0123456789") == "" {
			stem = stem[:i]
		}
	}
	return stem + ext
}

// vaultIsDuplicate 判断「同名同大小」是否已经存在。
func vaultIsDuplicate(existing map[string][]int64, name string, size int64) bool {
	for _, sz := range existing[vaultBaseDisplay(name)] {
		if sz == size {
			return true
		}
	}
	return false
}
