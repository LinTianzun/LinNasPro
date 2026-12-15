package main

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net/http"
	"sort"
	"strings"
	"time"
)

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

func (a *authStore) IdleMinutes() int {
	return int(a.idle / time.Minute)
}

// ---------------- 请求上下文里的当前用户 ----------------

