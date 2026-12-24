package main

import (
	"archive/zip"
	"fmt"
	"io"
	"io/fs"
	"log"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"strings"
	"time"
)

// ============================================================
//  保险箱内的文件操作:重命名 / 移动 / 复制 / 详情 / 打包下载
//
//  所有接口都以「显示路径」(相对保险箱根、不含 .lvault)为输入,
//  内部再经 vaultLookup 解析到真实磁盘容器;写操作一律用 v2 的
//  token 文件名 + 加密显示名,绝不泄露明文。
// ============================================================

// vaultEntryRel 返回某个磁盘条目的逻辑路径(目录返回其自身;文件按容器 header / 磁盘名
// 取显示名),用于移动 / 重命名后把系列里的旧路径改写到新位置。
func (s *Server) vaultEntryRel(mk []byte, abs string) string {
	info, err := os.Lstat(abs)
	if err != nil {
		return ""
	}
	if info.IsDir() {
		return s.vaultDirRel(abs)
	}
	dir := filepath.Dir(abs)
	name := ""
	if isEncryptedContainer(abs) {
		if d, _, derr := vaultContainerDisplay(mk, abs); derr == nil {
			name = d
		}
	}
	if name == "" {
		name = vaultDisplayName(filepath.Base(abs))
	}
	return joinRel(s.vaultDirRel(dir), name)
}

// rewriteSeriesAfterMove 尽力把当前用户的系列路径从 oldRel 前缀改写到 newRel 前缀。
// 任何失败只记日志,绝不影响移动 / 重命名主操作;系列功能未初始化时直接跳过。
func (s *Server) rewriteSeriesAfterMove(r *http.Request, oldRel, newRel string) {
	user := strings.TrimSpace(r.Header.Get("X-Series-User"))
	if user == "" {
		user = currentUserName(r)
	}
	s.rewriteSeriesAfterMoveFor(user, oldRel, newRel)
}

// rewriteSeriesAfterMoveFor 按显式用户名改写系列路径(异步 worker 用,无 *http.Request)。
func (s *Server) rewriteSeriesAfterMoveFor(user, oldRel, newRel string) {
	if s.vaultSeries == nil {
		return
	}
	oldRel = seriesPathForm(oldRel)
	newRel = seriesPathForm(newRel)
	if oldRel == "" || newRel == "" || oldRel == newRel {
		return
	}
	if user == "" {
		return
	}
	if _, err := s.vaultSeries.rewritePaths(user, oldRel, newRel); err != nil {
		log.Printf("保险箱系列路径跟随失败(%s -> %s): %v", oldRel, newRel, err)
	}
}

// rewriteVaultNameInPlace 只改写容器 header 里的显示名,数据区原样保留。
// 返回 false 表示该容器头部区放不下新显示名(例如旧版 512 字节头部区遇上
// 长中文名),需要整文件重写。
func rewriteVaultNameInPlace(mk []byte, abs, display string) (bool, error) {
	f, err := os.OpenFile(abs, os.O_RDWR, 0)
	if err != nil {
		return false, err
	}
	defer func() { _ = f.Close() }()
	h, dataStart, err := readLvaultHeader(f)
	if err != nil {
		return false, err
	}
	enc, nonce, serr := sealVaultName(mk, display)
	if serr != nil {
		return true, serr
	}
	h.Name = enc
	h.NameNonce = nonce
	// 新名字放不进原头部区时退回整文件重写,绝不能用更大的预留区覆盖密文。
	if ferr := lvaultHeaderFits(h, dataStart); ferr != nil {
		return false, nil
	}
	if n, werr := writeLvaultHeaderFixed(f, h, dataStart); werr != nil {
		return true, werr
	} else if n != dataStart {
		return true, io.ErrShortWrite
	}
	// 新文件名已写进 header:落盘后再返回,避免断电/崩溃后磁盘仍是旧 header
	// 而目录项已经改成新 token 名,重新扫描时显示名对不上路径。
	if serr := f.Sync(); serr != nil {
		return true, serr
	}
	return true, nil
}

