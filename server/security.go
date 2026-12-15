package main

// ============================================================
//  D 安全:多用户 / 会话与自动锁定 / 操作日志 / 分享链接
//  设计要点:
//   - 未配置任何用户时,保持原有「全局访问口令」单用户行为不变。
//   - 一旦创建用户(users.json 非空),进入多用户模式:需登录拿会话 token,
//     会话闲置超时即视为「自动锁定」,再次访问需重新登录。
//   - 角色:admin(全部)/ user(可读写文件,不能改系统设置与用户)/ viewer(只读)。
//   - 全局访问口令(若设置)始终视为 admin,便于主人在忘记账号时兜底。
// ============================================================

import (
	"bufio"
	"context"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"html"
	"log"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	qrcode "github.com/skip2/go-qrcode"
)

// ---------------- 用户 ----------------

type User struct {
	ID        string `json:"id"`
	Username  string `json:"username"`
	Salt      string `json:"salt"`
	Hash      string `json:"hash"`
	Role      string `json:"role"` // admin | user | viewer
	CreatedAt int64  `json:"createdAt"`
	Disabled  bool   `json:"disabled"`
	// MustChangePassword 为 true 时前端应提示用户尽快修改密码。
	// 仅首次启动自动创建的默认 admin/admin 账号会带上该标记,改密后清除。
	MustChangePassword bool `json:"mustChangePassword,omitempty"`
	// DisplayName 是个人中心可改的展示名;空值时前端回退到 Username。
	DisplayName string `json:"displayName,omitempty"`
	// AvatarVersion 是头像文件名之外的版本号:<img src> 带上它破缓存,
	// 换头像/恢复默认都自增,不复用同一 URL。
	AvatarVersion int64 `json:"avatarVersion,omitempty"`
}

type usersDoc struct {
	Users []User `json:"users"`
}

// Session 是一个已登录会话(闲置超时后失效 = 自动锁定)。
// 会话会持久化到 DataDir/sessions.json,服务重启后仍然有效(不必重新登录)。
// 落盘只保存 TokenHash(sha256),原始 token 只存在于登录响应的内存路径中,
// 避免 sessions.json 泄漏后可直接冒用会话。
type Session struct {
	Token     string `json:"-"`         // 原始 token:仅登录时短暂保留,不落盘
	TokenHash string `json:"tokenHash"` // sha256(token) 十六进制,内存/落盘主键
	ID        string `json:"id"`        // 会话标识(取 hash 前 6 位),用于列表展示/吊销
	UserID    string `json:"userId"`
	Username  string `json:"username"`
	Role      string `json:"role"`
	IP        string `json:"ip"`
	Created   int64  `json:"created"`
	LastSeen  int64  `json:"lastSeen"`
	// Adopted 标记「老 App 把配对码直接当凭据用」而升级出来的会话。
	// 这类会话的 token 本身就是那枚曾出现在二维码里的码,可能被截图、聊天记录或
	// 旁路日志看到;因此给它一个硬性绝对寿命(见 adoptedSessionTTL),
	// 而不是让它变成一把可以长期使用的钥匙。
	Adopted bool `json:"adopted,omitempty"`
}

// UnmarshalJSON 兼容旧版 sessions.json:那时落盘字段是明文 "token"。
// 新格式只认 "tokenHash";旧字段只在启动迁移时读进 Token 供换算哈希。
func (s *Session) UnmarshalJSON(raw []byte) error {
	type alias Session
	aux := struct {
		alias
		LegacyToken string `json:"token"`
	}{}
	if err := json.Unmarshal(raw, &aux); err != nil {
		return err
	}
	*s = Session(aux.alias)
	if s.Token == "" {
		s.Token = aux.LegacyToken
	}
	return nil
}

// sessionKey 返回会话 token 的 sha256 十六进制摘要,作为内存键与落盘字段。
func sessionKey(tok string) string {
	sum := sha256.Sum256([]byte(tok))
	return hex.EncodeToString(sum[:])
}

// sessionsDoc 是 sessions.json 的落盘结构。
type sessionsDoc struct {
	Sessions []Session `json:"sessions"`
}

// 登录防爆破:按「用户名 + 来源 IP」统计连续失败次数,超过阈值后指数退避锁定。
const (
	bruteMaxFails = 5                // 连续失败多少次后开始锁定
	bruteBaseLock = 30 * time.Second // 首次锁定时长,之后每次翻倍
	bruteMaxLock  = 15 * time.Minute // 单次锁定上限
	bruteIdleGC   = time.Hour        // 超过这么久没有新失败的记录可以清理
)

// adoptedSessionTTL 是「老 App 把配对码直接当凭据」升级出来的会话的硬性绝对寿命。
//
// 这类会话的 token 本身就是那枚曾出现在二维码里的码,可能被截图、聊天记录或旁路
// 日志看到。给它一个与「闲置锁定 / 绝对存活上限」无关的、独立的硬上限:
// 即使管理员把会话绝对上限调成 0(不限制),这种会话也会在 24 小时后自行作废,
// 逼着客户端重新走一次 /api/pair/claim 换一枚全新随机 token。
const adoptedSessionTTL = 24 * time.Hour

// bruteState 记录一个「用户名 + IP」的连续登录失败情况。
type bruteState struct {
	fails     int
	lockUntil time.Time
	last      time.Time
}

// LockoutError 表示登录被临时锁定。
type LockoutError struct {
	RetryAfter int // 剩余秒数
}

func (e *LockoutError) Error() string {
	return fmt.Sprintf("尝试次数过多,请在 %d 秒后重试", e.RetryAfter)
}

type authStore struct {
	mu          sync.Mutex
	users       []User
	sessions    map[string]*Session
	fails       map[string]*bruteState
	path        string
	sessPath    string
	lockPath    string
	sessSavedAt int64 // 上次把会话落盘的时间(Unix 秒),用于限流写盘
	idle        time.Duration
	// maxAge 是会话的绝对存活上限(自 Created 起算);0 = 不限制。
	// 与 idle 互补:idle 管「闲置多久算掉线」,maxAge 管「活跃多久也必须重登」。
	maxAge time.Duration
}

func newAuthStore(dataDir string, idleMinutes int) *authStore {
	a := &authStore{
		sessions: map[string]*Session{},
		fails:    map[string]*bruteState{},
		path:     filepath.Join(dataDir, "users.json"),
		sessPath: filepath.Join(dataDir, "sessions.json"),
		lockPath: filepath.Join(dataDir, "lockouts.json"),
	}
	if idleMinutes <= 0 {
		idleMinutes = defaultIdleLockMinutes
	}
	a.idle = time.Duration(idleMinutes) * time.Minute
	a.load()
	a.loadSessions()
	a.loadLockouts()
	return a
}

// SetMaxAge 设置会话绝对存活上限(天);days<=0 表示不限制。
// 启动时由配置注入,设置页改动后立即生效(对已有会话同样按 Created 重新判定)。
func (a *authStore) SetMaxAge(days int) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if days <= 0 {
		a.maxAge = 0
		return
	}
	a.maxAge = time.Duration(days) * 24 * time.Hour
}

// MaxAgeDays 返回当前绝对存活上限(天);0 = 不限制。
func (a *authStore) MaxAgeDays() int {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.maxAge <= 0 {
		return 0
	}
	return int(a.maxAge / (24 * time.Hour))
}

// expiredLocked 判断会话是否应失效:闲置超时,或超过绝对存活上限。
// 调用方需持有 a.mu。Created==0 的是旧版本落盘的会话(那时没有该字段),
// 不做追溯判死,免得升级后把所有人踢下线。
//
// 另有一条与配置无关的硬约束:「升级型会话」(Adopted)自带 adoptedSessionTTL 上限。
// 它和用户设置里的「会话最长存活天数」是两回事——后者可以被调成 0(不限制),
// 前者不能:那枚码曾经出现在二维码里,不能当长期钥匙用。
func (a *authStore) expiredLocked(s *Session, now time.Time) bool {
	if now.Sub(time.Unix(s.LastSeen, 0)) > a.idle {
		return true
	}
	if a.maxAge > 0 && s.Created > 0 && now.Sub(time.Unix(s.Created, 0)) > a.maxAge {
		return true
	}
	if s.Adopted && s.Created > 0 && now.Sub(time.Unix(s.Created, 0)) > adoptedSessionTTL {
		return true
	}
	return false
}

func (a *authStore) load() {
	raw, err := os.ReadFile(a.path)
	if err != nil {
		return
	}
	var doc usersDoc
	if json.Unmarshal(raw, &doc) == nil {
		a.users = doc.Users
	}
}

func (a *authStore) saveLocked() error {
	raw, err := json.MarshalIndent(usersDoc{Users: a.users}, "", "  ")
	if err != nil {
		return err
	}
	return os.WriteFile(a.path, raw, 0o600)
}

// lockoutEntry 是 lockouts.json 里的一条「用户名 + IP」失败/锁定记录。
type lockoutEntry struct {
	Key       string `json:"key"`
	Fails     int    `json:"fails"`
	LockUntil int64  `json:"lockUntil"` // Unix 秒;0 表示未锁定
	Last      int64  `json:"last"`      // 最后一次失败的 Unix 秒
}

