package main

import (
	"encoding/json"
	"log"
	"math/rand"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  合集(Collection):按账号保存的「媒体收藏集」——用户挑选一批文件 / 文件夹加入,
//  便于在合集页整集连续观看。数据落盘 DataDir/collections.json,按用户名隔离,
//  多设备通过同一账号同步。合集条目的 vpath 解析为可观看媒体时绕过 MediaHide
//  (合集是显式选择,优先级高于「不在媒体库展示」)。
// ============================================================

// storeErr 携带 HTTP 状态码的业务错误,供 writeStoreErr 统一映射响应。
type storeErr struct {
	status int
	msg    string
}

func (e *storeErr) Error() string { return e.msg }

func errBadReq(msg string) error   { return &storeErr{status: 400, msg: msg} }
func errNotFound(msg string) error { return &storeErr{status: 404, msg: msg} }

func writeStoreErr(w http.ResponseWriter, err error) {
	if se, ok := err.(*storeErr); ok {
		writeErr(w, se.status, se.msg)
		return
	}
	writeErr(w, 500, err.Error())
}

const (
	collectionMaxPerUser = 200
	collectionMaxEntries = 5000
	collectionMaxName    = 100
	collectionMaxVPath   = 4096
)

// collectionEntry 是合集里的一条(落盘结构,不要加展示字段)。
type collectionEntry struct {
	VPath   string `json:"vpath"`
	Name    string `json:"name"`
	IsDir   bool   `json:"isDir"`
	AddedAt int64  `json:"addedAt"`
}

// collectionEntryView 是列表接口条目的视图:在落盘字段上补 missing/size。
type collectionEntryView struct {
	collectionEntry
	Missing bool  `json:"missing,omitempty"`
	Size    int64 `json:"size,omitempty"`
}

// collectionView 与 collection 的 JSON 形状保持一致,只把 entries 换成 enrich 后的视图。
type collectionView struct {
	ID        string                `json:"id"`
	Name      string                `json:"name"`
	Cover     string                `json:"cover,omitempty"`
	CreatedAt int64                 `json:"createdAt"`
	UpdatedAt int64                 `json:"updatedAt"`
	Entries   []collectionEntryView `json:"entries"`
}

// collection 是一个合集。
type collection struct {
	ID   string `json:"id"`
	Name string `json:"name"`
	// Cover 是合集封面的存储库虚拟路径(/libN/...)。只存引用,绝不把图片本身放进合集条目:
	// 封面可能来自「从存储库选择」的原图,也可能来自上传到独立目录的新图,合集内容不受影响。
	Cover     string            `json:"cover,omitempty"`
	CreatedAt int64             `json:"createdAt"`
	UpdatedAt int64             `json:"updatedAt"`
	Entries   []collectionEntry `json:"entries"`
}

// collectionDoc 是 collections.json 的落盘结构。
type collectionDoc struct {
	Users map[string][]collection `json:"users"`
}

// collectionStore 按账号保存合集,落盘 DataDir/collections.json。
type collectionStore struct {
	mu    sync.Mutex
	users map[string][]collection
	path  string
}

func newCollectionStore(dataDir string) *collectionStore {
	st := &collectionStore{
		users: map[string][]collection{},
		path:  filepath.Join(dataDir, "collections.json"),
	}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc collectionDoc
		if json.Unmarshal(raw, &doc) == nil && doc.Users != nil {
			st.users = doc.Users
			if st.normalizeTimestampsLocked() {
				if err := st.saveLocked(); err != nil {
					log.Printf("合集时间戳迁移后落盘失败: %v", err)
				}
			}
		}
	}
	return st
}

// saveLocked 先写临时文件再原子替换(调用方需持有 mu)。
func (cs *collectionStore) saveLocked() error {
	raw, err := json.MarshalIndent(collectionDoc{Users: cs.users}, "", "  ")
	if err != nil {
		return err
	}
	tmp := cs.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, cs.path)
}

// msThreshold 是「秒级时间戳」与「毫秒级时间戳」的分界(约合公元 5138 年)。
// 项目内统一使用 Unix 秒,早期合集版本曾误用 UnixMilli,故读取时做一次归一。
const msThreshold = 1e11

