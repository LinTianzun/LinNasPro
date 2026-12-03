package main

import (
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  保险箱系列(Vault Series):用户自建的「合集」——把保险箱里散落在不同目录的
//  文件组织成一条线(例如「春节照片」)。数据落盘 DataDir/vault_series.json,
//  按用户名隔离;只存元数据(名称 + 保险箱内相对路径),文件本身仍在保险箱里。
//  所有接口都要求保险箱已解锁,避免未解锁时泄露文件名。
// ============================================================

const (
	vaultSeriesMaxPerUser = 100
	vaultSeriesMaxItems   = 500
	vaultSeriesMaxName    = 40
	vaultSeriesMaxPath    = 1024
)

// vaultSeries 是一条系列。
type vaultSeries struct {
	ID        string   `json:"id"`
	Name      string   `json:"name"`
	CreatedAt int64    `json:"createdAt"`
	UpdatedAt int64    `json:"updatedAt"`
	Paths     []string `json:"paths"`
}

type vaultSeriesDoc struct {
	Users map[string][]vaultSeries `json:"users"`
}

type vaultSeriesStore struct {
	mu    sync.Mutex
	users map[string][]vaultSeries
	path  string
}

func newVaultSeriesStore(dataDir string) *vaultSeriesStore {
	st := &vaultSeriesStore{
		users: map[string][]vaultSeries{},
		path:  filepath.Join(dataDir, "vault_series.json"),
	}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc vaultSeriesDoc
		if json.Unmarshal(raw, &doc) == nil && doc.Users != nil {
			st.users = doc.Users
		}
	}
	return st
}

func (vs *vaultSeriesStore) saveLocked() error {
	raw, err := json.MarshalIndent(vaultSeriesDoc{Users: vs.users}, "", "  ")
	if err != nil {
		return err
	}
	tmp := vs.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, vs.path)
}

func cloneVaultSeries(s vaultSeries) vaultSeries {
	out := s
	out.Paths = make([]string, len(s.Paths))
	copy(out.Paths, s.Paths)
	if out.Paths == nil {
		out.Paths = []string{}
	}
	return out
}

func normalizeSeriesName(raw string) (string, error) {
	name := strings.TrimSpace(raw)
	if name == "" {
		return "", errBadReq("系列名称不能为空")
	}
	if len([]rune(name)) > vaultSeriesMaxName {
		return "", errBadReq("系列名称太长")
	}
	return name, nil
}

/** 归一化保险箱内相对路径:必须以 / 开头、拒绝 .. 与空串。 */
func normalizeSeriesPath(raw string) (string, bool) {
	p := strings.TrimSpace(strings.ReplaceAll(raw, "\\", "/"))
	if p == "" || len(p) > vaultSeriesMaxPath {
		return "", false
	}
	if !strings.HasPrefix(p, "/") {
		p = "/" + p
	}
	for _, seg := range strings.Split(p, "/") {
		if seg == ".." {
			return "", false
		}
	}
	return p, true
}

func (vs *vaultSeriesStore) list(user string) []vaultSeries {
	vs.mu.Lock()
	defer vs.mu.Unlock()
	items := make([]vaultSeries, 0, len(vs.users[user]))
	for _, s := range vs.users[user] {
		items = append(items, cloneVaultSeries(s))
	}
	sort.Slice(items, func(i, j int) bool {
		if items[i].UpdatedAt != items[j].UpdatedAt {
			return items[i].UpdatedAt > items[j].UpdatedAt
		}
		// 同一秒内多次变更时按 id 倒序,保证「后建的在前面」且顺序稳定。
		return items[i].ID > items[j].ID
	})
	return items
}

func (vs *vaultSeriesStore) create(user, name string) (vaultSeries, error) {
	if len(vs.list(user)) >= vaultSeriesMaxPerUser {
		return vaultSeries{}, errBadReq("系列数量已达上限")
	}
	now := time.Now().Unix()
	s := vaultSeries{
		ID:        newSeriesID(now),
		Name:      name,
		CreatedAt: now,
		UpdatedAt: now,
		Paths:     []string{},
	}
	vs.mu.Lock()
	vs.users[user] = append(vs.users[user], s)
	err := vs.saveLocked()
	vs.mu.Unlock()
	if err != nil {
		return vaultSeries{}, err
	}
	return cloneVaultSeries(s), nil
}

var seriesSeq int64

func newSeriesID(now int64) string {
	// 时间戳 + 进程内自增,避免同一秒创建多个系列时撞 id。
	seriesSeq++
	return "vs_" + itoa64(now) + "_" + itoa64(seriesSeq)
}

func itoa64(n int64) string {
	if n == 0 {
		return "0"
	}
	var b []byte
	for n > 0 {
		b = append([]byte{byte('0' + n%10)}, b...)
		n /= 10
	}
	return string(b)
}

func (vs *vaultSeriesStore) update(user, id, name string) (vaultSeries, error) {
	vs.mu.Lock()
	defer vs.mu.Unlock()
	list := vs.users[user]
	for i := range list {
		if list[i].ID != id {
			continue
		}
		list[i].Name = name
		list[i].UpdatedAt = time.Now().Unix()
		vs.users[user] = list
		if err := vs.saveLocked(); err != nil {
			return vaultSeries{}, err
		}
		return cloneVaultSeries(list[i]), nil
	}
	return vaultSeries{}, errNotFound("系列不存在")
}