type lockoutsDoc struct {
	Lockouts []lockoutEntry `json:"lockouts"`
}

// loadLockouts 在启动时恢复登录失败计数与锁定状态,避免重启即可绕过防爆破。
// 已过期且 fails=0 的记录没有意义,直接丢弃。
func (a *authStore) loadLockouts() {
	raw, err := os.ReadFile(a.lockPath)
	if err != nil {
		return
	}
	var doc lockoutsDoc
	if json.Unmarshal(raw, &doc) != nil {
		return
	}
	now := time.Now().Unix()
	for _, e := range doc.Lockouts {
		if e.Key == "" {
			continue
		}
		if e.Fails == 0 && e.LockUntil <= now {
			continue
		}
		st := &bruteState{fails: e.Fails}
		if e.LockUntil > 0 {
			st.lockUntil = time.Unix(e.LockUntil, 0)
		}
		if e.Last > 0 {
			st.last = time.Unix(e.Last, 0)
		}
		a.fails[e.Key] = st
	}
}

// saveLockoutsLocked 把当前失败/锁定状态写盘(调用方需持有 a.mu)。忽略写盘错误。
func (a *authStore) saveLockoutsLocked() {
	if a.lockPath == "" {
		return
	}
	list := make([]lockoutEntry, 0, len(a.fails))
	for key, st := range a.fails {
		e := lockoutEntry{Key: key, Fails: st.fails, Last: st.last.Unix()}
		if !st.lockUntil.IsZero() {
			e.LockUntil = st.lockUntil.Unix()
		}
		list = append(list, e)
	}
	raw, err := json.MarshalIndent(lockoutsDoc{Lockouts: list}, "", "  ")
	if err != nil {
		return
	}
	if err := os.WriteFile(a.lockPath, raw, 0o600); err != nil {
		log.Printf("锁定状态落盘失败 %s: %v", a.lockPath, err)
	}
}

// loadSessions 把上次运行时的会话读回内存,让服务重启后客户端不必重新登录。
// 只有仍存在且未被禁用的用户会话会被恢复;停机时长不计入闲置超时(恢复时把 LastSeen 置为当前时间)。
func (a *authStore) loadSessions() {
	raw, err := os.ReadFile(a.sessPath)
	if err != nil {
		return
	}
	var doc sessionsDoc
	if json.Unmarshal(raw, &doc) != nil {
		return
	}
	now := time.Now().Unix()
	migrated := false
	for _, s := range doc.Sessions {
		key := s.TokenHash
		if key == "" && s.Token != "" {
			// 旧格式:落盘的是原始 token,读取时改成哈希并重写文件
			key = sessionKey(s.Token)
			migrated = true
		}
		if key == "" || s.UserID == "" {
			continue
		}
		u := a.findByID(s.UserID)
		if u == nil || u.Disabled {
			continue
		}
		sess := s
		sess.Token = ""
		sess.TokenHash = key
		if sess.ID == "" {
			sess.ID = key[:min(6, len(key))]
			migrated = true
		}
		sess.Username = u.Username
		sess.Role = u.Role
		sess.LastSeen = now
		a.sessions[key] = &sess
	}
	a.sessSavedAt = now
	if migrated {
		a.saveSessionsLocked()
	}
}

// saveSessionsLocked 把当前会话写盘(调用方需持有 a.mu)。忽略写盘错误,不影响登录。
func (a *authStore) saveSessionsLocked() {
	if a.sessPath == "" {
		return
	}
	list := make([]Session, 0, len(a.sessions))
	for _, s := range a.sessions {
		list = append(list, *s)
	}
	raw, err := json.MarshalIndent(sessionsDoc{Sessions: list}, "", "  ")
	if err != nil {
		return
	}
	if os.WriteFile(a.sessPath, raw, 0o600) == nil {
		a.sessSavedAt = time.Now().Unix()
	}
}

func (a *authStore) MultiUser() bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	return len(a.users) > 0
}

func (a *authStore) UserCount() int {
	a.mu.Lock()
	defer a.mu.Unlock()
	return len(a.users)
}

func subtleEqual(a, b string) bool {
	if len(a) != len(b) {
		return false
	}
	return subtle.ConstantTimeCompare([]byte(a), []byte(b)) == 1
}

func hashPassword(pw string) (salt, hash string) {
	salt = randHex(16)
	key := pbkdf2Key([]byte(pw), []byte(salt), 120000, 32)
	return salt, hex.EncodeToString(key)
}

func checkPassword(u *User, pw string) bool {
	key := pbkdf2Key([]byte(pw), []byte(u.Salt), 120000, 32)
	return subtleEqual(hex.EncodeToString(key), u.Hash)
}

func (a *authStore) findByName(name string) *User {
	for i := range a.users {
		if strings.EqualFold(a.users[i].Username, name) {
			return &a.users[i]
		}
	}
	return nil
}

func (a *authStore) findByID(id string) *User {
	for i := range a.users {
		if a.users[i].ID == id {
			return &a.users[i]
		}
	}
	return nil
}

// userDisabled 报告会话所属账号是否已不可用。空 id(全局口令、开放模式)返回 false。
//
// 查不到对应用户时一律按「不可用」处理(fail-closed):会话里带着一个已经不存在的
// 用户 ID,说明这条会话的归属已经无法确认——可能是账号被删后遗留的旧会话,
// 也可能是别处伪造出来的身份。放行它等于让一条无法追溯归属的会话继续操作全站。
// 单用户形态不受影响:那时会话的 UserID 为空,直接走上面的空 id 分支。
func (a *authStore) userDisabled(id string) bool {
	if id == "" {
		return false
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	u := a.findByID(id)
	if u == nil {
		return true
	}
	return u.Disabled
}

// userByID 返回指定 ID 的用户(找不到返回 nil)。
// 供「按 ID 核实身份」的场景使用(配对码换会话时要确认签发者还在)。
//
// 返回的是**值拷贝**而不是 slice 内的指针:调用方在锁外读,
// 返回内部指针会与并发的用户增删改产生数据竞争。
func (a *authStore) userByID(id string) *User {
	if id == "" {
		return nil
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	u := a.findByID(id)
	if u == nil {
		return nil
	}
	cp := *u
	return &cp
}

// resolveSessionIdentity 核实一个待签发会话的身份,并给出应当落库的用户名与角色。
//
// userID 为空 = 开放模式 / 全局口令,没有账号可查,原样放行。
// userID 非空但查不到对应账号 = 这枚配对码(或旧会话)是「账号被删之前」签发的,
// 拿它签出来的会话归属不明,按 N-10 的 fail-closed 口径必须拒绝:
// 否则会签出一把当场就失效的钥匙(手机端表现为「配对成功,马上又掉登录」)。
//
// 角色与用户名一律以**当前用户表**为准,不用签发时快照的值:
// 管理员中途把某个 user 提升成 admin,新会话应立即反映新角色。
func (a *authStore) resolveSessionIdentity(userID, username, role string) (string, string, bool) {
	if userID == "" {
		return username, role, true
	}
	u := a.userByID(userID)
	if u == nil || u.Disabled {
		return "", "", false
	}
	return u.Username, u.Role, true
}

func (a *authStore) nextUserIDLocked() string {
	used := map[string]bool{}
	for _, u := range a.users {
		used[u.ID] = true
	}
	for i := 1; ; i++ {
		id := "u" + itoa(i)
		if !used[id] {
			return id
		}
	}
}

func (a *authStore) CreateUser(username, pw, role string) (*User, error) {
	a.mu.Lock()
	defer a.mu.Unlock()
	username = strings.TrimSpace(username)
	if username == "" {
		return nil, fmt.Errorf("用户名不能为空")
	}
	if len(pw) < 4 {
		return nil, fmt.Errorf("密码至少 4 位")
	}
	if a.findByName(username) != nil {
		return nil, fmt.Errorf("用户名已存在")
	}
	if role != "admin" && role != "user" && role != "viewer" {
		role = "user"
	}
	salt, hash := hashPassword(pw)
	u := User{ID: a.nextUserIDLocked(), Username: username, Salt: salt, Hash: hash, Role: role, CreatedAt: time.Now().Unix()}
	a.users = append(a.users, u)
	if err := a.saveLocked(); err != nil {
		return nil, err
	}
	return &u, nil
}

func (a *authStore) SetPassword(id, pw string) error {
	a.mu.Lock()
	defer a.mu.Unlock()
	if len(pw) < 4 {
		return fmt.Errorf("密码至少 4 位")
	}
	u := a.findByID(id)
	if u == nil {
		return fmt.Errorf("用户不存在")
	}
	u.Salt, u.Hash = hashPassword(pw)
	u.MustChangePassword = false
	return a.saveLocked()
}

// EnsureDefaultAdmin 在「从未创建过用户」时创建默认 admin/admin 账号,
// 并标记为必须修改密码。已有 users.json(哪怕列表为空)时不处理,避免覆盖用户操作。
// 返回是否新建。
func (a *authStore) EnsureDefaultAdmin() (bool, error) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if len(a.users) > 0 {
		return false, nil
	}
	if _, err := os.Stat(a.path); err == nil {
		return false, nil
	}
	salt, hash := hashPassword("admin")
	u := User{
		ID: a.nextUserIDLocked(), Username: "admin", Salt: salt, Hash: hash,
		Role: "admin", CreatedAt: time.Now().Unix(), MustChangePassword: true,
	}
	a.users = append(a.users, u)
	if err := a.saveLocked(); err != nil {
		return false, err
	}
	return true, nil
}

// PendingPasswordChange 报告是否存在仍需修改密码的账号(默认 admin 尚未改密)。
func (a *authStore) PendingPasswordChange() bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	for i := range a.users {
		if a.users[i].MustChangePassword {
			return true
		}
	}
	return false
}