// normalizeTimestampsLocked 把历史遗留的毫秒时间戳统一为秒,返回是否发生改动。
func (cs *collectionStore) normalizeTimestampsLocked() bool {
	toSec := func(v int64) (int64, bool) {
		if v > msThreshold {
			return v / 1000, true
		}
		return v, false
	}
	changed := false
	for user := range cs.users {
		cols := cs.users[user]
		for i := range cols {
			if v, ok := toSec(cols[i].CreatedAt); ok {
				cols[i].CreatedAt, changed = v, true
			}
			if v, ok := toSec(cols[i].UpdatedAt); ok {
				cols[i].UpdatedAt, changed = v, true
			}
			for j := range cols[i].Entries {
				if v, ok := toSec(cols[i].Entries[j].AddedAt); ok {
					cols[i].Entries[j].AddedAt, changed = v, true
				}
			}
		}
	}
	return changed
}

// cloneCollection 返回一份深拷贝,避免调用方修改内部状态。
// Entries 始终返回非 nil 切片:否则空合集会被 JSON 序列化成 null,
// 前端读取 entries.length 时直接抛错导致整页空白。
func cloneCollection(c collection) collection {
	out := c
	out.Entries = make([]collectionEntry, len(c.Entries))
	copy(out.Entries, c.Entries)
	return out
}

func (cs *collectionStore) existsLocked(user, id string) bool {
	for _, c := range cs.users[user] {
		if c.ID == id {
			return true
		}
	}
	return false
}

func (cs *collectionStore) genID(user string) string {
	for i := 0; i < 20; i++ {
		id := "c" + strconv.FormatInt(time.Now().UnixNano()+int64(i), 36)
		if !cs.existsLocked(user, id) {
			return id
		}
	}
	return "c" + strconv.FormatInt(time.Now().UnixNano(), 36) + strconv.Itoa(rand.Intn(10000))
}

func (cs *collectionStore) idxLocked(user, id string) int {
	for i := range cs.users[user] {
		if cs.users[user][i].ID == id {
			return i
		}
	}
	return -1
}

// list 返回当前账号的合集(按更新时间倒序)的深拷贝。
// 时间戳为秒级,同一秒内新建的多个合集 UpdatedAt 相同,故按倒序构建后稳定排序,
// 保证并列时「后创建的在前」,顺序可预期。
func (cs *collectionStore) list(user string) []collection {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	src := cs.users[user]
	out := make([]collection, 0, len(src))
	for i := len(src) - 1; i >= 0; i-- {
		out = append(out, cloneCollection(src[i]))
	}
	sort.SliceStable(out, func(i, j int) bool { return out[i].UpdatedAt > out[j].UpdatedAt })
	return out
}

func (cs *collectionStore) get(user, id string) (collection, bool) {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	if i := cs.idxLocked(user, id); i >= 0 {
		return cloneCollection(cs.users[user][i]), true
	}
	return collection{}, false
}

func (cs *collectionStore) create(user, name string) (collection, error) {
	name = strings.TrimSpace(name)
	if name == "" {
		return collection{}, errBadReq("合集名称不能为空")
	}
	if len([]rune(name)) > collectionMaxName {
		return collection{}, errBadReq("合集名称过长")
	}
	cs.mu.Lock()
	defer cs.mu.Unlock()
	if len(cs.users[user]) >= collectionMaxPerUser {
		return collection{}, errBadReq("合集数量已达上限")
	}
	now := time.Now().Unix()
	c := collection{
		ID:        cs.genID(user),
		Name:      name,
		CreatedAt: now,
		UpdatedAt: now,
		Entries:   []collectionEntry{},
	}
	cs.users[user] = append(cs.users[user], c)
	if err := cs.saveLocked(); err != nil {
		return collection{}, err
	}
	return cloneCollection(c), nil
}

func (cs *collectionStore) rename(user, id, name string) (collection, error) {
	name = strings.TrimSpace(name)
	if name == "" {
		return collection{}, errBadReq("合集名称不能为空")
	}
	if len([]rune(name)) > collectionMaxName {
		return collection{}, errBadReq("合集名称过长")
	}
	cs.mu.Lock()
	defer cs.mu.Unlock()
	i := cs.idxLocked(user, id)
	if i < 0 {
		return collection{}, errNotFound("合集不存在")
	}
	cs.users[user][i].Name = name
	cs.users[user][i].UpdatedAt = time.Now().Unix()
	if err := cs.saveLocked(); err != nil {
		return collection{}, err
	}
	return cloneCollection(cs.users[user][i]), nil
}

