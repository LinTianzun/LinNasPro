package main

import (
	"crypto/rand"
	"encoding/hex"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"
)

// dlTicketTTL 是一次性下载票据的有效期。够浏览器完成一次点击(含一次 Range 首块),
// 又不至于让泄漏的链接长期可用。
const dlTicketTTL = 60 * time.Second

// dlTicket 是一次性下载票据:只记虚拟路径与过期时间。
type dlTicket struct {
	vpath   string
	expires time.Time
}

// dlTicketStore 保存未兑换的票据。兑换即删除(用后即焚),过期票据在签发时顺手清理。
type dlTicketStore struct {
	mu  sync.Mutex
	m   map[string]dlTicket
	now func() time.Time
}

func newDLTickets() *dlTicketStore {
	return &dlTicketStore{m: map[string]dlTicket{}, now: time.Now}
}

// issue 签发一张票据。ttl <= 0 时用默认值。
func (s *dlTicketStore) issue(vpath string, ttl time.Duration) (string, time.Time) {
	if ttl <= 0 {
		ttl = dlTicketTTL
	}
	b := make([]byte, 16)
	if _, err := rand.Read(b); err != nil {
		// crypto/rand 在 Windows/Go 上不会失败;真失败就返回空串,调用方回 500。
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
	s.m[tk] = dlTicket{vpath: vpath, expires: exp}
	return tk, exp
}

// redeem 兑换票据,成功返回虚拟路径。无论成功与否票据都立即失效——这是"一次性"的全部意义:
// 链接被转发给第三人也只能用一次,且 60 秒后彻底作废。
func (s *dlTicketStore) redeem(ticket string) (string, bool) {
	if ticket == "" {
		return "", false
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	t, ok := s.m[ticket]
	if ok {
		delete(s.m, ticket)
	}
	if !ok || !t.expires.After(s.now()) {
		return "", false
	}
	return t.vpath, true
}

// len 便于测试与观测。
func (s *dlTicketStore) len() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return len(s.m)
}

// ticketTarget 校验并返回可签发票据的绝对路径(与 handleRaw 的准入规则保持一致)。
func (s *Server) ticketTarget(vpath string) (string, int, string) {
	vp := strings.TrimSpace(vpath)
	if vp == "" {
		return "", http.StatusBadRequest, "缺少 vpath"
	}
	lib, abs, err := s.cfg.Resolve(vp)
	if err != nil {
		return "", http.StatusBadRequest, err.Error()
	}
	if s.inVault(abs) {
		return "", http.StatusForbidden, "请通过「隐私保险箱」访问"
	}
	if s.excluded(lib, abs) {
		return "", http.StatusForbidden, "该路径已被排除"
	}
	if s.inTrash(abs) {
		return "", http.StatusForbidden, "回收站中的文件请通过「回收站」访问"
	}
	if hasForeignSystemSegment(abs) {
		return "", http.StatusForbidden, "该目录由 LinNasProMax 管理，已忽略"
	}
	info, err := os.Stat(abs)
	if err != nil {
		return "", http.StatusNotFound, "文件不存在"
	}
	if info.IsDir() {
		return "", http.StatusBadRequest, "这是目录"
	}
	return abs, 0, ""
}

// handleDownloadTicket POST /api/downloads/ticket body: {"vpath":"/lib1/..."}
// 返回 {ticket, url, expiresAt}。url 可交给浏览器 / 第三方直接打开,不需要 X-Token。
func (s *Server) handleDownloadTicket(w http.ResponseWriter, r *http.Request) {
	var req struct {
		VPath string `json:"vpath"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求体格式错误")
		return
	}
	if _, status, msg := s.ticketTarget(req.VPath); status != 0 {
		writeErr(w, status, msg)
		return
	}
	tk, exp := s.dlTickets.issue(strings.TrimSpace(req.VPath), dlTicketTTL)
	if tk == "" {
		writeErr(w, http.StatusInternalServerError, "签发下载票据失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ticket":    tk,
		"url":       "/api/dl/" + tk,
		"expiresAt": exp.Unix(),
		"ttl":       int(dlTicketTTL / time.Second),
	})
}

// handleTicketDownload GET /api/dl/{ticket}
// 免鉴权路由:票据本身即凭证。兑换后立刻删除,因此重复打开会 404。
func (s *Server) handleTicketDownload(w http.ResponseWriter, r *http.Request) {
	tk := strings.TrimPrefix(r.URL.Path, "/api/dl/")
	vp, ok := s.dlTickets.redeem(tk)
	if !ok {
		writeErr(w, http.StatusNotFound, "链接已失效(一次性票据,60 秒内有效且只能用一次)")
		return
	}
	// 兑换后重新校验一次:文件可能在签发票据后 60 秒内被移动 / 删除 / 排除。
	lib, abs, err := s.cfg.Resolve(vp)
	if err != nil || s.inVault(abs) || s.excluded(lib, abs) || s.inTrash(abs) || hasForeignSystemSegment(abs) {
		writeErr(w, http.StatusForbidden, "该文件已不可访问")
		return
	}
	info, err := os.Stat(abs)
	if err != nil || info.IsDir() {
		writeErr(w, http.StatusNotFound, "文件不存在")
		return
	}
	f, err := os.Open(abs)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "打开文件失败")
		return
	}
	defer f.Close()
	w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+urlPathEscape(BaseVirtual(vp)))
	w.Header().Set("Accept-Ranges", "bytes")
	w.Header().Set("Cache-Control", "no-store")
	// ServeContent 处理 Range / 206 / If-Range。
	http.ServeContent(w, r, info.Name(), info.ModTime(), f)
}
