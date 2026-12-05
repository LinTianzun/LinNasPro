package main

import (
	"net/http"
	"os"
	"path"
	"strings"
)

// pathEntryMeta 是「按 vpath 直接取一条元信息」的通用结构,供合集 / 收藏夹
// 打开后直接浏览内容时使用(这些条目不保证与父目录同级,不能靠 /api/ls)。
type pathEntryMeta struct {
	VPath   string `json:"vpath"`
	Name    string `json:"name"`
	IsDir   bool   `json:"isDir"`
	Size    int64  `json:"size"`
	ModTime int64  `json:"modTime"`
	Kind    string `json:"kind"`
	LibID   string `json:"lib"`
	Missing bool   `json:"missing,omitempty"`
}

// entryMeta 把一个 vpath 解析成元信息;无法解析(库不存在 / 保险箱内 / 已删除)时
// 返回 Missing=true 的占位,让前端能显示「不可访问」而不是整列表失败。
func (s *Server) entryMeta(vpath string) pathEntryMeta {
	vp := normalizeVPath(vpath)
	out := pathEntryMeta{VPath: vp, Name: BaseVirtual(vp)}
	if vp == "" {
		out.Missing = true
		return out
	}
	lib, abs, err := s.cfg.Resolve(vp)
	if err != nil || lib == nil {
		out.Missing = true
		return out
	}
	out.LibID = lib.ID
	if out.Name == "" {
		out.Name = path.Base(strings.TrimSuffix(vp, "/"))
	}
	if s.inVault(abs) || s.excluded(lib, abs) || s.inTrash(abs) {
		out.Missing = true
		return out
	}
	st, err := os.Stat(abs)
	if err != nil {
		out.Missing = true
		return out
	}
	out.IsDir = st.IsDir()
	out.Size = st.Size()
	out.ModTime = st.ModTime().Unix()
	out.Kind = "dir"
	if !out.IsDir {
		ext := strings.ToLower(strings.TrimPrefix(path.Ext(out.Name), "."))
		out.Kind = kindForExt(ext)
		if out.Kind == "other" {
			if extIn(ext, docExts) {
				out.Kind = "doc"
			} else if extIn(ext, archiveExts) {
				out.Kind = "archive"
			}
		}
	}
	return out
}

// entryMetas 批量解析,保持入参顺序。
func (s *Server) entryMetas(vpaths []string) []pathEntryMeta {
	out := make([]pathEntryMeta, 0, len(vpaths))
	for _, vp := range vpaths {
		out = append(out, s.entryMeta(vp))
	}
	return out
}

// GET /api/collections/entries?id=  →  {id, name, entries:[pathEntryMeta]}
// 供「打开合集直接浏览」使用;合集条目不因 MediaHide / 媒体类型受限。
func (s *Server) handleCollectionEntries(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	if id == "" {
		writeErr(w, 400, "缺少合集 id")
		return
	}
	user := favoriteUserKey(r)
	coll, ok := s.collections.get(user, id)
	if !ok {
		writeErr(w, 404, "合集不存在")
		return
	}
	paths, _ := s.collections.entryVPaths(user, id)
	writeJSON(w, 200, map[string]any{
		"id":      coll.ID,
		"name":    coll.Name,
		"entries": s.entryMetas(paths),
	})
}

// GET /api/favfolders/entries?id=  →  {id, name, entries:[pathEntryMeta]}
func (s *Server) handleFavFoldersEntriesGet(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	if id == "" {
		writeErr(w, 400, "缺少收藏夹 id")
		return
	}
	user := favoriteUserKey(r)
	f, ok := s.favFolders.get(user, id)
	if !ok {
		writeErr(w, 404, "收藏夹不存在")
		return
	}
	paths, _ := s.favFolders.entryVPaths(user, id)
	writeJSON(w, 200, map[string]any{
		"id":      f.ID,
		"name":    f.Name,
		"entries": s.entryMetas(paths),
	})
}

// extIn 判断扩展名是否落在白名单里(小写、无点)。
func extIn(ext string, list []string) bool {
	for _, item := range list {
		if item == ext {
			return true
		}
	}
	return false
}