// setCover 只改封面引用(空串 = 清除封面)。
func (cs *collectionStore) setCover(user, id, cover string) (collection, error) {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	i := cs.idxLocked(user, id)
	if i < 0 {
		return collection{}, errNotFound("合集不存在")
	}
	cs.users[user][i].Cover = cover
	cs.users[user][i].UpdatedAt = time.Now().Unix()
	if err := cs.saveLocked(); err != nil {
		return collection{}, err
	}
	return cloneCollection(cs.users[user][i]), nil
}

func (cs *collectionStore) remove(user, id string) error {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	i := cs.idxLocked(user, id)
	if i < 0 {
		return errNotFound("合集不存在")
	}
	cs.users[user] = append(cs.users[user][:i], cs.users[user][i+1:]...)
	return cs.saveLocked()
}

// addEntries 追加条目(按 vpath 去重),超过上限返回错误且不写入。
func (cs *collectionStore) addEntries(user, id string, entries []collectionEntry) (collection, error) {
	if len(entries) == 0 {
		c, ok := cs.get(user, id)
		if !ok {
			return collection{}, errNotFound("合集不存在")
		}
		return c, nil
	}
	cs.mu.Lock()
	defer cs.mu.Unlock()
	i := cs.idxLocked(user, id)
	if i < 0 {
		return collection{}, errNotFound("合集不存在")
	}
	col := &cs.users[user][i]
	seen := make(map[string]bool, len(col.Entries))
	for _, e := range col.Entries {
		seen[e.VPath] = true
	}
	for _, e := range entries {
		if e.VPath == "" || seen[e.VPath] {
			continue
		}
		if len(col.Entries) >= collectionMaxEntries {
			return collection{}, errBadReq("合集条目已达上限")
		}
		col.Entries = append(col.Entries, collectionEntry{
			VPath:   e.VPath,
			Name:    e.Name,
			IsDir:   e.IsDir,
			AddedAt: time.Now().Unix(),
		})
		seen[e.VPath] = true
	}
	col.UpdatedAt = time.Now().Unix()
	if err := cs.saveLocked(); err != nil {
		return collection{}, err
	}
	return cloneCollection(*col), nil
}

func (cs *collectionStore) removeEntries(user, id string, vpaths []string) (collection, error) {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	i := cs.idxLocked(user, id)
	if i < 0 {
		return collection{}, errNotFound("合集不存在")
	}
	col := &cs.users[user][i]
	rm := make(map[string]bool, len(vpaths))
	for _, p := range vpaths {
		rm[strings.TrimSpace(p)] = true
	}
	kept := col.Entries[:0]
	for _, e := range col.Entries {
		if !rm[e.VPath] {
			kept = append(kept, e)
		}
	}
	col.Entries = kept
	col.UpdatedAt = time.Now().Unix()
	if err := cs.saveLocked(); err != nil {
		return collection{}, err
	}
	return cloneCollection(*col), nil
}

// reorderEntries 按给定顺序重排合集条目:order 里出现的条目按其在 order 中的位置排,
// order 未列出的条目保持原相对顺序追加到末尾(只调整顺序,不改条目本身)。
// 用于前端拖拽文件夹 / 文件调整「合集内所有文件」的播放与展示顺序。
func (cs *collectionStore) reorderEntries(user, id string, order []string) (collection, error) {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	i := cs.idxLocked(user, id)
	if i < 0 {
		return collection{}, errNotFound("合集不存在")
	}
	col := &cs.users[user][i]
	pos := make(map[string]int, len(order))
	for idx, p := range order {
		p = strings.TrimSpace(p)
		if p == "" {
			continue
		}
		if _, dup := pos[p]; !dup {
			pos[p] = idx
		}
	}
	listed := make([]collectionEntry, 0, len(col.Entries))
	rest := make([]collectionEntry, 0, len(col.Entries))
	for _, e := range col.Entries {
		if _, has := pos[e.VPath]; has {
			listed = append(listed, e)
			continue
		}
		rest = append(rest, e)
	}
	sort.SliceStable(listed, func(a, b int) bool { return pos[listed[a].VPath] < pos[listed[b].VPath] })
	next := append(listed, rest...)
	col.Entries = next
	col.UpdatedAt = time.Now().Unix()
	if err := cs.saveLocked(); err != nil {
		return collection{}, err
	}
	return cloneCollection(*col), nil
}

