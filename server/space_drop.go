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

// spaceDropAbsDir 返回账号落盘目录的绝对路径(DataDir/space/drop/<owner>/<dir>)。
// owner 来自登录会话,仍做一次段清洗,避免把异常账号名拼进路径。
func (s *Server) spaceDropAbsDir(owner, dir string) string {
	safeOwner := regexp.MustCompile(`[^A-Za-z0-9_-]`).ReplaceAllString(owner, "_")
	if safeOwner == "" {
		safeOwner = "anon"
	}
	return filepath.Join(s.cfg.DataDir, "space", "drop", safeOwner, filepath.FromSlash(dir))
}

// mirrorSpaceAttachments 把消息里的真实附件(非存储库链接)复制一份到账号落盘目录。
// 复制失败不影响消息发送本身,只在服务端日志里体现,避免因为用户目录不可写而丢消息。
func (s *Server) mirrorSpaceAttachments(sp *spaceStore, owner string, atts []spaceAttachment) {
	if sp == nil || len(atts) == 0 {
		return
	}
	dir := s.spaceDropAbsDir(owner, sp.spaceDropDirOf(owner))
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
