package main

import (
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"mime/multipart"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	qrcode "github.com/skip2/go-qrcode"
)

// ============================================================
//  上传收集箱:只上传、不浏览的收集入口
//  - 创建者指定目标存储库目录与限制(有效期 / 文件数 / 单文件大小 / 扩展名),
//    可选密码;外人通过 /c/{id} 免登录上传。
//  - 上传先落在 DataDir/inbox/<id>/ 待审核,创建者审核后再归档到目标目录。
//  - 复用现有审计与索引更新;上传内容不进入普通浏览、不暴露下载。
// ============================================================

const (
	// inboxDefaultExpireHours 默认有效期(小时)。
	inboxDefaultExpireHours = 72
	// inboxMaxExpireHours 有效期上限(一年)。
	inboxMaxExpireHours = 24 * 365
	// inboxDefaultMaxFiles 默认最多接收文件数。
	inboxDefaultMaxFiles = 50
	// inboxMaxFilesLimit 文件数上限。
	inboxMaxFilesLimit = 200
	// inboxDefaultMaxFileMB 默认单文件上限(MB)。
	inboxDefaultMaxFileMB = 512
	// inboxMaxFileMBLimit 单文件上限(MB)。
	inboxMaxFileMBLimit = 10240
)

// inboxIPLimiter 按来源 IP 给匿名上传收集箱限流:收集箱是免登录入口,
// 同一 IP 在滑动窗口内累计上传次数超过阈值就拒掉,挡住匿名刷盘 / 拖垮磁盘。
// 纯内存计数,重启清零;阈值取得宽松,不影响正常多人使用。
type inboxIPLimiter struct {
	mu     sync.Mutex
	hits   map[string][]time.Time
	limit  int           // 窗口内允许的最大次数
	window time.Duration // 滑动窗口长度
}

var inboxLimiter = &inboxIPLimiter{hits: map[string][]time.Time{}, limit: 60, window: 10 * time.Minute}

// inboxLimiterAllow 记录一次来自 ip 的上传并返回是否放行。
func (l *inboxIPLimiter) allow(ip string, now time.Time) bool {
	if ip == "" {
		return true // 拿不到来源 IP 时不拦(反代后端常见),由全局上传大小兜底
	}
	l.mu.Lock()
	defer l.mu.Unlock()
	cut := now.Add(-l.window)
	times := l.hits[ip]
	// 丢掉窗口外的旧记录。
	i := 0
	for i < len(times) && times[i].Before(cut) {
		i++
	}
	times = times[i:]
	if len(times) >= l.limit {
		l.hits[ip] = times
		return false
	}
	times = append(times, now)
	l.hits[ip] = times
	// 来源 IP 数量大时顺手清掉整条已空的旧记录,避免 map 无限增长。
	if len(l.hits) > 4096 {
		for k, v := range l.hits {
			if len(v) == 0 || (len(v) == 1 && v[0].Before(cut)) {
				delete(l.hits, k)
			}
		}
	}
	return true
}

// inboxFileMeta 是访客上传时附带的身份与留言(按待审核区文件名保存)。
type inboxFileMeta struct {
	Uploader string `json:"uploader,omitempty"`
	Message  string `json:"message,omitempty"`
}

// inboxRecord 是审核历史(已入库 / 已拒绝),用于管理端「收件与审核」列表。
type inboxRecord struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Size        int64  `json:"size"`
	Ext         string `json:"ext,omitempty"`
	Uploader    string `json:"uploader,omitempty"`
	Message     string `json:"message,omitempty"`
	Status      string `json:"status"` // archived | rejected
	ModTime     int64  `json:"modTime"`
	ReviewedAt  int64  `json:"reviewedAt"`
	ReviewedBy  string `json:"reviewedBy,omitempty"`
	StoredVpath string `json:"storedVpath,omitempty"`
	StoredName  string `json:"storedName,omitempty"`
}

// Inbox 是一个上传收集箱。
type Inbox struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Description string `json:"description,omitempty"`
	TargetVPath string `json:"targetVpath"`
	CreatedBy   string `json:"createdBy"`
	CreatedAt   int64  `json:"createdAt"`
	ExpiresAt   int64  `json:"expiresAt"` // 0 = 永久
	MaxFiles    int    `json:"maxFiles"`  // 0 = 不限
	MaxFileMB   int64  `json:"maxFileMb"` // 0 = 不限
	// AllowedExts 允许的扩展名(小写、不含点);空 = 允许任意类型。
	AllowedExts  []string `json:"allowedExts"`
	PasswordSalt string   `json:"passwordSalt,omitempty"`
	PasswordHash string   `json:"passwordHash,omitempty"`
	Disabled     bool     `json:"disabled,omitempty"`
	// AutoApprove 为 true 时免审核,访客提交后直接归档到目标目录。
	AutoApprove bool `json:"autoApprove,omitempty"`
	// Received 是累计接收的文件数;LastUploadAt 是最近一次上传时间。
	Received     int                      `json:"received"`
	LastUploadAt int64                    `json:"lastUploadAt,omitempty"`
	Meta         map[string]inboxFileMeta `json:"meta,omitempty"`
	History      []inboxRecord            `json:"history,omitempty"`
}

// checkPw 校验收集箱密码(未设置密码时恒为真)。
func (ib *Inbox) checkPw(pw string) bool {
	if ib.PasswordHash == "" {
		return true
	}
	key := pbkdf2Key([]byte(pw), []byte(ib.PasswordSalt), 120000, 32)
	return subtleEqual(hex.EncodeToString(key), ib.PasswordHash)
}

func (ib *Inbox) expired(now time.Time) bool {
	return ib.ExpiresAt > 0 && now.Unix() > ib.ExpiresAt
}

type inboxDoc struct {
	Inboxes []Inbox `json:"inboxes"`
}

// inboxStore 保存收集箱元数据(DataDir/inbox.json)与待审核文件目录(DataDir/inbox/<id>)。
type inboxStore struct {
	mu    sync.Mutex
	items []Inbox
	path  string
	root  string
}

func newInboxStore(dataDir string) *inboxStore {
	st := &inboxStore{
		path: filepath.Join(dataDir, "inbox.json"),
		root: filepath.Join(dataDir, "inbox"),
	}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc inboxDoc
		if json.Unmarshal(raw, &doc) == nil {
			st.items = doc.Inboxes
		}
	}
	return st
}

func (st *inboxStore) saveLocked() error {
	raw, err := json.MarshalIndent(inboxDoc{Inboxes: st.items}, "", "  ")
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(st.path), 0o755); err != nil {
		return err
	}
	return writeFile0600Atomic(st.path, raw)
}

// stagingDir 返回某个收集箱的待审核文件目录。
func (st *inboxStore) stagingDir(id string) string {
	return filepath.Join(st.root, id)
}

func (st *inboxStore) Add(ib Inbox) error {
	st.mu.Lock()
	defer st.mu.Unlock()
	st.items = append(st.items, ib)
	return st.saveLocked()
}

// cloneInbox 返回收集箱的深拷贝:History 切片与 Meta map 都是可变引用,
// 外部拿到浅拷贝后在无锁状态读写,会与 Update/AppendHistory/AttachMeta 发生数据竞争。
func cloneInbox(ib Inbox) Inbox {
	cp := ib
	if ib.History != nil {
		cp.History = append([]inboxRecord(nil), ib.History...)
	}
	if ib.Meta != nil {
		cp.Meta = make(map[string]inboxFileMeta, len(ib.Meta))
		for k, v := range ib.Meta {
			cp.Meta[k] = v
		}
	}
	return cp
}

