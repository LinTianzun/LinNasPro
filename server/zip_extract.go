package main

// ============================================================
//  归档预览与安全解压(ZIP / TAR / TAR.GZ / TGZ / GZ)
//
//  预览:只读列出归档内的目录 / 文件名 / 大小,支持逐级浏览,不改动磁盘。
//  解压:选择条目解压到用户指定的存储库目录,作为后台任务执行,可查询进度与取消。
//  各种格式的统一遍历见 archive.go。
//
//  安全边界:
//   - 条目路径必须落在目标目录内:拒绝绝对路径、盘符、`..` 段与 Windows 非法字符;
//   - 拒绝符号链接与设备文件,只创建普通文件和目录;
//   - 限制条目数、解压总大小与单条目压缩比(压缩炸弹),实际写入时再次累计校验;
//   - 每个文件先写 `.part`,成功才改名;失败 / 取消时删除 `.part`,不留半成品。
// ============================================================

import (
	"archive/zip"
	"context"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"runtime"
	"sort"
	"strings"
	"sync"
	"time"
)

const (
	// zipPreviewMaxEntries 单次预览最多返回的条目数(超出时标记 truncated)。
	zipPreviewMaxEntries = 2000
	// zipPreviewMaxScan 预览时最多扫描的中央目录条目数,防止极端归档拖慢响应。
	zipPreviewMaxScan = 200000
	// zipExtractMaxEntries 单次解压最多选择的条目数。
	zipExtractMaxEntries = 20000
	// zipExtractMaxTotal 单次解压允许的最大写入字节数。
	zipExtractMaxTotal = int64(20) << 30 // 20 GiB
	// zipExtractMaxRatio 单条目压缩比上限(仅对超过 zipExtractRatioFloor 的条目检查)。
	zipExtractMaxRatio = 200
	// zipExtractRatioFloor 压缩比检查的起始未压缩大小。
	zipExtractRatioFloor = int64(64) << 20 // 64 MiB
	// zipExtractMaxSkipped 任务结果里最多保留的跳过原因条数。
	zipExtractMaxSkipped = 100
	// zipExtractMaxRetries 单次解压任务最多允许的重试次数(不含首次)。
	zipExtractMaxRetries = 3
)

// zipEntryPath 把归档条目名规范化为 "/" 分隔的相对路径。
// ok=false 表示条目名不安全(绝对路径、盘符、`..`、非法字符等),调用方应拒绝或跳过。
func zipEntryPath(name string) (string, bool) {
	if name == "" || strings.ContainsRune(name, 0) {
		return "", false
	}
	n := strings.ReplaceAll(name, "\\", "/")
	n = strings.TrimRight(n, "/")
	if n == "" || strings.HasPrefix(n, "/") {
		return "", false
	}
	// 盘符 / UNC 形式(如 C:/ 或 //server/share)
	if len(n) >= 2 && n[1] == ':' {
		return "", false
	}
	clean := path.Clean(n)
	if clean == "." || clean == ".." || strings.HasPrefix(clean, "../") {
		return "", false
	}
	for _, seg := range strings.Split(clean, "/") {
		if seg == "" || seg == "." || seg == ".." || !SafeName(seg) || zipReservedSegment(seg) {
			return "", false
		}
	}
	return clean, true
}

// zipReservedSegment 判断路径段是否是 Windows 设备名(含带扩展名的形式,如 nul.txt)。
func zipReservedSegment(seg string) bool {
	base := strings.ToUpper(seg)
	if i := strings.IndexByte(base, '.'); i >= 0 {
		base = base[:i]
	}
	switch base {
	case "CON", "PRN", "AUX", "NUL":
		return true
	}
	if len(base) == 4 && (strings.HasPrefix(base, "COM") || strings.HasPrefix(base, "LPT")) &&
		base[3] >= '1' && base[3] <= '9' {
		return true
	}
	return false
}

// zipEntrySelected 判断归档条目是否命中用户选择。
// selected 为空表示全选;目录选择会覆盖其下所有子条目。
func zipEntrySelected(name string, selected []string) bool {
	if len(selected) == 0 {
		return true
	}
	clean := strings.TrimRight(strings.ReplaceAll(name, "\\", "/"), "/")
	for _, raw := range selected {
		sel := strings.TrimRight(strings.ReplaceAll(strings.TrimSpace(raw), "\\", "/"), "/")
		if sel == "" {
			continue
		}
		if clean == sel || strings.HasPrefix(clean, sel+"/") {
			return true
		}
	}
	return false
}

// zipUnsupportedMethod 判断压缩算法是否超出 archive/zip 内置支持(Store / Deflate)。
func zipUnsupportedMethod(f *zip.File) bool {
	return f.Method != zip.Store && f.Method != zip.Deflate
}

// ---------------------------- 预览 ----------------------------

type zipPreviewEntry struct {
	Name    string `json:"name"` // 归档内完整路径;目录以 "/" 结尾,用于选择
	Rel     string `json:"rel"`  // 当前目录下的显示名
	IsDir   bool   `json:"isDir"`
	Size    int64  `json:"size"` // 目录为子项未压缩大小合计
	ModTime int64  `json:"modTime"`
	Unsafe  bool   `json:"unsafe,omitempty"`
	Symlink bool   `json:"symlink,omitempty"`
	Encrypt bool   `json:"encrypted,omitempty"`
	Unsup   bool   `json:"unsupported,omitempty"`
}

