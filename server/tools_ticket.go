package main

// 外置工具短时效只读票据（E03/T02 子集）：
// POST /api/tools/activate 签发 ttok，绑定 toolID/vpath/revision/exp，
// /api/stream?vpath=...&ttok=... 凭票兑换只读流（60 秒过期，不一次性——
// Range 拖动会在 60s 内重复请求同一 URL）。
// 与 dlTickets/slTickets 同款内存存储模式（dlticket.go / share_ticket.go）。

import (
	"crypto/rand"
	"encoding/base64"
	"net/http"
	"sync"
	"time"
)

// ToolTicket 一张只读票据。
type ToolTicket struct {
	Token    string
	ToolID   string
	VPath    string
	Revision int
	Exp      int64 // Unix 秒
}

// toolTicketTTL 票据有效期（秒）。
const toolTicketTTL = 60 * time.Second

// toolTicketStore 内存票据池。
type toolTicketStore struct {
	mu      sync.Mutex
	tickets map[string]ToolTicket
}

func newToolTicketStore() *toolTicketStore {
	return &toolTicketStore{tickets: map[string]ToolTicket{}}
}

// issue 签发一张绑定 (toolID, vpath, revision) 的票据。
func (st *toolTicketStore) issue(toolID, vpath string, revision int) ToolTicket {
	buf := make([]byte, 24)
	if _, err := rand.Read(buf); err != nil {
		// 极端退化：时间戳兜底（仍唯一性不足时上层会随机重试失败，可接受）。
		t := time.Now().UnixNano()
		for i := range buf {
			buf[i] = byte(t >> (uint(i%8) * 8))
		}
	}
	tk := ToolTicket{
		Token:    base64.RawURLEncoding.EncodeToString(buf),
		ToolID:   toolID,
		VPath:    vpath,
		Revision: revision,
		Exp:      time.Now().Add(toolTicketTTL).Unix(),
	}
	st.mu.Lock()
	st.sweepLocked()
	st.tickets[tk.Token] = tk
	st.mu.Unlock()
	return tk
}

// redeem 兑换票据：过期/不存在 → false；返回绑定信息。
// 不删除票据（60s 内可重复使用，Range 请求需要）。
func (st *toolTicketStore) redeem(token string) (ToolTicket, bool) {
	st.mu.Lock()
	defer st.mu.Unlock()
	tk, ok := st.tickets[token]
	if !ok {
		return ToolTicket{}, false
	}
	if time.Now().Unix() > tk.Exp {
		delete(st.tickets, token)
		return ToolTicket{}, false
	}
	return tk, true
}

// sweepLocked 清理过期票据（调用方持锁）。
func (st *toolTicketStore) sweepLocked() {
	now := time.Now().Unix()
	for k, tk := range st.tickets {
		if now > tk.Exp {
			delete(st.tickets, k)
		}
	}
}

// toolTicketVPath 处理带 ttok 的请求：返回票据绑定的 vpath。
// 兑换成功返回绑定 vpath；失败返回 false。
func (s *Server) toolTicketVPath(r *http.Request) (string, bool) {
	tok := r.URL.Query().Get("ttok")
	if tok == "" {
		return "", false
	}
	return s.toolVPathFromTicket(tok)
}

// toolVPathFromTicket 校验票据：未过期 + 绑定条目仍存在且 revision 未变。
// revision++ （条目被编辑/启停）即让旧票据全部失效。
func (s *Server) toolVPathFromTicket(tok string) (string, bool) {
	if s == nil || s.toolTickets == nil {
		return "", false
	}
	tk, ok := s.toolTickets.redeem(tok)
	if !ok {
		return "", false
	}
	if s.tools != nil {
		cur, found := s.tools.Find(tk.ToolID)
		if !found || !cur.Enabled || cur.Revision != tk.Revision {
			return "", false
		}
	}
	return tk.VPath, true
}