// Get 返回收集箱副本(不存在返回 nil)。
func (st *inboxStore) Get(id string) *Inbox {
	st.mu.Lock()
	defer st.mu.Unlock()
	for i := range st.items {
		if st.items[i].ID == id {
			cp := cloneInbox(st.items[i])
			return &cp
		}
	}
	return nil
}

// List 返回全部收集箱副本。
func (st *inboxStore) List() []Inbox {
	st.mu.Lock()
	defer st.mu.Unlock()
	out := make([]Inbox, len(st.items))
	for i := range st.items {
		out[i] = cloneInbox(st.items[i])
	}
	return out
}

// ReserveUpload 原子占用一个上传名额:在锁内复核 MaxFiles 并累加 Received。
// 匿名上传可能并发,先读 ib.Received 再写盘再统一累加会让多个请求同时越过文件数上限;
// 每落盘成功一个文件就占一个名额,超出时由调用方删除刚写入的文件。
func (st *inboxStore) ReserveUpload(id string) bool {
	st.mu.Lock()
	defer st.mu.Unlock()
	for i := range st.items {
		ib := &st.items[i]
		if ib.ID != id {
			continue
		}
		if ib.MaxFiles > 0 && ib.Received >= ib.MaxFiles {
			return false
		}
		ib.Received++
		ib.LastUploadAt = time.Now().Unix()
		_ = st.saveLocked()
		return true
	}
	return false
}

// RecordUpload 累加接收文件数与最近上传时间。
func (st *inboxStore) RecordUpload(id string, n int) {
	if n <= 0 {
		return
	}
	st.mu.Lock()
	defer st.mu.Unlock()
	for i := range st.items {
		if st.items[i].ID != id {
			continue
		}
		st.items[i].Received += n
		st.items[i].LastUploadAt = time.Now().Unix()
		_ = st.saveLocked()
		return
	}
}

// Update 对指定收集箱执行一次修改并落盘(不存在返回 nil)。
func (st *inboxStore) Update(id string, fn func(*Inbox)) *Inbox {
	st.mu.Lock()
	defer st.mu.Unlock()
	for i := range st.items {
		if st.items[i].ID == id {
			fn(&st.items[i])
			_ = st.saveLocked()
			cp := cloneInbox(st.items[i])
			return &cp
		}
	}
	return nil
}

// AttachMeta 记录访客上传时附带的身份与留言。
func (st *inboxStore) AttachMeta(id string, meta map[string]inboxFileMeta) {
	if len(meta) == 0 {
		return
	}
	st.Update(id, func(ib *Inbox) {
		if ib.Meta == nil {
			ib.Meta = map[string]inboxFileMeta{}
		}
		for k, v := range meta {
			ib.Meta[k] = v
		}
	})
}

// AppendHistory 追加审核历史(最多保留 500 条,防止 inbox.json 无限增长)。
func (st *inboxStore) AppendHistory(id string, recs ...inboxRecord) {
	if len(recs) == 0 {
		return
	}
	st.Update(id, func(ib *Inbox) {
		ib.History = append(ib.History, recs...)
		if len(ib.History) > 500 {
			ib.History = append([]inboxRecord(nil), ib.History[len(ib.History)-500:]...)
		}
	})
}

// Delete 删除收集箱及其待审核文件(返回是否找到)。
func (st *inboxStore) Delete(id string) bool {
	st.mu.Lock()
	defer st.mu.Unlock()
	out := st.items[:0]
	found := false
	for _, ib := range st.items {
		if ib.ID == id {
			found = true
			continue
		}
		out = append(out, ib)
	}
	st.items = out
	if found {
		_ = st.saveLocked()
		_ = os.RemoveAll(st.stagingDir(id))
	}
	return found
}

// purgeExpired 删除已过期的收集箱及其待审核文件,返回清理数量。
func (st *inboxStore) purgeExpired(now time.Time) int {
	st.mu.Lock()
	defer st.mu.Unlock()
	kept := st.items[:0]
	removed := 0
	for _, ib := range st.items {
		if ib.expired(now) {
			_ = os.RemoveAll(st.stagingDir(ib.ID))
			removed++
			continue
		}
		kept = append(kept, ib)
	}
	st.items = kept
	if removed > 0 {
		_ = st.saveLocked()
	}
	return removed
}

// inboxFile 是待审核文件的一条摘要。
type inboxFile struct {
	Name     string `json:"name"`
	Size     int64  `json:"size"`
	ModTime  int64  `json:"modTime"`
	Ext      string `json:"ext,omitempty"`
	Uploader string `json:"uploader,omitempty"`
	Message  string `json:"message,omitempty"`
	Status   string `json:"status,omitempty"`
}

// inboxExtOf 取小写扩展名(不含点)。
func inboxExtOf(name string) string {
	return strings.ToLower(strings.TrimPrefix(filepath.Ext(name), "."))
}

// listInboxFilesWithMeta 列出待审核目录并附带上传者 / 留言与扩展名。
func listInboxFilesWithMeta(dir string, meta map[string]inboxFileMeta) []inboxFile {
	out := listInboxFiles(dir)
	for i := range out {
		out[i].Ext = inboxExtOf(out[i].Name)
		out[i].Status = "pending"
		if m, ok := meta[out[i].Name]; ok {
			out[i].Uploader = m.Uploader
			out[i].Message = m.Message
		}
	}
	return out
}

// listInboxFiles 列出待审核目录中的文件(忽略子目录)。
func listInboxFiles(dir string) []inboxFile {
	out := []inboxFile{}
	des, err := os.ReadDir(dir)
	if err != nil {
		return out
	}
	for _, de := range des {
		if de.IsDir() {
			continue
		}
		info, ierr := de.Info()
		if ierr != nil {
			continue
		}
		out = append(out, inboxFile{Name: de.Name(), Size: info.Size(), ModTime: info.ModTime().Unix()})
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Name < out[j].Name })
	return out
}

// normalizeInboxExts 归一化扩展名:去空格、去前导点、转小写、去非法字符。
func normalizeInboxExts(in []string) []string {
	seen := map[string]bool{}
	out := []string{}
	for _, raw := range in {
		for _, part := range strings.FieldsFunc(raw, func(r rune) bool { return r == ',' || r == ';' || r == ' ' }) {
			ext := strings.ToLower(strings.TrimPrefix(strings.TrimSpace(part), "."))
			if ext == "" || len(ext) > 12 {
				continue
			}
			ok := true
			for _, c := range ext {
				if !(c >= 'a' && c <= 'z') && !(c >= '0' && c <= '9') {
					ok = false
					break
				}
			}
			if !ok || seen[ext] {
				continue
			}
			seen[ext] = true
			out = append(out, ext)
		}
	}
	return out
}

func inboxExtAllowed(exts []string, name string) bool {
	if len(exts) == 0 {
		return true
	}
	ext := strings.ToLower(strings.TrimPrefix(filepath.Ext(name), "."))
	for _, e := range exts {
		if e == ext {
			return true
		}
	}
	return false
}

