package main

// T-04:配对码(短时效、绑定签发者身份、首次使用即转为正式会话)。
//
// 以前二维码 / 局域网 UDP 广播 / 公开的 /api/pair 里直接塞全局访问令牌(cfg.Token),
// 等于把「永久 admin 凭据」撒满整个局域网:任何同网段设备抓一个广播包就能拿到全站控制权,
// 而且改口令之前无法失效。现在改为:
//
//  1. 二维码只带一枚配对码(TTL 120 秒),不携带全局令牌;
//  2. 服务端第一次把它当凭据使用时,把它升级成一个**正式会话**:2.0 起会话令牌是
//     全新随机串(会话主键是它的 sha256),配对码本身只登记一条 24h 兼容别名
//     (只存 sha256(code)),让 ≤2.4.27 的老 App 扫码即用不受影响;之后按普通会话
//     规则管理——出现在「活跃会话」列表里、可单独吊销、受闲置锁定与 sessionMaxDays
//     约束,24h 别名到期后老客户端必须升级或重新扫码;
//  3. 局域网广播与公开接口(/api/pair、/pair 页)一律不含任何凭据;
//  4. 新客户端可用 POST /api/pair/claim 换一个全新会话 token(真正的单次使用)。
//
// 这样即便二维码被截图、被同网段设备读到,拿到的也只是一枚两分钟内有效、
// 且能立刻在会话列表里看到并吊销的凭据,而不是一把永久钥匙。

import (
	"sync"
	"time"
)

const (
	// pairCodeTTL 是配对码从生成到失效的时长。够用户举起手机扫一次;
	// 太长就失去「短时效」的意义,太短会让手慢的人反复重开页面。
	pairCodeTTL = 120 * time.Second
	// pairCodeMaxLive 是在池里同时存活的配对码上限。配对页每刷新一次会生成一枚,
	// 正常使用远达不到;设上限只是防止被反复请求刷爆内存。
	pairCodeMaxLive = 16
)

// pairCodeEntry 记录一枚配对码的失效时间与签发者身份。
// 绑定身份而不是固定成 admin,是为了让 user / viewer 角色在配对页扫码后
// 拿到的会话权限不高于本人。
type pairCodeEntry struct {
	expires  time.Time
	userID   string
	username string
	role     string
}

type pairCodeStore struct {
	mu    sync.Mutex
	items map[string]pairCodeEntry
}

func newPairCodeStore() *pairCodeStore {
	return &pairCodeStore{items: map[string]pairCodeEntry{}}
}

// Mint 生成一枚配对码并绑定签发者身份。
func (p *pairCodeStore) Mint(userID, username, role string, now time.Time) string {
	code := randHex(16)
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.items == nil {
		p.items = map[string]pairCodeEntry{}
	}
	for k, v := range p.items {
		if now.After(v.expires) {
			delete(p.items, k)
		}
	}
	// 仍然超上限(短时间内反复刷新配对页):丢最早过期的。
	for len(p.items) >= pairCodeMaxLive {
		oldestKey := ""
		var oldest time.Time
		for k, v := range p.items {
			if oldestKey == "" || v.expires.Before(oldest) {
				oldestKey, oldest = k, v.expires
			}
		}
		if oldestKey == "" {
			break
		}
		delete(p.items, oldestKey)
	}
	p.items[code] = pairCodeEntry{
		expires:  now.Add(pairCodeTTL),
		userID:   userID,
		username: username,
		role:     role,
	}
	return code
}

// Take 校验并消费一枚配对码(单次使用:命中即从池中删除,无论是否已过期)。
// 未命中返回 false,调用方据此判定凭据无效。
func (p *pairCodeStore) Take(code string, now time.Time) (pairCodeEntry, bool) {
	if code == "" {
		return pairCodeEntry{}, false
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	e, ok := p.items[code]
	if !ok {
		return pairCodeEntry{}, false
	}
	delete(p.items, code)
	if now.After(e.expires) {
		return pairCodeEntry{}, false
	}
	return e, true
}

// Len 返回当前存活的配对码数量(测试与诊断用)。
func (p *pairCodeStore) Len() int {
	p.mu.Lock()
	defer p.mu.Unlock()
	return len(p.items)
}

// pairCodeStoreOf 惰性初始化 Server 上的配对码池。
// 测试里大量直接用 &Server{...} 字面量构造,不能要求每处都记得初始化。
func (s *Server) pairCodeStoreOf() *pairCodeStore {
	s.pairMu.Lock()
	defer s.pairMu.Unlock()
	if s.pairCodes == nil {
		s.pairCodes = newPairCodeStore()
	}
	return s.pairCodes
}