func (a *authStore) SetRole(id, role string) error {
	a.mu.Lock()
	defer a.mu.Unlock()
	u := a.findByID(id)
	if u == nil {
		return fmt.Errorf("用户不存在")
	}
	if role != "admin" && role != "user" && role != "viewer" {
		return fmt.Errorf("角色无效")
	}
	// 与 DeleteUser 同一条底线:最后一个管理员不能降权,否则没人能再管用户。
	if u.Role == "admin" && role != "admin" && a.adminCountLocked() <= 1 {
		return fmt.Errorf("至少需要保留一个管理员")
	}
	u.Role = role
	return a.saveLocked()
}

func (a *authStore) adminCountLocked() int {
	n := 0
	for _, x := range a.users {
		if x.Role == "admin" && !x.Disabled {
			n++
		}
	}
	return n
}

// SetDisabled 停用/启用账号。停用会立刻吊销该用户的全部会话,
// 否则界面上「已停用」但老 token 还能继续用。
func (a *authStore) SetDisabled(id string, disabled bool) error {
	a.mu.Lock()
	defer a.mu.Unlock()
	u := a.findByID(id)
	if u == nil {
		return fmt.Errorf("用户不存在")
	}
	if disabled && u.Role == "admin" && a.adminCountLocked() <= 1 {
		return fmt.Errorf("至少需要保留一个可用的管理员")
	}
	if u.Disabled == disabled {
		return nil
	}
	u.Disabled = disabled
	if disabled {
		for tok, s := range a.sessions {
			if s.UserID == id {
				delete(a.sessions, tok)
			}
		}
		a.saveSessionsLocked()
	}
	return a.saveLocked()
}

func (a *authStore) DeleteUser(id string) error {
	a.mu.Lock()
	defer a.mu.Unlock()
	u := a.findByID(id)
	if u == nil {
		return fmt.Errorf("用户不存在")
	}
	// 不允许删除最后一个管理员
	if u.Role == "admin" {
		admins := 0
		for _, x := range a.users {
			if x.Role == "admin" {
				admins++
			}
		}
		if admins <= 1 {
			return fmt.Errorf("至少需要保留一个管理员")
		}
	}
	out := a.users[:0]
	for _, x := range a.users {
		if x.ID != id {
			out = append(out, x)
		}
	}
	a.users = out
	// 让该用户的会话失效
	for tok, s := range a.sessions {
		if s.UserID == id {
			delete(a.sessions, tok)
		}
	}
	a.saveSessionsLocked()
	return a.saveLocked()
}

// List 返回脱敏的用户列表。
func (a *authStore) List() []map[string]any {
	a.mu.Lock()
	defer a.mu.Unlock()
	out := make([]map[string]any, 0, len(a.users))
	for _, u := range a.users {
		out = append(out, map[string]any{
			"id": u.ID, "username": u.Username, "role": u.Role,
			"createdAt": u.CreatedAt, "disabled": u.Disabled,
			"mustChangePassword": u.MustChangePassword,
			"displayName": u.DisplayName,
			"avatarVersion": u.AvatarVersion,
			"avatarUrl": avatarURL(u.ID, u.AvatarVersion),
		})
	}
	return out
}

// Login 校验用户名密码并创建会话。ip 用于登录防爆破计数。
func (a *authStore) Login(username, pw, ip string) (*Session, error) {
	key := bruteKey(username, ip)
	a.mu.Lock()
	defer a.mu.Unlock()
	if st := a.fails[key]; st != nil && time.Now().Before(st.lockUntil) {
		return nil, &LockoutError{RetryAfter: int(time.Until(st.lockUntil).Seconds()) + 1}
	}
	s, ok := a.authenticateLocked(username, pw)
	if !ok {
		a.noteFailLocked(key)
		if st := a.fails[key]; st != nil && time.Now().Before(st.lockUntil) {
			return nil, &LockoutError{RetryAfter: int(time.Until(st.lockUntil).Seconds()) + 1}
		}
		return nil, fmt.Errorf("用户名或密码错误")
	}
	if _, existed := a.fails[key]; existed {
		delete(a.fails, key)
		a.saveLockoutsLocked()
	}
	s.Token = randHex(24)
	s.TokenHash = sessionKey(s.Token)
	s.ID = s.Token[:6]
	s.IP = ip
	s.Created = time.Now().Unix()
	s.LastSeen = s.Created
	a.sessions[s.TokenHash] = s
	a.saveSessionsLocked()
	return s, nil
}

// Authenticate 只校验凭据、不创建会话(WebDAV Basic 认证用)。
func (a *authStore) Authenticate(username, pw, ip string) (*Session, bool) {
	key := bruteKey(username, ip)
	a.mu.Lock()
	defer a.mu.Unlock()
	if st := a.fails[key]; st != nil && time.Now().Before(st.lockUntil) {
		return nil, false
	}
	s, ok := a.authenticateLocked(username, pw)
	if !ok {
		a.noteFailLocked(key)
		return nil, false
	}
	if _, existed := a.fails[key]; existed {
		delete(a.fails, key)
		a.saveLockoutsLocked()
	}
	return s, true
}

// bruteKey 拼出「用户名 + IP」计数键(用户名不区分大小写,避免绕过)。
func bruteKey(username, ip string) string {
	return strings.ToLower(strings.TrimSpace(username)) + "\x00" + strings.TrimSpace(ip)
}

// noteFailLocked 记录一次失败并按需锁定(调用方需持有 a.mu)。
func (a *authStore) noteFailLocked(key string) {
	now := time.Now()
	// 顺带清理长时间无活动的记录,避免 map 无限增长
	for k, st := range a.fails {
		if now.Sub(st.last) > bruteIdleGC && now.After(st.lockUntil) {
			delete(a.fails, k)
		}
	}
	st := a.fails[key]
	if st == nil {
		st = &bruteState{}
		a.fails[key] = st
	}
	st.fails++
	st.last = now
	if st.fails >= bruteMaxFails {
		over := st.fails - bruteMaxFails
		lock := bruteBaseLock << uint(over) // 30s, 60s, 120s ... 指数退避
		if lock > bruteMaxLock || lock <= 0 {
			lock = bruteMaxLock
		}
		st.lockUntil = now.Add(lock)
	}
	// 失败计数/锁定状态变化后落盘,重启后仍能阻止继续爆破。
	a.saveLockoutsLocked()
}

// LockRemaining 返回某「用户名 + IP」还要等多少秒才能再试(0 = 未锁定)。
func (a *authStore) LockRemaining(username, ip string) int {
	a.mu.Lock()
	defer a.mu.Unlock()
	st := a.fails[bruteKey(username, ip)]
	if st == nil || time.Now().After(st.lockUntil) {
		return 0
	}
	return int(time.Until(st.lockUntil).Seconds()) + 1
}

func (a *authStore) authenticateLocked(username, pw string) (*Session, bool) {
	u := a.findByName(username)
	if u == nil || u.Disabled || !checkPassword(u, pw) {
		return nil, false
	}
	return &Session{UserID: u.ID, Username: u.Username, Role: u.Role}, true
}

