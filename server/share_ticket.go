package main

import (
	"crypto/rand"
	"encoding/hex"
	"net/http"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"
)

// slTicketTTL 是「分享下载票据」的有效期。
//
// 分享页上的文件下载此前直接用 `/api/share/{id}/raw?pw=明文密码`,这条 URL 一旦
// 被浏览器历史、聊天记录或代理日志收走,在分享到期前都能反复下载。现在改成:点下载时
// 才签发一张 60 秒、只能兑换一次的票据,泄漏面从「分享剩余有效期」缩短到「60 秒且一次」。
const slTicketTTL = 60 * time.Second

type slTicket struct {
	shareID string
	rel     string
	expires time.Time
}

// slTicketStore 保存未兑换的分享下载票据;兑换即删除,过期的在签发时顺手清理。
type slTicketStore struct {
	mu  sync.Mutex
	m   map[string]slTicket
	now func() time.Time
}

func newSLTickets() *slTicketStore {
	return &slTicketStore{m: map[string]slTicket{}, now: time.Now}
}

func (s *slTicketStore) issue(shareID, rel string, ttl time.Duration) (string, time.Time) {
	if ttl <= 0 {
		ttl = slTicketTTL
	}
	b := make([]byte, 16)
	if _, err := rand.Read(b); err != nil {
		return "", time.Time{}
	}
	tk := hex.EncodeToString(b)
	now := s.now()
	exp := now.Add(ttl)
	s.mu.Lock()
	defer s.mu.Unlock()
	for k, v := range s.m {
		if !v.expires.After(now) {
			delete(s.m, k)
		}
	}
	s.m[tk] = slTicket{shareID: shareID, rel: rel, expires: exp}
	return tk, exp
}

// redeem 兑换票据:无论成功与否票据都立即作废(一次性)。
func (s *slTicketStore) redeem(ticket string) (string, string, bool) {
	if ticket == "" {
		return "", "", false
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	t, ok := s.m[ticket]
	if ok {
		delete(s.m, ticket)
	}
	if !ok || !t.expires.After(s.now()) {
		return "", "", false
	}
	return t.shareID, t.rel, true
}

// lookup 只查询未过期票据对应的分享 id,不消耗票据。
// 用于在兑换前先做按 (share id, IP) 的专项限流:被限流的请求不应白白烧掉一次性票据。
func (s *slTicketStore) lookup(ticket string) (string, bool) {
	if ticket == "" {
		return "", false
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	t, ok := s.m[ticket]
	if !ok || !t.expires.After(s.now()) {
		return "", false
	}
	return t.shareID, true
}

func (s *slTicketStore) len() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return len(s.m)
}

// handleShareTicket GET /api/share/{id}/ticket?pw=&p=
//
// 校验分享仍然是活着的、密码正确、允许下载、次数未用完,才签发一次性票据。
func (s *Server) handleShareTicket(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	sh, state := s.shares.Resolve(id)
	if sh != nil {
		if ok, retry := s.allowShareTarget(sh.ID, clientIP(r)); !ok {
			s.shareRateLimited(w, r, sh.ID, shareActionVisit, retry)
			return
		}
	}
	if sh == nil || state == "expired" {
		writeErr(w, 404, "分享不存在或已过期")
		return
	}
	if state == "disabled" {
		msg := "分享链接已失效"
		if sh.DisabledReason != "" {
			msg = "分享链接已失效：" + sh.DisabledReason
		}
		writeErr(w, 403, msg)
		return
	}
	if !sh.checkPw(r.URL.Query().Get("pw")) {
		writeErr(w, 403, "需要密码")
		return
	}
	if !sh.AllowDownload {
		writeErr(w, 403, "该分享不允许下载")
		return
	}
	if sh.MaxDownloads > 0 && sh.Downloads >= sh.MaxDownloads {
		writeErr(w, 403, "下载次数已用完，链接已失效")
		return
	}
	rel := r.URL.Query().Get("p")
	full, err := s.shareAbs(sh, rel)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	info, err := os.Stat(full)
	if err != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	tk, exp := s.slTickets.issue(sh.ID, rel, slTicketTTL)
	if tk == "" {
		writeErr(w, 500, "签发票据失败")
		return
	}
	writeJSON(w, 200, map[string]any{
		"url":       "/api/sl/" + tk,
		"expiresAt": exp.Unix(),
		"ttl":       int(slTicketTTL / time.Second),
	})
}

// handleShareTicketDownload GET /api/sl/{ticket}
//
// 免登录(票据即凭证)。兑换后重新校验分享状态与路径,再扣一次下载次数。
func (s *Server) handleShareTicketDownload(w http.ResponseWriter, r *http.Request) {
	tk := strings.TrimPrefix(r.URL.Path, "/api/sl/")
	if shareID, found := s.slTickets.lookup(tk); found {
		if ok, retry := s.allowShareTarget(shareID, clientIP(r)); !ok {
			s.shareRateLimited(w, r, shareID, shareActionDownload, retry)
			return
		}
	}
	shareID, rel, ok := s.slTickets.redeem(tk)
	if !ok {
		writeErr(w, 404, "链接已失效(一次性票据,60 秒内有效且只能用一次)")
		return
	}
	sh, state := s.shares.Resolve(shareID)
	if sh == nil || state == "expired" {
		writeErr(w, 404, "分享不存在或已过期")
		return
	}
	if state == "disabled" {
		msg := "分享链接已失效"
		if sh.DisabledReason != "" {
			msg = "分享链接已失效：" + sh.DisabledReason
		}
		writeErr(w, 403, msg)
		return
	}
	if !sh.AllowDownload {
		writeErr(w, 403, "该分享不允许下载")
		return
	}
	full, err := s.shareAbs(sh, rel)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	info, err := os.Stat(full)
	if err != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	ok2, remain := s.shares.ConsumeDownload(sh.ID)
	if !ok2 {
		s.shares.RecordAccess(sh.ID, clientIP(r), r.UserAgent(), shareActionDownload, shareResultBlocked)
		writeErr(w, 403, "下载次数已用完，链接已失效")
		return
	}
	s.shares.RecordAccess(sh.ID, clientIP(r), r.UserAgent(), shareActionDownload, shareResultOK)
	f, err := os.Open(full)
	if err != nil {
		writeErr(w, 500, "打开失败")
		return
	}
	defer f.Close()
	if remain >= 0 {
		w.Header().Set("X-Downloads-Remaining", strconv.FormatInt(remain, 10))
	}
	w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+urlPathEscape(info.Name()))
	w.Header().Set("Accept-Ranges", "bytes")
	w.Header().Set("Cache-Control", "no-store")
	http.ServeContent(w, r, info.Name(), info.ModTime(), f)
}
