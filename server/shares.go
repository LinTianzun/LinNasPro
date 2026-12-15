package main

import (
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"sync"
	"time"
)

type Share struct {
	ID            string `json:"id"`
	VPath         string `json:"vpath"`
	Name          string `json:"name"`
	IsDir         bool   `json:"isDir"`
	CreatedBy     string `json:"createdBy"`
	CreatedAt     int64  `json:"createdAt"`
	ExpiresAt     int64  `json:"expiresAt"` // 0 = 永久
	PasswordSalt  string `json:"passwordSalt,omitempty"`
	PasswordHash  string `json:"passwordHash,omitempty"`
	AllowDownload bool   `json:"allowDownload"`
	// MaxDownloads 允许的下载次数上限;0 = 不限。达到上限后链接自动失效(Disabled)。
	MaxDownloads int64 `json:"maxDownloads,omitempty"`
	// OneTime 单次链接:第一次下载后立即失效。
	OneTime bool `json:"oneTime,omitempty"`
	// Disabled 链接已失效(单次链接已用 / 达到下载上限 / 手动撤销)。
	Disabled       bool   `json:"disabled,omitempty"`
	DisabledReason string `json:"disabledReason,omitempty"`
	// Code 自定义分享码(/s/<code> 与 /s/<id> 都可用);为空时只用 ID。
	Code string `json:"code,omitempty"`
	// 访问统计。
	Downloads      int64  `json:"downloads"`
	LastDownloadAt int64  `json:"lastDownloadAt,omitempty"`
	Visits         int64  `json:"visits"`
	LastVisitAt    int64  `json:"lastVisitAt,omitempty"`
	LastVisitIP    string `json:"lastVisitIp,omitempty"`
	// Recent 最近访问明细(新的在前,最多 shareAccessLogCap 条),见 share_audit.go。
	Recent []ShareAccess `json:"recent,omitempty"`
	// LastVisitUA 最近一次访问的设备标识(截断,避免 UA 全文落盘)。与访问次数一样只记最后一次。
	LastVisitUA string `json:"lastVisitUa,omitempty"`
}

func (sh *Share) checkPw(pw string) bool {
	if sh.PasswordHash == "" {
		return true
	}
	key := pbkdf2Key([]byte(pw), []byte(sh.PasswordSalt), 120000, 32)
	return subtleEqual(hex.EncodeToString(key), sh.PasswordHash)
}

type sharesDoc struct {
	Shares []Share `json:"shares"`
}

// shareSaveInterval 是分享「访问 / 下载计数」的落盘合并窗口。
// 这类计数写入很高频(浏览分享目录会反复触发访问统计,下载接口每次请求
// 也会计一次),而 shares.json 是整份 MarshalIndent 重写,逐次落盘会把
// 全局锁一直卡在磁盘 IO 上。真正的配额判定在内存里即时生效,落盘只是
// 持久化,因此按窗口合并;管理员的增删改与进程退出仍立即写盘。
const shareSaveInterval = 2 * time.Second

type shareStore struct {
	mu       sync.Mutex
	items    []Share
	path     string
	dirty    bool      // 有尚未落盘的变更
	lastSave time.Time // 上次真正写盘的时刻
}

func newShareStore(dataDir string) *shareStore {
	st := &shareStore{path: filepath.Join(dataDir, "shares.json")}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc sharesDoc
		if json.Unmarshal(raw, &doc) == nil {
			st.items = doc.Shares
		}
	}
	return st
}

func (st *shareStore) saveLocked() error {
	raw, err := json.MarshalIndent(sharesDoc{Shares: st.items}, "", "  ")
	if err != nil {
		return err
	}
	return os.WriteFile(st.path, raw, 0o600)
}