// rewriteVaultFileAs 解密源容器到 destDir 下、以 display 为显示名的新容器,然后删除源。
// 用在旧容器无法原地改 header 的罕见情况。
func (s *Server) rewriteVaultFileAs(mk []byte, srcAbs, destDir, display string) (string, error) {
	ef, err := openEncryptedFile(srcAbs, mk)
	if err != nil {
		return "", err
	}
	dst := s.vaultFilePath(mk, destDir, display)
	tmp := dst + ".part"
	_, werr := writeEncryptedStreamNamed(tmp, io.NewSectionReader(ef, 0, ef.PlainSize()), mk, display)
	cerr := ef.Close()
	if werr != nil || cerr != nil {
		_ = os.Remove(tmp)
		if werr != nil {
			return "", werr
		}
		return "", cerr
	}
	if err := os.Rename(tmp, dst); err != nil {
		_ = os.Remove(tmp)
		return "", err
	}
	_ = os.Remove(srcAbs)
	return dst, nil
}

// vaultRenameFile 把单个文件改成新显示名(容器可能换磁盘名)。
func (s *Server) vaultRenameFile(mk []byte, abs, display string, encrypted bool) (string, error) {
	parent := filepath.Dir(abs)
	if !encrypted {
		dst := filepath.Join(parent, display)
		if filepath.Clean(dst) == filepath.Clean(abs) {
			return abs, nil
		}
		return dst, os.Rename(abs, dst)
	}
	dst := s.vaultFilePath(mk, parent, display)
	if filepath.Clean(dst) != filepath.Clean(abs) {
		// 先改磁盘名再改容器头里的显示名:改磁盘名可能因文件被占用失败,
		// 反过来先改 header 会留下「新显示名 + 旧 token 磁盘名」的不可达文件。
		if err := renameVaultDirWithRetry(abs, dst, 4, 120*time.Millisecond); err != nil {
			return "", err
		}
		if ok, rerr := rewriteVaultNameInPlace(mk, dst, display); rerr != nil || !ok {
			_ = renameVaultDirWithRetry(dst, abs, 3, 80*time.Millisecond)
			if rerr != nil {
				return "", rerr
			}
			return "", os.ErrInvalid
		}
		return dst, nil
	}
	if _, err := rewriteVaultNameInPlace(mk, abs, display); err != nil {
		return "", err
	}
	return abs, nil
}

// vaultRekeyTree 在目录被改名/移动后,按新路径重算其中每个容器的磁盘名。
// 旧容器会顺带写入加密显示名,避免改名后显示成 token。
func (s *Server) vaultRekeyTree(mk []byte, rootAbs string) error {
	if _, err := os.Stat(rootAbs); err != nil {
		return nil
	}
	var firstErr error
	_ = filepath.WalkDir(rootAbs, func(p string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() {
			return nil
		}
		if !isEncryptedContainer(p) {
			return nil
		}
		disp, h, derr := vaultContainerDisplay(mk, p)
		if derr != nil || disp == "" {
			return nil
		}
		if h.Name == "" || h.NameNonce == "" {
			// 旧 v1 容器:先把显示名加密写进 header,否则改名后会显示成 token。
			if ok, rerr := rewriteVaultNameInPlace(mk, p, disp); rerr != nil || !ok {
				if firstErr == nil {
					if rerr != nil {
						firstErr = rerr
					} else {
						firstErr = os.ErrInvalid
					}
				}
				return nil // 单文件失败不中断整棵树,其余文件继续重算
			}
		}
		dir := filepath.Dir(p)
		target := s.vaultFilePath(mk, dir, disp)
		if filepath.Clean(target) == filepath.Clean(p) {
			return nil
		}
		if _, serr := os.Lstat(target); serr == nil {
			return nil // 存在冲突时保留原名,避免覆盖
		}
		if rerr := renameVaultDirWithRetry(p, target, 4, 120*time.Millisecond); rerr != nil {
			if firstErr == nil {
				firstErr = rerr
			}
			log.Printf("保险箱重算文件名失败(将按显示名兜底查找): %s: %v", filepath.Base(p), rerr)
		}
		return nil
	})
	return firstErr
}

