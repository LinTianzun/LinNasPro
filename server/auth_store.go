package main

import (
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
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
type sessionsDoc struct {
	Sessions []Session `json:"sessions"`
	// AdoptedAliases 是 2.0 之前的老客户端兼容别名:老 App 把二维码里的配对码
	// 原样当 X-Token 用,服务端在首次使用时签发随机 token 会话(Adopted=true),
	// 同时只保存「配对码 sha256 → 会话 hash」的短时别名(adoptedSessionTTL)。
	// 配对码原文与随机 token 原文都不落盘。
	AdoptedAliases []adoptedAliasEntry `json:"adoptedAliases,omitempty"`
}

// adoptedAliasEntry 是 sessions.json 里的一条兼容别名。
// CodeHash 是曾经出现在二维码里的配对码的 sha256,仅在 adoptedSessionTTL 内有效。
type adoptedAliasEntry struct {
	CodeHash    string `json:"codeHash"`
	SessionHash string `json:"sessionHash"`
	Expires     int64  `json:"expires"`
}

// adoptedAliasExpiredMax 是内存里「已过期兼容别名」提示集合的上限,
// 仅用于对老客户端返回带升级提示的 401,不能让 map 无限增长。
const adoptedAliasExpiredMax = 1024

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
	mu       sync.Mutex
	users    []User
	sessions map[string]*Session
	// adoptedAliases:配对码 hash → 兼容别名(仅 24h),不把配对码当会话主键。
	adoptedAliases map[string]*adoptedAliasEntry
	// expiredAliases:已过期的兼容别名 hash → 过期 Unix 秒,用于 401 升级提示,有界。
	expiredAliases map[string]int64
	fails          map[string]*bruteState
	path           string
	sessPath       string
	lockPath       string
	sessSavedAt    int64 // 上次把会话落盘的时间(Unix 秒),用于限流写盘
	idle           time.Duration
	// maxAge 是会话的绝对存活上限(自 Created 起算);0 = 不限制。
	// 与 idle 互补:idle 管「闲置多久算掉线」,maxAge 管「活跃多久也必须重登」。
	maxAge time.Duration
}

func newAuthStore(dataDir string, idleMinutes int) *authStore {
	a := &authStore{
		sessions:       map[string]*Session{},
		adoptedAliases: map[string]*adoptedAliasEntry{},
		expiredAliases: map[string]int64{},
		fails:          map[string]*bruteState{},
		path:           filepath.Join(dataDir, "users.json"),
		sessPath:       filepath.Join(dataDir, "sessions.json"),
		lockPath:       filepath.Join(dataDir, "lockouts.json"),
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
	return writeFile0600Atomic(a.path, raw)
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
	if err := writeFile0600Atomic(a.lockPath, raw); err != nil {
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
	if a.adoptedAliases == nil {
		a.adoptedAliases = map[string]*adoptedAliasEntry{}
	}
	// 2.0 原生格式的 Adopted 会话:它的 hash 已被某条 adoptedAliases 指向。
	// 只有「没被任何别名指向」的 Adopted 会话才是旧格式(主键 = 配对码 hash)。
	aliasTargets := make(map[string]bool, len(doc.AdoptedAliases))
	for _, al := range doc.AdoptedAliases {
		if al.SessionHash != "" {
			aliasTargets[al.SessionHash] = true
		}
	}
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
		if sess.Adopted && !aliasTargets[key] {
			// 2.0 之前:Adopted 会话的主键就是配对码的 sha256(当时「令牌即码值」)。
			// 2.0 起会话必须用随机 token 的 hash 当主键,配对码只作 24h 兼容别名。
			// 旧的 key 恰好就是别名需要的 codeHash,所以这里就地换一个新随机会话主键
			// 并登记别名:老客户端在剩余 TTL 内继续可用,之后需重新扫码/升级。
			created := sess.Created
			if created <= 0 {
				created = now
				sess.Created = now
			}
			expires := created + int64(adoptedSessionTTL/time.Second)
			if expires <= now {
				migrated = true
				continue
			}
			newKey := sessionKey(randHex(24))
			sess.TokenHash = newKey
			sess.ID = newKey[:min(6, len(newKey))]
			sess.LastSeen = now
			a.sessions[newKey] = &sess
			a.adoptedAliases[key] = &adoptedAliasEntry{CodeHash: key, SessionHash: newKey, Expires: expires}
			migrated = true
			continue
		}
		sess.Username = u.Username
		sess.Role = u.Role
		sess.LastSeen = now
		a.sessions[key] = &sess
	}
	for _, al := range doc.AdoptedAliases {
		if al.CodeHash == "" || al.SessionHash == "" || al.Expires <= now {
			continue
		}
		if _, ok := a.sessions[al.SessionHash]; !ok {
			continue
		}
		cp := al
		a.adoptedAliases[al.CodeHash] = &cp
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
	aliases := make([]adoptedAliasEntry, 0, len(a.adoptedAliases))
	for _, al := range a.adoptedAliases {
		aliases = append(aliases, *al)
	}
	sort.Slice(aliases, func(i, j int) bool { return aliases[i].CodeHash < aliases[j].CodeHash })
	raw, err := json.MarshalIndent(sessionsDoc{Sessions: list, AdoptedAliases: aliases}, "", "  ")
	if err != nil {
		return
	}
	if writeFile0600Atomic(a.sessPath, raw) == nil {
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
				a.removeSessionLocked(tok)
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
			a.removeSessionLocked(tok)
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
			"displayName":        u.DisplayName,
			"avatarVersion":      u.AvatarVersion,
			"avatarUrl":          avatarURL(u.ID, u.AvatarVersion),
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