type zipPreviewChild struct {
	name    string
	isDir   bool
	size    int64
	modTime int64
	unsafe  bool
	symlink bool
	encrypt bool
	unsup   bool
}

// handleZipList GET /api/zip/list?vpath=/lib1/a.zip&dir=sub
// 只读预览:列出当前目录下的直接子项,目录大小为其下文件未压缩大小合计。
func (s *Server) handleZipList(w http.ResponseWriter, r *http.Request) {
	vp := strings.TrimSpace(r.URL.Query().Get("vpath"))
	lib, abs, err := s.cfg.Resolve(vp)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	if s.inVault(abs) {
		writeErr(w, 403, "保险箱内容请通过「隐私保险箱」访问")
		return
	}
	if s.excluded(lib, abs) {
		writeErr(w, 403, "该路径已被排除")
		return
	}
	if s.inTrash(abs) {
		writeErr(w, 403, "回收站内容无法预览")
		return
	}
	info, err := os.Stat(abs)
	if err != nil || info.IsDir() {
		writeErr(w, 404, "压缩包不存在")
		return
	}

	dir := strings.Trim(strings.ReplaceAll(r.URL.Query().Get("dir"), "\\", "/"), "/")
	if dir != "" {
		if clean, ok := zipEntryPath(dir); ok {
			dir = clean
		} else {
			writeErr(w, 400, "目录参数无效")
			return
		}
	}

	kind := archiveKindOf(filepath.Base(abs))
	if kind == archiveNone {
		writeErr(w, 400, "不是支持的压缩格式(支持 ZIP / TAR / TAR.GZ / TGZ / GZ)")
		return
	}
	walker, err := openArchive(abs, kind)
	if err != nil {
		writeErr(w, 400, "无法读取 "+archiveLabel(kind)+" 文件")
		return
	}
	defer walker.Close()

	children := map[string]*zipPreviewChild{}
	filesTotal := 0
	var sizeTotal int64
	scanned := 0
	truncated := false
	walkErr := walker.Walk(context.Background(), func(e archiveEntry, _ io.Reader) error {
		if scanned >= zipPreviewMaxScan {
			truncated = true
			return errStopWalk
		}
		scanned++
		clean, ok := zipEntryPath(e.Name)
		if !e.IsDir {
			filesTotal++
			if e.Size > 0 {
				sizeTotal += e.Size
			}
		}
		if !ok {
			// 不安全条目只在根目录展示,且不可勾选。
			if dir == "" {
				children[e.Name] = &zipPreviewChild{name: e.Name, isDir: e.IsDir, unsafe: true}
			}
			return nil
		}
		rel := clean
		if dir != "" {
			if rel == dir || !strings.HasPrefix(rel, dir+"/") {
				return nil
			}
			rel = strings.TrimPrefix(rel, dir+"/")
		}
		if rel == "" {
			return nil
		}
		parts := strings.SplitN(rel, "/", 2)
		if len(parts) == 2 {
			// 更深层路径:聚合成子目录
			c := children[parts[0]]
			if c == nil {
				c = &zipPreviewChild{name: parts[0], isDir: true}
				children[parts[0]] = c
			}
			c.isDir = true
			if !e.IsDir && e.Size > 0 {
				c.size += e.Size
			}
			c.modTime = maxInt64(c.modTime, e.ModTime)
			return nil
		}
		c := children[parts[0]]
		if c == nil {
			c = &zipPreviewChild{name: parts[0]}
			children[parts[0]] = c
		}
		if e.IsDir {
			c.isDir = true
		} else if !c.isDir {
			c.size = e.Size
		}
		c.modTime = maxInt64(c.modTime, e.ModTime)
		c.encrypt = c.encrypt || e.Encrypt
		c.symlink = c.symlink || e.Symlink
		c.unsup = c.unsup || e.Unsup
		return nil
	})
	if walkErr != nil {
		writeErr(w, 400, "读取归档失败: "+walkErr.Error())
		return
	}

	all := make([]*zipPreviewChild, 0, len(children))
	for _, c := range children {
		all = append(all, c)
	}
	sort.Slice(all, func(i, j int) bool {
		if all[i].isDir != all[j].isDir {
			return all[i].isDir
		}
		return strings.ToLower(all[i].name) < strings.ToLower(all[j].name)
	})

	entries := make([]zipPreviewEntry, 0, min(len(all), zipPreviewMaxEntries))
	for _, c := range all {
		if len(entries) >= zipPreviewMaxEntries {
			truncated = true
			break
		}
		full := c.name
		if dir != "" {
			full = dir + "/" + full
		}
		if c.isDir {
			full += "/"
		}
		entries = append(entries, zipPreviewEntry{
			Name: full, Rel: c.name, IsDir: c.isDir, Size: c.size, ModTime: c.modTime,
			Unsafe: c.unsafe, Symlink: c.symlink, Encrypt: c.encrypt, Unsup: c.unsup,
		})
	}

	writeJSON(w, 200, map[string]any{
		"name":      filepath.Base(abs),
		"size":      info.Size(),
		"dir":       dir,
		"entries":   entries,
		"total":     scanned,
		"files":     filesTotal,
		"totalSize": sizeTotal,
		"truncated": truncated,
	})
}

// ---------------------------- 解压任务 ----------------------------