// inboxSafeBaseName 归一化上传文件名:去掉路径部分并校验。
func inboxSafeBaseName(raw string) (string, bool) {
	name := filepath.Base(strings.ReplaceAll(strings.TrimSpace(raw), "\\", "/"))
	if name == "" || name == "." || name == ".." || !SafeName(name) {
		return "", false
	}
	for _, r := range name {
		if r < 0x20 {
			return "", false
		}
	}
	return name, true
}

// ============================================================
//  管理端接口(需登录)
// ============================================================

// handleInboxCreate POST /api/inbox — 创建收集箱。
func (s *Server) handleInboxCreate(w http.ResponseWriter, r *http.Request) {
	if s.inbox == nil || s.cfg == nil {
		writeErr(w, 503, "收集箱未启用")
		return
	}
	var req struct {
		Name         string   `json:"name"`
		Description  string   `json:"description"`
		TargetVPath  string   `json:"targetVpath"`
		ExpiresHours int      `json:"expiresHours"`
		MaxFiles     int      `json:"maxFiles"`
		MaxFileMB    int64    `json:"maxFileMb"`
		AllowedExts  []string `json:"allowedExts"`
		Password     string   `json:"password"`
		AutoApprove  bool     `json:"autoApprove"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	target := strings.TrimSpace(req.TargetVPath)
	if target == "" {
		writeErr(w, 400, "请选择归档目标目录")
		return
	}
	lib, abs, err := s.cfg.Resolve(target)
	if err != nil {
		writeErr(w, 400, "目标目录无效: "+err.Error())
		return
	}
	if s.inVault(abs) {
		writeErr(w, 403, "不能收集到保险箱目录")
		return
	}
	if s.excluded(lib, abs) {
		writeErr(w, 403, "该目录已被排除")
		return
	}
	if s.inTrash(abs) {
		writeErr(w, 403, "不能收集到回收站目录")
		return
	}
	if lib.ReadOnly {
		writeErr(w, 403, "目标存储库为只读")
		return
	}
	if info, serr := os.Stat(abs); serr != nil || !info.IsDir() {
		writeErr(w, 404, "目标目录不存在")
		return
	}

	name := strings.TrimSpace(req.Name)
	if name == "" {
		name = "上传收集箱"
	}
	if len([]rune(name)) > 60 {
		name = string([]rune(name)[:60])
	}
	expireHours := req.ExpiresHours
	if expireHours <= 0 {
		expireHours = inboxDefaultExpireHours
	}
	if expireHours > inboxMaxExpireHours {
		expireHours = inboxMaxExpireHours
	}
	maxFiles := req.MaxFiles
	if maxFiles <= 0 {
		maxFiles = inboxDefaultMaxFiles
	}
	if maxFiles > inboxMaxFilesLimit {
		maxFiles = inboxMaxFilesLimit
	}
	maxFileMB := req.MaxFileMB
	if maxFileMB <= 0 {
		maxFileMB = inboxDefaultMaxFileMB
	}
	if maxFileMB > inboxMaxFileMBLimit {
		maxFileMB = inboxMaxFileMBLimit
	}

	id := randHex(6)
	for s.inbox.Get(id) != nil {
		id = randHex(6)
	}
	description := strings.TrimSpace(req.Description)
	if rs := []rune(description); len(rs) > 200 {
		description = string(rs[:200])
	}
	ib := Inbox{
		ID: id, Name: name, Description: description, TargetVPath: target, CreatedBy: currentUserName(r),
		CreatedAt: time.Now().Unix(), ExpiresAt: time.Now().Unix() + int64(expireHours)*3600,
		MaxFiles: maxFiles, MaxFileMB: maxFileMB,
		AllowedExts: normalizeInboxExts(req.AllowedExts),
		AutoApprove: req.AutoApprove,
	}
	if strings.TrimSpace(req.Password) != "" {
		ib.PasswordSalt, ib.PasswordHash = hashPassword(req.Password)
	}
	if err := os.MkdirAll(s.inbox.stagingDir(id), 0o755); err != nil {
		writeErr(w, 500, "创建收集箱目录失败: "+err.Error())
		return
	}
	if err := s.inbox.Add(ib); err != nil {
		_ = os.RemoveAll(s.inbox.stagingDir(id))
		writeErr(w, 500, "保存收集箱失败: "+err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{
		"id": ib.ID, "name": ib.Name, "description": ib.Description, "autoApprove": ib.AutoApprove,
		"url": "/c/" + ib.ID, "targetVpath": ib.TargetVPath,
		"expiresAt": ib.ExpiresAt, "maxFiles": ib.MaxFiles, "maxFileMb": ib.MaxFileMB,
		"allowedExts": ib.AllowedExts, "hasPassword": ib.PasswordHash != "",
	})
}

// handleInboxUpdate POST /api/inbox/update — 编辑收集箱配置(保存后有效期重新计算)。
func (s *Server) handleInboxUpdate(w http.ResponseWriter, r *http.Request) {
	if s.inbox == nil || s.cfg == nil {
		writeErr(w, 503, "收集箱未启用")
		return
	}
	var req struct {
		ID            string    `json:"id"`
		Name          string    `json:"name"`
		Description   *string   `json:"description"`
		TargetVPath   string    `json:"targetVpath"`
		ExpiresHours  *int      `json:"expiresHours"`
		MaxFiles      int       `json:"maxFiles"`
		MaxFileMB     int64     `json:"maxFileMb"`
		AllowedExts   *[]string `json:"allowedExts"`
		Password      string    `json:"password"`
		ClearPassword bool      `json:"clearPassword"`
		AutoApprove   *bool     `json:"autoApprove"`
		Disabled      *bool     `json:"disabled"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	ib := s.inbox.Get(strings.TrimSpace(req.ID))
	if ib == nil {
		writeErr(w, 404, "收集箱不存在")
		return
	}
	if !s.inboxOwned(r, ib) {
		writeErr(w, 403, "只能管理自己创建的收集箱")
		return
	}
	target := strings.TrimSpace(req.TargetVPath)
	if target == "" {
		target = ib.TargetVPath
	}
	lib, abs, err := s.cfg.Resolve(target)
	if err != nil {
		writeErr(w, 400, "目标目录无效: "+err.Error())
		return
	}
	if s.inVault(abs) || s.excluded(lib, abs) || lib.ReadOnly || s.inTrash(abs) {
		writeErr(w, 403, "目标目录不可写入")
		return
	}
	if info, serr := os.Stat(abs); serr != nil || !info.IsDir() {
		writeErr(w, 404, "目标目录不存在")
		return
	}
	name := strings.TrimSpace(req.Name)
	if name == "" {
		name = ib.Name
	}
	if len([]rune(name)) > 60 {
		name = string([]rune(name)[:60])
	}
	description := ib.Description
	if req.Description != nil {
		description = strings.TrimSpace(*req.Description)
		if rs := []rune(description); len(rs) > 200 {
			description = string(rs[:200])
		}
	}
	updated := s.inbox.Update(ib.ID, func(cur *Inbox) {
		cur.Name = name
		cur.Description = description
		cur.TargetVPath = target
		if req.AllowedExts != nil {
			cur.AllowedExts = normalizeInboxExts(*req.AllowedExts)
		}
		if req.ExpiresHours != nil {
			h := *req.ExpiresHours
			if h <= 0 {
				cur.ExpiresAt = 0
			} else {
				if h > inboxMaxExpireHours {
					h = inboxMaxExpireHours
				}
				cur.ExpiresAt = time.Now().Unix() + int64(h)*3600
			}
		}
		if req.MaxFiles > 0 {
			m := req.MaxFiles
			if m > inboxMaxFilesLimit {
				m = inboxMaxFilesLimit
			}
			cur.MaxFiles = m
		}
		if req.MaxFileMB > 0 {
			mb := req.MaxFileMB
			if mb > inboxMaxFileMBLimit {
				mb = inboxMaxFileMBLimit
			}
			cur.MaxFileMB = mb
		}
		if req.ClearPassword {
			cur.PasswordSalt, cur.PasswordHash = "", ""
		} else if strings.TrimSpace(req.Password) != "" {
			cur.PasswordSalt, cur.PasswordHash = hashPassword(req.Password)
		}
		if req.AutoApprove != nil {
			cur.AutoApprove = *req.AutoApprove
		}
		if req.Disabled != nil {
			cur.Disabled = *req.Disabled
		}
	})
	if updated == nil {
		writeErr(w, 404, "收集箱不存在")
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "item": s.inboxViewOf(*updated)})
}

