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

// 系列封面三选一:空(自动取第一张图/视频缩略图)、"@/<相对路径>"(保险箱内文件)、
// 自定义 HTTP(S) 外链。纯色封面在客户端本地推导,不落盘。
const (
	vaultSeriesCoverVaultPrefix = "@"
	vaultSeriesMaxCover         = 2048
)

// vaultSeries 是一条系列。
type vaultSeries struct {
	ID        string   `json:"id"`
	Name      string   `json:"name"`
	CreatedAt int64    `json:"createdAt"`
	UpdatedAt int64    `json:"updatedAt"`
	Paths     []string `json:"paths"`
	// Cover 是自定义封面;空串表示「跟随第一张媒体」。
	Cover string `json:"cover,omitempty"`
	// Order 是手动排序(「向上/向下」调整);不落盘进 Paths 本身,保持加入顺序。
	Order []string `json:"order,omitempty"`
	// Color 是纯色封面名(客户端调色板里挑一个),与 Cover 互斥优先于自动封面。
	Color string `json:"color,omitempty"`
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
	if out.Order != nil {
		cp := make([]string, len(out.Order))
		copy(cp, out.Order)
		out.Order = cp
	}
	return out
}

/** 校验封面值:空 = 自动;@/路径 = 保险箱内文件;http(s):// = 外链。 */
func normalizeSeriesCover(raw string) (string, error) {
	c := strings.TrimSpace(raw)
	if c == "" {
		return "", nil
	}
	if len(c) > vaultSeriesMaxCover {
		return "", errBadReq("封面链接太长")
	}
	if strings.HasPrefix(strings.ToLower(c), "http://") || strings.HasPrefix(strings.ToLower(c), "https://") {
		return c, nil
	}
	if strings.HasPrefix(c, vaultSeriesCoverVaultPrefix) {
		p, ok := normalizeSeriesPath(strings.TrimPrefix(c, vaultSeriesCoverVaultPrefix))
		if !ok {
			return "", errBadReq("封面路径不合法")
		}
		return vaultSeriesCoverVaultPrefix + p, nil
	}
	return "", errBadReq("封面只能是保险箱内文件或 http(s) 链接")
}

/** 调色板名:小写字母/数字/短横线,最多 24 字。 */
func normalizeSeriesColor(raw string) (string, error) {
	c := strings.ToLower(strings.TrimSpace(raw))
	if c == "" {
		return "", nil
	}
	if len(c) > 24 {
		return "", errBadReq("封面颜色名太长")
	}
	for _, r := range c {
		if (r >= 'a' && r <= 'z') || (r >= '0' && r <= '9') || r == '-' {
			continue
		}
		return "", errBadReq("封面颜色名不合法")
	}
	return c, nil
}