// copyVaultFileAs 把一个保险箱文件复制到 destDir(必要时改用新显示名)。
func (s *Server) copyVaultFileAs(mk []byte, srcAbs, destDir, display string, encrypted bool) (string, error) {
	disp := s.vaultUniqueDisplay(destDir, mk, display)
	if !encrypted {
		dst := filepath.Join(destDir, disp)
		return dst, copyFile(srcAbs, dst, 0o644)
	}
	dst := s.vaultFilePath(mk, destDir, disp)
	if err := copyFile(srcAbs, dst, 0o600); err != nil {
		return "", err
	}
	if disp != display {
		ok, rerr := rewriteVaultNameInPlace(mk, dst, disp)
		if rerr != nil {
			_ = os.Remove(dst)
			return "", rerr
		}
		if !ok {
			_ = os.Remove(dst)
			return s.rewriteVaultFileAs(mk, srcAbs, destDir, disp)
		}
	}
	return dst, nil
}

// copyVaultTree 递归复制保险箱目录到 destParentAbs,返回新目录绝对路径。
func (s *Server) copyVaultTree(mk []byte, srcDir, destParentAbs string) (string, error) {
	base := vaultUniqueDirName(destParentAbs, filepath.Base(srcDir))
	dstDir := filepath.Join(destParentAbs, base)
	if err := os.MkdirAll(dstDir, 0o755); err != nil {
		return "", err
	}
	err := filepath.WalkDir(srcDir, func(p string, d fs.DirEntry, werr error) error {
		if werr != nil {
			return werr
		}
		rel, rerr := filepath.Rel(srcDir, p)
		if rerr != nil {
			return rerr
		}
		if rel == "." {
			return nil
		}
		if d.IsDir() {
			return os.MkdirAll(filepath.Join(dstDir, rel), 0o755)
		}
		disp := filepath.Base(p)
		encrypted := isEncryptedContainer(p)
		if encrypted {
			if dd, _, derr := vaultContainerDisplay(mk, p); derr == nil && dd != "" {
				disp = dd
			}
		}
		targetDir := filepath.Join(dstDir, filepath.Dir(rel))
		_, cerr := s.copyVaultFileAs(mk, p, targetDir, disp, encrypted)
		return cerr
	})
	if err != nil {
		_ = os.RemoveAll(dstDir)
		return "", err
	}
	return dstDir, nil
}

// moveVaultFile 把文件移到 destDir,必要时改写 header 显示名。
func (s *Server) moveVaultFile(mk []byte, abs, destDir, display string, encrypted bool) (string, error) {
	if encrypted {
		cur, _, _ := vaultContainerDisplay(mk, abs)
		if cur != "" && cur != display {
			ok, err := rewriteVaultNameInPlace(mk, abs, display)
			if err != nil {
				return "", err
			}
			if !ok {
				return s.rewriteVaultFileAs(mk, abs, destDir, display)
			}
		}
		target := s.vaultFilePath(mk, destDir, display)
		if filepath.Clean(target) == filepath.Clean(abs) {
			return target, nil
		}
		if err := vaultRenameFn(abs, target); err != nil {
			if isCrossDeviceErr(err) {
				// 跨盘:在目标目录按目标 token 重新生成容器后删源。
				return s.rewriteVaultFileAs(mk, abs, destDir, display)
			}
			return "", err
		}
		return target, nil
	}
	target := filepath.Join(destDir, display)
	if filepath.Clean(target) == filepath.Clean(abs) {
		return target, nil
	}
	if err := vaultRenameFn(abs, target); err != nil {
		if isCrossDeviceErr(err) {
			// 明文文件跨盘:复制 + 校验大小 + 删源。
			if cerr := copyFileVerified(abs, target, 0o644); cerr != nil {
				return "", cerr
			}
			if rerr := os.Remove(abs); rerr != nil {
				return "", rerr
			}
			return target, nil
		}
		return "", err
	}
	return target, nil
}