func (a *authStore) Get(tok string) *Session {
	if tok == "" {
		return nil
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	key := sessionKey(tok)
	s, ok := a.sessions[key]
	if !ok {
		return nil
	}
	now := time.Now()
	if a.expiredLocked(s, now) {
		delete(a.sessions, key)
		a.saveSessionsLocked()
		return nil
	}
	// 用户被禁用后旧 token 必须立刻失效。这里**不删除**会话:重新启用同一账号后
	// 原会话可以恢复,符合「禁用 = 临时停权」而不是「注销」的语义。
	// UserID 为空 = 全局口令 / 开放模式(单用户),没有账号可查,不受影响。
	//
	// 用户被**删除**后则相反:账号不存在了,这条会话的归属已经无从确认
	// (角色/用户名都无从刷新),一律判死,避免遗留会话继续以旧身份操作全站。
	if s.UserID != "" {
		u := a.findByID(s.UserID)
		if u == nil {
			delete(a.sessions, key)
			a.saveSessionsLocked()
			return nil
		}
		if u.Disabled {
			return nil
		}
		s.Role = u.Role
		s.Username = u.Username
	}
	s.LastSeen = now.Unix()
	// 限流:最多每 60 秒把 LastSeen 落盘一次,避免每个请求都写文件。
	if now.Unix()-a.sessSavedAt >= 60 {
		a.saveSessionsLocked()
	}
	return s
}

// NewSession 用随机 token 建立一个正式会话(配对码换取会话时用)。
func (a *authStore) NewSession(userID, username, role, ip string) *Session {
	tok := randHex(24)
	a.mu.Lock()
	defer a.mu.Unlock()
	now := time.Now()
	s := &Session{
		Token: tok, TokenHash: sessionKey(tok), ID: tok[:6],
		UserID: userID, Username: username, Role: role,
		IP: ip, Created: now.Unix(), LastSeen: now.Unix(),
	}
	a.sessions[s.TokenHash] = s
	a.saveSessionsLocked()
	return s
}

// AdoptSession 把「调用方已经在用的某个字符串」直接登记成一个会话,不做随机化。
// 用途:老版本 App 扫二维码时会把二维码里的凭据原样存成自己的 token,
// 服务端只能在首次使用时把它升级成会话;若换一个 token 字符串,老 App 拿不到,
// 就会立刻 401。因此这里沿用原字符串,幂等(已存在则直接返回)。
//
// 这种会话会被打上 Adopted 标记,并受 adoptedSessionTTL 的硬性绝对寿命约束:
// 那枚码曾经出现在二维码截图 / 聊天记录里,不能当成一把可以长期使用的钥匙。
// 新客户端应走 /api/pair/claim,换取一枚与原码无关的全新随机 token。
func (a *authStore) AdoptSession(tok, userID, username, role, ip string) *Session {
	if tok == "" {
		return nil
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	key := sessionKey(tok)
	if s, ok := a.sessions[key]; ok {
		return s
	}
	now := time.Now()
	id := tok
	if len(id) > 6 {
		id = id[:6]
	}
	s := &Session{
		Token: tok, TokenHash: key, ID: id,
		UserID: userID, Username: username, Role: role,
		IP: ip, Created: now.Unix(), LastSeen: now.Unix(),
		Adopted: true,
	}
	a.sessions[key] = s
	a.saveSessionsLocked()
	return s
}

func (a *authStore) Logout(tok string) {
	a.mu.Lock()
	defer a.mu.Unlock()
	delete(a.sessions, sessionKey(tok))
	a.saveSessionsLocked()
}

// RevokeByIP 吊销某 IP 的全部会话(设备踢下线);exceptHash 为调用者自身会话,
// 便于管理员踢自己所在设备时保留当前会话。返回吊销数量。
func (a *authStore) RevokeByIP(ip, exceptHash string) int {
	if ip == "" {
		return 0
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	n := 0
	for key, s := range a.sessions {
		if s.IP != ip || key == exceptHash {
			continue
		}
		delete(a.sessions, key)
		n++
	}
	if n > 0 {
		a.saveSessionsLocked()
	}
	return n
}

// SessionInfo 是「活跃会话」列表里的一行(不暴露完整 token)。
type SessionInfo struct {
	ID       string `json:"id"` // token 前 6 位,用于吊销
	UserID   string `json:"userId"`
	Username string `json:"username"`
	Role     string `json:"role"`
	IP       string `json:"ip"`
	Created  int64  `json:"created"`
	LastSeen int64  `json:"lastSeen"`
	Current  bool   `json:"current"`
}

// Sessions 列出当前活跃会话(闲置超时的会顺带清掉)。caller 用于标记「当前会话」并做角色过滤:
// 只有管理员能看全部;其它登录角色只能看到自己名下的会话(与 Revoke 的「非管理员只能吊销本人」同口径)。
func (a *authStore) Sessions(caller *Session) []SessionInfo {
	a.mu.Lock()
	defer a.mu.Unlock()
	now := time.Now()
	callerKey := ""
	isAdmin := false
	if caller != nil {
		callerKey = caller.TokenHash
		if callerKey == "" && caller.Token != "" {
			callerKey = sessionKey(caller.Token)
		}
		isAdmin = caller.Role == "admin"
	}
	out := make([]SessionInfo, 0, len(a.sessions))
	for key, s := range a.sessions {
		if a.expiredLocked(s, now) {
			delete(a.sessions, key)
			continue
		}
		// 非管理员只能看到自己的会话(会话列表里有 IP、活跃时间等情报,不该跨账号可见)。
		if !isAdmin && (caller == nil || s.UserID != caller.UserID) {
			continue
		}
		id := s.ID
		if id == "" {
			id = key[:min(6, len(key))]
		}
		info := SessionInfo{
			ID: id, UserID: s.UserID, Username: s.Username, Role: s.Role,
			IP: s.IP, Created: s.Created, LastSeen: s.LastSeen, Current: key == callerKey,
		}
		if u := a.findByID(s.UserID); u != nil {
			info.Username = u.Username
			info.Role = u.Role
		}
		out = append(out, info)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].LastSeen > out[j].LastSeen })
	return out
}

// Revoke 按 token 前缀吊销会话。非管理员只能吊销自己名下的会话。
// 返回被吊销的会话数量。
func (a *authStore) Revoke(idPrefix string, caller *Session) (int, error) {
	idPrefix = strings.TrimSpace(idPrefix)
	if len(idPrefix) < 6 {
		return 0, fmt.Errorf("会话标识无效")
	}
	isAdmin := caller != nil && caller.Role == "admin"
	a.mu.Lock()
	defer a.mu.Unlock()
	removed := 0
	denied := false
	for key, s := range a.sessions {
		// 兼容旧 ID(纯 hash 前缀)与新 ID(token 前 6 位)
		if !strings.HasPrefix(s.ID, idPrefix) && !strings.HasPrefix(key, idPrefix) {
			continue
		}
		if !isAdmin && (caller == nil || s.UserID != caller.UserID) {
			denied = true
			continue
		}
		delete(a.sessions, key)
		removed++
	}
	if removed == 0 {
		if denied {
			return 0, fmt.Errorf("只能吊销自己的会话")
		}
		return 0, fmt.Errorf("未找到该会话")
	}
	a.saveSessionsLocked()
	return removed, nil
}

func (a *authStore) IdleMinutes() int {
	return int(a.idle / time.Minute)
}

// ---------------- 请求上下文里的当前用户 ----------------

type ctxKeyUser struct{}

func withUser(ctx context.Context, s *Session) context.Context {
	return context.WithValue(ctx, ctxKeyUser{}, s)
}

func userFrom(r *http.Request) *Session {
	v, _ := r.Context().Value(ctxKeyUser{}).(*Session)
	return v
}

func currentUserName(r *http.Request) string {
	if u := userFrom(r); u != nil {
		return u.Username
	}
	return ""
}

// ---------------- 操作日志 ----------------

type AuditEntry struct {
	Time   int64  `json:"time"`
	User   string `json:"user"`
	IP     string `json:"ip"`
	Action string `json:"action"`
	Method string `json:"method"`
	Path   string `json:"path"`
	Target string `json:"target"`
	Status int    `json:"status"`
}

type auditLog struct {
	mu      sync.Mutex
	entries []AuditEntry
	path    string
	file    *appendFile
	w       *asyncWriter
}

const auditMax = 5000

func newAuditLog(dataDir string) *auditLog {
	l := &auditLog{path: filepath.Join(dataDir, "audit.log")}
	// 追加写入走「常开句柄 + 异步批量落盘」:原来每条日志都要 open/write/close,
	// 且全程持锁,批量操作时会把审计串行化到磁盘 IO 上。
	l.file = newAppendFile(l.path)
	l.w = newAsyncWriter(l.file)
	if f, err := os.Open(l.path); err == nil {
		sc := bufio.NewScanner(f)
		sc.Buffer(make([]byte, 0, 64*1024), 1<<20)
		for sc.Scan() {
			var e AuditEntry
			if json.Unmarshal(sc.Bytes(), &e) == nil {
				l.entries = append(l.entries, e)
			}
		}
		_ = f.Close()
		if len(l.entries) > auditMax {
			l.entries = l.entries[len(l.entries)-auditMax:]
		}
	}
	return l
}

func (l *auditLog) Add(e AuditEntry) {
	l.mu.Lock()
	l.entries = append(l.entries, e)
	if len(l.entries) > auditMax {
		l.entries = l.entries[len(l.entries)-auditMax:]
	}
	l.mu.Unlock()
	if raw, err := json.Marshal(e); err == nil && l.w != nil {
		// 只写内存缓冲,不再持锁做文件 IO(见 asynclog.go)。
		_, _ = l.w.Write(append(raw, '\n'))
	}
}

// Close 把缓冲里的日志落盘并关闭文件句柄(进程退出前调用)。
func (l *auditLog) Close() error {
	var err error
	if l.w != nil {
		err = l.w.Close()
	}
	if l.file != nil {
		if cerr := l.file.Close(); err == nil {
			err = cerr
		}
	}
	return err
}

func (l *auditLog) Recent(limit int) []AuditEntry {
	l.mu.Lock()
	defer l.mu.Unlock()
	n := len(l.entries)
	if limit <= 0 || limit > n {
		limit = n
	}
	out := make([]AuditEntry, 0, limit)
	for i := n - 1; i >= n-limit && i >= 0; i-- {
		out = append(out, l.entries[i])
	}
	return out
}

var auditActions = []struct{ prefix, action string }{
	{"/api/users", "用户管理"},
	{"/api/auth/profile", "修改个人资料"},
	{"/api/auth/avatar", "更换头像"},
	{"/api/auth/revoke", "吊销会话"},
	{"/api/maintenance/cleanup", "维护清理"},
	{"/api/wol", "网络唤醒"},
	{"/api/shares", "分享"},
	{"/api/libs/update", "编辑存储库"},
	{"/api/libs", "存储库"},
	{"/api/settings", "修改设置"},
	{"/api/mkdir", "新建文件夹"},
	{"/api/rename", "改名"},
	{"/api/delete", "删除"},
	{"/api/zip/extract", "解压"},
	{"/api/move", "移动"},
	{"/api/copy", "复制"},
	{"/api/upload/complete", "上传"},
	{"/api/upload/abort", "取消上传"},
	{"/api/reindex", "重建索引"},
	{"/api/trash", "回收站"},
	{"/api/devices/clear", "清空设备"},
	{"/api/server/tls/trust", "安装证书信任"},
}

func auditAction(p string) string {
	for _, m := range auditActions {
		if strings.HasPrefix(p, m.prefix) {
			return m.action
		}
	}
	return ""
}

func shouldAudit(r *http.Request) bool {
	if r.Method != "POST" && r.Method != "DELETE" {
		return false
	}
	p := r.URL.Path
	// 保险箱读写涉及隐私:不写入普通审计日志(操作日志/总览最近活动)。
	if strings.HasPrefix(p, "/api/vault") {
		return false
	}
	if p == "/api/upload/chunk" || p == "/api/upload/status" || p == "/api/auth/status" || p == "/api/auth/login" {
		return false
	}
	return auditAction(p) != ""
}

type statusRecorder struct {
	http.ResponseWriter
	status int
}

func (s *statusRecorder) WriteHeader(c int) {
	s.status = c
	s.ResponseWriter.WriteHeader(c)
}
func (s *statusRecorder) Write(b []byte) (int, error) {
	if s.status == 0 {
		s.status = 200
	}
	return s.ResponseWriter.Write(b)
}
func (s *statusRecorder) Flush() {
	if f, ok := s.ResponseWriter.(http.Flusher); ok {
		f.Flush()
	}
}

// safeAuditQuery 从审计用的查询串里移除凭据类参数，避免 ?token=... 落盘。
func safeAuditQuery(r *http.Request) string {
	q := r.URL.Query()
	changed := false
	// vt = 保险箱解锁会话令牌:流式直链(<img>/<video>/下载)无法自定义头,
	// 只能走 ?vt=,它会随 URL 进各类日志,必须与 token 同等待遇脱敏。
	for _, key := range []string{"token", "vt", "password", "pw", "secret"} {
		if _, ok := q[key]; ok {
			q.Del(key)
			changed = true
		}
	}
	if !changed {
		return r.URL.RawQuery
	}
	return q.Encode()
}

func (s *Server) auditLog(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !shouldAudit(r) {
			next.ServeHTTP(w, r)
			return
		}
		rec := &statusRecorder{ResponseWriter: w, status: 200}
		next.ServeHTTP(rec, r)
		target := auditTarget(r)
		s.audit.Add(AuditEntry{
			Time: time.Now().Unix(), User: currentUserName(r), IP: clientIP(r),
			Action: auditAction(r.URL.Path), Method: r.Method, Path: r.URL.Path,
			Target: target, Status: rec.status,
		})
	})
}