// entryVPaths 返回某合集所有条目的 vpath(用于媒体解析)。
func (cs *collectionStore) entryVPaths(user, id string) ([]string, bool) {
	cs.mu.Lock()
	defer cs.mu.Unlock()
	i := cs.idxLocked(user, id)
	if i < 0 {
		return nil, false
	}
	out := make([]string, 0, len(cs.users[user][i].Entries))
	for _, e := range cs.users[user][i].Entries {
		out = append(out, e.VPath)
	}
	return out, true
}

// validCollectionVPath 校验虚拟路径(同播放进度的规则)。
func validCollectionVPath(vpath string) bool {
	return vpath != "" && len(vpath) <= collectionMaxVPath &&
		strings.HasPrefix(vpath, "/") && !strings.Contains(vpath, "..")
}

// ---- HTTP handlers ----

// collectionUserKey 复用播放进度的按账号隔离键(id:userId / name:username / guest)。
func collectionUserKey(r *http.Request) string { return playbackUserKey(r) }

// collectionViewsOf 只 enrich 传入的那一页合集;落盘 JSON 不变。
func (s *Server) collectionViewsOf(cols []collection) []collectionView {
	out := make([]collectionView, 0, len(cols))
	for _, c := range cols {
		entries := make([]collectionEntryView, 0, len(c.Entries))
		for _, e := range c.Entries {
			missing, size := s.listItemMeta(e.VPath)
			entries = append(entries, collectionEntryView{collectionEntry: e, Missing: missing, Size: size})
		}
		out = append(out, collectionView{
			ID: c.ID, Name: c.Name, Cover: c.Cover, CreatedAt: c.CreatedAt, UpdatedAt: c.UpdatedAt, Entries: entries,
		})
	}
	return out
}

// GET /api/collections?limit=&offset= 返回当前账号的合集列表(条目含 missing/size 列表角标字段)。
// 不传 limit 时保持旧行为(全量);分页时只对当前页的合集做条目 enrich。
func (s *Server) handleCollectionsList(w http.ResponseWriter, r *http.Request) {
	raw := s.collections.list(collectionUserKey(r))
	q := r.URL.Query()
	f := parseAggFilter(q)
	if f.active() {
		filtered := make([]collection, 0, len(raw))
		for _, c := range raw {
			ok := f.match(c.Name, "", "", true, 0)
			// 关键词也允许命中合集内条目路径;类型/库/时间仍按合集本身(目录)判断。
			if !ok && f.q != "" {
				for _, e := range c.Entries {
					if strings.Contains(strings.ToLower(e.VPath), f.q) || strings.Contains(strings.ToLower(e.Name), f.q) {
						ok = true
						break
					}
				}
			}
			if ok {
				filtered = append(filtered, c)
			}
		}
		raw = filtered
	}
	p := parsePageSpec(q)
	from, to := p.bounds(len(raw))
	writePageJSON(w, s.collectionViewsOf(raw[from:to]), len(raw), p, f.active())
}

// POST /api/collections {name} 新建合集。
func (s *Server) handleCollectionsCreate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Name string `json:"name"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	c, err := s.collections.create(collectionUserKey(r), req.Name)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, c)
}

// POST /api/collections/update {id, name?, cover?} 合集管理:改名 / 换封面(可只传其一)。
// cover 传空串表示清除封面;必须是存储库里真实存在的图片路径,服务端只保存引用。
func (s *Server) handleCollectionsUpdate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID    string  `json:"id"`
		Name  *string `json:"name"`
		Cover *string `json:"cover"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	user := collectionUserKey(r)
	if _, ok := s.collections.get(user, req.ID); !ok {
		writeErr(w, 404, "合集不存在")
		return
	}
	var c collection
	var err error
	if req.Name != nil {
		c, err = s.collections.rename(user, req.ID, *req.Name)
		if err != nil {
			writeStoreErr(w, err)
			return
		}
	}
	if req.Cover != nil {
		cover := strings.TrimSpace(*req.Cover)
		if cover != "" {
			if !validCollectionVPath(cover) {
				writeErr(w, 400, "封面路径不合法")
				return
			}
			lib, abs, rerr := s.cfg.Resolve(cover)
			if rerr != nil {
				writeErr(w, 400, "封面路径不存在")
				return
			}
			if s.inVault(abs) || s.inTrash(abs) || s.excluded(lib, abs) {
				writeErr(w, 400, "封面不能来自保险箱、排除目录或回收站")
				return
			}
			ext := strings.ToLower(strings.TrimPrefix(filepath.Ext(cover), "."))
			if st, serr := os.Stat(abs); serr != nil || st.IsDir() || !isImageExt(ext) {
				writeErr(w, 400, "封面必须是图片文件")
				return
			}
		}
		c, err = s.collections.setCover(user, req.ID, cover)
		if err != nil {
			writeStoreErr(w, err)
			return
		}
	}
	if req.Name == nil && req.Cover == nil {
		writeErr(w, 400, "没有要修改的字段")
		return
	}
	view := s.collectionViewsOf([]collection{c})[0]
	writeJSON(w, 200, view)
}