// handleInboxFile GET /api/inbox/file/download?id=...&name=... (或 &record=...)
// 管理端下载待审核文件或已入库文件(需登录 + 归属校验)。
func (s *Server) handleInboxFile(w http.ResponseWriter, r *http.Request) {
	if s.inbox == nil || s.cfg == nil {
		writeErr(w, 503, "收集箱未启用")
		return
	}
	ib := s.inbox.Get(strings.TrimSpace(r.URL.Query().Get("id")))
	if ib == nil {
		writeErr(w, 404, "收集箱不存在")
		return
	}
	if !s.inboxOwned(r, ib) {
		writeErr(w, 403, "只能管理自己创建的收集箱")
		return
	}
	var abs, downloadName string
	if recID := strings.TrimSpace(r.URL.Query().Get("record")); recID != "" {
		var rec *inboxRecord
		for i := range ib.History {
			if ib.History[i].ID == recID && ib.History[i].Status == "archived" {
				rec = &ib.History[i]
				break
			}
		}
		if rec == nil || rec.StoredVpath == "" {
			writeErr(w, 404, "记录不存在")
			return
		}
		_, path, err := s.cfg.Resolve(rec.StoredVpath)
		if err != nil {
			writeErr(w, 404, "文件不存在")
			return
		}
		abs = path
		downloadName = rec.StoredName
		if downloadName == "" {
			downloadName = rec.Name
		}
	} else {
		name, ok := inboxSafeBaseName(r.URL.Query().Get("name"))
		if !ok {
			writeErr(w, 400, "文件名不合法")
			return
		}
		abs = filepath.Join(s.inbox.stagingDir(ib.ID), name)
		downloadName = name
	}
	f, err := os.Open(abs)
	if err != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+inboxURLPathEscape(downloadName))
	http.ServeContent(w, r, downloadName, info.ModTime(), f)
}

// handleInboxQR GET /api/inbox/qr/view?id=...&size=... — 按 id 生成收集链接二维码。
func (s *Server) handleInboxQR(w http.ResponseWriter, r *http.Request) {
	if s.inbox == nil {
		writeErr(w, 503, "收集箱未启用")
		return
	}
	ib := s.inbox.Get(strings.TrimSpace(r.URL.Query().Get("id")))
	if ib == nil {
		writeErr(w, 404, "收集箱不存在")
		return
	}
	if !s.inboxOwned(r, ib) {
		writeErr(w, 403, "只能管理自己创建的收集箱")
		return
	}
	scheme := "http"
	if r.TLS != nil {
		scheme = "https"
	}
	text := scheme + "://" + r.Host + "/c/" + ib.ID
	size := 320
	if v := r.URL.Query().Get("size"); v != "" {
		if _, err := fmt.Sscanf(v, "%d", &size); err != nil {
			size = 320
		}
	}
	if size < 128 {
		size = 128
	}
	if size > 1024 {
		size = 1024
	}
	png, err := qrcode.Encode(text, qrcode.Medium, size)
	if err != nil {
		writeErr(w, 500, err.Error())
		return
	}
	w.Header().Set("Content-Type", "image/png")
	w.Header().Set("Cache-Control", "no-store")
	_, _ = w.Write(png)
}

