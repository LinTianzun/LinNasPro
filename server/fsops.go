package main

import (
	"errors"
	"fmt"
	"io"
	"io/fs"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"unsafe"
)

// ============================================================
//  目录选择器 / 盘符枚举(供「添加目录」使用,避免手写路径)
// ============================================================

var (
	procGetLogicalDrives = modkernel32.NewProc("GetLogicalDrives")
	procGetDriveTypeW    = modkernel32.NewProc("GetDriveTypeW")
)

// logicalDrives lists usable Windows drive roots.
func logicalDrives() []map[string]any {
	out := []map[string]any{}
	mask, _, _ := procGetLogicalDrives.Call()
	for i := 0; i < 26; i++ {
		if mask&(1<<uint(i)) == 0 {
			continue
		}
		letter := string(rune('A'+i)) + ":\\"
		lp, err := syscall.UTF16PtrFromString(letter)
		if err != nil {
			continue
		}
		t, _, _ := procGetDriveTypeW.Call(uintptr(unsafe.Pointer(lp)))
		typ := "unknown"
		switch t {
		case 2:
			typ = "removable"
		case 3:
			typ = "fixed"
		case 4:
			typ = "network"
		case 5:
			typ = "cdrom"
		case 6:
			typ = "ramdisk"
		}
		if typ == "cdrom" || typ == "unknown" {
			continue
		}
		m := map[string]any{"letter": letter, "name": letter, "type": typ}
		if free, total, derr := diskUsage(letter); derr == nil {
			m["freeMB"] = free / (1 << 20)
			m["totalMB"] = total / (1 << 20)
		}
		out = append(out, m)
	}
	return out
}

// handleFsDirs lists subdirectories of an absolute server path.
// GET /api/fs/dirs?path=H:\  (path 为空则只返回盘符列表)
func (s *Server) handleFsDirs(w http.ResponseWriter, r *http.Request) {
	p := strings.TrimSpace(r.URL.Query().Get("path"))
	if p == "" {
		writeJSON(w, 200, map[string]any{
			"path": "", "parent": "", "dirs": []any{}, "drives": logicalDrives(),
		})
		return
	}
	abs, err := filepath.Abs(p)
	if err != nil {
		writeErr(w, 400, "路径无效")
		return
	}
	ents, err := os.ReadDir(abs)
	if err != nil {
		writeErr(w, 400, "无法读取目录: "+err.Error())
		return
	}
	dirs := []map[string]any{}
	for _, e := range ents {
		if !e.IsDir() {
			continue
		}
		name := e.Name()
		if isSystemHiddenEntry(name, true) {
			continue // 隐藏系统目录 / 保险箱目录
		}
		if s.inVault(filepath.Join(abs, name)) {
			continue // 隐藏保险箱目录
		}
		dirs = append(dirs, map[string]any{"name": name, "path": filepath.Join(abs, name)})
	}
	parent := filepath.Dir(abs)
	if parent == abs {
		parent = ""
	}
	writeJSON(w, 200, map[string]any{
		"path":   abs,
		"parent": parent,
		"dirs":   dirs,
		"drives": logicalDrives(),
	})
}

// ============================================================
//  编辑已有存储库
// ============================================================

