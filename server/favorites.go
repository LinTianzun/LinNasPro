package main

import (
	"encoding/json"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  我的收藏(Favorite):按账号保存的文件 / 文件夹快捷入口。
//  数据落盘 DataDir/favorites.json,按用户名隔离(与合集 / 播放进度同一套
//  userKey 口径),多设备通过同一账号同步。收藏只是"入口",不改变文件的
//  可见性:列表里只记录 vpath 与展示用的名称/类型。
// ============================================================

const (
	favoriteMaxPerUser = 5000
	favoriteMaxVPath   = 4096
)

// favoriteItem 是一条收藏(落盘结构,不要加展示字段)。
type favoriteItem struct {
	VPath   string `json:"vpath"`
	Name    string `json:"name"`
	IsDir   bool   `json:"isDir"`
	AddedAt int64  `json:"addedAt"`
}

// favoriteItemView 是 GET /api/favorites 的列表 DTO:
// 在落盘字段之上临时补 missing/size(omitempty 保持旧客户端向后兼容),
// 不写入 favorites.json。
type favoriteItemView struct {
	favoriteItem
	Missing bool  `json:"missing,omitempty"`
	Size    int64 `json:"size,omitempty"`
}

// listItemMeta 用既有的 entryMeta 判定列表项是否可访问及其大小。
// entryMeta 内部走 Config.Resolve 虚拟路径校验 + 保险箱/排除/回收站判定 + os.Stat,
// 这里不自行拼路径;目录按要求不返回 size,失效项只返回 missing=true。
// 收藏列表与合集列表共用同一份口径,避免两处漂移。
func (s *Server) listItemMeta(vpath string) (missing bool, size int64) {
	meta := s.entryMeta(vpath)
	if meta.Missing {
		return true, 0
	}
	if meta.IsDir {
		return false, 0
	}
	return false, meta.Size
}

// favoriteDoc 是 favorites.json 的落盘结构。
type favoriteDoc struct {
	Users map[string][]favoriteItem `json:"users"`
}

// favoriteStore 按账号保存收藏,落盘 DataDir/favorites.json。
type favoriteStore struct {
	mu    sync.Mutex
	users map[string][]favoriteItem
	path  string
}

func newFavoriteStore(dataDir string) *favoriteStore {
	st := &favoriteStore{
		users: map[string][]favoriteItem{},
		path:  filepath.Join(dataDir, "favorites.json"),
	}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc favoriteDoc
		if json.Unmarshal(raw, &doc) == nil && doc.Users != nil {
			st.users = doc.Users
			if st.normalizeTimestampsLocked() {
				if err := st.saveLocked(); err != nil {
					log.Printf("收藏时间戳迁移后落盘失败: %v", err)
				}
			}
		}
	}
	return st
}

// normalizeTimestampsLocked 把历史遗留的毫秒时间戳统一为 Unix 秒,返回是否发生改动。
// 项目内时间字段一律为秒(见 msThreshold),早期收藏版本曾误用 UnixMilli。
func (fs *favoriteStore) normalizeTimestampsLocked() bool {
	changed := false
	for user := range fs.users {
		items := fs.users[user]
		for i := range items {
			if items[i].AddedAt > msThreshold {
				items[i].AddedAt, changed = items[i].AddedAt/1000, true
			}
		}
	}
	return changed
}

// saveLocked 先写临时文件再原子替换(调用方需持有 mu)。
func (fs *favoriteStore) saveLocked() error {
	raw, err := json.MarshalIndent(favoriteDoc{Users: fs.users}, "", "  ")
	if err != nil {
		return err
	}
	tmp := fs.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, fs.path)
}

// list 返回当前账号的收藏(按加入时间倒序)的副本。
// 始终返回非 nil 切片,避免 JSON 序列化成 null 让前端 items.length 抛错。
func (fs *favoriteStore) list(user string) []favoriteItem {
	fs.mu.Lock()
	defer fs.mu.Unlock()
	return fs.snapshotLocked(user)
}

// add 加入一条收藏;同一 vpath 重复加入时视为成功(幂等),不重复记录。
func (fs *favoriteStore) add(user string, item favoriteItem) ([]favoriteItem, error) {
	fs.mu.Lock()
	defer fs.mu.Unlock()
	for _, it := range fs.users[user] {
		if it.VPath == item.VPath {
			return fs.snapshotLocked(user), nil
		}
	}
	if len(fs.users[user]) >= favoriteMaxPerUser {
		return nil, errBadReq("收藏数量已达上限")
	}
	item.AddedAt = time.Now().Unix()
	fs.users[user] = append(fs.users[user], item)
	if err := fs.saveLocked(); err != nil {
		return nil, err
	}
	return fs.snapshotLocked(user), nil
}