// renameVaultDirWithRetry 重命名目录,遇 Windows「被其他进程占用」类错误时
// 短暂等待重试(默认 6 次 × 400ms)。杀毒/索引器刚扫完大文件时的瞬时句柄
// 竞态靠重试即可通过;其余错误(权限/路径)重试也没用,原样返回。
func renameVaultDirWithRetry(abs, dst string, attempts int, wait time.Duration) error {
	var lastErr error
	for i := 0; i < attempts; i++ {
		lastErr = os.Rename(abs, dst)
		if lastErr == nil {
			return nil
		}
		// 只对「被其他进程占用 / 访问被拒」这类瞬时锁重试;其余错误(权限、
		// 路径非法)重试无意义,立即返回。
		if i < attempts-1 && (strings.Contains(lastErr.Error(), "being used by another process") ||
			strings.Contains(lastErr.Error(), "Access is denied")) {
			time.Sleep(wait)
			continue
		}
		return lastErr
	}
	return lastErr
}

// handleVaultRename POST /api/vault/rename {path,newName}
func (s *Server) handleVaultRename(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	var req struct {
		Path    string `json:"path"`
		NewName string `json:"newName"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if !SafeName(req.NewName) {
		writeErr(w, 400, "名称不合法")
		return
	}
	abs, encrypted, disp, err := s.vaultLookup(req.Path, vmk)
	if err != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	if s.isVaultRootAbs(abs) {
		writeErr(w, 400, "不能重命名保险箱根目录")
		return
	}
	if werr := s.vaultWritable(abs); werr != nil {
		writeErr(w, 403, werr.Error())
		return
	}
	info, ierr := os.Stat(abs)
	if ierr != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	parent := filepath.Dir(abs)
	if !strings.EqualFold(disp, req.NewName) && s.vaultNameTaken(parent, vmk, req.NewName) {
		writeErr(w, 409, "同名文件已存在")
		return
	}
	if info.IsDir() {
		dst := filepath.Join(parent, req.NewName)
		if _, serr := os.Lstat(dst); serr == nil && !strings.EqualFold(dst, abs) {
			writeErr(w, 409, "同名文件夹已存在")
			return
		}
		// Windows 上重命名目录要求目录里没有任何进程持有打开的句柄——
		// 杀毒/搜索索引刚扫完新写入的大文件、或服务端自己短暂持有缩略图句柄时,
		// os.Rename 会瞬时失败(Access denied / being used by another process)。
		// 对刚导入完的大目录这是常见竞态,重试几次基本都能过,不再让用户干等后手动重来。
		if err := renameVaultDirWithRetry(abs, dst, 6, 400*time.Millisecond); err != nil {
			writeErr(w, 500, "重命名失败: "+err.Error())
			return
		}
		_ = s.vaultRekeyTree(vmk, dst)
		_ = hideVaultPath(dst)
	} else {
		if _, err := s.vaultRenameFile(vmk, abs, req.NewName, encrypted); err != nil {
			writeErr(w, 500, "重命名失败: "+err.Error())
			return
		}
	}
	newRel := joinRel(s.vaultDirRel(parent), req.NewName)
	s.rewriteSeriesAfterMove(r, req.Path, newRel)
	writeJSON(w, 200, map[string]string{
		"name": req.NewName,
		"path": newRel,
	})
}

// handleVaultMove POST /api/vault/move {paths:[],dest:"子目录",async}
func (s *Server) handleVaultMove(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	var req struct {
		Paths []string `json:"paths"`
		Dest  string   `json:"dest"`
		Async bool     `json:"async"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if len(req.Paths) == 0 {
		writeErr(w, 400, "没有选中文件")
		return
	}
	destAbs, derr := s.vaultDestAbs(req.Dest)
	if derr != nil {
		writeErr(w, destErrStatus(derr), derr.Error())
		return
	}
	if werr := s.vaultWritable(destAbs); werr != nil {
		writeErr(w, 403, werr.Error())
		return
	}
	if info, err := os.Stat(destAbs); err != nil || !info.IsDir() {
		if eerr := s.ensureVaultDestDir(destAbs); eerr != nil {
			writeErr(w, 404, "目标文件夹不存在")
			return
		}
	}
	if req.Async && s.vaultTasks != nil {
		user := strings.TrimSpace(r.Header.Get("X-Series-User"))
		if user == "" {
			user = currentUserName(r)
		}
		t := s.enqueueVaultMove(req.Paths, req.Dest, vmk, user)
		s.vaultTasks.add(t)
		s.vaultTasks.start(s)
		writeJSON(w, 200, map[string]any{"ok": true, "async": true, "taskId": t.ID, "count": len(t.Items)})
		return
	}
	errs := []string{}
	moved := 0
	for _, rel := range req.Paths {
		abs, encrypted, disp, err := s.vaultLookup(rel, vmk)
		if err != nil || s.isVaultRootAbs(abs) {
			errs = append(errs, rel+": 文件不存在")
			continue
		}
		if filepath.Clean(abs) == filepath.Clean(destAbs) || withinRoot(abs, destAbs) {
			errs = append(errs, disp+": 不能移动到自身内部")
			continue
		}
		info, serr := os.Stat(abs)
		if serr != nil {
			errs = append(errs, disp+": 文件不存在")
			continue
		}
		// 跨物理盘(不同存储库)时 os.Rename 会 EXDEV,由 movePathCrossDevice
		// 自动退化成「复制 + 校验 + 删源」;同盘仍是 rename。
		newAbs, merr := s.movePathCrossDevice(vmk, abs, destAbs, encrypted, info.IsDir())
		if merr != nil {
			errs = append(errs, disp+": 移动失败: "+merr.Error())
			continue
		}
		s.rewriteSeriesAfterMove(r, rel, s.vaultEntryRel(vmk, newAbs))
		moved++
	}
	writeJSON(w, 200, map[string]any{"ok": len(errs) == 0, "count": moved, "errors": errs})
}

// handleVaultCopy POST /api/vault/copy {paths:[],dest:"子目录",async}
func (s *Server) handleVaultCopy(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	var req struct {
		Paths []string `json:"paths"`
		Dest  string   `json:"dest"`
		Async bool     `json:"async"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if len(req.Paths) == 0 {
		writeErr(w, 400, "没有选中文件")
		return
	}
	destAbs, derr := s.vaultDestAbs(req.Dest)
	if derr != nil {
		writeErr(w, destErrStatus(derr), derr.Error())
		return
	}
	if werr := s.vaultWritable(destAbs); werr != nil {
		writeErr(w, 403, werr.Error())
		return
	}
	if info, err := os.Stat(destAbs); err != nil || !info.IsDir() {
		if eerr := s.ensureVaultDestDir(destAbs); eerr != nil {
			writeErr(w, 404, "目标文件夹不存在")
			return
		}
	}
	if req.Async && s.vaultTasks != nil {
		t := s.enqueueVaultCopy(req.Paths, req.Dest, vmk)
		s.vaultTasks.add(t)
		s.vaultTasks.start(s)
		writeJSON(w, 200, map[string]any{"ok": true, "async": true, "taskId": t.ID, "count": len(t.Items)})
		return
	}
	errs := []string{}
	copied := 0
	for _, rel := range req.Paths {
		abs, encrypted, disp, err := s.vaultLookup(rel, vmk)
		if err != nil || s.isVaultRootAbs(abs) {
			errs = append(errs, rel+": 文件不存在")
			continue
		}
		info, serr := os.Stat(abs)
		if serr != nil {
			errs = append(errs, disp+": 文件不存在")
			continue
		}
		if info.IsDir() {
			if withinRoot(abs, destAbs) {
				errs = append(errs, disp+": 不能复制到自身内部")
				continue
			}
			newDir, rerr := s.copyVaultTree(vmk, abs, destAbs)
			if rerr != nil {
				errs = append(errs, disp+": 复制失败: "+rerr.Error())
				continue
			}
			// 跨根复制后按目标路径重算容器名/token,确保在新库按自己的根派生。
			_ = s.vaultRekeyTree(vmk, newDir)
		} else if _, rerr := s.copyVaultFileAs(vmk, abs, destAbs, disp, encrypted); rerr != nil {
			errs = append(errs, disp+": 复制失败: "+rerr.Error())
			continue
		}
		copied++
	}
	writeJSON(w, 200, map[string]any{"ok": len(errs) == 0, "count": copied, "errors": errs})
}

// handleVaultInfo POST /api/vault/info {path}
func (s *Server) handleVaultInfo(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	var req struct {
		Path string `json:"path"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	abs, encrypted, disp, err := s.vaultLookup(req.Path, vmk)
	if err != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	info, ierr := os.Stat(abs)
	if ierr != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	resp := map[string]any{
		"name":      disp,
		"path":      req.Path,
		"size":      info.Size(),
		"modTime":   info.ModTime().Unix(),
		"isDir":     info.IsDir(),
		"encrypted": encrypted,
	}
	if info.IsDir() {
		files, bytes := vaultTreeStats(abs)
		resp["size"] = bytes
		resp["fileCount"] = files
		resp["kind"] = "dir"
	} else {
		resp["kind"] = kindForExt(fileExt(disp))
	}
	writeJSON(w, 200, resp)
}

// vaultTreeStats 统计目录下文件数与总字节数(跳过半成品)。
func vaultTreeStats(root string) (files int, bytes int64) {
	_ = filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() {
			return nil
		}
		name := strings.ToLower(d.Name())
		if strings.HasSuffix(name, ".part") || strings.HasSuffix(name, ".tmp") {
			return nil
		}
		if info, ierr := d.Info(); ierr == nil {
			files++
			bytes += info.Size()
		}
		return nil
	})
	return files, bytes
}

