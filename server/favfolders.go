package main

import (
	"encoding/json"
	"log"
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
//  收藏夹(收藏分组):把分散在不同目录里的文件 / 文件夹归到一个「收藏夹」,
//  和「我的收藏」是同一套语义(只是入口),不会移动或复制任何文件。
//  数据落盘 DataDir/favfolders.json,按账号隔离,多设备通过同一账号同步。
//  与「合集」的区别:合集用于媒体聚合观看,收藏夹是文件入口分组,条目同样
//  记录 vpath / name / isDir,不做媒体过滤(合集额外绕过 MediaHide)。
// ============================================================

const (
	favFolderMaxPerUser = 200
	favFolderMaxEntries = 5000
	favFolderMaxName    = 100
	favFolderMaxVPath   = 4096
)

// favFolderEntry 是收藏夹里的一条:文件或目录。
type favFolderEntry struct {
	VPath   string `json:"vpath"`
	Name    string `json:"name"`
	IsDir   bool   `json:"isDir"`
	AddedAt int64  `json:"addedAt"`
}

// favFolder 是一个收藏夹。
type favFolder struct {
	ID        string           `json:"id"`
	Name      string           `json:"name"`
	CreatedAt int64            `json:"createdAt"`
	UpdatedAt int64            `json:"updatedAt"`
	Entries   []favFolderEntry `json:"entries"`
}

// favFolderDoc 是 favfolders.json 的落盘结构。
type favFolderDoc struct {
	Users map[string][]favFolder `json:"users"`
}

// favFolderStore 按账号保存收藏夹,落盘 DataDir/favfolders.json。
type favFolderStore struct {
	mu    sync.Mutex
	users map[string][]favFolder
	path  string
}

func newFavFolderStore(dataDir string) *favFolderStore {
	st := &favFolderStore{
		users: map[string][]favFolder{},
		path:  filepath.Join(dataDir, "favfolders.json"),
	}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc favFolderDoc
		if json.Unmarshal(raw, &doc) == nil && doc.Users != nil {
			st.users = doc.Users
		}
	}
	return st
}

// saveLocked 先写临时文件再原子替换(调用方需持有 mu)。
func (st *favFolderStore) saveLocked() error {
	raw, err := json.MarshalIndent(favFolderDoc{Users: st.users}, "", "  ")
	if err != nil {
		return err
	}
	tmp := st.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, st.path)
}

// list 返回某账号的收藏夹(浅拷贝,调用方不可改内部切片)。
func (st *favFolderStore) list(user string) []favFolder {
	st.mu.Lock()
	defer st.mu.Unlock()
	out := make([]favFolder, len(st.users[user]))
	copy(out, st.users[user])
	return out
}

func (st *favFolderStore) get(user, id string) (favFolder, bool) {
	st.mu.Lock()
	defer st.mu.Unlock()
	for _, f := range st.users[user] {
		if f.ID == id {
			return f, true
		}
	}
	return favFolder{}, false
}

// normalizeFavFolderName 校验并规整名称。
func normalizeFavFolderName(raw string) (string, error) {
	name := strings.TrimSpace(raw)
	if name == "" {
		return "", errBadReq("收藏夹名称不能为空")
	}
	if len([]rune(name)) > favFolderMaxName {
		return "", errBadReq("收藏夹名称过长")
	}
	return name, nil
}

func newFavFolderID(now int64) string {
	return "ff_" + strconv.FormatInt(now, 10) + "_" + strconv.FormatInt(now%1000, 10)
}

// uniqueFavFolderID 在 newFavFolderID 基础上保证不与已有收藏夹冲突:
// 同一秒内连续创建多个收藏夹时(如导入/脚本批量创建),时间戳 ID 会相同,
// 导致后续对其中一个的改名/删除/加条目命中错误的收藏夹,这里追加递增序号。
func uniqueFavFolderID(list []favFolder, now int64) string {
	base := newFavFolderID(now)
	used := make(map[string]bool, len(list))
	for _, f := range list {
		used[f.ID] = true
	}
	if !used[base] {
		return base
	}
	for i := 2; ; i++ {
		id := base + "_" + strconv.Itoa(i)
		if !used[id] {
			return id
		}
	}
}

func (st *favFolderStore) create(user, name string) (favFolder, error) {
	n, err := normalizeFavFolderName(name)
	if err != nil {
		return favFolder{}, err
	}
	st.mu.Lock()
	defer st.mu.Unlock()
	list := st.users[user]
	if len(list) >= favFolderMaxPerUser {
		return favFolder{}, errBadReq("收藏夹数量已达上限")
	}
	now := time.Now().Unix()
	f := favFolder{ID: uniqueFavFolderID(list, now), Name: n, CreatedAt: now, UpdatedAt: now, Entries: []favFolderEntry{}}
	st.users[user] = append(list, f)
	if err := st.saveLocked(); err != nil {
		return favFolder{}, err
	}
	return f, nil
}