// auditTargetMax 限制审计目标列长度,防止超长路径把日志撑爆。
const auditTargetMax = 512

// auditHeaderTarget 读取客户端带来的操作目标(百分号编码,规避 HTTP 头只能放
// ISO-8859-1 的限制)。Web 端写操作的参数都在 JSON body 里,服务端中间件读不到,
// 所以由客户端在请求头里带一份关键标识(文件路径 / 收藏 id / 重命名前名等)。
func auditHeaderTarget(r *http.Request) string {
	raw := r.Header.Get("X-Audit-Target")
	if raw == "" {
		return ""
	}
	if dec, err := url.QueryUnescape(raw); err == nil {
		raw = dec
	}
	if len(raw) > auditTargetMax {
		raw = raw[:auditTargetMax]
	}
	return raw
}

// auditTarget 推导操作日志的「目标」列:优先 query(vpath → id),其次客户端头,
// 最后退回整条 query(已过滤 token 等凭据)。
func auditTarget(r *http.Request) string {
	target := r.URL.Query().Get("vpath")
	if target == "" {
		target = r.URL.Query().Get("id")
	}
	if target == "" {
		target = auditHeaderTarget(r)
	}
	if target == "" && r.URL.RawQuery != "" {
		target = safeAuditQuery(r)
	}
	return target
}

// ---------------- 分享链接 ----------------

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

// ---------------- auth / 用户 / 日志 / 分享 的 HTTP 处理器 ----------------

func (s *Server) handleAuthStatus(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, map[string]any{
		"multiUser":       s.auth.MultiUser(),
		"userCount":       s.auth.UserCount(),
		"idleLockMinutes": s.auth.IdleMinutes(),
		"version":         Version,
	})
}

// mediaCookieName 是媒体直链(<video>/<img>/<a download>)的鉴权 Cookie。
// 这类请求没法带自定义请求头,以前只能把 token 拼进 URL;改用 HttpOnly Cookie 后,
// 令牌不再出现在地址栏、浏览器历史、referrer 与中间代理日志里。
const mediaCookieName = "linnas_media"

// setMediaCookie 在登录成功后下发媒体 Cookie。
// 只有 GET/HEAD 用它鉴权(见 withToken),写操作仍必须带 X-Token,避免 CSRF。
func (s *Server) setMediaCookie(w http.ResponseWriter, r *http.Request, token string) {
	if token == "" {
		return
	}
	http.SetCookie(w, &http.Cookie{
		Name:     mediaCookieName,
		Value:    token,
		Path:     "/api/",
		HttpOnly: true,
		SameSite: http.SameSiteStrictMode,
		Secure:   r.TLS != nil,
		MaxAge:   int(s.auth.idle / time.Second),
	})
}

// clearMediaCookie 在退出登录时清掉媒体 Cookie,避免退出后直链仍可访问。
func (s *Server) clearMediaCookie(w http.ResponseWriter, r *http.Request) {
	http.SetCookie(w, &http.Cookie{
		Name:     mediaCookieName,
		Value:    "",
		Path:     "/api/",
		HttpOnly: true,
		SameSite: http.SameSiteStrictMode,
		Secure:   r.TLS != nil,
		MaxAge:   -1,
	})
}

func (s *Server) handleAuthLogin(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	sess, err := s.auth.Login(req.Username, req.Password, clientIP(r))
	if err != nil {
		status := http.StatusUnauthorized
		action := "登录失败"
		if le, ok := err.(*LockoutError); ok {
			status = http.StatusTooManyRequests
			action = "登录锁定"
			w.Header().Set("Retry-After", strconv.Itoa(le.RetryAfter))
		}
		s.audit.Add(AuditEntry{Time: time.Now().Unix(), User: strings.TrimSpace(req.Username), IP: clientIP(r), Action: action, Method: "POST", Path: "/api/auth/login", Status: status})
		writeErr(w, status, err.Error())
		return
	}
	s.audit.Add(AuditEntry{Time: time.Now().Unix(), User: sess.Username, IP: clientIP(r), Action: "登录", Method: "POST", Path: "/api/auth/login", Status: 200})
	// 媒体直链鉴权 Cookie(令牌不再进 URL)。
	s.setMediaCookie(w, r, sess.Token)
	writeJSON(w, 200, map[string]any{
		"token": sess.Token, "username": sess.Username, "role": sess.Role,
		"idleLockMinutes": s.auth.IdleMinutes(), "expiresIn": int(s.auth.idle / time.Second),
		"mustChangePassword": s.auth.MustChangePasswordFor(sess.UserID),
	})
}

// handleAuthSessions GET /api/auth/sessions  当前活跃会话列表
func (s *Server) handleAuthSessions(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, map[string]any{"sessions": s.auth.Sessions(userFrom(r))})
}