type zipJobManager struct {
	mu   sync.Mutex
	jobs map[string]*zipExtractJob
	// destUse 登记「哪些任务往某个目录写过」(目标目录 → 任务 ID 集合)。
	// 一个任务失败后的清理,不得删掉别的任务已经写进同一目录的产物:
	// 集合里还有别的任务,说明这个目录被共用,谁都不得整体删除它。
	// 登记发生在任务创建时(落盘之前),释放在任务结束时。
	destUse map[string]map[string]bool
	// parts 登记「正在写入」的临时文件(.part):路径 → 持有该路径的任务 ID。
	// 重试清理时,别的任务正在写的 .part 必须留着,只有无主的残留才允许删。
	parts map[string]string
	// targets 登记「已被占用的产物文件名」:绝对路径 → 持有该名字的任务 ID。
	// 并发解压到同一目录时避免两个任务算出同一个改名结果、互相覆盖。
	targets map[string]string
}

func newZipJobManager() *zipJobManager {
	return &zipJobManager{
		jobs:    map[string]*zipExtractJob{},
		destUse: map[string]map[string]bool{},
		parts:   map[string]string{},
		targets: map[string]string{},
	}
}

type zipExtractJob struct {
	mu         sync.Mutex
	ID         string
	State      string // running | done | error | canceled
	Total      int
	Done       int
	BytesTotal int64
	BytesDone  int64
	Current    string
	Err        string
	Skipped    []string
	Dest       string
	DestVPath  string
	Entries    []string    // 用户勾选的条目;空表示全选
	CreatedDir bool        // 目标子文件夹是否由本次任务创建(失败时尝试清理空目录)
	SrcAbs     string      // 归档绝对路径(重试时复用)
	Kind       archiveKind // 归档类型(重试时复用)
	Mode       string      // 同名策略(重试时复用)
	Retries    int         // 已重试次数
	cancel     context.CancelFunc
	ended      time.Time
	// OwnerKey 是创建该任务的账号隔离键(playbackUserKey)。解压任务 ID 是
	// 访问凭据:status / cancel / retry 三处都必须校验归属,别的账号拿到
	// ID 也按「不存在」处理,免得泄露任务是否存在或跨账号取消别人任务。
	OwnerKey string
}

type zipExtractStatus struct {
	ID         string   `json:"id"`
	State      string   `json:"state"`
	Total      int      `json:"total"`
	Done       int      `json:"done"`
	BytesTotal int64    `json:"bytesTotal"`
	BytesDone  int64    `json:"bytesDone"`
	Current    string   `json:"current"`
	Error      string   `json:"error,omitempty"`
	Skipped    []string `json:"skipped,omitempty"`
	Dest       string   `json:"dest"`
	Retries    int      `json:"retries"`
	MaxRetries int      `json:"maxRetries"`
}

func (j *zipExtractJob) snapshot() zipExtractStatus {
	j.mu.Lock()
	defer j.mu.Unlock()
	out := zipExtractStatus{
		ID: j.ID, State: j.State, Total: j.Total, Done: j.Done,
		BytesTotal: j.BytesTotal, BytesDone: j.BytesDone, Current: j.Current,
		Error: j.Err, Dest: j.DestVPath,
		Retries: j.Retries, MaxRetries: zipExtractMaxRetries,
	}
	if len(j.Skipped) > 0 {
		out.Skipped = append([]string(nil), j.Skipped...)
	}
	return out
}

// skipLocked 记录一条跳过原因(调用方需持有 j.mu)。
func (j *zipExtractJob) skipLocked(msg string) {
	if len(j.Skipped) < zipExtractMaxSkipped {
		j.Skipped = append(j.Skipped, msg)
	}
}

func (j *zipExtractJob) finish(state, errMsg string) {
	j.mu.Lock()
	defer j.mu.Unlock()
	if j.State == "canceled" && state != "canceled" {
		return // 用户已取消,不再覆盖状态
	}
	j.State = state
	if errMsg != "" {
		j.Err = errMsg
	}
	j.Current = ""
	j.ended = time.Now()
}

func (m *zipJobManager) add(j *zipExtractJob) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.jobs == nil {
		m.jobs = map[string]*zipExtractJob{}
	}
	m.jobs[j.ID] = j
	// 只保留最近 20 个任务,优先清理已结束的最旧任务。
	for len(m.jobs) > 20 {
		var oldest *zipExtractJob
		var oldestAt time.Time
		for _, x := range m.jobs {
			x.mu.Lock()
			finished := x.State != "running"
			at := x.ended
			x.mu.Unlock()
			if !finished {
				continue
			}
			if oldest == nil || at.Before(oldestAt) {
				oldest = x
				oldestAt = at
			}
		}
		if oldest == nil {
			break
		}
		delete(m.jobs, oldest.ID)
	}
}

func (m *zipJobManager) get(id string) *zipExtractJob {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.jobs[id]
}

// ---------------------------- 并发写入登记 ----------------------------
//
// 同一个目标目录可能被多个解压任务同时使用(同名子目录、同一批文件)。
// 下面几张登记表让并发任务互相看得见,免得一个任务的失败清理把另一个
// 任务的临时文件 / 产物删掉:
//
//	destUse —— 目标目录 → 使用该目录的任务数(>1 说明目录被多个任务共用);
//	parts   —— 正在写入的临时文件(.part):路径 → 持有该路径的任务 ID;
//	targets —— 已被占用的产物文件名:绝对路径 → 持有该名字的任务 ID。
//
// 登记都发生在真正落盘之前,清理都在锁内判断之后。