// handleVaultZip GET /api/vault/zip?paths=a,b&vt=&name=
// 边解密边打包流式下载,不在磁盘落明文临时文件。
func (s *Server) handleVaultZip(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	q := r.URL.Query()
	var rels []string
	for _, raw := range q["paths"] {
		for _, v := range strings.Split(raw, ",") {
			if v = strings.TrimSpace(v); v != "" {
				rels = append(rels, v)
			}
		}
	}
	if len(rels) == 0 {
		writeErr(w, 400, "未选择要下载的条目")
		return
	}
	name := strings.TrimSpace(q.Get("name"))
	if name == "" {
		name = "保险箱下载"
	}
	if !strings.HasSuffix(strings.ToLower(name), ".zip") {
		name += ".zip"
	}

	type item struct {
		abs       string
		encrypted bool
		display   string
	}
	var items []item
	used := map[string]bool{}
	for _, rel := range rels {
		abs, encrypted, disp, err := s.vaultLookup(rel, vmk)
		if err != nil {
			writeErr(w, 404, "条目不存在: "+rel)
			return
		}
		uniq := disp
		for i := 1; used[uniq]; i++ {
			ext := filepath.Ext(disp)
			uniq = strings.TrimSuffix(disp, ext) + " (" + itoa(i) + ")" + ext
		}
		used[uniq] = true
		items = append(items, item{abs: abs, encrypted: encrypted, display: uniq})
	}
	// 发响应头之前先做低成本预检:容器头可解、文件长度与 PlainSize 推算的编码长度一致。
	// 截断/损坏文件在这里直接返回 500,避免浏览器收到 HTTP 200 + 半截 zip 后才报损坏。
	for _, it := range items {
		if err := s.zipPreflight(vmk, it.abs, it.encrypted); err != nil {
			writeErr(w, 500, "文件损坏,无法打包: "+it.display+" ("+err.Error()+")")
			return
		}
	}

	w.Header().Set("Content-Type", "application/zip")
	w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+urlPathEscape(name))
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)

	zw := zip.NewWriter(w)
	for _, it := range items {
		info, err := os.Stat(it.abs)
		if err != nil {
			_ = zw.Close()
			return
		}
		if info.IsDir() {
			if err := s.zipVaultDir(zw, vmk, it.abs, it.display); err != nil {
				_ = zw.Close()
				return
			}
			continue
		}
		if err := addVaultZipFile(zw, vmk, it.abs, it.encrypted, it.display); err != nil {
			_ = zw.Close()
			return
		}
	}
	_ = zw.Close()
}

