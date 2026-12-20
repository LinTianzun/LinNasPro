package main

// 对话空间「附件落盘目录」:每个账号可指定一个相对 DataDir/space/drop 的子目录,
// 发送的真实附件会在私有 filesDir 之外再复制一份到该目录(用原文件名),
// 便于用户在 Windows 资源管理器里直接看到文件;该目录不在任何存储库下,
// 因此不会进入文件浏览 / 媒体索引 / 搜索,满足「系统可见但 Nas 不识别」的诉求。

import (
	"errors"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"time"
)

const (
	spaceDropDefault = "Chat/my_device"
	spaceDropMaxLen  = 120
)

var (
	errSpaceDropInvalid = errors.New("落盘目录不合法")
	// 只允许常见文件名字符与分隔符,杜绝控制字符/通配符/冒号(盘符)。
	spaceDropSegRe = regexp.MustCompile(`^[A-Za-z0-9_\-\p{Han} .]+$`)
)

// normalizeSpaceDropDir 校验并规范化用户填写的落盘相对目录。
// 空字符串表示恢复默认。拒绝绝对路径、盘符、..、非法字符与过长路径。
func normalizeSpaceDropDir(raw string) (string, error) {
	d := strings.TrimSpace(strings.ReplaceAll(raw, `\`, "/"))
	if d == "" {
		return spaceDropDefault, nil
	}
	if len([]rune(d)) > spaceDropMaxLen {
		return "", errSpaceDropInvalid
	}
	if filepath.IsAbs(d) || strings.HasPrefix(d, "/") || strings.Contains(d, ":") {
		return "", errSpaceDropInvalid
	}
	segs := strings.Split(strings.Trim(d, "/"), "/")
	if len(segs) == 0 || len(segs) > 8 {
		return "", errSpaceDropInvalid
	}
	for _, seg := range segs {
		if seg == "" || seg == "." || seg == ".." {
			return "", errSpaceDropInvalid
		}
		if !spaceDropSegRe.MatchString(seg) {
			return "", errSpaceDropInvalid
		}
	}
	return strings.Join(segs, "/"), nil
}

// spaceDropDirOf 读取账号的落盘目录(空/缺失返回默认)。
func (st *spaceStore) spaceDropDirOf(owner string) string {
	var d string
	err := st.db.QueryRow(`SELECT dir FROM space_drop_dirs WHERE owner = ?`, owner).Scan(&d)
	if err != nil || strings.TrimSpace(d) == "" {
		return spaceDropDefault
	}
	return d
}

func (st *spaceStore) setSpaceDropDir(owner, dir string) error {
	_, err := st.db.Exec(`INSERT INTO space_drop_dirs(owner, dir, updated) VALUES(?, ?, ?)
		ON CONFLICT(owner) DO UPDATE SET dir = excluded.dir, updated = excluded.updated`,
		owner, dir, time.Now().Unix())
	return err
}

// spaceDropSafeOwner 把账号键清洗成可做目录名的形式(owner 来自登录会话,仍做兜底)。
func spaceDropSafeOwner(owner string) string {
	safe := regexp.MustCompile(`[^A-Za-z0-9_-]`).ReplaceAllString(owner, "_")
	if safe == "" {
		safe = "anon"
	}
	return safe
}

// spaceDropAbsDir 返回账号落盘目录的绝对路径(DataDir/space/drop/<owner>/<dir>)。
func (s *Server) spaceDropAbsDir(owner, dir string) string {
	return filepath.Join(s.cfg.DataDir, "space", "drop", spaceDropSafeOwner(owner), filepath.FromSlash(dir))
}

// mirrorSpaceAttachments 把消息里的真实附件(非存储库链接)复制一份到账号落盘目录。
// 复制失败不影响消息发送本身,只在服务端日志里体现,避免因为用户目录不可写而丢消息。
func (s *Server) mirrorSpaceAttachments(sp *spaceStore, owner string, atts []spaceAttachment, convID ...string) {
	if sp == nil || len(atts) == 0 {
		return
	}
	conv := ""
	if len(convID) > 0 {
		conv = convID[0]
	}
	dropRel := sp.spaceDropDirOf(owner)
	dir := s.spaceDropAbsDir(owner, dropRel)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		fmt.Fprintf(os.Stderr, "[space-drop] mkdir %s failed: %v\n", dir, err)
		return
	}
	for _, a := range atts {
		if strings.TrimSpace(a.VPath) != "" {
			continue // 存储库链接附件:文件本就在库里,不重复落盘
		}
		src := sp.filePath(a.ID)
		dst := uniqueDropPath(dir, a.Name)
		if err := copyFileBytes(src, dst); err != nil {
			fmt.Fprintf(os.Stderr, "[space-drop] copy %s -> %s failed: %v\n", src, dst, err)
			continue
		}
		// 记录精确映射:删除落盘副本时按 attachment id 定位,不能靠文件名猜。
		rel, err := filepath.Rel(dir, dst)
		if err != nil {
			fmt.Fprintf(os.Stderr, "[space-drop] rel %s -> %s failed: %v\n", dir, dst, err)
			continue
		}
		if _, err := sp.db.Exec(`INSERT INTO space_drop_files(attachment, owner, conv_id, dir, rel, trash, created)
			VALUES(?, ?, ?, ?, ?, '', ?)
			ON CONFLICT(attachment) DO UPDATE SET conv_id=excluded.conv_id, dir=excluded.dir,
			rel=excluded.rel, trash='', created=excluded.created`,
			a.ID, owner, conv, dropRel, filepath.ToSlash(rel), time.Now().Unix()); err != nil {
			fmt.Fprintf(os.Stderr, "[space-drop] map %s -> %s failed: %v\n", a.ID, dst, err)
		}
	}
}

// uniqueDropPath 遇到同名文件时追加 -2 / -3 …,避免覆盖用户已在资源管理器里改过的文件。
func uniqueDropPath(dir, name string) string {
	name = filepath.Base(name)
	if name == "." || name == ".." || name == string(filepath.Separator) {
		name = "attachment.bin"
	}
	base := strings.TrimSuffix(name, filepath.Ext(name))
	ext := filepath.Ext(name)
	p := filepath.Join(dir, name)
	for i := 2; ; i++ {
		if _, err := os.Lstat(p); os.IsNotExist(err) {
			return p
		}
		p = filepath.Join(dir, fmt.Sprintf("%s-%d%s", base, i, ext))
	}
}

// handleSpaceDropDirGet GET /api/space/drop-dir
func (s *Server) handleSpaceDropDirGet(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	owner := spaceOwner(r)
	writeJSON(w, http.StatusOK, map[string]any{
		"dir":     sp.spaceDropDirOf(owner),
		"default": spaceDropDefault,
	})
}

// handleSpaceDropDirSet POST /api/space/drop-dir {dir}
func (s *Server) handleSpaceDropDirSet(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Dir string `json:"dir"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	dir, err := normalizeSpaceDropDir(req.Dir)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	owner := spaceOwner(r)
	if err := sp.setSpaceDropDir(owner, dir); err != nil {
		writeErr(w, http.StatusInternalServerError, "保存落盘目录失败: "+err.Error())
		return
	}
	// 立即建好目录,用户在 Windows 资源管理器里马上能看到。
	if err := os.MkdirAll(s.spaceDropAbsDir(owner, dir), 0o755); err != nil {
		writeErr(w, http.StatusInternalServerError, "创建落盘目录失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"dir": dir, "ok": true})
}

// normalizeSpaceDropRel 校验「相对落盘根」的子路径;allowEmpty 时 "" 表示根本身。
func normalizeSpaceDropRel(raw string, allowEmpty bool) (string, error) {
	d := strings.Trim(strings.TrimSpace(strings.ReplaceAll(raw, `\`, "/")), "/")
	if d == "" {
		if allowEmpty {
			return "", nil
		}
		return "", errSpaceDropInvalid
	}
	return normalizeSpaceDropDir(d)
}

type spaceDropDirEntry struct {
	Name string `json:"name"`
	Path string `json:"path"`
}

// handleSpaceDropDirList GET /api/space/drop-dir/list?path=
// 列出落盘根(DataDir/space/drop/<owner>)下指定子路径的直接子目录,
// 供双端的「选择落盘目录」弹窗浏览,不再要求用户手输路径。
func (s *Server) handleSpaceDropDirList(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	owner := spaceOwner(r)
	rel, err := normalizeSpaceDropRel(r.URL.Query().Get("path"), true)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	abs := s.spaceDropAbsDir(owner, rel)
	if err := os.MkdirAll(abs, 0o755); err != nil {
		writeErr(w, http.StatusInternalServerError, "读取落盘目录失败: "+err.Error())
		return
	}
	entries, err := os.ReadDir(abs)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取落盘目录失败: "+err.Error())
		return
	}
	dirs := make([]spaceDropDirEntry, 0, len(entries))
	for _, e := range entries {
		if !e.IsDir() {
			continue
		}
		name := e.Name()
		if strings.HasPrefix(name, ".") {
			continue
		}
		p := name
		if rel != "" {
			p = rel + "/" + name
		}
		dirs = append(dirs, spaceDropDirEntry{Name: name, Path: p})
	}
	sort.Slice(dirs, func(i, j int) bool {
		return strings.ToLower(dirs[i].Name) < strings.ToLower(dirs[j].Name)
	})
	parent := ""
	if rel != "" {
		if i := strings.LastIndex(rel, "/"); i >= 0 {
			parent = rel[:i]
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"path":    rel,
		"parent":  parent,
		"root":    rel == "",
		"base":    "space/drop/" + spaceDropSafeOwner(owner),
		"dirs":    dirs,
		"current": sp.spaceDropDirOf(owner),
	})
}

// handleSpaceDropDirMkdir POST /api/space/drop-dir/mkdir {dir}
// 在落盘根下新建子目录(供目录选择器「新建文件夹」),不改变当前落盘设置。
func (s *Server) handleSpaceDropDirMkdir(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Dir string `json:"dir"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	dir, err := normalizeSpaceDropDir(req.Dir)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	owner := spaceOwner(r)
	if err := os.MkdirAll(s.spaceDropAbsDir(owner, dir), 0o755); err != nil {
		writeErr(w, http.StatusInternalServerError, "创建目录失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"dir": dir, "ok": true})
}