// zipPathKey 归一化路径用于登记表的键:Windows 上大小写不敏感,其余平台保持原样。
func zipPathKey(p string) string {
	p = filepath.Clean(strings.TrimSpace(p))
	if runtime.GOOS == "windows" {
		return strings.ToLower(p)
	}
	return p
}

// registerDestUse 登记「任务往该目录写过」。返回 true 表示这个目录此前
// 没有别的任务用过(只有本任务用,失败时才允许清理自己建的那个空目录)。
func (m *zipJobManager) registerDestUse(destAbs, jobID string) bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.destUse == nil {
		m.destUse = map[string]map[string]bool{}
	}
	key := zipPathKey(destAbs)
	set := m.destUse[key]
	first := len(set) == 0
	if set == nil {
		set = map[string]bool{}
		m.destUse[key] = set
	}
	set[jobID] = true
	return first
}

// releaseDestUse 注销目录占用登记(任务结束时调用)。
func (m *zipJobManager) releaseDestUse(destAbs, jobID string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	key := zipPathKey(destAbs)
	set := m.destUse[key]
	if set == nil {
		return
	}
	delete(set, jobID)
	if len(set) == 0 {
		delete(m.destUse, key)
	}
}

// otherDestUsers 判断除 selfID 外是否还有别的任务往该目录写过。
func (m *zipJobManager) otherDestUsers(destAbs, selfID string) bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	for id := range m.destUse[zipPathKey(destAbs)] {
		if id != selfID {
			return true
		}
	}
	return false
}

// claimPart 为本次写入占一个临时文件路径:若该路径正被别的任务占用,
// 返回一个带任务 ID 的独立路径,免得两个任务写同一个临时文件。
// 检查与登记在同一把锁内完成,避免两个任务同时抢到同一个路径。
func (m *zipJobManager) claimPart(base, jobID string) string {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.parts == nil {
		m.parts = map[string]string{}
	}
	key := zipPathKey(base)
	if owner, ok := m.parts[key]; ok && owner != jobID {
		alt := base + "." + jobID + ".part"
		m.parts[zipPathKey(alt)] = jobID
		return alt
	}
	m.parts[key] = jobID
	return base
}

// registerPart 登记正在写入的临时文件路径。
func (m *zipJobManager) registerPart(p, jobID string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.parts == nil {
		m.parts = map[string]string{}
	}
	m.parts[zipPathKey(p)] = jobID
}

// claimTarget 为解压产物占一个最终文件名。两个任务同时解压到同一目录时,
// 若不登记就会算出同一个 "name (1).ext",后写的那份把先写好的覆盖掉。
// 登记后,后来者会自动挑下一个名字。第二个返回值为 false 表示按「跳过」处理。
func (m *zipJobManager) claimTarget(parent, name, jobID, mode string) (string, bool) {
	ext := filepath.Ext(name)
	base := strings.TrimSuffix(name, ext)
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.targets == nil {
		m.targets = map[string]string{}
	}
	for i := 0; i < 10000; i++ {
		cand := name
		if i > 0 {
			cand = fmt.Sprintf("%s (%d)%s", base, i, ext)
		}
		full := filepath.Join(parent, cand)
		key := zipPathKey(full)
		owner, taken := m.targets[key]
		if taken && owner != jobID {
			// 别的任务正在写这个名字。
			if mode == "skip" {
				return "", false // 跳过模式:不跟人抢
			}
			if mode == "overwrite" {
				// 覆盖模式:仍写同一个名字(最终文件一定是某一方写完的完整文件)。
				m.targets[key] = jobID
				return cand, true
			}
			continue // rename:同名就换名
		}
		if _, err := os.Stat(full); err == nil {
			if mode == "skip" {
				return "", false
			}
			if mode != "overwrite" {
				continue // rename:同名就换名
			}
		}
		m.targets[key] = jobID
		return cand, true
	}
	return "", false
}

// releaseTarget 释放某个产物名的占用(写完或失败后调用)。
func (m *zipJobManager) releaseTarget(parent, name, jobID string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	key := zipPathKey(filepath.Join(parent, name))
	if owner, ok := m.targets[key]; ok && owner == jobID {
		delete(m.targets, key)
	}
}

// releaseJobTargets 释放某个任务占用的所有产物名(任务结束时调用)。
func (m *zipJobManager) releaseJobTargets(jobID string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	for k, owner := range m.targets {
		if owner == jobID {
			delete(m.targets, k)
		}
	}
}

// releasePart 注销临时文件路径(写完或失败后调用)。
func (m *zipJobManager) releasePart(p string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	delete(m.parts, zipPathKey(p))
}

// partOwner 返回正在占用该临时文件的任务 ID(空串表示无主)。
func (m *zipJobManager) partOwner(p string) string {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.parts[zipPathKey(p)]
}

// newZipJobID 生成一个不可猜的任务 ID。旧实现是自增序号("zj1"、"zj2"…),
// 拿到一个就能顺着猜出后面所有任务 ID;这里改用随机串,并在管理器内查重。
func (m *zipJobManager) newZipJobID() string {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.jobs == nil {
		m.jobs = map[string]*zipExtractJob{}
	}
	for i := 0; i < 8; i++ {
		id := "zj" + randHex(12)
		if _, exists := m.jobs[id]; !exists {
			return id
		}
	}
	return "zj" + randHex(16)
}