// handleInboxRestore POST /api/inbox/restore — 撤销已入库记录,把文件移回待审核区。
func (s *Server) handleInboxRestore(w http.ResponseWriter, r *http.Request) {
	if s.inbox == nil || s.cfg == nil {
		writeErr(w, 503, "收集箱未启用")
		return
	}
	var req struct {
		ID       string `json:"id"`
		RecordID string `json:"recordId"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	ib := s.inbox.Get(strings.TrimSpace(req.ID))
	if ib == nil {
		writeErr(w, 404, "收集箱不存在")
		return
	}
	if !s.inboxOwned(r, ib) {
		writeErr(w, 403, "只能管理自己创建的收集箱")
		return
	}
	idx := -1
	for i := range ib.History {
		if ib.History[i].ID == req.RecordID && ib.History[i].Status == "archived" {
			idx = i
			break
		}
	}
	if idx < 0 {
		writeErr(w, 404, "记录不存在或不可撤销")
		return
	}
	rec := ib.History[idx]
	lib, srcAbs, err := s.cfg.Resolve(rec.StoredVpath)
	if err != nil {
		writeErr(w, 404, "已入库文件不存在")
		return
	}
	if lib.ReadOnly || s.inVault(srcAbs) || s.excluded(lib, srcAbs) || s.inTrash(srcAbs) {
		writeErr(w, 403, "已入库文件所在目录不可写")
		return
	}
	if info, serr := os.Stat(srcAbs); serr != nil || info.IsDir() {
		writeErr(w, 404, "已入库文件不存在")
		return
	}
	safeName, ok := inboxSafeBaseName(rec.Name)
	if !ok {
		safeName = filepath.Base(srcAbs)
	}
	staging := s.inbox.stagingDir(ib.ID)
	if err := os.MkdirAll(staging, 0o755); err != nil {
		writeErr(w, 500, "创建收集目录失败")
		return
	}
	dst := filepath.Join(staging, safeName)
	if _, serr := os.Stat(dst); serr == nil {
		dst = filepath.Join(staging, uniqueName(staging, safeName))
	}
	if rerr := os.Rename(srcAbs, dst); rerr != nil {
		if cerr := copyVerified(srcAbs, dst); cerr != nil {
			writeErr(w, 500, "撤销失败: "+cerr.Error())
			return
		}
		_ = os.Remove(srcAbs)
	}
	s.inbox.Update(ib.ID, func(cur *Inbox) {
		out := cur.History[:0]
		for _, h := range cur.History {
			if h.ID != rec.ID {
				out = append(out, h)
			}
		}
		cur.History = out
	})
	invalidateDirCache(filepath.Dir(srcAbs))
	s.indexUpdate(IndexChange{Remove: rec.StoredVpath})
	writeJSON(w, 200, map[string]any{"ok": true})
}

func inboxURLPathEscape(s string) string {
	return strings.ReplaceAll(url.QueryEscape(s), "+", "%20")
}

// inboxView 是管理端列表里的一项(含待审核文件与审核历史,不含密码哈希)。
type inboxView struct {
	ID           string        `json:"id"`
	Name         string        `json:"name"`
	Description  string        `json:"description,omitempty"`
	TargetVPath  string        `json:"targetVpath"`
	TargetName   string        `json:"targetName,omitempty"`
	CreatedBy    string        `json:"createdBy"`
	CreatedAt    int64         `json:"createdAt"`
	ExpiresAt    int64         `json:"expiresAt"`
	MaxFiles     int           `json:"maxFiles"`
	MaxFileMB    int64         `json:"maxFileMb"`
	AllowedExts  []string      `json:"allowedExts"`
	HasPassword  bool          `json:"hasPassword"`
	AutoApprove  bool          `json:"autoApprove"`
	Disabled     bool          `json:"disabled"`
	Received     int           `json:"received"`
	LastUploadAt int64         `json:"lastUploadAt,omitempty"`
	Pending      []inboxFile   `json:"pending"`
	PendingBytes int64         `json:"pendingBytes"`
	Records      []inboxRecord `json:"records"`
}

// inboxViewOf 组装单个收集箱的管理端视图。
func (s *Server) inboxViewOf(ib Inbox) inboxView {
	files := listInboxFilesWithMeta(s.inbox.stagingDir(ib.ID), ib.Meta)
	if files == nil {
		files = []inboxFile{}
	}
	var bytes int64
	for _, f := range files {
		bytes += f.Size
	}
	recs := ib.History
	if recs == nil {
		recs = []inboxRecord{}
	}
	return inboxView{
		ID: ib.ID, Name: ib.Name, Description: ib.Description,
		TargetVPath: ib.TargetVPath, TargetName: BaseVirtual(ib.TargetVPath),
		CreatedBy: ib.CreatedBy, CreatedAt: ib.CreatedAt, ExpiresAt: ib.ExpiresAt,
		MaxFiles: ib.MaxFiles, MaxFileMB: ib.MaxFileMB, AllowedExts: ib.AllowedExts,
		HasPassword: ib.PasswordHash != "", AutoApprove: ib.AutoApprove, Disabled: ib.Disabled,
		Received: ib.Received, LastUploadAt: ib.LastUploadAt,
		Pending: files, PendingBytes: bytes, Records: recs,
	}
}

// handleInboxList GET /api/inbox — 列出收集箱(非管理员只看自己创建的)。
func (s *Server) handleInboxList(w http.ResponseWriter, r *http.Request) {
	if s.inbox == nil {
		writeJSON(w, 200, map[string]any{"items": []inboxView{}})
		return
	}
	s.inbox.purgeExpired(time.Now())
	u := userFrom(r)
	admin := u != nil && u.Role == "admin"
	user := currentUserName(r)
	items := []inboxView{}
	for _, ib := range s.inbox.List() {
		if !admin && ib.CreatedBy != user {
			continue
		}
		items = append(items, s.inboxViewOf(ib))
	}
	writeJSON(w, 200, map[string]any{"items": items})
}

// inboxOwned 检查当前用户是否有权管理该收集箱(管理员或创建者)。
// 单机无登录模式(未设口令且没有多用户)没有请求身份,视为本机所有者。
func (s *Server) inboxOwned(r *http.Request, ib *Inbox) bool {
	if s.cfg != nil && s.cfg.Token == "" && (s.auth == nil || !s.auth.MultiUser()) {
		return true
	}
	u := userFrom(r)
	if u != nil && u.Role == "admin" {
		return true
	}
	return ib != nil && u != nil && ib.CreatedBy == u.Username
}

// handleInboxDelete DELETE /api/inbox?id= — 删除收集箱与待审核文件。
func (s *Server) handleInboxDelete(w http.ResponseWriter, r *http.Request) {
	if s.inbox == nil {
		writeErr(w, 503, "收集箱未启用")
		return
	}
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	ib := s.inbox.Get(id)
	if ib == nil {
		writeErr(w, 404, "收集箱不存在")
		return
	}
	if !s.inboxOwned(r, ib) {
		writeErr(w, 403, "只能管理自己创建的收集箱")
		return
	}
	s.inbox.Delete(id)
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// handleInboxDiscard POST /api/inbox/discard — 丢弃待审核文件。
func (s *Server) handleInboxDiscard(w http.ResponseWriter, r *http.Request) {
	if s.inbox == nil {
		writeErr(w, 503, "收集箱未启用")
		return
	}
	var req struct {
		ID    string   `json:"id"`
		Names []string `json:"names"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	ib := s.inbox.Get(req.ID)
	if ib == nil {
		writeErr(w, 404, "收集箱不存在")
		return
	}
	if !s.inboxOwned(r, ib) {
		writeErr(w, 403, "只能管理自己创建的收集箱")
		return
	}
	safe := 0
	now := time.Now().Unix()
	reviewer := currentUserName(r)
	recs := []inboxRecord{}
	staging := s.inbox.stagingDir(ib.ID)
	for _, raw := range req.Names {
		name, ok := inboxSafeBaseName(raw)
		if !ok {
			continue
		}
		abs := filepath.Join(staging, name)
		info, serr := os.Stat(abs)
		if serr != nil || info.IsDir() {
			continue
		}
		if err := os.Remove(abs); err == nil {
			safe++
			meta := ib.Meta[name]
			recs = append(recs, inboxRecord{
				ID: randHex(4), Name: name, Size: info.Size(), Ext: inboxExtOf(name),
				Uploader: meta.Uploader, Message: meta.Message, Status: "rejected",
				ModTime: info.ModTime().Unix(), ReviewedAt: now, ReviewedBy: reviewer,
			})
		}
	}
	s.inbox.AppendHistory(ib.ID, recs...)
	writeJSON(w, 200, map[string]any{"ok": true, "removed": safe})
}

// inboxArchiveNames 把待审核区里的指定文件归档到收集箱目标目录,并追加审核历史。
// 供人工审核(handleInboxArchive)与免审核自动归档(handleInboxUpload)共用。
func (s *Server) inboxArchiveNames(ib *Inbox, names []string, reviewer string) (int, []string, int) {
	lib, destAbs, status, msg := s.resolveWritable(ib.TargetVPath)
	if status != 0 {
		if status == 400 {
			return 0, []string{"目标目录无效: " + msg}, status
		}
		return 0, []string{"目标目录不可写入"}, status
	}
	if lib.ReadOnly {
		return 0, []string{"目标目录不可写入"}, 403
	}
	if info, serr := os.Stat(destAbs); serr != nil || !info.IsDir() {
		return 0, []string{"目标目录不存在"}, 404
	}
	staging := s.inbox.stagingDir(ib.ID)
	moved := 0
	errs := []string{}
	var changes []IndexChange
	now := time.Now().Unix()
	recs := []inboxRecord{}
	for _, raw := range names {
		name, ok := inboxSafeBaseName(raw)
		if !ok {
			errs = append(errs, raw+": 名称不合法")
			continue
		}
		src := filepath.Join(staging, name)
		info, serr := os.Stat(src)
		if serr != nil || info.IsDir() {
			errs = append(errs, name+": 文件不存在")
			continue
		}
		dst := filepath.Join(destAbs, name)
		if _, serr := os.Stat(dst); serr == nil {
			dst = filepath.Join(destAbs, uniqueName(destAbs, name))
		}
		if rerr := os.Rename(src, dst); rerr != nil {
			// 跨盘:先复制校验,再删除源文件。
			if cerr := copyVerified(src, dst); cerr != nil {
				errs = append(errs, name+": 归档失败 "+cerr.Error())
				continue
			}
			if rerr := os.Remove(src); rerr != nil {
				errs = append(errs, name+": 已复制但源文件删除失败")
				changes = append(changes, IndexChange{Add: VirtualPath(lib, dst)})
				moved++
				continue
			}
		}
		changes = append(changes, IndexChange{Add: VirtualPath(lib, dst)})
		meta := ib.Meta[name]
		recs = append(recs, inboxRecord{
			ID: randHex(4), Name: name, Size: info.Size(), Ext: inboxExtOf(name),
			Uploader: meta.Uploader, Message: meta.Message, Status: "archived",
			ModTime: info.ModTime().Unix(), ReviewedAt: now, ReviewedBy: reviewer,
			StoredVpath: VirtualPath(lib, dst), StoredName: filepath.Base(dst),
		})
		moved++
	}
	if len(changes) > 0 {
		invalidateDirCache(destAbs)
		s.indexUpdate(changes...)
	}
	s.inbox.AppendHistory(ib.ID, recs...)
	return moved, errs, 0
}

// handleInboxArchive POST /api/inbox/archive — 审核后归档到目标目录。
func (s *Server) handleInboxArchive(w http.ResponseWriter, r *http.Request) {
	if s.inbox == nil || s.cfg == nil {
		writeErr(w, 503, "收集箱未启用")
		return
	}
	var req struct {
		ID    string   `json:"id"`
		Names []string `json:"names"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if len(req.Names) == 0 {
		writeErr(w, 400, "请选择要归档的文件")
		return
	}
	ib := s.inbox.Get(req.ID)
	if ib == nil {
		writeErr(w, 404, "收集箱不存在")
		return
	}
	if !s.inboxOwned(r, ib) {
		writeErr(w, 403, "只能管理自己创建的收集箱")
		return
	}
	moved, errs, status := s.inboxArchiveNames(ib, req.Names, currentUserName(r))
	if status != 0 && moved == 0 && len(errs) > 0 {
		if status == 400 || status == 404 {
			writeErr(w, status, errs[0])
		} else {
			writeErr(w, status, errs[0])
		}
		return
	}
	writeJSON(w, 200, map[string]any{"ok": moved > 0, "moved": moved, "errors": errs})
}

// ============================================================
//  公开接口(免登录,注册在更具体的路径上)
// ============================================================

// handleInboxPublicInfo GET /api/inbox/{id} — 收集箱公开信息(不含待审核文件)。
func (s *Server) handleInboxPublicInfo(w http.ResponseWriter, r *http.Request) {
	ib := s.inbox.Get(r.PathValue("id"))
	if ib == nil {
		writeErr(w, 404, "收集箱不存在或已过期")
		return
	}
	if ib.Disabled {
		writeErr(w, 403, "收集箱已关闭")
		return
	}
	if ib.expired(time.Now()) {
		writeErr(w, 410, "收集箱已过期")
		return
	}
	if !ib.checkPw(r.URL.Query().Get("pw")) {
		writeJSON(w, 200, map[string]any{"needPassword": true, "name": ib.Name})
		return
	}
	writeJSON(w, 200, map[string]any{
		"name": ib.Name, "description": ib.Description, "autoApprove": ib.AutoApprove,
		"maxFiles": ib.MaxFiles, "maxFileMb": ib.MaxFileMB,
		"allowedExts": ib.AllowedExts, "expiresAt": ib.ExpiresAt, "received": ib.Received,
		"password": ib.PasswordHash != "",
	})
}

// handleInboxUpload POST /api/inbox/{id}/upload — 匿名上传(multipart/form-data)。
func (s *Server) handleInboxUpload(w http.ResponseWriter, r *http.Request) {
	ib := s.inbox.Get(r.PathValue("id"))
	if ib == nil {
		writeErr(w, 404, "收集箱不存在或已过期")
		return
	}
	if ib.Disabled {
		writeErr(w, 403, "收集箱已关闭")
		return
	}
	if ib.expired(time.Now()) {
		writeErr(w, 410, "收集箱已过期")
		return
	}
	if !ib.checkPw(r.URL.Query().Get("pw")) {
		writeErr(w, 403, "需要密码")
		return
	}
	// 匿名入口按来源 IP 限流:同一 IP 10 分钟内最多 60 次上传。
	if !inboxLimiter.allow(clientIP(r), time.Now()) {
		writeErr(w, 429, "上传过于频繁,请稍后再试")
		return
	}
	if ib.MaxFiles > 0 && ib.Received >= ib.MaxFiles {
		writeErr(w, 403, "已达到文件数上限")
		return
	}
	mr, err := r.MultipartReader()
	if err != nil {
		writeErr(w, 400, "请使用 multipart/form-data 上传")
		return
	}
	staging := s.inbox.stagingDir(ib.ID)
	if err := os.MkdirAll(staging, 0o755); err != nil {
		writeErr(w, 500, "创建收集目录失败")
		return
	}
	maxBytes := ib.MaxFileMB * 1024 * 1024
	remaining := 0
	if ib.MaxFiles > 0 {
		remaining = ib.MaxFiles - ib.Received
	}
	accepted := []string{}
	errs := []string{}
	uploader := ""
	message := ""
	readField := func(part *multipart.Part) string {
		buf, _ := io.ReadAll(io.LimitReader(part, 1024))
		return strings.TrimSpace(string(buf))
	}
	for ib.MaxFiles == 0 || len(accepted) < remaining {
		part, perr := mr.NextPart()
		if perr == io.EOF {
			break
		}
		if perr != nil {
			errs = append(errs, "读取上传内容失败")
			break
		}
		if strings.TrimSpace(part.FileName()) == "" {
			switch part.FormName() {
			case "uploader", "name":
				uploader = inboxTruncateRunes(readField(part), 40)
			case "message", "note":
				message = inboxTruncateRunes(readField(part), 200)
			case "pw", "password":
				// 兼容把密码放在表单字段里的提交方式。
				if pw := readField(part); pw != "" && !ib.checkPw(pw) {
					part.Close()
					writeErr(w, 403, "需要密码")
					return
				}
			}
			part.Close()
			continue
		}
		name, ok := inboxSafeBaseName(part.FileName())
		if !ok {
			if strings.TrimSpace(part.FileName()) != "" {
				errs = append(errs, part.FileName()+": 名称不合法")
			}
			continue
		}
		if !inboxExtAllowed(ib.AllowedExts, name) {
			errs = append(errs, name+": 类型不允许")
			continue
		}
		finalName := name
		if _, serr := os.Stat(filepath.Join(staging, finalName)); serr == nil {
			finalName = uniqueName(staging, name)
		}
		f, ferr := os.OpenFile(filepath.Join(staging, finalName), os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o644)
		if ferr != nil {
			errs = append(errs, name+": 写入失败")
			continue
		}
		n, cerr := io.Copy(f, io.LimitReader(part, maxBytes+1))
		closeErr := f.Close()
		if cerr != nil || closeErr != nil || n > maxBytes {
			_ = os.Remove(filepath.Join(staging, finalName))
			errs = append(errs, name+": 超过单文件上限")
			continue
		}
		if !s.inbox.ReserveUpload(ib.ID) {
			// 并发上传时另一个请求可能已占满名额:回滚刚落盘的文件,不能超收。
			_ = os.Remove(filepath.Join(staging, finalName))
			errs = append(errs, name+": 已达到文件数上限")
			part.Close()
			break
		}
		accepted = append(accepted, finalName)
		part.Close()
	}
	autoArchived := []string{}
	if len(accepted) > 0 {
		meta := map[string]inboxFileMeta{}
		for _, n := range accepted {
			meta[n] = inboxFileMeta{Uploader: uploader, Message: message}
		}
		s.inbox.AttachMeta(ib.ID, meta)
		// AttachMeta 改的是存储里的 map;重新取一份最新副本,自动归档的历史才能带上
		// 刚写入的上传者/留言,也能用到上传期间被管理员改过的最新目标目录与开关。
		freshIb := s.inbox.Get(ib.ID)
		if freshIb == nil {
			freshIb = ib
		}
		if freshIb.AutoApprove {
			// 免审核:直接归档到目标目录;归档失败的留在待审核区由人工处理。
			before := len(freshIb.History)
			if moved, _, _ := s.inboxArchiveNames(freshIb, accepted, "auto"); moved > 0 {
				if fresh := s.inbox.Get(ib.ID); fresh != nil && len(fresh.History) > before {
					for _, h := range fresh.History[before:] {
						if h.Status == "archived" {
							autoArchived = append(autoArchived, h.Name)
						}
					}
				}
			}
		}
		ib = freshIb
		if s.audit != nil {
			s.audit.Add(AuditEntry{
				Time: time.Now().Unix(), User: "collector", IP: clientIP(r),
				Action: "上传到收集箱", Method: r.Method, Path: r.URL.Path,
				Target: fmt.Sprintf("%s: %s", ib.ID, strings.Join(accepted, ", ")), Status: 200,
			})
		}
	}
	status := 200
	if len(accepted) == 0 && len(errs) > 0 {
		status = 400
	}
	writeJSON(w, status, map[string]any{
		"ok": len(accepted) > 0, "accepted": accepted, "errors": errs,
		"autoArchived": autoArchived, "autoApprove": ib.AutoApprove,
	})
}

func inboxTruncateRunes(s string, n int) string {
	rs := []rune(s)
	if len(rs) <= n {
		return s
	}
	return string(rs[:n])
}

// handleInboxPage GET /c/{id} — 免登录上传页(静态壳,数据由公开接口拉取)。
func (s *Server) handleInboxPage(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	page := strings.ReplaceAll(inboxPageHTML, "__ID__", htmlEscape(r.PathValue("id")))
	_, _ = w.Write([]byte(page))
}

// htmlEscape 转义 HTML 文本(仅用于公开页里的 ID 插槽)。
func htmlEscape(s string) string {
	return strings.NewReplacer("&", "&amp;", "<", "&lt;", ">", "&gt;", `"`, "&quot;", "'", "&#39;").Replace(s)
}

const inboxPageHTML = `<!doctype html><html lang="zh"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>LinNasPro 上传收集箱</title>
<style>
:root{color-scheme:light;--p:#6d5ce7;--p-soft:#f0edff;--ink:#1c1b29;--dim:#7b7a90;--line:#e8e6f3;--bg:#f6f5fc}
*{box-sizing:border-box}
body{margin:0;font-family:system-ui,-apple-system,"Segoe UI",Roboto,"PingFang SC","Microsoft YaHei",sans-serif;color:var(--ink);min-height:100vh;background:radial-gradient(1000px 500px at 15% -10%,#e4dcff 0,transparent 60%),radial-gradient(900px 500px at 100% 0,#d9f1ff 0,transparent 55%),var(--bg)}
.wrap{max-width:660px;margin:0 auto;padding:26px 16px 64px}
.head{display:flex;align-items:center;gap:10px;margin-bottom:16px}
.logo{width:34px;height:34px;border-radius:11px;background:linear-gradient(135deg,#7d6bf0,#5b4bd6);color:#fff;display:flex;align-items:center;justify-content:center;font-weight:700;box-shadow:0 8px 18px rgba(109,92,231,.32)}
.head b{font-size:15px}
.card{background:#fff;border:1px solid var(--line);border-radius:20px;padding:22px;box-shadow:0 16px 40px rgba(64,48,140,.09)}
.name{font-size:22px;font-weight:700;letter-spacing:-.01em;margin-bottom:6px}
.desc{color:#5d5b75;font-size:13.5px;line-height:1.65;margin-bottom:12px;white-space:pre-wrap}
.pill{display:inline-flex;align-items:center;gap:6px;padding:4px 10px;border-radius:999px;font-size:12px;font-weight:600;background:var(--p-soft);color:var(--p);margin-right:6px;margin-top:4px}
.pill.ok{background:#e7f7ee;color:#178a52}
.muted{color:var(--dim);font-size:12.5px;line-height:1.7}
.drop{margin-top:16px;border:1.5px dashed #cfc8f5;border-radius:16px;background:#faf9ff;padding:26px 16px;text-align:center;cursor:pointer;transition:border-color .15s,background .15s}
.drop:hover,.drop.over{border-color:var(--p);background:var(--p-soft)}
.drop .ic{width:44px;height:44px;margin:0 auto 10px;border-radius:14px;background:#fff;border:1px solid var(--line);display:flex;align-items:center;justify-content:center;color:var(--p);font-size:20px}
.drop b{display:block;font-size:14px;margin-bottom:4px}
.drop small{color:var(--dim);font-size:12px}
input[type=file]{display:none}
.field{margin-top:14px}
.field label{display:block;font-size:12.5px;font-weight:600;color:#4c4a63;margin-bottom:6px}
.field input,.field textarea{width:100%;background:#fbfaff;border:1px solid var(--line);color:var(--ink);border-radius:12px;padding:10px 12px;font:inherit;font-size:13.5px;outline:none;transition:border-color .15s,box-shadow .15s}
.field input:focus,.field textarea:focus{border-color:var(--p);box-shadow:0 0 0 3px rgba(109,92,231,.14)}
.field textarea{min-height:72px;resize:vertical}
.files{margin-top:12px;display:flex;flex-direction:column;gap:8px}
.file{display:flex;align-items:center;gap:10px;padding:9px 12px;border:1px solid var(--line);border-radius:12px;background:#fbfaff;font-size:13px}
.file .n{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.file .s{color:var(--dim);font-size:12px;flex:none}
.row{display:flex;gap:10px;align-items:center;flex-wrap:wrap;margin-top:16px}
.btn{display:inline-flex;align-items:center;justify-content:center;gap:8px;background:linear-gradient(135deg,#7d6bf0,#6352df);color:#fff;border:0;border-radius:13px;padding:12px 20px;font:inherit;font-weight:600;font-size:14px;cursor:pointer;box-shadow:0 10px 22px rgba(109,92,231,.28);transition:transform .12s,box-shadow .12s;flex:1;min-width:140px}
.btn:hover{transform:translateY(-1px);box-shadow:0 12px 26px rgba(109,92,231,.34)}
.btn:disabled{opacity:.55;cursor:default;transform:none;box-shadow:none}
.msg{margin-top:14px;font-size:13px;line-height:1.7}
.ok{color:#178a52}.bad{color:#c4314b}
.bar{height:8px;border-radius:999px;background:#ece9f8;overflow:hidden;margin-top:12px;display:none}
.bar i{display:block;height:100%;width:0;border-radius:999px;background:linear-gradient(90deg,#7d6bf0,#a78bfa);transition:width .2s}
.note{margin-top:12px;padding:10px 12px;border-radius:12px;background:var(--p-soft);color:#5142b8;font-size:12.5px;line-height:1.6}
</style></head><body><div class="wrap">
<div class="head"><div class="logo">L</div><b>LinNasPro 上传收集箱</b></div>
<div id="app" class="card"><div class="muted">加载中…</div></div>
</div>
<script>
var ID="__ID__";
var app=document.getElementById("app");
var pw=new URLSearchParams(location.search).get("pw")||"";
var picked=[];
function esc(s){return String(s).replace(/[&<>"]/g,function(c){return {"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;"}[c]})}
function fmt(n){if(n==null)return"";var u=["B","KB","MB","GB","TB"];var i=0;while(n>=1024&&i<u.length-1){n/=1024;i++}return (n>=100||i===0?Math.round(n):n.toFixed(1))+" "+u[i]}
function extOf(n){var i=String(n).lastIndexOf(".");return i>0?String(n).slice(i+1).toLowerCase():"file"}
async function load(){
  try{
    var r=await fetch("/api/inbox/"+ID+"?pw="+encodeURIComponent(pw)); var d=await r.json();
    if(d.needPassword){ askPw(d.name||""); return; }
    if(d.error){ app.innerHTML='<div class="name">无法上传</div><div class="muted">'+esc(d.error)+'</div>'; return; }
    render(d);
  }catch(e){ app.innerHTML='<div class="name">加载失败</div><div class="muted">'+esc(e&&e.message||e)+'</div>'; }
}
function askPw(name){
  app.innerHTML='<div class="name">'+esc(name||"需要密码")+'</div><div class="muted">该收集箱设置了提取码，请输入后继续上传。</div><div class="field"><label>提取码</label><input id="pw" type="password" placeholder="请输入提取码" autofocus></div><div class="row"><button class="btn" id="go">进入上传</button></div>';
  document.getElementById("go").onclick=function(){pw=document.getElementById("pw").value;load();};
  document.getElementById("pw").addEventListener("keydown",function(e){if(e.key==="Enter"){pw=e.target.value;load();}});
}
function render(d){
  var exts=(d.allowedExts||[]).length?("允许类型："+d.allowedExts.join("、")):"类型不限";
  var exp=d.expiresAt?("有效期至 "+new Date(d.expiresAt*1000).toLocaleString()):"长期有效";
  var auto=d.autoApprove?"已开启免审核自动归档，提交后直接入库。":"提交后需管理员审核，审核通过后才会入库。";
  var h='<div class="name">'+esc(d.name)+'</div>';
  if(d.description) h+='<div class="desc">'+esc(d.description)+'</div>';
  h+='<div><span class="pill">最多 '+(d.maxFiles||"不限")+' 个文件</span><span class="pill">单文件 ≤ '+(d.maxFileMb||"不限")+' MB</span><span class="pill">'+esc(exts)+'</span><span class="pill'+(d.autoApprove?' ok':'')+'">'+esc(exp)+'</span></div>';
  h+='<div class="drop" id="drop"><div class="ic">↑</div><b>点击选择文件，或拖拽到这里</b><small>可一次选择多个文件</small></div>';
  h+='<input id="files" type="file" multiple>';
  h+='<div class="files" id="picked"></div>';
  h+='<div class="field"><label>你的称呼（可选）</label><input id="uploader" maxlength="40" placeholder="方便管理员知道是谁提交的"></div>';
  h+='<div class="field"><label>留言（可选）</label><textarea id="message" maxlength="200" placeholder="想对管理员说的话，例如文件用途或补充说明"></textarea></div>';
  h+='<div class="bar" id="bar"><i id="barfill"></i></div>';
  h+='<div class="row"><button class="btn" id="up">提交文件</button></div>';
  h+='<div class="note">'+esc(auto)+'公开页只能上传到指定目录，不能浏览库内任何已有内容。</div>';
  h+='<div id="msg" class="msg"></div>';
  app.innerHTML=h;
  var drop=document.getElementById("drop"), input=document.getElementById("files");
  drop.onclick=function(){input.click();};
  drop.ondragover=function(e){e.preventDefault();drop.classList.add("over");};
  drop.ondragleave=function(){drop.classList.remove("over");};
  drop.ondrop=function(e){e.preventDefault();drop.classList.remove("over");setFiles(e.dataTransfer.files);};
  input.onchange=function(){setFiles(input.files);};
  document.getElementById("up").onclick=upload;
}
function setFiles(fl){
  picked=Array.prototype.slice.call(fl||[]);
  var box=document.getElementById("picked");
  box.innerHTML=picked.map(function(f){return '<div class="file"><span class="n">'+esc(f.name)+'</span><span class="s">'+fmt(f.size)+'</span></div>'}).join("");
}
function upload(){
  var input=document.getElementById("files"); var msg=document.getElementById("msg"); var btn=document.getElementById("up"); var bar=document.getElementById("bar"); var fill=document.getElementById("barfill");
  if(!picked.length){ msg.innerHTML='<div class="bad">请先选择文件</div>'; return; }
  var fd=new FormData();
  fd.append("uploader",document.getElementById("uploader").value||"");
  fd.append("message",document.getElementById("message").value||"");
  picked.forEach(function(f){fd.append("files",f,f.name);});
  btn.disabled=true; msg.textContent=""; bar.style.display="block"; fill.style.width="8%";
  var xhr=new XMLHttpRequest();
  xhr.open("POST","/api/inbox/"+ID+"/upload?pw="+encodeURIComponent(pw));
  xhr.upload.onprogress=function(e){ if(e.lengthComputable){ fill.style.width=Math.max(8,Math.round(e.loaded/e.total*100))+"%"; } };
  xhr.onload=function(){
    btn.disabled=false; bar.style.display="none"; fill.style.width="0";
    var d={}; try{d=JSON.parse(xhr.responseText)}catch(e){}
    var h="";
    if((d.accepted||[]).length){
      var auto=(d.autoArchived||[]).length;
      h+='<div class="ok">已提交 '+d.accepted.length+' 个文件'+(auto?"（其中 "+auto+" 个已自动归档）":"，等待管理员审核")+'：</div><div>'+d.accepted.map(function(n){return esc(n)}).join("<br>")+'</div>';
      picked=[]; var box=document.getElementById("picked"); if(box) box.innerHTML="";
      var inp=document.getElementById("files"); if(inp) inp.value="";
    }
    if((d.errors||[]).length) h+='<div class="bad">'+d.errors.map(function(n){return esc(n)}).join("<br>")+'</div>';
    if(!h) h='<div class="bad">'+esc(d.error||"上传失败")+'</div>';
    msg.innerHTML=h;
  };
  xhr.onerror=function(){ btn.disabled=false; bar.style.display="none"; msg.innerHTML='<div class="bad">上传失败，请检查网络后重试</div>'; };
  xhr.send(fd);
}
load();
</script></body></html>`