// flushLocked 按 shareSaveInterval 合并落盘;force=true 时立即写。
// 只有确实存在未落盘变更(dirty)才会触发写盘;写失败时保留 dirty,
// 让下一次 flush 继续重试,避免静默丢数据。
func (st *shareStore) flushLocked(force bool) error {
	if !st.dirty {
		return nil
	}
	if !force && time.Since(st.lastSave) < shareSaveInterval {
		return nil
	}
	if err := st.saveLocked(); err != nil {
		return err
	}
	st.dirty = false
	st.lastSave = time.Now()
	return nil
}

// Close 退出前强制落盘剩余变更(配合 main 里的 defer 调用)。
func (st *shareStore) Close() error {
	st.mu.Lock()
	defer st.mu.Unlock()
	return st.flushLocked(true)
}

func (st *shareStore) Add(sh Share) error {
	st.mu.Lock()
	defer st.mu.Unlock()
	st.items = append(st.items, sh)
	st.dirty = true
	return st.flushLocked(true)
}

// Get 返回未过期且未失效的分享副本;过期或已禁用返回 nil。
func (st *shareStore) Get(id string) *Share {
	sh, state := st.GetState(id)
	if state != "ok" {
		return nil
	}
	return sh
}

// GetState 返回分享与其可用状态:ok / missing / expired / disabled。
func (st *shareStore) GetState(id string) (*Share, string) {
	st.mu.Lock()
	defer st.mu.Unlock()
	for i := range st.items {
		if st.items[i].ID != id {
			continue
		}
		sh := st.items[i]
		if sh.Disabled {
			return &sh, "disabled"
		}
		if sh.ExpiresAt > 0 && time.Now().Unix() > sh.ExpiresAt {
			return &sh, "expired"
		}
		return &sh, "ok"
	}
	return nil, "missing"
}

// Resolve 按分享 ID 或自定义分享码查找(两者都支持,老链接不受影响)。
func (st *shareStore) Resolve(key string) (*Share, string) {
	if sh, state := st.GetState(key); sh != nil || state != "missing" {
		return sh, state
	}
	st.mu.Lock()
	id := ""
	for i := range st.items {
		if st.items[i].Code != "" && st.items[i].Code == key {
			id = st.items[i].ID
			break
		}
	}
	st.mu.Unlock()
	if id == "" {
		return nil, "missing"
	}
	return st.GetState(id)
}

// SetCode 修改分享的自定义分享码(空字符串表示恢复使用 ID)。
func (st *shareStore) SetCode(id, code string) error {
	st.mu.Lock()
	defer st.mu.Unlock()
	for i := range st.items {
		it := &st.items[i]
		if it.ID != id {
			if code != "" && (it.Code == code || it.ID == code) {
				return errBadReq("这个分享码已被占用")
			}
			continue
		}
		if code == it.ID {
			code = ""
		}
		it.Code = code
		st.dirty = true
		return st.flushLocked(true)
	}
	return errNotFound("分享不存在")
}

// RecordVisit 记录一次分享页/内容访问(仅统计有效分享)。
func (st *shareStore) RecordVisit(id, ip string) {
	st.RecordVisitUA(id, ip, "")
}

// RecordVisitUA 同 RecordVisit,额外记录截断后的 UA,供分享详情判断访问设备。
func (st *shareStore) RecordVisitUA(id, ip, ua string) {
	if len(ua) > 120 {
		ua = ua[:120]
	}
	st.mu.Lock()
	defer st.mu.Unlock()
	for i := range st.items {
		if st.items[i].ID != id || st.items[i].Disabled {
			continue
		}
		st.items[i].Visits++
		st.items[i].LastVisitAt = time.Now().Unix()
		st.items[i].LastVisitIP = ip
		st.items[i].LastVisitUA = ua
		st.dirty = true
		_ = st.flushLocked(false)
		return
	}
}