// zipJobOwned 确认解压任务属于当前账号。别的账号拿到 ID 一律按「不存在」
// 处理(与 uploadOwned 同一口径),避免泄露任务是否存在。
func zipJobOwned(r *http.Request, job *zipExtractJob) bool {
	if job == nil {
		return false
	}
	return job.OwnerKey == playbackUserKey(r)
}

// zipJobsMgr 懒初始化任务管理器(测试里手工构造的 Server 没有走 NewServer)。
func (s *Server) zipJobsMgr() *zipJobManager {
	if s.zipJobs == nil {
		s.zipJobs = newZipJobManager()
	}
	return s.zipJobs
}

type zipExtractReq struct {
	VPath   string   `json:"vpath"`
	Dest    string   `json:"dest"`
	Subdir  string   `json:"subdir"`
	Entries []string `json:"entries"`
	Mode    string   `json:"mode"` // rename(默认) | skip | overwrite
	// RetryOf 非空时表示对指定失败任务发起重试(复用其原始参数,其余字段忽略)。
	RetryOf string `json:"retryOf"`
}

// handleZipExtract POST /api/zip/extract
// 同步做参数与归档安全校验,通过后启动后台任务并返回任务 ID。
func (s *Server) handleZipExtract(w http.ResponseWriter, r *http.Request) {
	var req zipExtractReq
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if id := strings.TrimSpace(req.RetryOf); id != "" {
		s.retryZipExtract(w, r, id)
		return
	}
	srcLib, srcAbs, err := s.cfg.Resolve(req.VPath)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	if s.inVault(srcAbs) {
		writeErr(w, 403, "保险箱内容请通过「隐私保险箱」访问")
		return
	}
	if s.excluded(srcLib, srcAbs) {
		writeErr(w, 403, "该路径已被排除")
		return
	}
	if s.inTrash(srcAbs) {
		writeErr(w, 403, "回收站内容无法解压")
		return
	}
	info, err := os.Stat(srcAbs)
	if err != nil || info.IsDir() {
		writeErr(w, 404, "压缩包不存在")
		return
	}

	destLib, destAbs, err := s.cfg.Resolve(req.Dest)
	if err != nil {
		writeErr(w, 400, "目标目录无效: "+err.Error())
		return
	}
	if s.inVault(destAbs) {
		writeErr(w, 403, "不能直接解压到保险箱目录")
		return
	}
	if s.excluded(destLib, destAbs) {
		writeErr(w, 403, "目标目录已被排除")
		return
	}
	if s.inTrash(destAbs) {
		writeErr(w, 403, "不能解压到回收站")
		return
	}
	if destLib.ReadOnly {
		writeErr(w, 403, "目标存储库为只读")
		return
	}
	if di, err := os.Stat(destAbs); err != nil || !di.IsDir() {
		writeErr(w, 404, "目标目录不存在")
		return
	}

	destVPath := VirtualPath(destLib, destAbs)
	createdDir := false
	subAbs := ""
	if sub := strings.TrimSpace(req.Subdir); sub != "" {
		if !SafeName(sub) {
			writeErr(w, 400, "子文件夹名称无效")
			return
		}
		subAbs = filepath.Join(destAbs, sub)
		if !withinRoot(destAbs, subAbs) {
			writeErr(w, 400, "子文件夹路径无效")
			return
		}
		if si, statErr := os.Stat(subAbs); statErr == nil && !si.IsDir() {
			writeErr(w, 409, "同名文件已存在,无法创建子文件夹")
			return
		}
		destAbs = subAbs
		destVPath = VirtualPath(destLib, destAbs)
	}

	mode := strings.ToLower(strings.TrimSpace(req.Mode))
	if mode != "skip" && mode != "overwrite" {
		mode = "rename"
	}

	kind := archiveKindOf(filepath.Base(srcAbs))
	if kind == archiveNone {
		writeErr(w, 400, "不是支持的压缩格式(支持 ZIP / TAR / TAR.GZ / TGZ / GZ)")
		return
	}
	if err := validateArchive(srcAbs, kind); err != nil {
		writeErr(w, 400, "无法读取 "+archiveLabel(kind)+" 文件: "+err.Error())
		return
	}

	// ZIP 中央目录读取成本低,同步预扫描以立即返回选择 / 限额错误;
	// TAR / GZ 需要顺序解压才能统计,放到后台任务里做,避免阻塞请求。
	var skipped []string
	fileTotal := 0
	var bytesTotal int64
	if kind == archiveZip {
		walker, err := openArchive(srcAbs, kind)
		if err != nil {
			writeErr(w, 400, "无法读取 ZIP 文件: "+err.Error())
			return
		}
		res, scanErr := archivePreScan(walker, req.Entries)
		_ = walker.Close()
		if scanErr != nil {
			writeErr(w, 400, "读取 ZIP 失败: "+scanErr.Error())
			return
		}
		if len(res.Missing) > 0 {
			writeErr(w, 400, "以下条目在归档中不存在: "+strings.Join(res.Missing, "、"))
			return
		}
		if res.TooMany {
			writeErr(w, 400, "选中的条目过多,单次最多解压 20000 项")
			return
		}
		if res.Bytes > zipExtractMaxTotal {
			writeErr(w, 400, "解压后总大小超过 20 GiB 限制,请减少选择")
			return
		}
		if res.Picked == 0 {
			writeErr(w, 400, "没有可解压的条目")
			return
		}
		skipped, fileTotal, bytesTotal = res.Skipped, res.Files, res.Bytes
	}
	// 校验通过后再创建目标子文件夹,避免失败时留下空目录。
	// 用 Mkdir(而非 MkdirAll)判定「是不是本任务创建的」:目录已存在就说明
	// 别的任务(或用户)先建好了,本任务不得在失败时把它整个删掉。
	if subAbs != "" {
		if err := os.Mkdir(subAbs, 0o755); err != nil {
			if !os.IsExist(err) {
				writeErr(w, 500, "创建子文件夹失败: "+err.Error())
				return
			}
		} else {
			createdDir = true
		}
		invalidateDirCache(filepath.Dir(subAbs))
	}

	mgr := s.zipJobsMgr()
	ctx, cancel := context.WithCancel(context.Background())
	id := mgr.newZipJobID()
	job := &zipExtractJob{
		ID: id, State: "running", Total: fileTotal, BytesTotal: bytesTotal,
		Skipped: skipped, Dest: destAbs, DestVPath: destVPath, CreatedDir: createdDir,
		Entries: req.Entries, cancel: cancel,
		SrcAbs: srcAbs, Kind: kind, Mode: mode,
		OwnerKey: playbackUserKey(r),
	}
	mgr.add(job)
	// 登记目标目录占用:同目录的并发任务据此互不干扰(一个任务失败时不删别人的产物)。
	// 登记在接口层同步完成(而不是等后台 goroutine 起来),免得两个任务几乎同时启动时,
	// 双方都以为目录只有自己在用。
	if !mgr.registerDestUse(destAbs, id) {
		// 目录此前已有别的任务在写:本任务失败时不得清理这个目录。
		job.mu.Lock()
		job.CreatedDir = false
		job.mu.Unlock()
	}
	go s.runZipExtractJob(ctx, job, kind, srcAbs, destAbs, mode)
	writeJSON(w, 200, map[string]any{"id": id, "dest": destVPath, "total": fileTotal, "bytesTotal": bytesTotal, "skipped": skipped})
}