// remove 删除一条收藏;不存在时也返回成功(幂等)。
func (fs *favoriteStore) remove(user, vpath string) ([]favoriteItem, error) {
	fs.mu.Lock()
	defer fs.mu.Unlock()
	src := fs.users[user]
	kept := make([]favoriteItem, 0, len(src))
	for _, it := range src {
		if it.VPath != vpath {
			kept = append(kept, it)
		}
	}
	if len(kept) != len(src) {
		if len(kept) == 0 {
			delete(fs.users, user)
		} else {
			fs.users[user] = kept
		}
		if err := fs.saveLocked(); err != nil {
			return nil, err
		}
	}
	return fs.snapshotLocked(user), nil
}

func (fs *favoriteStore) snapshotLocked(user string) []favoriteItem {
	src := fs.users[user]
	out := make([]favoriteItem, 0, len(src))
	// 倒序构建 + 稳定排序:时间戳为秒级,同一秒内加入的多条 AddedAt 相同时,
	// 保证「后加入的在前」,顺序可预期。
	for i := len(src) - 1; i >= 0; i-- {
		out = append(out, src[i])
	}
	sort.SliceStable(out, func(i, j int) bool { return out[i].AddedAt > out[j].AddedAt })
	return out
}

// favoriteUserKey 与合集 / 播放进度使用同一套账号键。
func favoriteUserKey(r *http.Request) string { return playbackUserKey(r) }

// normalizeVPath 规整收藏路径:必须带存储库前缀(/libN/...),不接受空串。
func normalizeVPath(p string) string {
	p = strings.TrimSpace(p)
	if p == "" {
		return ""
	}
	return "/" + strings.TrimPrefix(strings.ReplaceAll(p, "\\", "/"), "/")
}

// favoriteViewsOf 只 enrich 传入的那一页,分页时不对整库收藏逐项 stat。
func (s *Server) favoriteViewsOf(items []favoriteItem) []favoriteItemView {
	out := make([]favoriteItemView, 0, len(items))
	for _, it := range items {
		missing, size := s.listItemMeta(it.VPath)
		out = append(out, favoriteItemView{favoriteItem: it, Missing: missing, Size: size})
	}
	return out
}

// GET /api/favorites?limit=&offset= 返回当前账号的收藏列表(含 missing/size 列表角标字段)。
// 不传 limit 时保持旧行为(全量);分页时只对当前页做 enrich。
func (s *Server) handleFavoritesList(w http.ResponseWriter, r *http.Request) {
	raw := s.favorites.list(favoriteUserKey(r))
	q := r.URL.Query()
	f := parseAggFilter(q)
	if f.active() {
		filtered := make([]favoriteItem, 0, len(raw))
		for _, it := range raw {
			if f.match(it.Name, it.VPath, "", it.IsDir, 0) {
				filtered = append(filtered, it)
			}
		}
		raw = filtered
	}
	p := parsePageSpec(q)
	from, to := p.bounds(len(raw))
	writePageJSON(w, s.favoriteViewsOf(raw[from:to]), len(raw), p, f.active())
}

// POST /api/favorites {vpath} 加入收藏。路径必须能通过 Config.Resolve 校验。
func (s *Server) handleFavoritesAdd(w http.ResponseWriter, r *http.Request) {
	var req struct {
		VPath string `json:"vpath"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	vpath := normalizeVPath(req.VPath)
	if vpath == "" || len(vpath) > favoriteMaxVPath {
		writeErr(w, 400, "路径无效")
		return
	}
	_, abs, status, msg := s.resolveReadable(vpath)
	if status != 0 {
		writeErr(w, status, msg)
		return
	}
	st, err := os.Stat(abs)
	if err != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	name := st.Name()
	if vpath == "/" || strings.HasSuffix(vpath, "/") {
		name = "存储库根目录"
	}
	items, err := s.favorites.add(favoriteUserKey(r), favoriteItem{
		VPath: vpath,
		Name:  name,
		IsDir: st.IsDir(),
	})
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, map[string]any{"items": items})
}

// DELETE /api/favorites?vpath=/lib1/a.mp4 取消收藏。
func (s *Server) handleFavoritesRemove(w http.ResponseWriter, r *http.Request) {
	vpath := normalizeVPath(r.URL.Query().Get("vpath"))
	if vpath == "" || len(vpath) > favoriteMaxVPath {
		writeErr(w, 400, "路径无效")
		return
	}
	items, err := s.favorites.remove(favoriteUserKey(r), vpath)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, map[string]any{"items": items})
}
