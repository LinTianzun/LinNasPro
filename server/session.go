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

// removeSessionLocked 删除一条会话并连带清理指向它的配对码兼容别名。
// 调用方需持有 a.mu。
func (a *authStore) removeSessionLocked(sessionHash string) {
	delete(a.sessions, sessionHash)
	for codeHash, al := range a.adoptedAliases {
		if al.SessionHash == sessionHash {
			delete(a.adoptedAliases, codeHash)
		}
	}
}

// noteExpiredAliasLocked 记录一枚刚过期的兼容别名 hash,用于给老客户端
// 返回带升级提示的 401。集合有界(adoptedAliasExpiredMax),满了淘汰最早过期的。
func (a *authStore) noteExpiredAliasLocked(codeHash string, expires int64) {
	if a.expiredAliases == nil {
		a.expiredAliases = map[string]int64{}
	}
	if _, ok := a.expiredAliases[codeHash]; ok {
		return
	}
	for len(a.expiredAliases) >= adoptedAliasExpiredMax {
		oldKey := ""
		var oldVal int64
		for k, v := range a.expiredAliases {
			if oldKey == "" || v < oldVal {
				oldKey, oldVal = k, v
			}
		}
		if oldKey == "" {
			break
		}
		delete(a.expiredAliases, oldKey)
	}
	a.expiredAliases[codeHash] = expires
}

// IsExpiredAdoptedAlias 报告 tok 是否是一枚已经过期的配对码兼容别名。
// 仅用于 401 升级提示,不是认证依据。
func (a *authStore) IsExpiredAdoptedAlias(tok string) bool {
	if tok == "" {
		return false
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	_, ok := a.expiredAliases[sessionKey(tok)]
	return ok
}

// Get 解析凭据并返回会话(见 ResolveToken)。
func (a *authStore) Get(tok string) *Session {
	s, _ := a.ResolveToken(tok)
	return s
}

// ResolveToken 解析一个凭据:正式会话 token(随机 token 的 sha256),或 24h 内的
// 配对码兼容别名。viaAdoptedAlias 为 true 表示这次请求用的是老客户端持有的
// 配对码字符串(不是会话 token),调用方可据此在响应里补发新 token 与升级提示。
//
// 安全约束(2.0 门 1.1):配对码原文不再作为会话主键;兼容别名只保存
// sha256(code) → 会话 hash,且 24h 后硬性失效,之后老客户端必须重新扫码或升级。
func (a *authStore) ResolveToken(tok string) (*Session, bool) {
	if tok == "" {
		return nil, false
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	now := time.Now()
	key := sessionKey(tok)
	s, ok := a.sessions[key]
	viaAlias := false
	if !ok {
		al, alOK := a.adoptedAliases[key]
		if !alOK {
			return nil, false
		}
		if now.Unix() >= al.Expires {
			delete(a.adoptedAliases, key)
			a.noteExpiredAliasLocked(key, al.Expires)
			a.saveSessionsLocked()
			return nil, false
		}
		s, ok = a.sessions[al.SessionHash]
		if !ok {
			delete(a.adoptedAliases, key)
			a.saveSessionsLocked()
			return nil, false
		}
		key = al.SessionHash
		viaAlias = true
	}
	if a.expiredLocked(s, now) {
		a.removeSessionLocked(key)
		a.saveSessionsLocked()
		return nil, false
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
			a.removeSessionLocked(key)
			a.saveSessionsLocked()
			return nil, false
		}
		if u.Disabled {
			return nil, false
		}
		s.Role = u.Role
		s.Username = u.Username
	}
	s.LastSeen = now.Unix()
	// 限流:最多每 60 秒把 LastSeen 落盘一次,避免每个请求都写文件。
	if now.Unix()-a.sessSavedAt >= 60 {
		a.saveSessionsLocked()
	}
	return s, viaAlias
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

// AdoptSession 把「老客户端正在当凭据用的配对码」升级成正式会话(2.0 门 1.1)。
//
// 2.0 起不再把配对码原文当会话令牌:这里签发一枚全新随机 token(返回值的 Token
// 字段,调用方经 X-Session-Token 响应头下发给能识别的客户端),会话主键是随机
// token 的 sha256;配对码本身只登记一条 24h 的兼容别名(只存 sha256(code)),
// 让还在用旧版 App(≤2.4.27)的客户端在过渡期内继续可用。别名到期后该码彻底
// 失效,老客户端需升级(≥2.4.28 走 /api/pair/claim)或重新扫码。
//
// 幂等:同一个配对码再次调用返回同一个会话(此时 Token 可能为空——进程重启后
// 原始 token 不落盘,新 token 只能在下发那一刻拿到)。
func (a *authStore) AdoptSession(tok, userID, username, role, ip string) *Session {
	if tok == "" {
		return nil
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.adoptedAliases == nil {
		a.adoptedAliases = map[string]*adoptedAliasEntry{}
	}
	now := time.Now()
	codeKey := sessionKey(tok)
	if al, ok := a.adoptedAliases[codeKey]; ok {
		if now.Unix() < al.Expires {
			if s, ok := a.sessions[al.SessionHash]; ok {
				return s
			}
		}
		delete(a.adoptedAliases, codeKey)
	}
	// 兼容旧路径:调用方已经把该字符串登记成会话主键(正常不会再发生)。
	if s, ok := a.sessions[codeKey]; ok {
		return s
	}
	token := randHex(24)
	skey := sessionKey(token)
	s := &Session{
		Token: token, TokenHash: skey, ID: token[:6],
		UserID: userID, Username: username, Role: role,
		IP: ip, Created: now.Unix(), LastSeen: now.Unix(),
		Adopted: true,
	}
	a.sessions[skey] = s
	a.adoptedAliases[codeKey] = &adoptedAliasEntry{
		CodeHash: codeKey, SessionHash: skey,
		Expires: now.Add(adoptedSessionTTL).Unix(),
	}
	a.saveSessionsLocked()
	return s
}

func (a *authStore) Logout(tok string) {
	a.mu.Lock()
	defer a.mu.Unlock()
	key := sessionKey(tok)
	if al, ok := a.adoptedAliases[key]; ok {
		delete(a.adoptedAliases, key)
		a.removeSessionLocked(al.SessionHash)
	}
	a.removeSessionLocked(key)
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
		a.removeSessionLocked(key)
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
			a.removeSessionLocked(key)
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
		a.removeSessionLocked(key)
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
