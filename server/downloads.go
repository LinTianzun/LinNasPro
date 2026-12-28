package main

import (
	"archive/zip"
	"encoding/json"
	"errors"
	"io"
	"io/fs"
	"log"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  下载任务(Phase 3):文件夹 / 多选打包下载改为服务端先生成临时 zip
//  (带进度、可取消),完成后用 http.ServeContent 下发(支持 Range 断点续传)。
//  单文件下载仍委托浏览器原生传输,仅在中心登记任务用于可见性 / 历史 / 重试。
//
//  临时 zip 落在 DataDir/transfers/<taskId>.zip,保留至任务 remove 或 24h TTL。
// ============================================================

const transfersDirName = "transfers"

// errZipCanceled 是 zip 生成被取消的哨兵错误。
var errZipCanceled = errors.New("已取消")

// dlItem 是一个待打包条目(与 zip.go 的 handleZip 解析逻辑一致)。
type dlItem struct {
	lib  *Library
	abs  string
	base string
}

// zipGenJob 是一个正在生成的打包任务。cancel 由任务中心的 cancel 钩子关闭,
// 生成循环每写完一个条目检查一次,收到信号即中止并删除半成品。
type zipGenJob struct {
	cancel     chan struct{}
	cancelOnce sync.Once
}

type downloadManager struct {
	mu   sync.Mutex
	jobs map[string]*zipGenJob // taskID -> job(仅生成中的任务)
	dir  string                // DataDir/transfers
}

func newDownloadManager(dataDir string) *downloadManager {
	return &downloadManager{
		jobs: map[string]*zipGenJob{},
		dir:  filepath.Join(dataDir, transfersDirName),
	}
}

// zipPath 返回某任务对应的临时 zip 绝对路径。
func (dm *downloadManager) zipPath(taskID string) string {
	return filepath.Join(dm.dir, taskID+".zip")
}

// ---- HTTP handlers ----

// handleDownloadZip POST /api/downloads/zip  body: {"vpaths":[...],"name":"xxx.zip"}
// 创建 kind=download 任务并后台生成临时 zip,完成后 meta.url 指向 /api/downloads/file?id=。
func (s *Server) handleDownloadZip(w http.ResponseWriter, r *http.Request) {
	var req struct {
		VPaths []string `json:"vpaths"`
		Name   string   `json:"name"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	var vpaths []string
	for _, raw := range req.VPaths {
		for _, v := range strings.Split(raw, ",") {
			if v = strings.TrimSpace(v); v != "" {
				vpaths = append(vpaths, v)
			}
		}
	}
	if len(vpaths) == 0 {
		writeErr(w, 400, "未选择要下载的条目")
		return
	}
	name := strings.TrimSpace(req.Name)
	if name == "" {
		name = "下载"
	}
	if !strings.HasSuffix(strings.ToLower(name), ".zip") {
		name += ".zip"
	}
	owner := playbackUserKey(r)

	// 预校验条目(存在 / 未被排除 / 不在保险箱 / 回收站),避免排队后才发现无效。
	items, err := s.resolveDownloadItems(vpaths)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}

	meta, _ := json.Marshal(map[string]any{"name": name, "kind": "zip"})
	tk := s.tasks.add(owner, &Task{
		Kind:   TaskKindDownload,
		State:  TaskPending,
		Title:  name,
		Origin: taskOrigin(r),
		Meta:   meta,
	})
	if tk == nil {
		writeErr(w, 500, "创建下载任务失败")
		return
	}
	// 后台生成(每个任务一个协程;逐条目检查 cancel,大文件读写自然让出 CPU)。
	s.startZipGen(tk.ID, owner, name, items)
	writeJSON(w, http.StatusOK, map[string]string{"taskId": tk.ID})
}

// resolveDownloadItems 把 vpaths 解析成可打包条目(校验 + 同名去重),供生成器使用。
func (s *Server) resolveDownloadItems(vpaths []string) ([]dlItem, error) {
	var items []dlItem
	used := map[string]bool{}
	for _, vp := range vpaths {
		lib, abs, err := s.cfg.Resolve(vp)
		if err != nil {
			return nil, err
		}
		if s.inVault(abs) {
			return nil, errors.New("保险箱内容请通过「隐私保险箱」访问")
		}
		if s.excluded(lib, abs) {
			return nil, errors.New("该路径已被排除")
		}
		if s.inTrash(abs) {
			return nil, errors.New("回收站内容无法打包下载")
		}
		if hasForeignSystemSegment(abs) {
			return nil, errors.New("该目录由 LinNasProMax 管理，已忽略")
		}
		if _, err := os.Stat(abs); err != nil {
			return nil, errors.New("条目不存在: " + BaseVirtual(vp))
		}
		base := BaseVirtual(vp)
		if base == "" || strings.EqualFold(base, lib.ID) {
			base = lib.Name
		}
		uniq := base
		for i := 1; used[uniq]; i++ {
			ext := filepath.Ext(base)
			stem := strings.TrimSuffix(base, ext)
			uniq = stem + " (" + itoa(i) + ")" + ext
		}
		used[uniq] = true
		items = append(items, dlItem{lib: lib, abs: abs, base: uniq})
	}
	return items, nil
}

// zipGenGate 限制同时进行的 zip 生成协程数:打包是 CPU/磁盘密集,
// 无上限会让「连点打包」把机器拖垮。满时新任务直接失败,提示稍后再试。
var zipGenGate = make(chan struct{}, 4)

// startZipGen 启动一个后台协程生成临时 zip,逐条目更新进度并检查取消。
func (s *Server) startZipGen(taskID, owner, name string, items []dlItem) {
	select {
	case zipGenGate <- struct{}{}:
	default:
		s.tasks.setState(owner, taskID, TaskFailed, "打包任务过多,请稍后再试")
		return
	}
	job := &zipGenJob{cancel: make(chan struct{})}
	s.downloads.mu.Lock()
	s.downloads.jobs[taskID] = job
	s.downloads.mu.Unlock()

	go func() {
		// 闸门必须由真正执行打包的协程持有并释放;放在 startZipGen 里 defer
		// 会在函数返回时立刻释放,并发上限形同虚设。
		defer func() { <-zipGenGate }()
		defer func() {
			s.downloads.mu.Lock()
			delete(s.downloads.jobs, taskID)
			s.downloads.mu.Unlock()
		}()
		s.runZipGen(job, taskID, owner, name, items)
	}()
}

// runZipGen 执行打包:先统计总字节回填 TotalBytes,再逐条目写入并更新进度。
func (s *Server) runZipGen(job *zipGenJob, taskID, owner, name string, items []dlItem) {
	if err := os.MkdirAll(s.downloads.dir, 0o755); err != nil {
		s.tasks.setState(owner, taskID, TaskFailed, "准备下载目录失败: "+err.Error())
		return
	}
	s.tasks.setState(owner, taskID, TaskRunning, "")

	// 前置统计总字节(目录递归),用于进度百分比。
	vaultDir := s.vaultDir()
	var total int64
	for _, it := range items {
		total += s.sizeOfTree(it.abs, vaultDir, it.lib)
	}
	s.tasks.updateTotal(owner, taskID, total)

	dstPath := s.downloads.zipPath(taskID)
	dst, err := os.Create(dstPath)
	if err != nil {
		s.tasks.setState(owner, taskID, TaskFailed, "创建临时文件失败: "+err.Error())
		return
	}
	zw := zip.NewWriter(dst)
	var done int64
	var entries int
	var genErr error
	for _, it := range items {
		if s.zipGenCanceled(job) {
			genErr = errZipCanceled
			break
		}
		info, serr := os.Stat(it.abs)
		if serr != nil {
			continue
		}
		if info.IsDir() {
			cnt, derr := s.zipDirTo(zw, it.lib, vaultDir, it.abs, it.base, job, &done)
			if derr != nil {
				genErr = derr
				break
			}
			entries += cnt
			s.tasks.updateProgress(owner, taskID, done)
			continue
		}
		if s.zipGenCanceled(job) {
			genErr = errZipCanceled
			break
		}
		if _, aerr := addZipFileCounted(zw, it.abs, it.base, info, &done); aerr != nil {
			genErr = aerr
			break
		}
		entries++
		s.tasks.updateProgress(owner, taskID, done)
	}
	if genErr == nil {
		genErr = zw.Close()
	} else {
		_ = zw.Close()
	}
	_ = dst.Close()

	if genErr != nil {
		_ = os.Remove(dstPath) // 半成品不保留
		if errors.Is(genErr, errZipCanceled) {
			s.tasks.setState(owner, taskID, TaskCanceled, "")
			return
		}
		s.tasks.setState(owner, taskID, TaskFailed, "打包失败: "+genErr.Error())
		return
	}
	// 计算 zip 的 SHA-256 以支持完整性 / 来源校验;文件大小一并记录。
	digest, zipSize, hashErr := fileSHA256(dstPath)
	if hashErr != nil {
		_ = os.Remove(dstPath)
		s.tasks.setState(owner, taskID, TaskFailed, "计算 sha256 失败: "+hashErr.Error())
		return
	}
	// 打包后完整性校验(默认开启):重新打开 zip 逐条目读 CRC 并核对条目数,失败则清理产物。
	entryCount := entries
	if zipPostPackVerify {
		vres, verr := verifyZipArchive(dstPath, entries)
		if verr != nil {
			_ = os.Remove(dstPath)
			s.tasks.setState(owner, taskID, TaskFailed, "打包校验失败: "+verr.Error())
			return
		}
		entryCount = vres.Entries
	}
	// 完成:meta.url 指向 Range 下发端点;另记录 sha256 / 条目数 / 解压总字节 / zip 大小。
	meta, _ := json.Marshal(map[string]any{
		"name":    name,
		"kind":    "zip",
		"url":     "/api/downloads/file?id=" + taskID,
		"sha256":  digest,
		"entries": entryCount,
		"bytes":   done,
		"size":    zipSize,
	})
	s.tasks.setMeta(owner, taskID, meta)
	s.tasks.setState(owner, taskID, TaskDone, "")
}

// zipGenCanceled 报告该生成任务是否被请求取消。
func (s *Server) zipGenCanceled(job *zipGenJob) bool {
	select {
	case <-job.cancel:
		return true
	default:
		return false
	}
}

// zipDirTo 递归打包目录,累加已完成字节并周期检查取消。返回写入条目数。
func (s *Server) zipDirTo(zw *zip.Writer, lib *Library, vaultDir, abs, zipName string, job *zipGenJob, done *int64) (int, error) {
	root := abs
	count := 0
	err := filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil
		}
		if s.zipGenCanceled(job) {
			return errZipCanceled
		}
		if p == root {
			return nil
		}
		dec := indexWalkDecision(s.cfg, lib, vaultDir, p, d)
		if dec.skipSubtree {
			return fs.SkipDir
		}
		if dec.skip {
			return nil
		}
		rel, relErr := filepath.Rel(root, p)
		if relErr != nil {
			return nil
		}
		name := path.Join(zipName, zipSlash(rel))
		info, ierr := d.Info()
		if ierr != nil {
			return nil
		}
		if d.IsDir() {
			hdr, herr := zip.FileInfoHeader(info)
			if herr != nil {
				return nil
			}
			hdr.Name = name + "/"
			hdr.Method = zip.Store
			_, _ = zw.CreateHeader(hdr)
			count++
			return nil
		}
		if _, aerr := addZipFileCounted(zw, p, name, info, done); aerr != nil {
			log.Printf("打包文件 %s 出错: %v", p, aerr)
			return nil
		}
		count++
		return nil
	})
	return count, err
}

// sizeOfTree 递归统计一个条目(文件或目录)的总字节,跳过 vault / 排除 / 回收站 / .part。
func (s *Server) sizeOfTree(abs, vaultDir string, lib *Library) int64 {
	info, err := os.Stat(abs)
	if err != nil {
		return 0
	}
	if !info.IsDir() {
		return info.Size()
	}
	var total int64
	root := abs
	_ = filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil
		}
		if p == root {
			return nil
		}
		dec := indexWalkDecision(s.cfg, lib, vaultDir, p, d)
		if dec.skipSubtree {
			return fs.SkipDir
		}
		if dec.skip {
			return nil
		}
		if !d.IsDir() {
			if i, ierr := d.Info(); ierr == nil {
				total += i.Size()
			}
		}
		return nil
	})
	return total
}

// addZipFileCounted 把单个文件写入 zip 并累加已完成字节。已压缩格式用 Store,其余 Deflate。
func addZipFileCounted(zw *zip.Writer, abs, zipName string, info os.FileInfo, done *int64) (int64, error) {
	f, err := os.Open(abs)
	if err != nil {
		return 0, err
	}
	defer f.Close()
	hdr, err := zip.FileInfoHeader(info)
	if err != nil {
		return 0, err
	}
	hdr.Name = zipName
	if zipStoreExt(strings.ToLower(filepath.Ext(abs))) {
		hdr.Method = zip.Store
	} else {
		hdr.Method = zip.Deflate
	}
	dst, err := zw.CreateHeader(hdr)
	if err != nil {
		return 0, err
	}
	n, err := io.Copy(dst, f)
	*done += n
	return n, err
}

// handleDownloadFile GET /api/downloads/file?id=<taskId>
// 用 http.ServeContent 下发生成的 zip(Accept-Ranges,浏览器可暂停续传)。
func (s *Server) handleDownloadFile(w http.ResponseWriter, r *http.Request) {
	owner := playbackUserKey(r)
	id := r.URL.Query().Get("id")
	tk := s.tasks.get(owner, id)
	if tk == nil {
		writeErr(w, http.StatusNotFound, "下载任务不存在")
		return
	}
	if tk.State != TaskDone {
		writeErr(w, http.StatusConflict, "任务尚未完成,无法下载")
		return
	}
	p := s.downloads.zipPath(id)
	f, err := os.Open(p)
	if err != nil {
		writeErr(w, http.StatusNotFound, "打包文件已过期或不存在")
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取打包文件失败")
		return
	}
	name := tk.Title
	if !strings.HasSuffix(strings.ToLower(name), ".zip") {
		name += ".zip"
	}
	w.Header().Set("Content-Type", "application/zip")
	w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+urlPathEscape(name))
	w.Header().Set("Cache-Control", "no-store")
	if !skipThrottle(r.Context()) {
		release, gerr := s.acquireTransfer(r.Context(), true)
		if gerr != nil {
			return
		}
		defer release()
	}
	http.ServeContent(s.wrapDownload(w, r), r, name, st.ModTime(), f)
}

// handleDownloadRaw POST /api/downloads/raw  body: {"vpath":"..."}
// 单文件下载:仅在中心登记任务(浏览器原生传输,进度不可观测),立即置 done,
// meta.url 为原始下载地址,供历史 / 重试。
func (s *Server) handleDownloadRaw(w http.ResponseWriter, r *http.Request) {
	var req struct {
		VPath string `json:"vpath"`
		Name  string `json:"name"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	vp := strings.TrimSpace(req.VPath)
	if !validPlaybackPath(vp) {
		writeErr(w, 400, "路径不合法")
		return
	}
	lib, abs, err := s.cfg.Resolve(vp)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	if s.inVault(abs) || s.inTrash(abs) || s.excluded(lib, abs) {
		writeErr(w, 403, "该路径不可下载")
		return
	}
	info, err := os.Stat(abs)
	if err != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	name := strings.TrimSpace(req.Name)
	if name == "" {
		name = BaseVirtual(vp)
	}
	owner := playbackUserKey(r)
	meta, _ := json.Marshal(map[string]any{
		"name":  name,
		"kind":  "raw",
		"vpath": vp,
		"url":   "/api/raw?vpath=" + urlPathEscape(vp),
	})
	tk := s.tasks.add(owner, &Task{
		Kind:       TaskKindDownload,
		State:      TaskDone, // 单文件委托浏览器,登记即视为已发起,乐观置 done
		Title:      name,
		TotalBytes: info.Size(),
		DoneBytes:  info.Size(),
		Origin:     taskOrigin(r),
		Meta:       meta,
	})
	if tk == nil {
		writeErr(w, 500, "登记下载任务失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"taskId": tk.ID})
}

// cleanupTransfers 清理 DataDir/transfers 下超过 TTL 的临时 zip(挂到 housekeeping)。
func (s *Server) cleanupTransfers(ttl time.Duration) int {
	if s.downloads == nil {
		return 0
	}
	entries, err := os.ReadDir(s.downloads.dir)
	if err != nil {
		return 0
	}
	cutoff := time.Now().Add(-ttl)
	removed := 0
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(strings.ToLower(e.Name()), ".zip") {
			continue
		}
		info, ierr := e.Info()
		if ierr != nil || info.ModTime().After(cutoff) {
			continue
		}
		if err := os.Remove(filepath.Join(s.downloads.dir, e.Name())); err == nil {
			removed++
		}
	}
	return removed
}

// beforeDownloadCancel 关闭生成任务的 cancel 通道,使生成循环尽快中止。
func (s *Server) beforeDownloadCancel(taskID string) {
	s.downloads.mu.Lock()
	job, ok := s.downloads.jobs[taskID]
	s.downloads.mu.Unlock()
	if ok {
		job.cancelOnce.Do(func() { close(job.cancel) })
	}
}

// registerDownloadTaskHooks 把 download 任务的 cancel 副作用接到 zip 生成协程上。
// 由 NewServer 调用,保持 tasks.go 通用、无 kind 依赖。
func registerDownloadTaskHooks(s *Server) {
	s.taskHooks[TaskKindDownload] = func(t *Task, action string) bool {
		if t == nil {
			return true
		}
		switch action {
		case "cancel":
			// 生成中的 zip 任务:关闭 cancel 通道,生成循环中止并删半成品。
			s.beforeDownloadCancel(t.ID)
		case "pause", "resume":
			// 打包生成不支持暂停(短时任务);单文件任务已是终态。放行,由
			// handler 的状态机决定是否可暂停(生成中 running 不可暂停)。
		}
		return true
	}
}