/** 手动排序:order 里出现的已知路径按序在前,其余(新加入的)保持原相对顺序追加。 */
func orderedPaths(paths, order []string) []string {
	if len(order) == 0 {
		return paths
	}
	known := make(map[string]bool, len(paths))
	for _, p := range paths {
		known[p] = true
	}
	out := make([]string, 0, len(paths))
	used := make(map[string]bool, len(paths))
	for _, p := range order {
		if !known[p] || used[p] {
			continue
		}
		used[p] = true
		out = append(out, p)
	}
	for _, p := range paths {
		if !used[p] {
			out = append(out, p)
		}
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

// normalizeSeriesPath 校验系列里记录的一条路径:必须以 / 开头、拒绝 . / .. 与空串。
// 以 / 结尾表示「文件夹」:在系列里展开成文件夹内的文件,而不是一个点进去没有内容的空文件夹。
func normalizeSeriesPath(raw string) (string, bool) {
	p := strings.TrimSpace(strings.ReplaceAll(raw, "\\", "/"))
	if p == "" || len(p) > vaultSeriesMaxPath || strings.ContainsRune(p, 0) {
		return "", false
	}
	if !strings.HasPrefix(p, "/") {
		p = "/" + p
	}
	isDir := strings.HasSuffix(p, "/")
	for _, seg := range strings.Split(strings.TrimSuffix(p, "/"), "/") {
		if seg == ".." || seg == "." {
			return "", false
		}
	}
	if isDir && strings.Trim(p, "/") == "" {
		return "", false
	}
	return p, true
}

func (vs *vaultSeriesStore) list(user string) []vaultSeries {
	vs.mu.Lock()
	defer vs.mu.Unlock()
	items := make([]vaultSeries, 0, len(vs.users[user]))
	for _, s := range vs.users[user] {
		c := cloneVaultSeries(s)
		if len(c.Order) > 0 {
			c.Paths = orderedPaths(c.Paths, c.Order)
			c.Order = nil
		}
		items = append(items, c)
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

func (vs *vaultSeriesStore) find(user, id string) (vaultSeries, error) {
	vs.mu.Lock()
	defer vs.mu.Unlock()
	for _, s := range vs.users[user] {
		if s.ID == id {
			c := cloneVaultSeries(s)
			if len(c.Order) > 0 {
				c.Paths = orderedPaths(c.Paths, c.Order)
				c.Order = nil
			}
			return c, nil
		}
	}
	return vaultSeries{}, errNotFound("系列不存在")
}

/** 改封面:cover 空串 = 恢复自动封面;color 与 cover 同时设置时以 cover 为准。 */
func (vs *vaultSeriesStore) setCover(user, id, cover, color string) (vaultSeries, error) {
	vs.mu.Lock()
	defer vs.mu.Unlock()
	list := vs.users[user]
	for i := range list {
		if list[i].ID != id {
			continue
		}
		if cover != "" {
			list[i].Cover = cover
			list[i].Color = ""
		} else if color != "" {
			list[i].Color = color
			list[i].Cover = ""
		} else {
			list[i].Cover = ""
			list[i].Color = ""
		}
		list[i].UpdatedAt = time.Now().Unix()
		vs.users[user] = list
		if err := vs.saveLocked(); err != nil {
			return vaultSeries{}, err
		}
		order := cloneVaultSeries(list[i]).Order
		out := cloneVaultSeries(list[i])
		out.Paths = orderedPaths(out.Paths, order)
		out.Order = nil
		return out, nil
	}
	return vaultSeries{}, errNotFound("系列不存在")
}

/** 整列表覆盖排序:order 必须是当前条目的某个排列(未知路径忽略、缺失的补在后面)。 */
func (vs *vaultSeriesStore) reorder(user, id string, order []string) (vaultSeries, error) {
	vs.mu.Lock()
	defer vs.mu.Unlock()
	list := vs.users[user]
	for i := range list {
		if list[i].ID != id {
			continue
		}
		list[i].Paths = orderedPaths(list[i].Paths, order)
		list[i].Order = nil
		list[i].UpdatedAt = time.Now().Unix()
		vs.users[user] = list
		if err := vs.saveLocked(); err != nil {
			return vaultSeries{}, err
		}
		return cloneVaultSeries(list[i]), nil
	}
	return vaultSeries{}, errNotFound("系列不存在")
}

/** 单条上移/下移 delta 格(负=上移);越界时原地不动。 */
func (vs *vaultSeriesStore) movePath(user, id, path string, delta int) (vaultSeries, error) {
	vs.mu.Lock()
	defer vs.mu.Unlock()
	list := vs.users[user]
	for i := range list {
		if list[i].ID != id {
			continue
		}
		cur := orderedPaths(list[i].Paths, list[i].Order)
		from := -1
		for j, p := range cur {
			if p == path {
				from = j
				break
			}
		}
		if from < 0 {
			return vaultSeries{}, errNotFound("条目不在系列里")
		}
		to := from + delta
		if to < 0 {
			to = 0
		}
		if to > len(cur)-1 {
			to = len(cur) - 1
		}
		if to != from {
			it := cur[from]
			if to > from {
				copy(cur[from:], cur[from+1:to+1])
			} else {
				copy(cur[to+1:from+1], cur[to:from])
			}
			cur[to] = it
		}
		list[i].Paths = cur
		list[i].Order = nil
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

// ---------- 路径跟随(移动/重命名后自动改写系列路径) ----------

// seriesPathForm 把任意形式的相对路径归一成系列里存储的形状:以 / 开头、\ 转 /。
func seriesPathForm(p string) string {
	p = strings.TrimSpace(strings.ReplaceAll(p, "\\", "/"))
	p = "/" + strings.TrimPrefix(p, "/")
	if p == "/" {
		return ""
	}
	return p
}

// rewriteSeriesPath 把单条路径按前缀改写:等于 oldPrefix,或位于 oldPrefix 目录之下
// (oldPrefix + "/")时替换前缀;其余原样返回 ok=false。
func rewriteSeriesPath(p, oldPrefix, newPrefix string) (string, bool) {
	if p == oldPrefix {
		return newPrefix, true
	}
	if strings.HasPrefix(p, oldPrefix+"/") {
		return newPrefix + p[len(oldPrefix):], true
	}
	return p, false
}

// rewriteSeriesSlice 批量改写并去重(保留首次出现顺序),返回改写后的切片与被改写的条目数。
func rewriteSeriesSlice(paths []string, oldPrefix, newPrefix string) ([]string, int) {
	if len(paths) == 0 {
		return paths, 0
	}
	out := make([]string, 0, len(paths))
	seen := make(map[string]bool, len(paths))
	n := 0
	for _, p := range paths {
		np, ok := rewriteSeriesPath(p, oldPrefix, newPrefix)
		if ok {
			n++
		}
		if seen[np] {
			continue
		}
		seen[np] = true
		out = append(out, np)
	}
	return out, n
}

// rewritePaths 把一个用户所有系列里以 oldPrefix 开头的路径改写为 newPrefix,
// 覆盖 Paths、Order 与「@/路径」形式的 Cover;仅在有变化时落盘,返回改写的条目数。
// 目录移动时 oldPrefix 之下所有子路径会一并改前缀;新旧路径同时存在时自动去重。
func (vs *vaultSeriesStore) rewritePaths(user, oldPrefix, newPrefix string) (int, error) {
	oldPrefix = seriesPathForm(oldPrefix)
	newPrefix = seriesPathForm(newPrefix)
	if oldPrefix == "" || newPrefix == "" || oldPrefix == newPrefix {
		return 0, nil
	}
	vs.mu.Lock()
	defer vs.mu.Unlock()
	list := vs.users[user]
	changed := 0
	dirty := false
	for i := range list {
		seriesChanged := false
		if len(list[i].Paths) > 0 {
			if np, n := rewriteSeriesSlice(list[i].Paths, oldPrefix, newPrefix); n > 0 {
				list[i].Paths = np
				changed += n
				seriesChanged = true
			}
		}
		if len(list[i].Order) > 0 {
			if np, n := rewriteSeriesSlice(list[i].Order, oldPrefix, newPrefix); n > 0 {
				list[i].Order = np
				changed += n
				seriesChanged = true
			}
		}
		if strings.HasPrefix(list[i].Cover, vaultSeriesCoverVaultPrefix) {
			raw := strings.TrimPrefix(list[i].Cover, vaultSeriesCoverVaultPrefix)
			if np, ok := rewriteSeriesPath(raw, oldPrefix, newPrefix); ok {
				list[i].Cover = vaultSeriesCoverVaultPrefix + np
				changed++
				seriesChanged = true
			}
		}
		if seriesChanged {
			list[i].UpdatedAt = time.Now().Unix()
			dirty = true
		}
	}
	if !dirty {
		return changed, nil
	}
	vs.users[user] = list
	if err := vs.saveLocked(); err != nil {
		return changed, err
	}
	return changed, nil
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
	user := strings.TrimSpace(r.Header.Get("X-Series-User"))
	if user == "" {
		user = currentUserName(r)
	}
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
	// name 可缺省(只改封面时)
	if strings.TrimSpace(req.Name) == "" {
		cur, ferr := s.vaultSeries.find(user, req.ID)
		if ferr != nil {
			writeStoreErr(w, ferr)
			return
		}
		writeJSON(w, 200, cur)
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

func (s *Server) handleVaultSeriesCover(w http.ResponseWriter, r *http.Request) {
	user, ok := s.seriesOwner(w, r)
	if !ok {
		return
	}
	var req struct {
		ID    string `json:"id"`
		Cover string `json:"cover"`
		Color string `json:"color"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	cover, err := normalizeSeriesCover(req.Cover)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	color, err := normalizeSeriesColor(req.Color)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	s2, err := s.vaultSeries.setCover(user, req.ID, cover, color)
	if err != nil {
		writeStoreErr(w, err)
		return
	}
	writeJSON(w, 200, s2)
}

/** 排序:传 order(整列表)或 path+delta(单条上移/下移)二选一。 */
func (s *Server) handleVaultSeriesReorder(w http.ResponseWriter, r *http.Request) {
	user, ok := s.seriesOwner(w, r)
	if !ok {
		return
	}
	var req struct {
		ID    string   `json:"id"`
		Order []string `json:"order"`
		Path  string   `json:"path"`
		Delta int      `json:"delta"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	var (
		s2  vaultSeries
		err error
	)
	if strings.TrimSpace(req.Path) != "" {
		p, ok := normalizeSeriesPath(req.Path)
		if !ok {
			writeErr(w, 400, "路径不合法")
			return
		}
		if req.Delta == 0 {
			writeErr(w, 400, "缺少移动方向")
			return
		}
		if req.Delta > 1 {
			req.Delta = 1
		}
		if req.Delta < -1 {
			req.Delta = -1
		}
		s2, err = s.vaultSeries.movePath(user, req.ID, p, req.Delta)
	} else {
		order := make([]string, 0, len(req.Order))
		for _, raw := range req.Order {
			p, ok := normalizeSeriesPath(raw)
			if !ok {
				continue
			}
			order = append(order, p)
		}
		s2, err = s.vaultSeries.reorder(user, req.ID, order)
	}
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