// POST /api/collections/delete {id} 删除合集。
func (s *Server) handleCollectionsDelete(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID string `json:"id"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if err := s.collections.remove(collectionUserKey(r), req.ID); err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// POST /api/collections/entries {id, entries:[{vpath}]} 向合集追加条目。
// 服务端会解析 vpath 是否属于存储库、且不在保险箱 / 排除 / 回收站中。
func (s *Server) handleCollectionsEntriesAdd(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID      string `json:"id"`
		Entries []struct {
			VPath string `json:"vpath"`
		} `json:"entries"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	user := collectionUserKey(r)
	if _, ok := s.collections.get(user, req.ID); !ok {
		writeErr(w, 404, "合集不存在")
		return
	}
	var valid []collectionEntry
	for _, e := range req.Entries {
		vp := strings.TrimSpace(e.VPath)
		if !validCollectionVPath(vp) {
			continue
		}
		lib, abs, err := s.cfg.Resolve(vp)
		if err != nil {
			continue
		}
		if s.inVault(abs) || s.excluded(lib, abs) || s.inTrash(abs) {
			continue
		}
		isDir := false
		if st, serr := os.Stat(abs); serr == nil {
			isDir = st.IsDir()
		}
		valid = append(valid, collectionEntry{VPath: vp, Name: BaseVirtual(vp), IsDir: isDir})
	}
	c, err := s.collections.addEntries(user, req.ID, valid)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, c)
}

// POST /api/collections/entries/remove {id, vpaths:[]} 从合集移除条目。
func (s *Server) handleCollectionsEntriesRemove(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID     string   `json:"id"`
		VPaths []string `json:"vpaths"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	c, err := s.collections.removeEntries(collectionUserKey(r), req.ID, req.VPaths)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, c)
}

// POST /api/collections/entries/reorder {id, vpaths:[...]}
// 按 vpaths 的顺序重排合集条目(拖拽文件夹 / 文件调整「合集内所有文件」的顺序)。
func (s *Server) handleCollectionsEntriesReorder(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID     string   `json:"id"`
		VPaths []string `json:"vpaths"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if strings.TrimSpace(req.ID) == "" {
		writeErr(w, 400, "缺少 id")
		return
	}
	c, err := s.collections.reorderEntries(collectionUserKey(r), req.ID, req.VPaths)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, c)
}

// GET /api/collections/media?id=...&type=video&sort=&offset=&limit=
// 解析合集条目为可观看媒体列表(绕过 MediaHide)。
func (s *Server) handleCollectionsMedia(w http.ResponseWriter, r *http.Request) {
	if s.index == nil {
		writeErr(w, 503, "索引未启用")
		return
	}
	id := r.URL.Query().Get("id")
	if id == "" {
		writeErr(w, 400, "缺少 id")
		return
	}
	kind := r.URL.Query().Get("type")
	if kind == "" {
		kind = "video"
	}
	sortBy := r.URL.Query().Get("sort")
	orderByEntry := r.URL.Query().Get("order") == "entry"
	offset, _ := strconv.Atoi(r.URL.Query().Get("offset"))
	limit, _ := strconv.Atoi(r.URL.Query().Get("limit"))
	vpaths, ok := s.collections.entryVPaths(collectionUserKey(r), id)
	if !ok {
		writeErr(w, 404, "合集不存在")
		return
	}
	var hits []IndexHit
	var err error
	if orderByEntry {
		// 合集详情「合集内所有文件」按条目顺序铺开:第一个文件夹的文件排完,
		// 再接第二个文件夹(每个文件夹内部按名称自然序),直接排在最后的文件条目保持原位。
		hits, err = s.index.MediaUnderPathsOrdered(kind, vpaths, sortBy, offset, limit)
	} else {
		hits, err = s.index.MediaUnderPaths(kind, vpaths, sortBy, offset, limit)
	}
	if err != nil {
		writeErr(w, 500, "查询失败: "+err.Error())
		return
	}
	writeJSON(w, 200, s.filterHits(hits, SearchModeFile))
}