func (st *favFolderStore) rename(user, id, name string) (favFolder, error) {
	n, err := normalizeFavFolderName(name)
	if err != nil {
		return favFolder{}, err
	}
	st.mu.Lock()
	defer st.mu.Unlock()
	list := st.users[user]
	for i := range list {
		if list[i].ID != id {
			continue
		}
		list[i].Name = n
		list[i].UpdatedAt = time.Now().Unix()
		if err := st.saveLocked(); err != nil {
			return favFolder{}, err
		}
		return list[i], nil
	}
	return favFolder{}, errNotFound("收藏夹不存在")
}

func (st *favFolderStore) remove(user, id string) error {
	st.mu.Lock()
	defer st.mu.Unlock()
	list := st.users[user]
	for i := range list {
		if list[i].ID != id {
			continue
		}
		list = append(list[:i], list[i+1:]...)
		st.users[user] = list
		return st.saveLocked()
	}
	return errNotFound("收藏夹不存在")
}

// addEntries 追加条目(按 vpath 去重,已存在的忽略)。
func (st *favFolderStore) addEntries(user, id string, entries []favFolderEntry) (favFolder, error) {
	st.mu.Lock()
	defer st.mu.Unlock()
	list := st.users[user]
	for i := range list {
		if list[i].ID != id {
			continue
		}
		now := time.Now().Unix()
		seen := make(map[string]bool, len(list[i].Entries))
		for _, e := range list[i].Entries {
			seen[e.VPath] = true
		}
		for _, e := range entries {
			if seen[e.VPath] {
				continue
			}
			if len(list[i].Entries) >= favFolderMaxEntries {
				break
			}
			e.AddedAt = now
			list[i].Entries = append(list[i].Entries, e)
			seen[e.VPath] = true
		}
		list[i].UpdatedAt = now
		if err := st.saveLocked(); err != nil {
			return favFolder{}, err
		}
		return list[i], nil
	}
	return favFolder{}, errNotFound("收藏夹不存在")
}

// removeEntries 从收藏夹移除若干 vpath。
func (st *favFolderStore) removeEntries(user, id string, vpaths []string) (favFolder, error) {
	drop := make(map[string]bool, len(vpaths))
	for _, vp := range vpaths {
		drop[strings.TrimSpace(vp)] = true
	}
	st.mu.Lock()
	defer st.mu.Unlock()
	list := st.users[user]
	for i := range list {
		if list[i].ID != id {
			continue
		}
		kept := list[i].Entries[:0]
		for _, e := range list[i].Entries {
			if !drop[e.VPath] {
				kept = append(kept, e)
			}
		}
		list[i].Entries = kept
		list[i].UpdatedAt = time.Now().Unix()
		if err := st.saveLocked(); err != nil {
			return favFolder{}, err
		}
		return list[i], nil
	}
	return favFolder{}, errNotFound("收藏夹不存在")
}

// moveEntries 把当前收藏夹里的若干条目原样移入另一个收藏夹(同账号原子操作:
// 目标容量不足时整体报错,不改动任何一个收藏夹;目标已有同名条目不重复添加)。
func (st *favFolderStore) moveEntries(user, fromID, toID string, vpaths []string) (favFolder, favFolder, error) {
	fromID = strings.TrimSpace(fromID)
	toID = strings.TrimSpace(toID)
	if fromID == "" || toID == "" {
		return favFolder{}, favFolder{}, errBadReq("缺少收藏夹 ID")
	}
	if fromID == toID {
		return favFolder{}, favFolder{}, errBadReq("目标收藏夹不能与当前收藏夹相同")
	}
	want := make(map[string]bool, len(vpaths))
	for _, vp := range vpaths {
		if vp = strings.TrimSpace(vp); vp != "" {
			want[vp] = true
		}
	}
	if len(want) == 0 {
		return favFolder{}, favFolder{}, errBadReq("请选择要移入的条目")
	}
	st.mu.Lock()
	defer st.mu.Unlock()
	list := st.users[user]
	fi, ti := -1, -1
	for i := range list {
		if list[i].ID == fromID {
			fi = i
		}
		if list[i].ID == toID {
			ti = i
		}
	}
	if fi < 0 || ti < 0 {
		return favFolder{}, favFolder{}, errNotFound("收藏夹不存在")
	}
	src, dst := list[fi], list[ti]
	// 复制一份条目切片,避免切片底层数组共享导致失败前就地改动。
	moved := make([]favFolderEntry, 0, len(src.Entries))
	kept := make([]favFolderEntry, 0, len(src.Entries))
	matched := 0
	for _, e := range src.Entries {
		if want[e.VPath] {
			moved = append(moved, e)
			matched++
		} else {
			kept = append(kept, e)
		}
	}
	if matched == 0 {
		return favFolder{}, favFolder{}, errBadReq("所选条目不在当前收藏夹中")
	}
	have := make(map[string]bool, len(dst.Entries))
	for _, e := range dst.Entries {
		have[e.VPath] = true
	}
	need := 0
	for _, e := range moved {
		if !have[e.VPath] {
			need++
		}
	}
	if len(dst.Entries)+need > favFolderMaxEntries {
		return favFolder{}, favFolder{}, errBadReq("目标收藏夹条目已满,无法移入")
	}
	now := time.Now().Unix()
	nextDst := make([]favFolderEntry, len(dst.Entries), len(dst.Entries)+need)
	copy(nextDst, dst.Entries)
	for _, e := range moved {
		if have[e.VPath] {
			continue
		}
		e.AddedAt = now
		nextDst = append(nextDst, e)
		have[e.VPath] = true
	}
	src.Entries = kept
	src.UpdatedAt = now
	dst.Entries = nextDst
	dst.UpdatedAt = now
	list[fi], list[ti] = src, dst
	st.users[user] = list
	if err := st.saveLocked(); err != nil {
		return favFolder{}, favFolder{}, err
	}
	return src, dst, nil
}

