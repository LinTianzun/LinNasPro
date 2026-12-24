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
	// BrandTitle / BrandTagline / CoverVPath 自定义分享页品牌与封面(仅公开落地页展示)。
	BrandTitle string `json:"brandTitle,omitempty"`
	// BrandTagline 品牌副标题(默认「本地云盘 · 安全分享」)。
	BrandTagline string `json:"brandTagline,omitempty"`
	// CoverVPath 封面图片的虚拟路径(需为存在的图片文件;空 = 无封面)。
	CoverVPath string `json:"coverVPath,omitempty"`
	// Daily 按天聚合的访问 / 下载计数(仅保留最近 shareDailyKeepDays 天),用于统计图表。
	Daily map[string]shareDaily `json:"daily,omitempty"`
}

// shareDaily 是某一天的访问 / 下载计数。
type shareDaily struct {
	Visits    int64 `json:"visits"`
	Downloads int64 `json:"downloads"`
}

// shareDailyKeepDays 是每日统计保留天数(与图表默认窗口一致)。
const shareDailyKeepDays = 30

// bumpDailyLocked 给某一天的统计累加并把窗口外(超过 shareDailyKeepDays 天)的桶清掉。
func (sh *Share) bumpDailyLocked(now time.Time, visits, downloads int64) {
	if sh.Daily == nil {
		sh.Daily = map[string]shareDaily{}
	}
	key := now.Format("2006-01-02")
	d := sh.Daily[key]
	d.Visits += visits
	d.Downloads += downloads
	sh.Daily[key] = d
	cutoff := now.AddDate(0, 0, -shareDailyKeepDays).Format("2006-01-02")
	for k := range sh.Daily {
		if k < cutoff {
			delete(sh.Daily, k)
		}
	}
}