// zipPreflight 检查单个条目(目录递归)里的容器是否完整,不产生任何输出。
func (s *Server) zipPreflight(mk []byte, abs string, encrypted bool) error {
	info, err := os.Stat(abs)
	if err != nil {
		return err
	}
	if !info.IsDir() {
		if !encrypted {
			return nil
		}
		return validateVaultContainerLayout(abs, mk)
	}
	var firstErr error
	_ = filepath.WalkDir(abs, func(p string, d fs.DirEntry, werr error) error {
		if firstErr != nil {
			return filepath.SkipAll
		}
		if werr != nil {
			firstErr = werr
			return filepath.SkipAll
		}
		if d.IsDir() {
			return nil
		}
		// 跳过容器写入遗留的半成品。
		name := strings.ToLower(d.Name())
		if strings.HasSuffix(name, ".part") || strings.HasSuffix(name, ".tmp") {
			return nil
		}
		if isEncryptedContainer(p) {
			if verr := validateVaultContainerLayout(p, mk); verr != nil {
				firstErr = verr
				return filepath.SkipAll
			}
		}
		return nil
	})
	return firstErr
}

// validateVaultContainerLayout 校验容器文件长度是否恰好等于 header+各编码块长度之和。
// 能发现上传/拷贝中断留下的截断容器;密文块本身被改坏由解密时的 GCM 校验兜底。
func validateVaultContainerLayout(abs string, mk []byte) error {
	ef, err := openEncryptedFile(abs, mk)
	if err != nil {
		return err
	}
	defer func() { _ = ef.Close() }()
	info, err := os.Stat(abs)
	if err != nil {
		return err
	}
	expected := ef.dataStart
	if ef.plainSize > 0 {
		blocks := (ef.plainSize + int64(ef.blockSize) - 1) / int64(ef.blockSize)
		lastIdx := blocks - 1
		lastPlain := ef.plainSize - lastIdx*int64(ef.blockSize)
		expected = blockOffset(ef.dataStart, uint64(lastIdx), ef.blockSize) + int64(lvaultNonceSize) + lastPlain + int64(lvaultTagSize)
	}
	if info.Size() != expected {
		return fmt.Errorf("容器长度不符: 实际 %d 字节, 期望 %d 字节", info.Size(), expected)
	}
	return nil
}