// handleLibUpdate 修改已有存储库的名称/路径/只读/启用。
// POST /api/libs/update {id,name,path,readOnly,enabled}
func (s *Server) handleLibUpdate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID       string   `json:"id"`
		Name     string   `json:"name"`
		Path     string   `json:"path"`
		ReadOnly bool     `json:"readOnly"`
		Enabled   *bool    `json:"enabled"`
		Exclude   []string `json:"exclude"`
		MediaHide []string `json:"mediaHide"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	lib := s.cfg.LibraryByID(req.ID)
	if lib == nil {
		writeErr(w, 404, "存储库不存在")
		return
	}
	if strings.TrimSpace(req.Path) != "" {
		abs, err := filepath.Abs(strings.TrimSpace(req.Path))
		if err != nil {
			writeErr(w, 400, "路径无效")
			return
		}
		info, err := os.Stat(abs)
		if err != nil || !info.IsDir() {
			writeErr(w, 400, "路径不存在或不是目录")
			return
		}
		for _, l := range s.cfg.Libraries {
			if l.ID != lib.ID && strings.EqualFold(filepath.Clean(l.Path), filepath.Clean(abs)) {
				writeErr(w, 409, "该路径已被其它存储库使用")
				return
			}
		}
		lib.Path = abs
	}
	if n := strings.TrimSpace(req.Name); n != "" {
		lib.Name = n
	}
	lib.ReadOnly = req.ReadOnly
	if req.Enabled != nil {
		lib.Enabled = *req.Enabled
	}
	if req.Exclude != nil {
		clean := make([]string, 0, len(req.Exclude))
		for _, ex := range req.Exclude {
			ex = normalizeRel(ex)
			// 拒绝越界/无意义条目:绝对路径、含 .. 的路径一律丢掉。
			if ex == "" || ex == ".." || strings.HasPrefix(ex, "../") || strings.Contains(ex, "/../") {
				continue
			}
			clean = append(clean, ex)
		}
		lib.Exclude = clean
	}
	if req.MediaHide != nil {
		lib.MediaHide = nil
		for _, rel := range req.MediaHide {
			rel = normalizeRel(rel)
			if rel == "" || rel == ".." || strings.HasPrefix(rel, "../") || strings.Contains(rel, "/../") {
				continue
			}
			// setMediaHide 负责归一、去重,并丢弃被祖先目录覆盖的后代项。
			lib.setMediaHide(rel, true)
		}
	}
	if err := s.cfg.SaveConfig(); err != nil {
		writeErr(w, 500, "保存配置失败: "+err.Error())
		return
	}
	if s.index != nil {
		if lib.Enabled {
			s.index.RescanLib(s.cfg, lib.ID)
		} else {
			s.index.RemoveLibRows(lib.ID)
		}
	}
	writeJSON(w, 200, lib)
}

// ============================================================
//  移动 / 复制 文件或文件夹
// ============================================================

type fsOpReq struct {
	VPaths []string `json:"vpaths"`
	Dest   string   `json:"dest"` // 目标目录的虚拟路径
}

// handleMove 把一批文件/文件夹移动到目标目录。
// POST /api/move {vpaths:[], dest:"/lib1/target"}
func (s *Server) handleMove(w http.ResponseWriter, r *http.Request) {
	s.fsOp(w, r, true)
}

// handleCopy 把一批文件/文件夹复制到目标目录。
// POST /api/copy {vpaths:[], dest:"/lib1/target"}
func (s *Server) handleCopy(w http.ResponseWriter, r *http.Request) {
	s.fsOp(w, r, false)
}

func (s *Server) fsOp(w http.ResponseWriter, r *http.Request, move bool) {
	var req fsOpReq
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if len(req.VPaths) == 0 {
		writeErr(w, 400, "没有选中文件")
		return
	}
	destLib, destAbs, err := s.cfg.Resolve(req.Dest)
	if err != nil {
		writeErr(w, 400, "目标目录无效: "+err.Error())
		return
	}
	if s.inVault(destAbs) {
		writeErr(w, 403, "不能直接操作保险箱目录,请使用「隐私保险箱」")
		return
	}
	if s.excluded(destLib, destAbs) {
		writeErr(w, 403, "该目录已被排除")
		return
	}
	if destLib.ReadOnly {
		writeErr(w, 403, "目标存储库为只读")
		return
	}
	if info, err := os.Stat(destAbs); err != nil || !info.IsDir() {
		writeErr(w, 404, "目标目录不存在")
		return
	}

	type opErr struct {
		Path string `json:"path"`
		Msg  string `json:"msg"`
	}
	errs := []opErr{}
	moved := 0
	var indexChanges []IndexChange
	for _, vp := range req.VPaths {
		srcLib, srcAbs, rerr := s.cfg.Resolve(vp)
		if rerr != nil {
			errs = append(errs, opErr{vp, rerr.Error()})
			continue
		}
		if s.inVault(srcAbs) {
			errs = append(errs, opErr{vp, "保险箱内的文件请通过保险箱操作"})
			continue
		}
		if s.excluded(srcLib, srcAbs) {
			errs = append(errs, opErr{vp, "该路径已被排除"})
			continue
		}
		if srcLib.ReadOnly {
			errs = append(errs, opErr{vp, "存储库为只读"})
			continue
		}
		if filepath.Clean(srcAbs) == filepath.Clean(destAbs) {
			errs = append(errs, opErr{vp, "源和目标是同一个位置"})
			continue
		}
		// 不能移动到自身内部
		if withinRoot(srcAbs, destAbs) {
			errs = append(errs, opErr{vp, "不能移动到自身内部"})
			continue
		}
		name := filepath.Base(srcAbs)
		dst := filepath.Join(destAbs, name)
		if _, err := os.Stat(dst); err == nil {
			dst = filepath.Join(destAbs, uniqueName(destAbs, name))
		}
		dstVPath := VirtualPath(destLib, dst)
		if move {
			merr := os.Rename(srcAbs, dst)
			if merr != nil {
				// 跨盘:先复制到同盘隐藏临时目标并校验,再原子改名,最后删除源。
				if cerr := copyVerified(srcAbs, dst); cerr != nil {
					errs = append(errs, opErr{vp, "移动失败: " + cerr.Error()})
					continue
				}
				if rerr := os.RemoveAll(srcAbs); rerr != nil {
					// 目标已成功写入,但源仍在:明确告知用户,索引保留两边。
					errs = append(errs, opErr{vp, "已复制到目标,但源文件删除失败: " + rerr.Error()})
					indexChanges = append(indexChanges, IndexChange{Add: dstVPath})
					moved++
					continue
				}
			}
			indexChanges = append(indexChanges, IndexChange{Remove: vp, Add: dstVPath})
		} else {
			if cerr := copyVerified(srcAbs, dst); cerr != nil {
				errs = append(errs, opErr{vp, "复制失败: " + cerr.Error()})
				continue
			}
			indexChanges = append(indexChanges, IndexChange{Add: dstVPath})
		}
		moved++
	}
	s.indexUpdate(indexChanges...)
	writeJSON(w, 200, map[string]any{
		"ok":     len(errs) == 0,
		"count":  moved,
		"errors": errs,
	})
}

// copyVerified 把 src 复制到同目录的隐藏临时目标,校验文件数与总字节一致后再改名为 dst。
// 任一步失败都会清理临时目标,避免留下半成品;也不会覆盖已存在的 dst。
func copyVerified(src, dst string) error {
	tmp := filepath.Join(filepath.Dir(dst), copyTempPrefix+randHex(8))
	if err := copyTree(src, tmp); err != nil {
		_ = os.RemoveAll(tmp)
		return err
	}
	defer func() { _ = os.RemoveAll(tmp) }() // 改名成功后 tmp 已不存在,这里是 no-op
	want, err := scanTree(src)
	if err != nil {
		return err
	}
	got, err := scanTree(tmp)
	if err != nil {
		return err
	}
	if want != got {
		return fmt.Errorf("复制校验失败: 源 %d 个文件/%d 字节, 目标 %d 个文件/%d 字节",
			want.files, want.bytes, got.files, got.bytes)
	}
	return os.Rename(tmp, dst)
}

// treeStat 是复制校验用的轻量指纹(文件数 / 目录数 / 文件总字节)。
type treeStat struct {
	files int
	dirs  int
	bytes int64
}

// scanTree 统计一棵树的文件数、目录数与总字节,并拒绝符号链接 / junction。
func scanTree(root string) (treeStat, error) {
	var st treeStat
	err := filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if p == root {
			return nil
		}
		if d.Type()&os.ModeSymlink != 0 || isReparsePath(p) {
			return fmt.Errorf("不支持复制符号链接或联接点: %s", d.Name())
		}
		info, ierr := d.Info()
		if ierr != nil {
			return ierr
		}
		if d.IsDir() {
			st.dirs++
			return nil
		}
		st.files++
		st.bytes += info.Size()
		return nil
	})
	return st, err
}

// copyTree copies a file or directory recursively.
// 符号链接 / junction 一律拒绝,避免通过库内链接把库外内容复制进来。
func copyTree(src, dst string) error {
	info, err := os.Lstat(src)
	if err != nil {
		return err
	}
	if isLinkOrReparse(src, info) {
		return fmt.Errorf("不支持复制符号链接或联接点: %s", filepath.Base(src))
	}
	if info.IsDir() {
		if err := os.MkdirAll(dst, 0o755); err != nil {
			return err
		}
		ents, err := os.ReadDir(src)
		if err != nil {
			return err
		}
		for _, e := range ents {
			if err := copyTree(filepath.Join(src, e.Name()), filepath.Join(dst, e.Name())); err != nil {
				return err
			}
		}
		return nil
	}
	return copyFile(src, dst, info.Mode())
}

func copyFile(src, dst string, mode os.FileMode) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.OpenFile(dst, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, mode)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		_ = out.Close()
		return err
	}
	return out.Close()
}

var errSamePath = errors.New("same path")

// POST /api/fs/mkdir {path:"D:\\媒体\\新目录"} — 在电脑本机按绝对路径新建目录。
// 添加存储库/编辑存储库时用来先建目录再选择;MkdirAll 会补建缺失的父目录(用户手输整条路径也适用)。
// 仅管理员可调用(见 api.go 的 authorize)。
func (s *Server) handleFsMkdir(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Path string `json:"path"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	p := strings.TrimSpace(req.Path)
	if p == "" {
		writeErr(w, 400, "路径不能为空")
		return
	}
	if !filepath.IsAbs(p) {
		writeErr(w, 400, "请填写绝对路径,例如 D:\\媒体")
		return
	}
	// 拒绝 "C:" / "C:\" 这类盘符根本身之外的无意义创建,防止误建空目录
	clean := filepath.Clean(p)
	if len(clean) <= 3 {
		writeErr(w, 400, "不能创建盘符根目录")
		return
	}
	if err := os.MkdirAll(clean, 0o755); err != nil {
		writeErr(w, 500, "创建目录失败: "+err.Error())
		return
	}
	info, err := os.Stat(clean)
	if err != nil || !info.IsDir() {
		writeErr(w, 500, "创建后校验失败")
		return
	}
	writeJSON(w, 200, map[string]string{"path": clean})
}