// handleAuthRevoke POST /api/auth/revoke {id}  吊销某个会话(非管理员仅限本人)
func (s *Server) handleAuthRevoke(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID string `json:"id"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	caller := userFrom(r)
	n, err := s.auth.Revoke(req.ID, caller)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "count": n})
}

func (s *Server) handleAuthMe(w http.ResponseWriter, r *http.Request) {
	u := userFrom(r)
	if u == nil {
		writeJSON(w, 200, map[string]any{"username": "", "role": "", "multiUser": s.auth.MultiUser()})
		return
	}
	writeJSON(w, 200, map[string]any{
		"username": u.Username, "role": u.Role, "multiUser": s.auth.MultiUser(),
		"idleLockMinutes":    s.auth.IdleMinutes(),
		"mustChangePassword": s.auth.MustChangePasswordFor(u.UserID),
		"displayName":        s.auth.DisplayNameFor(u.UserID),
		"avatarUrl":          avatarURL(u.UserID, s.auth.AvatarVersionFor(u.UserID)),
		"avatarVersion":      s.auth.AvatarVersionFor(u.UserID),
	})
}

// MustChangePasswordFor 报告指定用户是否仍带「必须修改密码」标记(未知用户返回 false)。
func (a *authStore) MustChangePasswordFor(id string) bool {
	if id == "" {
		return false
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	u := a.findByID(id)
	return u != nil && u.MustChangePassword
}

func (s *Server) handleAuthLogout(w http.ResponseWriter, r *http.Request) {
	tok := r.Header.Get("X-Token")
	if tok == "" {
		if c, err := r.Cookie(mediaCookieName); err == nil {
			tok = c.Value
		}
	}
	if tok == "" {
		tok = r.URL.Query().Get("token")
	}
	s.auth.Logout(tok)
	s.clearMediaCookie(w, r)
	writeJSON(w, 200, map[string]bool{"ok": true})
}

func (s *Server) handleUsersList(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, s.auth.List())
}

func (s *Server) handleUsersCreate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Username string `json:"username"`
		Password string `json:"password"`
		Role     string `json:"role"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	u, err := s.auth.CreateUser(req.Username, req.Password, req.Role)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "id": u.ID, "username": u.Username, "role": u.Role})
}

func (s *Server) handleUsersDelete(w http.ResponseWriter, r *http.Request) {
	id := r.URL.Query().Get("id")
	if caller := userFrom(r); caller != nil && caller.UserID == id {
		writeErr(w, 400, "不能删除当前登录的账号")
		return
	}
	if err := s.auth.DeleteUser(id); err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	writeJSON(w, 200, map[string]bool{"ok": true})
}

func (s *Server) handleUsersUpdate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID          string `json:"id"`
		Password    string `json:"password"`
		Role        string `json:"role"`
		Disabled    *bool  `json:"disabled"`
		DisplayName string `json:"displayName"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	caller := userFrom(r)
	if caller != nil && caller.UserID == req.ID && req.Disabled != nil && *req.Disabled {
		writeErr(w, 400, "不能停用当前登录的账号")
		return
	}
	if req.Password != "" {
		if err := s.auth.SetPassword(req.ID, req.Password); err != nil {
			writeErr(w, 400, err.Error())
			return
		}
		// 管理员重置的密码本人并不知道,强制下次登录后先改密。
		if err := s.auth.SetMustChangePassword(req.ID, true); err != nil {
			writeErr(w, 400, err.Error())
			return
		}
	}
	if req.Role != "" {
		if err := s.auth.SetRole(req.ID, req.Role); err != nil {
			writeErr(w, 400, err.Error())
			return
		}
	}
	if req.Disabled != nil {
		if err := s.auth.SetDisabled(req.ID, *req.Disabled); err != nil {
			writeErr(w, 400, err.Error())
			return
		}
	}
	if req.DisplayName != "" {
		if err := s.auth.SetDisplayName(req.ID, req.DisplayName); err != nil {
			writeErr(w, 400, err.Error())
			return
		}
	}
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// handleUsersPassword 修改当前登录用户自己的密码(任何已登录用户)。
func (s *Server) handleUsersPassword(w http.ResponseWriter, r *http.Request) {
	u := userFrom(r)
	if u == nil || u.UserID == "" {
		writeErr(w, 400, "当前为全局口令登录,没有可修改的用户账号")
		return
	}
	var req struct {
		OldPassword string `json:"oldPassword"`
		NewPassword string `json:"newPassword"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	// 校验旧密码
	var uname string
	for _, mu := range s.auth.List() {
		if mu["id"] == u.UserID {
			uname, _ = mu["username"].(string)
		}
	}
	if !s.auth.CheckUserPassword(uname, req.OldPassword) {
		writeErr(w, 400, "原密码不正确")
		return
	}
	if err := s.auth.SetPassword(u.UserID, req.NewPassword); err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// CheckUserPassword 校验某用户名+密码(用于改密前验证旧密码)。
func (a *authStore) CheckUserPassword(username, pw string) bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	u := a.findByName(username)
	return u != nil && !u.Disabled && checkPassword(u, pw)
}

func atoiSafe(s string) int {
	n := 0
	if s == "" {
		return -1
	}
	for _, c := range s {
		if c < '0' || c > '9' {
			return -1
		}
		n = n*10 + int(c-'0')
	}
	return n
}

func (s *Server) handleAuditList(w http.ResponseWriter, r *http.Request) {
	limit := 100
	if v := r.URL.Query().Get("limit"); v != "" {
		if n := atoiSafe(v); n > 0 {
			limit = n
		}
	}
	entries := s.audit.Recent(limit)
	writeJSON(w, 200, s.filterOutHiddenAudit(entries))
}