// zipVaultDir 递归把保险箱目录解密加入 zip,目录显示名作为前缀。
func (s *Server) zipVaultDir(zw *zip.Writer, mk []byte, rootAbs, zipName string) error {
	return filepath.WalkDir(rootAbs, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil
		}
		if p == rootAbs {
			return nil
		}
		rel, rerr := filepath.Rel(rootAbs, p)
		if rerr != nil {
			return nil
		}
		info, ierr := d.Info()
		if ierr != nil {
			return nil
		}
		name := path.Join(zipName, zipSlash(rel))
		if d.IsDir() {
			hdr, herr := zip.FileInfoHeader(info)
			if herr != nil {
				return nil
			}
			hdr.Name = name + "/"
			hdr.Method = zip.Store
			_, _ = zw.CreateHeader(hdr)
			return nil
		}
		disp := filepath.Base(p)
		encrypted := isEncryptedContainer(p)
		if encrypted {
			if dd, _, derr := vaultContainerDisplay(mk, p); derr == nil && dd != "" {
				disp = dd
			}
			if filepath.Dir(rel) == "." {
				name = path.Join(zipName, disp)
			} else {
				name = path.Join(zipName, zipSlash(filepath.Dir(rel)), disp)
			}
		}
		if err := addVaultZipFile(zw, mk, p, encrypted, name); err != nil {
			return err
		}
		return nil
	})
}

// addVaultZipFile 解密一个保险箱文件并写入 zip(不在磁盘落明文)。
func addVaultZipFile(zw *zip.Writer, mk []byte, abs string, encrypted bool, zipName string) error {
	info, err := os.Stat(abs)
	if err != nil {
		return err
	}
	hdr := &zip.FileHeader{Name: zipName, Modified: info.ModTime()}
	if zipStoreExt(strings.ToLower(filepath.Ext(zipName))) {
		hdr.Method = zip.Store
	} else {
		hdr.Method = zip.Deflate
	}
	dst, err := zw.CreateHeader(hdr)
	if err != nil {
		return err
	}
	if encrypted {
		ef, oerr := openEncryptedFile(abs, mk)
		if oerr != nil {
			return oerr
		}
		defer func() { _ = ef.Close() }()
		_, err = io.Copy(dst, io.NewSectionReader(ef, 0, ef.PlainSize()))
		return err
	}
	f, oerr := os.Open(abs)
	if oerr != nil {
		return oerr
	}
	defer func() { _ = f.Close() }()
	_, err = io.Copy(dst, f)
	return err
}