// ConsumeDownload 消耗一次下载名额;返回是否允许与剩余次数(-1 = 不限)。
// 单次链接下载一次即失效;达到 MaxDownloads 后链接失效。
func (st *shareStore) ConsumeDownload(id string) (bool, int64) {
	st.mu.Lock()
	defer st.mu.Unlock()
	for i := range st.items {
		sh := &st.items[i]
		if sh.ID != id || sh.Disabled {
			return false, 0
		}
		if sh.ExpiresAt > 0 && time.Now().Unix() > sh.ExpiresAt {
			return false, 0
		}
		if !sh.AllowDownload {
			return false, 0
		}
		if sh.MaxDownloads > 0 && sh.Downloads >= sh.MaxDownloads {
			return false, 0
		}
		sh.Downloads++
		sh.LastDownloadAt = time.Now().Unix()
		var remaining int64 = -1
		if sh.MaxDownloads > 0 {
			remaining = sh.MaxDownloads - sh.Downloads
		}
		// 链接失效(单次用尽 / 次数用尽)是安全相关的状态跃迁,必须立即持久化;
		// 单纯的计数累加按窗口合并即可。
		force := false
		if sh.OneTime || (sh.MaxDownloads > 0 && sh.Downloads >= sh.MaxDownloads) {
			sh.Disabled = true
			if sh.OneTime {
				sh.DisabledReason = "单次链接已使用"
			} else {
				sh.DisabledReason = "下载次数已达上限"
			}
			force = true
		}
		st.dirty = true
		_ = st.flushLocked(force)
		return true, remaining
	}
	return false, 0
}

func (st *shareStore) raw(id string) *Share {
	for i := range st.items {
		if st.items[i].ID == id {
			sh := st.items[i]
			return &sh
		}
	}
	return nil
}

func (st *shareStore) Delete(id string) bool {
	st.mu.Lock()
	defer st.mu.Unlock()
	out := st.items[:0]
	found := false
	for _, sh := range st.items {
		if sh.ID == id {
			found = true
			continue
		}
		out = append(out, sh)
	}
	st.items = out
	if found {
		st.dirty = true
		_ = st.flushLocked(true)
	}
	return found
}

func (st *shareStore) List() []map[string]any {
	out, _ := st.ListPage(0, 0, aggFilter{})
	return out
}

// ListPage 只把筛选后的请求页构造成 DTO,返回筛选后总数供分页元信息使用。
// limit<=0 表示全量(兼容老调用)。
func (st *shareStore) ListPage(offset, limit int, f aggFilter) ([]map[string]any, int) {
	st.mu.Lock()
	defer st.mu.Unlock()
	now := time.Now().Unix()
	matched := make([]Share, 0, len(st.items))
	for _, sh := range st.items {
		if f.match(sh.Name, sh.VPath, "", sh.IsDir, 0) {
			matched = append(matched, sh)
		}
	}
	total := len(matched)
	from, to := 0, total
	if limit > 0 {
		from, to = pageSpec{offset: offset, limit: limit, paged: true}.bounds(total)
	}
	out := make([]map[string]any, 0, to-from)
	for _, sh := range matched[from:to] {
		expired := sh.ExpiresAt > 0 && now > sh.ExpiresAt
		var remaining any = -1
		if sh.MaxDownloads > 0 {
			remaining = sh.MaxDownloads - sh.Downloads
		}
		out = append(out, map[string]any{
			"id": sh.ID, "name": sh.Name, "vpath": sh.VPath, "isDir": sh.IsDir,
			"createdBy": sh.CreatedBy, "createdAt": sh.CreatedAt, "expiresAt": sh.ExpiresAt,
			"hasPassword": sh.PasswordHash != "", "allowDownload": sh.AllowDownload,
			"maxDownloads": sh.MaxDownloads, "oneTime": sh.OneTime, "disabled": sh.Disabled,
			"downloads": sh.Downloads, "remaining": remaining,
			"visits": sh.Visits, "lastVisitAt": sh.LastVisitAt, "lastVisitIp": sh.LastVisitIP, "lastVisitUa": sh.LastVisitUA,
			"expired": expired, "code": sh.Code, "url": "/s/" + firstNonEmpty(sh.Code, sh.ID),
		})
	}
	return out, total
}