func (vs *vaultSeriesStore) remove(user, id string) error {
	vs.mu.Lock()
	defer vs.mu.Unlock()
	list := vs.users[user]
	for i := range list {
		if list[i].ID != id {
			continue
		}
		vs.users[user] = append(list[:i], list[i+1:]...)
		return vs.saveLocked()
	}
	return errNotFound("系列不存在")
}

func (vs *vaultSeriesStore) addPaths(user, id string, paths []string) (vaultSeries, error) {
	vs.mu.Lock()
	defer vs.mu.Unlock()
	list := vs.users[user]
	for i := range list {
		if list[i].ID != id {
			continue
		}
		seen := map[string]bool{}
		for _, p := range list[i].Paths {
			seen[p] = true
		}
		for _, p := range paths {
			if len(list[i].Paths) >= vaultSeriesMaxItems {
				break
			}
			if seen[p] {
				continue
			}
			seen[p] = true
			list[i].Paths = append(list[i].Paths, p)
		}
		list[i].UpdatedAt = time.Now().Unix()
		vs.users[user] = list
		if err := vs.saveLocked(); err != nil {
			return vaultSeries{}, err
		}
		return cloneVaultSeries(list[i]), nil
	}
	return vaultSeries{}, errNotFound("系列不存在")
}

func (vs *vaultSeriesStore) removePaths(user, id string, paths []string) (vaultSeries, error) {
	drop := map[string]bool{}
	for _, p := range paths {
		drop[p] = true
	}
	vs.mu.Lock()
	defer vs.mu.Unlock()
	list := vs.users[user]
	for i := range list {
		if list[i].ID != id {
			continue
		}
		kept := make([]string, 0, len(list[i].Paths))
		for _, p := range list[i].Paths {
			if !drop[p] {
				kept = append(kept, p)
			}
		}
		list[i].Paths = kept
		list[i].UpdatedAt = time.Now().Unix()
		vs.users[user] = list
		if err := vs.saveLocked(); err != nil {
			return vaultSeries{}, err
		}
		return cloneVaultSeries(list[i]), nil
	}
	return vaultSeries{}, errNotFound("系列不存在")
}

// ---------- HTTP ----------

/** seriesOwner 校验解锁状态并返回用户名;失败时已经写过响应。 */
func (s *Server) seriesOwner(w http.ResponseWriter, r *http.Request) (string, bool) {
	if s.vaultSeries == nil {
		writeErr(w, 503, "系列功能未初始化")
		return "", false
	}
	mk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return "", false
	}
	zeroKeyBytes(mk)
	user := currentUserName(r)
	if user == "" {
		writeErr(w, 401, "未登录")
		return "", false
	}
	return user, true
}

func (s *Server) handleVaultSeriesList(w http.ResponseWriter, r *http.Request) {
	user, ok := s.seriesOwner(w, r)
	if !ok {
		return
	}
	writeJSON(w, 200, map[string]any{"items": s.vaultSeries.list(user)})
}

func (s *Server) handleVaultSeriesCreate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.seriesOwner(w, r)
	if !ok {
		return
	}
	var req struct {
		Name string `json:"name"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	name, err := normalizeSeriesName(req.Name)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s2, err := s.vaultSeries.create(user, name)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, s2)
}

func (s *Server) handleVaultSeriesUpdate(w http.ResponseWriter, r *http.Request) {
	user, ok := s.seriesOwner(w, r)
	if !ok {
		return
	}
	var req struct {
		ID   string `json:"id"`
		Name string `json:"name"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	name, err := normalizeSeriesName(req.Name)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s2, err := s.vaultSeries.update(user, req.ID, name)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, s2)
}

func (s *Server) handleVaultSeriesDelete(w http.ResponseWriter, r *http.Request) {
	user, ok := s.seriesOwner(w, r)
	if !ok {
		return
	}
	var req struct {
		ID string `json:"id"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if err := s.vaultSeries.remove(user, req.ID); err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true})
}

func (s *Server) handleVaultSeriesEntries(w http.ResponseWriter, r *http.Request) {
	user, ok := s.seriesOwner(w, r)
	if !ok {
		return
	}
	var req struct {
		ID    string   `json:"id"`
		Paths []string `json:"paths"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	paths := make([]string, 0, len(req.Paths))
	for _, raw := range req.Paths {
		p, ok := normalizeSeriesPath(raw)
		if !ok {
			continue
		}
		paths = append(paths, p)
	}
	if len(paths) == 0 {
		writeErr(w, 400, "没有可加入的路径")
		return
	}
	s2, err := s.vaultSeries.addPaths(user, req.ID, paths)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, s2)
}

func (s *Server) handleVaultSeriesRemoveEntries(w http.ResponseWriter, r *http.Request) {
	user, ok := s.seriesOwner(w, r)
	if !ok {
		return
	}
	var req struct {
		ID    string   `json:"id"`
		Paths []string `json:"paths"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	paths := make([]string, 0, len(req.Paths))
	for _, raw := range req.Paths {
		if p, ok := normalizeSeriesPath(raw); ok {
			paths = append(paths, p)
		}
	}
	s2, err := s.vaultSeries.removePaths(user, req.ID, paths)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, s2)
}