func (s *Server) handleSharesCreate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		VPath         string `json:"vpath"`
		ExpiresHours  int    `json:"expiresHours"`
		Password      string `json:"password"`
		AllowDownload bool   `json:"allowDownload"`
		MaxDownloads  int64  `json:"maxDownloads"`
		OneTime       bool   `json:"oneTime"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	lib, abs, err := s.cfg.Resolve(req.VPath)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	if s.inVault(abs) {
		writeErr(w, 403, "保险箱内容不支持生成分享链接")
		return
	}
	if s.excluded(lib, abs) || s.inTrash(abs) {
		writeErr(w, 403, "该路径不可分享")
		return
	}
	info, err := os.Stat(abs)
	if err != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	sh := Share{
		ID: randHex(6), VPath: req.VPath, Name: BaseVirtual(req.VPath), IsDir: info.IsDir(),
		CreatedBy: currentUserName(r), CreatedAt: time.Now().Unix(), AllowDownload: req.AllowDownload,
	}
	if req.ExpiresHours > 0 {
		sh.ExpiresAt = time.Now().Unix() + int64(req.ExpiresHours)*3600
	}
	if strings.TrimSpace(req.Password) != "" {
		sh.PasswordSalt, sh.PasswordHash = hashPassword(req.Password)
	}
	if req.MaxDownloads > 0 {
		sh.MaxDownloads = req.MaxDownloads
	}
	sh.OneTime = req.OneTime
	if err := s.shares.Add(sh); err != nil {
		writeErr(w, 500, "保存分享失败: "+err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"id": sh.ID, "url": "/s/" + sh.ID, "name": sh.Name, "isDir": sh.IsDir, "expiresAt": sh.ExpiresAt, "hasPassword": sh.PasswordHash != ""})
}

func (s *Server) handleSharesList(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	p := parsePageSpec(q)
	f := parseAggFilter(q)
	if !p.paged && !f.active() {
		writeJSON(w, 200, s.hideForeignShareDetail(s.shares.List(), r))
		return
	}
	if !p.paged {
		items, total := s.shares.ListPage(0, 0, f)
		writePageJSON(w, s.hideForeignShareDetail(items, r), total, p, true)
		return
	}
	items, total := s.shares.ListPage(p.offset, p.limit, f)
	writePageJSON(w, s.hideForeignShareDetail(items, r), total, p, f.active())
}

// hideForeignShareDetail 把「别人创建的分享」的最近访问明细抹掉:
// 汇总数字(访问次数/下载次数)仍可展示,逐条 IP/UA 只给管理员或创建者。
func (s *Server) hideForeignShareDetail(items []map[string]any, r *http.Request) []map[string]any {
	u := userFrom(r)
	if u != nil && u.Role == "admin" {
		return items
	}
	for _, it := range items {
		owner, _ := it["createdBy"].(string)
		if u == nil || owner != u.Username {
			delete(it, "recent")
		}
	}
	return items
}

// GET /api/shares/qr?id=xxx&size=... —— 按分享 id 出图。
// 关键:URL 里只出现 id,完整分享链接由服务端自己拼,不会像 /api/qr?text= 那样
// 把链接写进访问日志 / referrer / 代理日志。分享码是访问凭据,不该留在日志里。
func (s *Server) handleSharesQR(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	if id == "" {
		writeErr(w, http.StatusBadRequest, "缺少 id")
		return
	}
	sh := s.shares.raw(id)
	if sh == nil {
		writeErr(w, http.StatusNotFound, "分享不存在")
		return
	}
	u := userFrom(r)
	if u != nil && u.Role != "admin" && sh.CreatedBy != u.Username {
		writeErr(w, http.StatusForbidden, "只能查看自己创建的分享")
		return
	}
	scheme := "http"
	if r.TLS != nil {
		scheme = "https"
	}
	code := sh.ID
	if sh.Code != "" {
		code = sh.Code
	}
	text := scheme + "://" + r.Host + "/s/" + code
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
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	w.Header().Set("Content-Type", "image/png")
	w.Header().Set("Cache-Control", "no-store")
	w.Write(png)
}

func (s *Server) handleSharesDelete(w http.ResponseWriter, r *http.Request) {
	ids := splitIDs(r.URL.Query().Get("ids"))
	if id := r.URL.Query().Get("id"); id != "" && len(ids) == 0 {
		ids = []string{id}
	}
	if len(ids) == 0 {
		writeErr(w, 400, "缺少 id 或 ids 参数")
		return
	}
	u := userFrom(r)
	admin := u != nil && u.Role == "admin"
	deleted := 0
	denied := 0
	for _, id := range ids {
		sh := s.shares.raw(id)
		if sh == nil {
			continue
		}
		if !admin && (u == nil || sh.CreatedBy != u.Username) {
			denied++
			continue
		}
		if s.shares.Delete(id) {
			deleted++
		}
	}
	if deleted == 0 {
		if denied > 0 {
			writeErr(w, 403, "只能撤销自己创建的分享")
			return
		}
		writeErr(w, 404, "分享不存在")
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "deleted": deleted, "denied": denied})
}

// splitIDs 把 "a,b,c" 拆成去重后的 ID 列表。
func splitIDs(s string) []string {
	seen := map[string]bool{}
	var out []string
	for _, p := range strings.Split(s, ",") {
		p = strings.TrimSpace(p)
		if p != "" && !seen[p] {
			seen[p] = true
			out = append(out, p)
		}
	}
	return out
}

// ---------------- 分享的公开访问(免登录) ----------------

func (s *Server) shareAbs(sh *Share, rel string) (string, error) {
	lib, abs, err := s.cfg.Resolve(sh.VPath)
	if err != nil {
		return "", err
	}
	// 分享根目录本身在创建时已校验,但 ?p= 可指向库内任意子路径。
	// 必须按同一套语义过滤 Exclude / 回收站 / 保险箱,否则「完全隐藏」的目录
	// 可以靠一个合法目录分享被读出来。
	if !sh.IsDir {
		if s.excluded(lib, abs) || s.inTrash(abs) || s.inVault(abs) {
			return "", fmt.Errorf("越权路径")
		}
		return abs, nil
	}
	rel = strings.ReplaceAll(rel, "\\", "/")
	clean := path.Clean("/" + rel)
	full := filepath.Join(abs, filepath.FromSlash(clean))
	if !withinRoot(abs, full) {
		return "", fmt.Errorf("越权路径")
	}
	// 词法边界只挡 ../:分享根内的 junction / 符号链接仍可指向根外,甚至库外。
	// 再解析一次真实路径确认仍在分享根内,并按真实路径判一遍 Exclude / 回收站 / 保险箱。
	real, err := realPathInRoot(abs, full)
	if err != nil {
		return "", fmt.Errorf("越权路径")
	}
	if s.excluded(lib, full) || s.inTrash(full) || s.inVault(full) ||
		s.excluded(lib, real) || s.inTrash(real) || s.inVault(real) {
		return "", fmt.Errorf("越权路径")
	}
	return full, nil
}

func (s *Server) handleSharesUpdate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID   string `json:"id"`
		Code string `json:"code"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if req.ID == "" {
		writeErr(w, 400, "缺少分享 ID")
		return
	}
	sh, state := s.shares.Resolve(req.ID)
	if sh == nil || state == "missing" {
		writeErr(w, 404, "分享不存在")
		return
	}
	if !s.canManageShare(r, sh) {
		writeErr(w, 403, "无权修改这个分享")
		return
	}
	code := strings.TrimSpace(req.Code)
	if code != "" && !validShareCode(code) {
		writeErr(w, 400, "分享码只能是 4~32 位字母、数字、- 或 _")
		return
	}
	if err := s.shares.SetCode(sh.ID, code); err != nil {
		writeStoreErr(w, err)
		return
	}
	if code == sh.ID {
		code = ""
	}
	writeJSON(w, 200, map[string]any{"id": sh.ID, "code": code, "url": "/s/" + firstNonEmpty(code, sh.ID)})
}

var shareCodeRe = regexp.MustCompile(`^[A-Za-z0-9_-]{4,32}$`)

func validShareCode(code string) bool { return shareCodeRe.MatchString(code) }

func firstNonEmpty(vals ...string) string {
	for _, v := range vals {
		if v != "" {
			return v
		}
	}
	return ""
}

// canManageShare:创建者本人或管理员可以改/删,与 handleSharesDelete 的口径一致。
func (s *Server) canManageShare(r *http.Request, sh *Share) bool {
	u := userFrom(r)
	if u != nil && u.Role == "admin" {
		return true
	}
	return u != nil && sh.CreatedBy == u.Username
}

func (s *Server) handleShareInfo(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	sh, state := s.shares.Resolve(id)
	if sh == nil || state == "expired" {
		if sh != nil {
			s.shares.RecordAccess(sh.ID, clientIP(r), r.UserAgent(), shareActionVisit, shareResultExpired)
		}
		writeErr(w, 404, "分享不存在或已过期")
		return
	}
	if state == "disabled" {
		s.shares.RecordAccess(sh.ID, clientIP(r), r.UserAgent(), shareActionVisit, shareResultBlocked)
		msg := "分享链接已失效"
		if sh.DisabledReason != "" {
			msg = "分享链接已失效：" + sh.DisabledReason
		}
		writeErr(w, 403, msg)
		return
	}
	pw := r.URL.Query().Get("pw")
	if !sh.checkPw(pw) {
		s.shares.RecordAccess(sh.ID, clientIP(r), r.UserAgent(), shareActionVisit, shareResultPassword)
		writeJSON(w, 200, map[string]any{"needPassword": true, "name": sh.Name, "isDir": sh.IsDir})
		return
	}
	// 访问统计:密码校验通过后记一次(含 IP 与截断 UA,供分享详情判断设备)。
	s.shares.RecordVisitUA(sh.ID, clientIP(r), r.UserAgent())
	s.shares.RecordAccess(sh.ID, clientIP(r), r.UserAgent(), shareActionVisit, shareResultOK)
	resp := map[string]any{
		"name": sh.Name, "isDir": sh.IsDir, "allowDownload": sh.AllowDownload,
		"expiresAt": sh.ExpiresAt, "password": sh.PasswordHash != "",
	}
	if sh.MaxDownloads > 0 {
		resp["maxDownloads"] = sh.MaxDownloads
		resp["downloads"] = sh.Downloads
		resp["remaining"] = sh.MaxDownloads - sh.Downloads
	}
	if sh.OneTime {
		resp["oneTime"] = true
	}
	if sh.IsDir {
		full, err := s.shareAbs(sh, "")
		if err != nil {
			writeErr(w, 500, err.Error())
			return
		}
		lib, _, err := s.cfg.Resolve(sh.VPath)
		if err != nil {
			writeErr(w, 500, err.Error())
			return
		}
		des, err := os.ReadDir(full)
		if err != nil {
			writeErr(w, 500, "读取目录失败")
			return
		}
		type ent struct {
			Name    string `json:"name"`
			IsDir   bool   `json:"isDir"`
			Size    int64  `json:"size"`
			ModTime int64  `json:"modTime"`
			Rel     string `json:"rel"`
		}
		ents := make([]ent, 0, len(des))
		for _, de := range des {
			if strings.HasPrefix(de.Name(), ".") {
				continue
			}
			// 隐藏项不能只挡读取,连名字也不出现在分享列表里。
			child := filepath.Join(full, de.Name())
			if s.excluded(lib, child) || s.inTrash(child) {
				continue
			}
			fi, err := de.Info()
			if err != nil {
				continue
			}
			ents = append(ents, ent{Name: de.Name(), IsDir: de.IsDir(), Size: fi.Size(), ModTime: fi.ModTime().Unix(), Rel: de.Name()})
		}
		sort.Slice(ents, func(i, j int) bool {
			if ents[i].IsDir != ents[j].IsDir {
				return ents[i].IsDir
			}
			return strings.ToLower(ents[i].Name) < strings.ToLower(ents[j].Name)
		})
		resp["entries"] = ents
	}
	writeJSON(w, 200, resp)
}