func appendSkip(list []string, msg string) []string {
	if len(list) < zipExtractMaxSkipped {
		return append(list, msg)
	}
	return list
}

// runZipExtractJob 在后台执行解压:先统计选中条目,再逐条目写 `.part` → 校验 → 改名。
func (s *Server) runZipExtractJob(ctx context.Context, job *zipExtractJob, kind archiveKind, srcAbs, destAbs, mode string) {
	mgr := s.zipJobsMgr()
	defer mgr.releaseJobTargets(job.ID)
	// 目录占用登记在任务结束时释放(放在失败清理之后执行,
	// 免得清理时看不到「还有别的任务在写这个目录」)。
	defer mgr.releaseDestUse(destAbs, job.ID)
	if err := os.MkdirAll(destAbs, 0o755); err != nil {
		job.finish("error", "创建目标目录失败: "+err.Error())
		return
	}
	defer func() {
		job.mu.Lock()
		state, created := job.State, job.CreatedDir
		job.mu.Unlock()
		if created && state != "done" {
			// 别的任务也在往同一目录写时,连目录本身都不能动。
			if mgr.otherDestUsers(destAbs, job.ID) {
				return
			}
			// 仅当目录仍为空时才移除:别的任务可能已经把产物写进来了,
			// 这种情况绝不能把人家的文件一起删掉。
			if err := os.Remove(destAbs); err != nil && !os.IsExist(err) {
				log.Printf("解压失败后清理空目录 %s 失败: %v", destAbs, err)
			} else if err == nil {
				invalidateDirCache(filepath.Dir(destAbs))
			}
		}
	}()

	// 第一遍:统计选中条目与总大小。ZIP 已在接口里同步扫描过,这里跳过。
	job.mu.Lock()
	needScan := job.Total == 0 && job.BytesTotal == 0
	entries := append([]string(nil), job.Entries...)
	job.mu.Unlock()
	if needScan {
		w, err := openArchive(srcAbs, kind)
		if err != nil {
			job.finish("error", "无法读取归档: "+err.Error())
			return
		}
		res, scanErr := archivePreScan(w, entries)
		_ = w.Close()
		if scanErr != nil {
			job.finish("error", "读取归档失败: "+scanErr.Error())
			return
		}
		if len(res.Missing) > 0 {
			job.finish("error", "以下条目在归档中不存在: "+strings.Join(res.Missing, "、"))
			return
		}
		if res.TooMany {
			job.finish("error", "选中的条目过多,单次最多解压 20000 项")
			return
		}
		if res.Bytes > zipExtractMaxTotal {
			job.finish("error", "解压后总大小超过 20 GiB 限制,请减少选择")
			return
		}
		if res.Picked == 0 {
			job.finish("error", "没有可解压的条目")
			return
		}
		job.mu.Lock()
		job.Total = res.Files
		job.BytesTotal = res.Bytes
		job.mu.Unlock()
	}

	w, err := openArchive(srcAbs, kind)
	if err != nil {
		job.finish("error", "无法读取归档: "+err.Error())
		return
	}
	defer w.Close()
	buf := make([]byte, 256*1024)
	walkErr := w.Walk(ctx, func(e archiveEntry, r io.Reader) error {
		clean, ok := zipEntryPath(e.Name)
		if !ok {
			return nil // 入口已过滤,防御性跳过
		}
		if !zipEntrySelected(clean, entries) {
			return nil
		}
		if e.Encrypt || e.Symlink || e.Unsup || (!e.IsDir && !e.Regular) {
			job.mu.Lock()
			job.skipLocked(clean + "(不安全的条目类型)")
			job.mu.Unlock()
			return nil
		}
		target := filepath.Join(destAbs, filepath.FromSlash(clean))
		if !withinRoot(destAbs, target) {
			job.mu.Lock()
			job.skipLocked(clean + "(越权路径)")
			job.mu.Unlock()
			return nil
		}
		if e.IsDir {
			if err := os.MkdirAll(target, 0o755); err != nil {
				job.mu.Lock()
				job.skipLocked(clean + "(创建目录失败)")
				job.mu.Unlock()
			} else {
				invalidateDirCache(filepath.Dir(target))
			}
			return nil
		}
		if err := s.extractOne(ctx, job, r, target, mode, buf); err != nil {
			if errors.Is(err, context.Canceled) {
				return context.Canceled
			}
			job.mu.Lock()
			job.skipLocked(clean + "(" + err.Error() + ")")
			job.mu.Unlock()
		}
		return nil
	})
	if ctx.Err() != nil || errors.Is(walkErr, context.Canceled) {
		job.finish("canceled", "")
		return
	}
	if walkErr != nil {
		job.finish("error", walkErr.Error())
		return
	}
	job.finish("done", "")
	s.indexUpdate(IndexChange{Add: job.DestVPath})
}