// DailySeries 返回最近 days 天(含今天)的每日统计,缺的日期补 0。
func (sh *Share) dailySeries(now time.Time, days int) []map[string]any {
	if days <= 0 || days > shareDailyKeepDays {
		days = 14
	}
	out := make([]map[string]any, 0, days)
	for i := days - 1; i >= 0; i-- {
		key := now.AddDate(0, 0, -i).Format("2006-01-02")
		d := sh.Daily[key]
		out = append(out, map[string]any{"date": key, "visits": d.Visits, "downloads": d.Downloads})
	}
	return out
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
	return writeFile0600Atomic(st.path, raw)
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
		sh := cloneShare(st.items[i])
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

// SetBrand 更新分享的自定义品牌与封面;空字符串表示清除该项。
func (st *shareStore) SetBrand(id, title, tagline, cover string) error {
	st.mu.Lock()
	defer st.mu.Unlock()
	for i := range st.items {
		it := &st.items[i]
		if it.ID != id {
			continue
		}
		it.BrandTitle = title
		it.BrandTagline = tagline
		it.CoverVPath = cover
		st.dirty = true
		return st.flushLocked(true)
	}
	return errNotFound("分享不存在")
}

// sharePolicyPatch 编辑分享的访问策略;指针为 nil 表示保持原值。
type sharePolicyPatch struct {
	ExpiresHours  *int
	Password      *string // nil 保持;"" 清除密码(公开访问);非空重设密码
	AllowDownload *bool
	MaxDownloads  *int64
	OneTime       *bool
}

// SetPolicy 更新分享的有效期 / 访问密码(是否公开) / 下载权限与次数上限。
// 编辑后按最新策略重新判定 Disabled:一次性已用过或达到新的次数上限会重新停用,
// 放宽策略(如延长有效期、改公开、提高上限)则可让分享恢复有效。
func (st *shareStore) SetPolicy(id string, p sharePolicyPatch) (*Share, error) {
	st.mu.Lock()
	defer st.mu.Unlock()
	idx := -1
	for i := range st.items {
		if st.items[i].ID == id {
			idx = i
			break
		}
	}
	if idx < 0 {
		return nil, errNotFound("分享不存在")
	}
	// 先校验全部字段,再应用到副本上提交:此前边改边校验,后面某项报错时
	// 前面改过的有效期/开关已经留在内存里(却不落盘),造成「提示失败但值变了」。
	if p.ExpiresHours != nil && (*p.ExpiresHours < 0 || *p.ExpiresHours > 24*365) {
		return nil, errBadReq("有效期超出范围")
	}
	if p.MaxDownloads != nil && *p.MaxDownloads < 0 {
		return nil, errBadReq("下载次数上限不能为负数")
	}
	if p.Password != nil && *p.Password != "" && len(*p.Password) > 128 {
		return nil, errBadReq("访问密码过长")
	}
	next := cloneShare(st.items[idx])
	now := time.Now().Unix()
	if p.ExpiresHours != nil {
		h := *p.ExpiresHours
		if h == 0 {
			next.ExpiresAt = 0
		} else {
			next.ExpiresAt = now + int64(h)*3600
		}
	}
	if p.AllowDownload != nil {
		next.AllowDownload = *p.AllowDownload
	}
	if p.MaxDownloads != nil {
		next.MaxDownloads = *p.MaxDownloads
	}
	if p.OneTime != nil {
		next.OneTime = *p.OneTime
	}
	if !next.AllowDownload {
		next.OneTime = false
		next.MaxDownloads = 0
	}
	if next.OneTime {
		next.MaxDownloads = 0
	}
	if p.Password != nil {
		pw := *p.Password
		if pw == "" {
			next.PasswordSalt, next.PasswordHash = "", ""
		} else {
			next.PasswordSalt, next.PasswordHash = hashPassword(pw)
		}
	}
	next.Disabled = false
	next.DisabledReason = ""
	if next.OneTime && next.Downloads >= 1 {
		next.Disabled = true
		next.DisabledReason = "单次链接已使用"
	} else if next.MaxDownloads > 0 && next.Downloads >= next.MaxDownloads {
		next.Disabled = true
		next.DisabledReason = "下载次数已达上限"
	}
	st.items[idx] = next
	st.dirty = true
	if err := st.flushLocked(true); err != nil {
		return nil, err
	}
	out := cloneShare(next)
	return &out, nil
}

// Stats 返回某个分享的每日统计序列(最近 days 天)与是否存在。
func (st *shareStore) Stats(id string, days int) ([]map[string]any, *Share, bool) {
	st.mu.Lock()
	defer st.mu.Unlock()
	now := time.Now()
	for i := range st.items {
		if st.items[i].ID == id {
			// 返回锁内构造的深拷贝,避免调用方序列化时与并发访问统计产生数据竞争。
			cp := cloneShare(st.items[i])
			return st.items[i].dailySeries(now, days), &cp, true
		}
	}
	return nil, nil, false
}

// SetCode 修改分享的自定义分享码(空字符串表示恢复使用 ID)。
func (st *shareStore) SetCode(id, code string) error {
	st.mu.Lock()
	defer st.mu.Unlock()
	idx := -1
	for i := range st.items {
		if st.items[i].ID == id {
			idx = i
			break
		}
	}
	if idx < 0 {
		return errNotFound("分享不存在")
	}
	if code == st.items[idx].ID {
		code = ""
	}
	if code != "" {
		if !validShareCode(code) {
			return errBadReq("分享码格式无效")
		}
		// 必须扫描完所有其它分享再赋值:旧实现遇到自己就提前 return,
		// 排在自己后面的分享若占用了同一 code 会漏检。
		for i := range st.items {
			if i == idx {
				continue
			}
			if st.items[i].ID == code || st.items[i].Code == code {
				return errBadReq("这个分享码已被占用")
			}
		}
	}
	st.items[idx].Code = code
	st.dirty = true
	return st.flushLocked(true)
}

// cloneShare 深拷贝可变字段(Daily map / Recent 切片),避免调用方在锁外
// JSON 序列化或统计时与 RecordVisitUA/ConsumeDownload 并发读写同一 map / 切片。
func cloneShare(sh Share) Share {
	cp := sh
	if sh.Daily != nil {
		cp.Daily = make(map[string]shareDaily, len(sh.Daily))
		for k, v := range sh.Daily {
			cp.Daily[k] = v
		}
	}
	if sh.Recent != nil {
		cp.Recent = append([]ShareAccess(nil), sh.Recent...)
	}
	return cp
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
		now := time.Now()
		st.items[i].LastVisitAt = now.Unix()
		st.items[i].LastVisitIP = ip
		st.items[i].LastVisitUA = ua
		st.items[i].bumpDailyLocked(now, 1, 0)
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
		now := time.Now()
		sh.LastDownloadAt = now.Unix()
		sh.bumpDailyLocked(now, 0, 1)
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

// raw 返回分享的深拷贝快照；调用方必须已持有 st.mu（或处于单线程测试上下文）。
func (st *shareStore) raw(id string) *Share {
	for i := range st.items {
		if st.items[i].ID == id {
			sh := cloneShare(st.items[i])
			return &sh
		}
	}
	return nil
}

// get 是 raw 的并发安全版本：自行加锁后返回深拷贝。
func (st *shareStore) get(id string) *Share {
	st.mu.Lock()
	defer st.mu.Unlock()
	return st.raw(id)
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
	out, _ := st.ListPageFiltered(0, 0, aggFilter{}, "")
	return out
}

// ListPage 只把筛选后的请求页构造成 DTO,返回筛选后总数供分页元信息使用。
// limit<=0 表示全量(兼容老调用)。
func (st *shareStore) ListPage(offset, limit int, f aggFilter) ([]map[string]any, int) {
	return st.ListPageFiltered(offset, limit, f, "")
}

// ValidShareState 报告分享状态筛选键是否合法(空串表示全部)。
func ValidShareState(s string) bool {
	switch s {
	case "", "active", "expired", "disabled", "password", "onetime", "nodl":
		return true
	}
	return false
}

// matchShareState 判断分享是否命中状态筛选。
func matchShareState(sh Share, now int64, state string) bool {
	expired := sh.ExpiresAt > 0 && now > sh.ExpiresAt
	switch state {
	case "active":
		return !sh.Disabled && !expired
	case "expired":
		return expired
	case "disabled":
		return sh.Disabled
	case "password":
		return sh.PasswordHash != ""
	case "onetime":
		return sh.OneTime
	case "nodl":
		return !sh.AllowDownload
	}
	return true
}

// ListPageFiltered 在 ListPage 基础上支持按状态筛选(state 见 ValidShareState)。
func (st *shareStore) ListPageFiltered(offset, limit int, f aggFilter, state string) ([]map[string]any, int) {
	st.mu.Lock()
	defer st.mu.Unlock()
	now := time.Now().Unix()
	matched := make([]Share, 0, len(st.items))
	for _, sh := range st.items {
		if f.match(sh.Name, sh.VPath, "", sh.IsDir, 0) && matchShareState(sh, now, state) {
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
			"brandTitle": sh.BrandTitle, "brandTagline": sh.BrandTagline, "coverVPath": sh.CoverVPath,
			"hasCover": sh.CoverVPath != "",
		})
	}
	return out, total
}