// entryVPaths 返回收藏夹内的 vpath 列表(用于「打开收藏夹」)。
func (st *favFolderStore) entryVPaths(user, id string) ([]string, bool) {
	st.mu.Lock()
	defer st.mu.Unlock()
	for _, f := range st.users[user] {
		if f.ID != id {
			continue
		}
		out := make([]string, 0, len(f.Entries))
		for _, e := range f.Entries {
			out = append(out, e.VPath)
		}
		sort.Strings(out)
		return out, true
	}
	return nil, false
}

// ---- HTTP handlers ----

// GET /api/favfolders 返回当前账号的收藏夹列表。
func (s *Server) handleFavFoldersList(w http.ResponseWriter, r *http.Request) {
	items := s.favFolders.list(favoriteUserKey(r))
	if items == nil {
		items = []favFolder{}
	}
	writeJSON(w, 200, map[string]any{"items": items})
}

// POST /api/favfolders {name} 新建收藏夹。
func (s *Server) handleFavFoldersCreate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Name string `json:"name"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	f, err := s.favFolders.create(favoriteUserKey(r), req.Name)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, f)
}

// POST /api/favfolders/update {id,name} 重命名收藏夹。
func (s *Server) handleFavFoldersUpdate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID   string `json:"id"`
		Name string `json:"name"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	f, err := s.favFolders.rename(favoriteUserKey(r), req.ID, req.Name)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, f)
}

// POST /api/favfolders/delete {id} 删除收藏夹(不动原文件)。
func (s *Server) handleFavFoldersDelete(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID string `json:"id"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if err := s.favFolders.remove(favoriteUserKey(r), req.ID); err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// POST /api/favfolders/entries/move {fromId,toId,vpaths:[]} 把条目从当前收藏夹移入另一个收藏夹。
func (s *Server) handleFavFoldersEntriesMove(w http.ResponseWriter, r *http.Request) {
	var req struct {
		FromID string   `json:"fromId"`
		ToID   string   `json:"toId"`
		VPaths []string `json:"vpaths"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	from, to, err := s.favFolders.moveEntries(favoriteUserKey(r), req.FromID, req.ToID, req.VPaths)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, map[string]any{"from": from, "to": to})
}

// POST /api/favfolders/entries {id, vpaths:[]} 向收藏夹追加条目。
// 路径必须属于存储库、且不在保险箱 / 排除 / 回收站中。
func (s *Server) handleFavFoldersEntriesAdd(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID     string   `json:"id"`
		VPaths []string `json:"vpaths"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if len(req.VPaths) == 0 {
		writeErr(w, 400, "没有可加入的路径")
		return
	}
	var valid []favFolderEntry
	for _, raw := range req.VPaths {
		vp := normalizeVPath(raw)
		if vp == "" || len(vp) > favFolderMaxVPath {
			continue
		}
		lib, abs, err := s.cfg.Resolve(vp)
		if err != nil || lib == nil {
			continue
		}
		if s.inVault(abs) || s.excluded(lib, abs) || s.inTrash(abs) {
			continue
		}
		st, serr := os.Stat(abs)
		if serr != nil {
			continue
		}
		valid = append(valid, favFolderEntry{VPath: vp, Name: BaseVirtual(vp), IsDir: st.IsDir()})
	}
	if len(valid) == 0 {
		writeErr(w, 400, "没有可加入的路径")
		return
	}
	f, err := s.favFolders.addEntries(favoriteUserKey(r), req.ID, valid)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	log.Printf("收藏夹 %s 追加 %d 项", req.ID, len(valid))
	writeJSON(w, 200, f)
}

// POST /api/favfolders/entries/remove {id, vpaths:[]} 从收藏夹移除条目。
func (s *Server) handleFavFoldersEntriesRemove(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID     string   `json:"id"`
		VPaths []string `json:"vpaths"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	f, err := s.favFolders.removeEntries(favoriteUserKey(r), req.ID, req.VPaths)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, f)
}