// extractOne 解压单个文件:同名策略处理 → 写临时 .part → 原子改名。
// 并发安全:产物名与临时文件名都先在管理器里登记,两个任务同时解压到同一
// 目录时不会算出同一个名字、互相覆盖,也不会写坏对方写到一半的临时文件。
func (s *Server) extractOne(ctx context.Context, job *zipExtractJob, src io.Reader, target, mode string, buf []byte) error {
	parent := filepath.Dir(target)
	if err := os.MkdirAll(parent, 0o755); err != nil {
		return err
	}
	mgr := s.zipJobsMgr()
	name := filepath.Base(target)
	cand, ok := mgr.claimTarget(parent, name, job.ID, mode)
	if !ok {
		return errors.New("同名文件已存在,已跳过")
	}
	target = filepath.Join(parent, cand)

	part := mgr.claimPart(target+".part", job.ID)
	defer mgr.releasePart(part)
	_ = os.Remove(part) // 清理上次遗留
	dst, err := os.OpenFile(part, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o644)
	if err != nil {
		return err
	}
	success := false
	defer func() {
		_ = dst.Close()
		if !success {
			_ = os.Remove(part)
		}
		mgr.releaseTarget(parent, cand, job.ID)
	}()

	job.mu.Lock()
	job.Current = filepath.Base(target)
	job.mu.Unlock()

	for {
		if ctx.Err() != nil {
			return context.Canceled
		}
		n, rerr := src.Read(buf)
		if n > 0 {
			job.mu.Lock()
			if job.BytesDone+int64(n) > zipExtractMaxTotal {
				job.mu.Unlock()
				return errors.New("解压总大小超过 20 GiB 限制")
			}
			job.BytesDone += int64(n)
			job.mu.Unlock()
			if _, werr := dst.Write(buf[:n]); werr != nil {
				return werr
			}
		}
		if rerr == io.EOF {
			break
		}
		if rerr != nil {
			return rerr
		}
	}
	if err := dst.Close(); err != nil {
		return err
	}
	if err := os.Rename(part, target); err != nil {
		return err
	}
	success = true
	invalidateDirCache(parent)
	job.mu.Lock()
	job.Done++
	job.mu.Unlock()
	return nil
}

// handleZipExtractStatus GET /api/zip/extract/status?id=zj...
func (s *Server) handleZipExtractStatus(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	job := s.zipJobsMgr().get(id)
	if job == nil || !zipJobOwned(r, job) {
		writeErr(w, 404, "任务不存在")
		return
	}
	writeJSON(w, 200, job.snapshot())
}