func (s *Server) handleShareRaw(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	sh, state := s.shares.Resolve(id)
	if sh == nil {
		writeErr(w, 404, "分享不存在或已过期")
		return
	}
	if state == "expired" {
		s.shares.RecordAccess(sh.ID, clientIP(r), r.UserAgent(), shareActionVisit, shareResultExpired)
		writeErr(w, 404, "分享不存在或已过期")
		return
	}
	if state == "disabled" {
		s.shares.RecordAccess(sh.ID, clientIP(r), r.UserAgent(), shareActionVisit, shareResultBlocked)
		msg := "分享链接已失效"
		if sh.DisabledReason != "" {
			msg = "分享链接已失效：" + sh.DisabledReason
		}
		writeErr(w, 403, msg)
		return
	}
	if !sh.checkPw(r.URL.Query().Get("pw")) {
		s.shares.RecordAccess(sh.ID, clientIP(r), r.UserAgent(), shareActionVisit, shareResultPassword)
		writeErr(w, 403, "需要密码")
		return
	}
	full, err := s.shareAbs(sh, r.URL.Query().Get("p"))
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	info, err := os.Stat(full)
	if err != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	f, err := os.Open(full)
	if err != nil {
		writeErr(w, 500, "打开失败")
		return
	}
	defer f.Close()
	// 下载必须走一次性票据(/api/share/{id}/ticket → /api/sl/{tk})。
	// 这里只保留页面内预览(视频 / 音频 / 图片),不再接受 ?dl=1——
	// 否则「带明文密码的长期下载链接」被转发或留在浏览器历史里就能反复下载。
	if r.URL.Query().Get("dl") != "" {
		writeErr(w, 403, "下载请使用分享页上的下载按钮(一次性链接)")
		return
	}
	w.Header().Set("Accept-Ranges", "bytes")
	http.ServeContent(w, r, info.Name(), info.ModTime(), f)
}

// sharePageCSP 给分享页 HTML 的 CSP：只放行带一次性 nonce 的内联脚本，
// 其余脚本 / 外连一律拒绝（P1-1 的纵深防御）。
func sharePageCSP(nonce string) string {
	return "default-src 'none'; script-src 'nonce-" + nonce + "'; " +
		"style-src 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' blob:; " +
		"connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'self'"
}

func (s *Server) handleSharePage(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	nonce := randHex(16)
	w.Header().Set("Content-Security-Policy", sharePageCSP(nonce))
	// 页面本身只作为静态壳,数据由同源 /api/share/{id} 拉取(便于密码/目录处理)。
	page := strings.ReplaceAll(sharePageHTML, "__ID__", html.EscapeString(id))
	page = strings.ReplaceAll(page, "__NONCE__", nonce)
	_, _ = w.Write([]byte(page))
}

const sharePageHTML = `<!doctype html><html lang="zh"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>LinNasPro 分享</title>
<style>
:root{color-scheme:dark}
*{box-sizing:border-box}
body{margin:0;font-family:system-ui,"Segoe UI",Roboto,sans-serif;background:#0b0d0c;color:#e9ece8;min-height:100vh}
a{color:#e8a33d}
.wrap{max-width:920px;margin:0 auto;padding:24px 16px 60px}
.head{display:flex;align-items:center;gap:10px;margin-bottom:18px}
.logo{width:30px;height:30px;border-radius:8px;background:#e8a33d;color:#0b0d0c;display:flex;align-items:center;justify-content:center;font-weight:700}
.card{background:#141816;border:1px solid #232823;border-radius:14px;padding:18px}
.name{font-size:18px;font-weight:600;word-break:break-all;margin-bottom:10px}
.muted{color:#9aa39c;font-size:13px}
video,img{max-width:100%;border-radius:10px;background:#000}
audio{width:100%}
.btn{display:inline-flex;align-items:center;gap:6px;background:#e8a33d;color:#0b0d0c;border:0;border-radius:9px;padding:9px 14px;font:inherit;font-weight:600;cursor:pointer;text-decoration:none}
.btn.ghost{background:#1d221f;color:#e9ece8;border:1px solid #2c332d}
input{background:#0f1311;border:1px solid #2c332d;color:#e9ece8;border-radius:9px;padding:10px 12px;font:inherit;width:100%}
.list{display:flex;flex-direction:column;gap:6px;margin-top:12px}
.item{display:flex;align-items:center;gap:10px;padding:10px 12px;border-radius:10px;background:#101412;border:1px solid #1d221f;text-decoration:none;color:inherit}
.item:hover{background:#161b18}
.ic{width:22px;text-align:center;opacity:.8}
.grow{flex:1;min-width:0;word-break:break-all}
.sz{color:#9aa39c;font-size:12px}
.row{display:flex;gap:10px;flex-wrap:wrap;margin-top:12px}
</style></head><body><div class="wrap">
<div class="head"><div class="logo">L</div><div style="font-weight:700">LinNasPro 分享</div></div>
<div id="app" class="card"><div class="muted">加载中…</div></div>
</div>
<script nonce="__NONCE__">
const ID="__ID__";
const app=document.getElementById("app");
let pw=new URLSearchParams(location.search).get("pw")||"";
function fmt(n){if(n==null)return"";const u=["B","KB","MB","GB","TB"];let i=0;while(n>=1024&&i<u.length-1){n/=1024;i++}return (n>=100||i===0?Math.round(n):n.toFixed(1))+" "+u[i]}
function esc(s){return String(s).replace(/[&<>"']/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]))}
function ext(n){const i=n.lastIndexOf(".");return i<0?"":n.slice(i+1).toLowerCase()}
const VIDEO=["mp4","webm","mkv","mov","m4v","avi","flv","wmv","ts"];
const AUDIO=["mp3","aac","m4a","flac","wav","ogg","opus"];
const IMAGE=["jpg","jpeg","png","gif","webp","bmp","avif"];
async function load(p){
  const u="/api/share/"+ID+"?pw="+encodeURIComponent(pw)+(p?("&p="+encodeURIComponent(p)):"");
  const r=await fetch(u); const d=await r.json();
  if(d.needPassword){ askPw(); return; }
  if(d.error){ app.innerHTML='<div class="muted">'+esc(d.error)+'</div>'; return; }
  if(d.isDir){ renderDir(d,p||""); } else { renderFile(d,p||""); }
}
function askPw(){ app.innerHTML='<div class="name">需要密码</div><input id="pw" type="password" placeholder="请输入分享密码" autofocus><div class="row"><button class="btn" id="go">进入</button></div>'; document.getElementById("go").onclick=()=>{pw=document.getElementById("pw").value;load("");}; document.getElementById("pw").addEventListener("keydown",e=>{if(e.key==="Enter"){pw=e.target.value;load("")}}); }
function q(pw0){return "pw="+encodeURIComponent(pw)+(pw0?"&p="+encodeURIComponent(pw0):"")}
async function dl(p){
  try{
    const r=await fetch("/api/share/"+ID+"/ticket?"+q(p));
    const d=await r.json();
    if(d.error){alert(d.error);return;}
    location.href=d.url;
  }catch(e){alert("网络错误，请重试");}
}
function renderFile(d,p){
  const e=ext(d.name); let media="";
  const src="/api/share/"+ID+"/raw?"+q(p);
  if(VIDEO.includes(e)) media='<video controls autoplay src="'+src+'"></video>';
  else if(AUDIO.includes(e)) media='<audio controls src="'+src+'"></audio>';
  else if(IMAGE.includes(e)) media='<img src="'+src+'">';
  const isMedia=(VIDEO.includes(e)||AUDIO.includes(e)||IMAGE.includes(e));
  let dl = d.allowDownload ? '<button class="btn" id="dlbtn">下载</button>' : '';
  let open = isMedia ? '<a class="btn ghost" href="'+src+'" target="_blank">直接打开</a>' : '';
  let limit='';
  if(d.oneTime) limit='<div class="muted" style="margin-top:8px">单次链接：下载 1 次后失效</div>';
  else if(d.maxDownloads>0) limit='<div class="muted" style="margin-top:8px">下载剩余 '+Math.max(0,d.remaining)+' / '+d.maxDownloads+' 次</div>';
  app.innerHTML='<div class="name">'+esc(d.name)+'</div>'+media+'<div class="row">'+open+dl+'</div>'+limit+ (d.expiresAt? '<div class="muted" style="margin-top:10px">链接有效期至 '+new Date(d.expiresAt*1000).toLocaleString()+'</div>':'<div class="muted" style="margin-top:10px">长期有效</div>');
  const b=document.getElementById("dlbtn"); if(b) b.onclick=()=>dl(p);
}
function renderDir(d,p){
  let h='<div class="name">'+esc(d.name||"分享目录")+'</div><div class="muted">'+ (d.entries?d.entries.length:0)+' 项</div><div class="list">';
  if(p){ const up=p.split("/").slice(0,-1).join("/"); h+='<a class="item" href="#" data-open="'+esc(up)+'"><span class="ic">↩</span><span class="grow">上一级</span></a>'; }
  for(const it of (d.entries||[])){
    const np=p?p+"/"+it.name:it.name;
    if(it.isDir){ h+='<a class="item" href="#" data-open="'+esc(np)+'"><span class="ic">📁</span><span class="grow">'+esc(it.name)+'</span></a>'; }
    else { h+='<a class="item" href="#" data-p="'+esc(np)+'"><span class="ic">📄</span><span class="grow">'+esc(it.name)+'</span><span class="sz">'+fmt(it.size)+'</span></a>'; }
  }
  h+='</div>'; app.innerHTML=h;
  app.querySelectorAll("[data-open]").forEach(a=>{a.onclick=(ev)=>{ev.preventDefault();load(a.getAttribute("data-open")||"");};});
  app.querySelectorAll("[data-p]").forEach(a=>{a.onclick=(ev)=>{ev.preventDefault();dl(a.getAttribute("data-p"));};});
}
load("");
</script></body></html>`
