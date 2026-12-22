package main

import (
	"net/http"
	"time"
)

// shareAccessLogCap 是每个分享保留的「最近访问明细」条数上限。
// 只是给管理员/创建者排查用，不追求完整审计（完整操作日志在 audit.log）。
const shareAccessLogCap = 50

// 访问动作。
const (
	shareActionVisit    = "visit"
	shareActionDownload = "download"
)

// 访问结果。
const (
	shareResultOK          = "ok"
	shareResultPassword    = "password-fail"
	shareResultExpired     = "expired"
	shareResultBlocked     = "blocked"
	shareResultRateLimited = "rate_limited"
)

// ShareAccess 是一条分享访问明细（新的在前）。
type ShareAccess struct {
	At     int64  `json:"at"`
	IP     string `json:"ip,omitempty"`
	UA     string `json:"ua,omitempty"`
	Action string `json:"action"` // visit | download
	Result string `json:"result"` // ok | password-fail | expired | blocked | rate_limited
}

// clipUA 把 UA 截断到 120 字节以内，避免攻击者用超长 UA 撑爆 shares.json。
func clipUA(ua string) string {
	if len(ua) > 120 {
		return ua[:120]
	}
	return ua
}

// RecordAccess 追加一条访问明细（环形，最多 shareAccessLogCap 条，新的在前）。
// 只对仍然存在的分享记录；落盘走 shareSaveInterval 合并窗口。
func (st *shareStore) RecordAccess(id, ip, ua, action, result string) {
	rec := ShareAccess{At: time.Now().Unix(), IP: ip, UA: clipUA(ua), Action: action, Result: result}
	st.mu.Lock()
	defer st.mu.Unlock()
	for i := range st.items {
		if st.items[i].ID != id {
			continue
		}
		sh := &st.items[i]
		sh.Recent = append([]ShareAccess{rec}, sh.Recent...)
		if len(sh.Recent) > shareAccessLogCap {
			sh.Recent = sh.Recent[:shareAccessLogCap]
		}
		st.dirty = true
		_ = st.flushLocked(false)
		return
	}
}

// shareRateLimited 记录一次被按目标专项限流挡下的分享访问并写出 429 + Retry-After。
// 明细只记 result=rate_limited,不区分密码是否命中,避免限流明细变成密码 oracle。
func (s *Server) shareRateLimited(w http.ResponseWriter, r *http.Request, shareID, action string, retry time.Duration) {
	s.shares.RecordAccess(shareID, clientIP(r), r.UserAgent(), action, shareResultRateLimited)
	writeRateLimited(w, "访问过于频繁,请稍后再试", retry)
}

// AccessLog 返回某个分享的访问明细副本与是否存在该分享。
func (st *shareStore) AccessLog(id string) ([]ShareAccess, bool) {
	st.mu.Lock()
	defer st.mu.Unlock()
	for i := range st.items {
		if st.items[i].ID == id {
			out := make([]ShareAccess, len(st.items[i].Recent))
			copy(out, st.items[i].Recent)
			return out, true
		}
	}
	return nil, false
}

// shareManageable 判断当前请求方能否查看该分享的访问明细：
// 管理员、创建者，或单机无登录模式（没有请求身份，视为本机所有者）。
func (s *Server) shareManageable(r *http.Request, sh *Share) bool {
	// 单机形态(没有多账号体系)不存在越权问题:整机就是一个所有者。
	if s.auth == nil || !s.auth.MultiUser() {
		return true
	}
	u := userFrom(r)
	if u != nil && u.Role == "admin" {
		return true
	}
	return sh != nil && u != nil && sh.CreatedBy == u.Username
}

// handleShareAccess GET /api/shares/access?id= — 分享最近访问明细。
// 完整明细只给管理员/创建者；其他人看不到（列表接口只给汇总数字）。
func (s *Server) handleShareAccess(w http.ResponseWriter, r *http.Request) {
	id := r.URL.Query().Get("id")
	if id == "" {
		writeErr(w, 400, "缺少分享 ID")
		return
	}
	sh, _ := s.shares.Resolve(id)
	if sh == nil {
		writeErr(w, 404, "分享不存在")
		return
	}
	if !s.shareManageable(r, sh) {
		writeErr(w, 403, "只能查看自己创建的分享")
		return
	}
	days := 14
	if v := r.URL.Query().Get("days"); v != "" {
		if n := atoiSafe(v); n == 7 || n == 14 || n == 30 {
			days = n
		}
	}
	items, _ := s.shares.AccessLog(sh.ID)
	daily, current, ok := s.shares.Stats(sh.ID, days)
	if !ok || current == nil {
		writeErr(w, 404, "分享不存在")
		return
	}
	writeJSON(w, 200, map[string]any{
		"items": items, "cap": shareAccessLogCap, "days": days, "daily": daily,
		"totals": map[string]any{"visits": current.Visits, "downloads": current.Downloads},
	})
}