// handleZipExtractCancel POST /api/zip/extract/cancel {id}
func (s *Server) handleZipExtractCancel(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID string `json:"id"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	job := s.zipJobsMgr().get(strings.TrimSpace(req.ID))
	if job == nil || !zipJobOwned(r, job) {
		writeErr(w, 404, "任务不存在")
		return
	}
	job.mu.Lock()
	if job.cancel != nil {
		job.cancel()
	}
	if job.State == "running" {
		job.State = "canceled"
	}
	job.mu.Unlock()
	writeJSON(w, 200, map[string]any{"ok": true})
}

// retryZipExtract 对失败的解压任务发起重试:复用其原始参数,重试前清理残留的
// .part 文件 / 临时子目录,并在同一任务对象上累加 Retries。最多 zipExtractMaxRetries 次。
//
// 三道防线:
//  1. 归属校验——任务 ID 只是创建者本人的凭据,别的账号拿到也按不存在处理;
//  2. 状态 / 重试上限校验——沿用旧口径;
//  3. 目标目录复核——库被停用 / 路径被移走 / 目标进了回收站或排除区时,
//     一律拒绝重试,并且不清理、不写入(免得清掉别的目录)。
func (s *Server) retryZipExtract(w http.ResponseWriter, r *http.Request, id string) {
	mgr := s.zipJobsMgr()
	job := mgr.get(id)
	if job == nil || !zipJobOwned(r, job) {
		writeErr(w, 404, "任务不存在")
		return
	}

	job.mu.Lock()
	if job.State == "running" {
		job.mu.Unlock()
		writeErr(w, 409, "任务仍在进行中,无法重试")
		return
	}
	if job.State != "error" {
		job.mu.Unlock()
		writeErr(w, 409, "只有失败的任务才能重试")
		return
	}
	if job.Retries >= zipExtractMaxRetries {
		job.mu.Unlock()
		writeErr(w, 400, "该任务重试次数已达上限(最多 3 次),请重新发起解压")
		return
	}
	srcAbs, kind, mode := job.SrcAbs, job.Kind, job.Mode
	created := job.CreatedDir

	// 复核目标目录:只有确认它仍落在某个可用存储库的库根内,才允许清理与写入。
	// 复核在锁内完成,免得两个并发重试请求同时通过检查。
	safeDest, ok := s.zipExtractDestCheck(job.DestVPath, job.Dest)
	if !ok {
		job.mu.Unlock()
		writeErr(w, 409, "任务目标目录已不可用,请重新发起解压")
		return
	}

	job.Retries++
	job.State = "running"
	job.Done = 0
	job.BytesDone = 0
	job.Current = ""
	job.Err = ""
	job.Skipped = nil
	job.ended = time.Time{}
	ctx, cancel := context.WithCancel(context.Background())
	job.cancel = cancel
	retries := job.Retries
	job.mu.Unlock()

	// 清理上一次失败留下的 .part / 临时目录,保证重试从干净状态开始。
	s.cleanupExtractResidue(safeDest, created, job.ID)

	// 重试同样要登记目录占用:重试期间若有别的任务写同一目录,
	// 双方都得知道「这个目录不止我一个人在用」。
	mgr.registerDestUse(safeDest, job.ID)

	go s.runZipExtractJob(ctx, job, kind, srcAbs, safeDest, mode)
	writeJSON(w, 200, map[string]any{"id": job.ID, "state": "running", "retries": retries})
}

// zipExtractDestCheck 重试前复核任务的目标目录:
// 存储库仍在且启用、虚拟路径仍解析到任务记录里的那个绝对路径、
// 目标没进回收站 / 保险箱 / 排除区。返回复核后的绝对路径;
// 第二个返回值为 false 时表示目标已不可用,调用方不得清理或写入。
func (s *Server) zipExtractDestCheck(vpath, recordedAbs string) (string, bool) {
	vpath = strings.TrimSpace(vpath)
	recordedAbs = strings.TrimSpace(recordedAbs)
	if vpath == "" || recordedAbs == "" {
		return "", false
	}
	lib, abs, err := s.cfg.Resolve(vpath)
	if err != nil || lib == nil || !lib.Enabled || lib.ReadOnly {
		return "", false
	}
	// 路径必须仍指向任务记录里的同一目录,防止库被换路径后写到别处。
	if !strings.EqualFold(filepath.Clean(abs), filepath.Clean(recordedAbs)) {
		return "", false
	}
	if !withinRoot(lib.Path, abs) {
		return "", false
	}
	if s.inVault(abs) || s.inTrash(abs) || s.excluded(lib, abs) {
		return "", false
	}
	return abs, true
}

// cleanupExtractResidue 清理失败解压任务残留的临时产物。
// selfID 是发起清理的任务 ID:清理只针对本任务的产物,不得动别的任务的东西。
//
// createdDir=true 时目标子目录由任务创建,整体删除后重试会重新建;
// 但只要还有别的任务往同一目录写过,就不能整体删除(会连人家的产物一起删),
// 只能删掉「无主且不在途」的 .part 残留。
func (s *Server) cleanupExtractResidue(destAbs string, createdDir bool, selfID string) {
	if strings.TrimSpace(destAbs) == "" {
		return
	}
	mgr := s.zipJobsMgr()
	shared := mgr.otherDestUsers(destAbs, selfID)
	if createdDir && !shared {
		if err := os.RemoveAll(destAbs); err != nil {
			log.Printf("解压重试清理临时目录 %s 失败: %v", destAbs, err)
		} else {
			invalidateDirCache(filepath.Dir(destAbs))
		}
		return
	}
	// 目录与别的任务共用(或不是本任务创建的):只删无主、也不在途的 .part。
	err := filepath.Walk(destAbs, func(p string, info os.FileInfo, walkErr error) error {
		if walkErr != nil || info == nil || info.IsDir() {
			return nil
		}
		if !strings.HasSuffix(strings.ToLower(info.Name()), ".part") {
			return nil
		}
		if owner := mgr.partOwner(p); owner != "" {
			return nil // 别的任务正在写这个临时文件,不能删
		}
		_ = os.Remove(p)
		return nil
	})
	if err != nil {
		log.Printf("解压重试清理 .part 失败: %v", err)
	}
}

// zipEntrySize 把未压缩大小安全转换为 int64(损坏的头部不会变成负数)。
func zipEntrySize(f *zip.File) int64 {
	if f.UncompressedSize64 > uint64(1<<62) {
		return 1 << 62
	}
	return int64(f.UncompressedSize64)
}

// zipEntryCompressed 把压缩后大小安全转换为 int64;异常时为 -1。
func zipEntryCompressed(f *zip.File) int64 {
	if f.CompressedSize64 > uint64(1<<62) {
		return -1
	}
	return int64(f.CompressedSize64)
}

func maxInt64(a, b int64) int64 {
	if a > b {
		return a
	}
	return b
}
