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
	"fmt"
	"html"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"

	qrcode "github.com/skip2/go-qrcode"
)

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
			// N2-S-4: recent 里是逐条访问明细; lastVisitIp/lastVisitUa 同样是"最近一次"的
			// IP/UA,对非创建者是同一类明细,必须一并抹掉(时间与汇总数字保留)。
			delete(it, "recent")
			delete(it, "lastVisitIp")
			delete(it, "lastVisitUa")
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
	if sh != nil {
		if ok, retry := s.allowShareTarget(sh.ID, clientIP(r)); !ok {
			s.shareRateLimited(w, r, sh.ID, shareActionVisit, retry)
			return
		}
	}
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
		// ?p= 子路径:目录分享可逐级浏览子目录。必须走 shareAbs 的同一套
		// 校验(词法 Clean + withinRoot + realPathInRoot + Exclude/回收站/保险箱),
		// 否则「完全隐藏」的子目录可借目录分享被读出。
		rel := r.URL.Query().Get("p")
		full, err := s.shareAbs(sh, rel)
		if err != nil {
			writeErr(w, 400, err.Error())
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
	if ok, retry := s.allowShareTarget(sh.ID, clientIP(r)); !ok {
		s.shareRateLimited(w, r, sh.ID, shareActionVisit, retry)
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
/* 分享落地页：采用 LinNasPro 新 UI 设计语言（卡片式）。
   色板按 data-theme 与 web/ 端 tokens.css 同源（10 套主题 + 跟随系统兜底），
   圆角 / 间距 / 字体系统与 web/ 端 DESIGN.md 1.2-1.6 一致。 */
:root{
  color-scheme:light;
  --ink:#F4F6FA; --surface:#FFFFFF; --surface-high:#ECEFF5; --outline:#DCE1EA;
  --text:#12161C; --text-dim:#5A6472; --primary:#285BC8; --on-primary:#FFFFFF;
  --radius-sm:8px; --radius-md:12px; --radius-lg:16px; --radius-pill:999px;
  --sp-2:8px; --sp-3:12px; --sp-4:16px; --sp-5:20px; --sp-6:24px;
  --fs-sm:13px; --fs-md:15px; --fs-lg:17px;
  --card-shadow:0 1px 3px rgba(0,0,0,.05);
}
/* ---- 主题 1:墨蓝(默认深色,跟随系统深色兜底) ---- */
:root[data-theme='blue']{
  color-scheme:dark;
  --ink:#0B0D11; --surface:#14181F; --surface-high:#1C222C; --outline:#2A323E;
  --text:#E9EDF5; --text-dim:#98A2B3; --primary:#6EA8FE; --on-primary:#071021;
  --card-shadow:none;
}
/* ---- 主题 2:墨绿(深色) ---- */
:root[data-theme='green']{
  color-scheme:dark;
  --ink:#06100C; --surface:#0E1A15; --surface-high:#15241D; --outline:#23352B;
  --text:#E6F2EB; --text-dim:#8FA79A; --primary:#59D3A6; --on-primary:#04140D;
  --card-shadow:none;
}
/* ---- 主题 3:琥珀(深色) ---- */
:root[data-theme='amber']{
  color-scheme:dark;
  --ink:#100D08; --surface:#1A150E; --surface-high:#241D13; --outline:#3A2F22;
  --text:#F4EDE1; --text-dim:#B3A491; --primary:#E7B368; --on-primary:#1A1206;
  --card-shadow:none;
}
/* ---- 主题 4:青瓷(浅色) ---- */
:root[data-theme='celadon']{
  color-scheme:light;
  --ink:#E8F1ED; --surface:#FFFFFF; --surface-high:#D9E8E1; --outline:#C6D9D1;
  --text:#0E1A16; --text-dim:#4C615A; --primary:#2E7D6B; --on-primary:#FFFFFF;
  --card-shadow:0 1px 3px rgba(0,0,0,.06);
}
/* ---- 主题 5:云白(浅色,默认) ---- */
:root[data-theme='cloud']{
  color-scheme:light;
  --ink:#F4F6FA; --surface:#FFFFFF; --surface-high:#ECEFF5; --outline:#DCE1EA;
  --text:#12161C; --text-dim:#5A6472; --primary:#285BC8; --on-primary:#FFFFFF;
  --card-shadow:0 1px 3px rgba(0,0,0,.05);
}
/* ---- 主题 6:暖沙(浅色) ---- */
:root[data-theme='sand']{
  color-scheme:light;
  --ink:#FAF6F1; --surface:#FFFFFF; --surface-high:#F1EADF; --outline:#E3D8C8;
  --text:#1B1712; --text-dim:#6B6157; --primary:#A0521B; --on-primary:#FFFFFF;
  --card-shadow:0 1px 3px rgba(0,0,0,.06);
}
/* ---- 主题 7:玫紫(深色) ---- */
:root[data-theme='rose']{
  color-scheme:dark;
  --ink:#120B14; --surface:#1B1220; --surface-high:#251A2E; --outline:#38283F;
  --text:#F1E8F5; --text-dim:#A791B0; --primary:#C08BD9; --on-primary:#160A1E;
  --card-shadow:none;
}
/* ---- 主题 8:深湖(深色) ---- */
:root[data-theme='teal']{
  color-scheme:dark;
  --ink:#07131A; --surface:#0E1D24; --surface-high:#152831; --outline:#24404C;
  --text:#E3F2F5; --text-dim:#8AA9B2; --primary:#4FB8C9; --on-primary:#051219;
  --card-shadow:none;
}
/* ---- 主题 9:丁香(浅色) ---- */
:root[data-theme='lilac']{
  color-scheme:light;
  --ink:#F5F4FA; --surface:#FFFFFF; --surface-high:#ECEAF6; --outline:#D8D5EC;
  --text:#1A1626; --text-dim:#605C74; --primary:#6C5CE7; --on-primary:#FFFFFF;
  --card-shadow:0 1px 3px rgba(0,0,0,.05);
}
/* ---- 主题 10:桃粉(浅色) ---- */
:root[data-theme='blush']{
  color-scheme:light;
  --ink:#FAF1F3; --surface:#FFFFFF; --surface-high:#F5E2E7; --outline:#E4C6CD;
  --text:#241519; --text-dim:#6E5A5F; --primary:#C25E75; --on-primary:#FFFFFF;
  --card-shadow:0 1px 3px rgba(0,0,0,.05);
}
*{box-sizing:border-box}
body{margin:0;font-family:system-ui,"Segoe UI",Roboto,sans-serif;background:var(--ink);color:var(--text);min-height:100vh;-webkit-font-smoothing:antialiased}
a{color:var(--primary)}
.wrap{max-width:920px;margin:0 auto;padding:var(--sp-6) var(--sp-4) 60px}
.head{display:flex;align-items:center;gap:12px;margin-bottom:var(--sp-6)}
.logo{width:34px;height:34px;border-radius:var(--radius-sm);background:var(--primary);color:var(--on-primary);display:flex;align-items:center;justify-content:center;font-weight:700;font-size:18px}
.title{font-weight:700;font-size:var(--fs-lg);letter-spacing:.2px}
.subtitle{color:var(--text-dim);font-size:var(--fs-sm);margin-top:2px}
.card{background:var(--surface);border:1px solid var(--outline);border-radius:var(--radius-lg);padding:var(--sp-6);box-shadow:var(--card-shadow)}
.name{font-size:var(--fs-lg);font-weight:600;word-break:break-all;margin-bottom:var(--sp-2)}
.muted{color:var(--text-dim);font-size:var(--fs-sm);line-height:1.5}
video,img{max-width:100%;border-radius:var(--radius-md);background:#000;display:block;margin-top:var(--sp-4)}
audio{width:100%;margin-top:var(--sp-4)}
.btn{display:inline-flex;align-items:center;gap:6px;background:var(--primary);color:var(--on-primary);border:0;border-radius:var(--radius-md);padding:10px 16px;font:inherit;font-weight:600;cursor:pointer;text-decoration:none;transition:filter .15s ease}
.btn:hover{filter:brightness(.96)}
.btn.ghost{background:var(--surface-high);color:var(--text);border:1px solid var(--outline)}
.btn.ghost:hover{background:var(--outline)}
input{background:var(--surface);border:1px solid var(--outline);color:var(--text);border-radius:var(--radius-md);padding:11px 14px;font:inherit;width:100%}
input:focus{outline:2px solid var(--primary);outline-offset:-1px}
.list{display:flex;flex-direction:column;gap:var(--sp-2);margin-top:var(--sp-4)}
.item{display:flex;align-items:center;gap:12px;padding:11px 14px;border-radius:var(--radius-md);background:var(--surface);border:1px solid var(--outline);text-decoration:none;color:inherit;transition:background .15s ease}
.item:hover{background:var(--surface-high)}
.ic{width:22px;text-align:center;opacity:.85;flex:none}
.grow{flex:1;min-width:0;word-break:break-all}
.sz{color:var(--text-dim);font-size:12px;white-space:nowrap}
.row{display:flex;gap:10px;flex-wrap:wrap;margin-top:var(--sp-4)}
.crumb{color:var(--text-dim);font-size:var(--fs-sm);margin-bottom:var(--sp-3);word-break:break-all}
.meta{display:flex;flex-wrap:wrap;gap:6px 16px;margin-top:var(--sp-3)}
.chip{display:inline-flex;align-items:center;gap:4px;background:var(--surface-high);border:1px solid var(--outline);border-radius:var(--radius-pill);padding:4px 10px;font-size:12px;color:var(--text-dim)}
.spin{display:inline-block;width:20px;height:20px;border:2px solid var(--outline);border-top-color:var(--primary);border-radius:50%;animation:sp 1s linear infinite;vertical-align:middle;margin-right:8px}
@keyframes sp{to{transform:rotate(360deg)}}
</style></head><body><div class="wrap">
<div class="head"><div class="logo">L</div><div><div class="title">LinNasPro 分享</div><div class="subtitle">本地云盘 · 安全下载</div></div></div>
<div id="app" class="card"><div class="muted"><span class="spin"></span>加载中…</div></div>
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
  if(d.oneTime) limit='<span class="chip">单次链接：下载 1 次后失效</span>';
  else if(d.maxDownloads>0) limit='<span class="chip">下载剩余 '+Math.max(0,d.remaining)+' / '+d.maxDownloads+' 次</span>';
  let expire = d.expiresAt? '<span class="chip">有效期至 '+new Date(d.expiresAt*1000).toLocaleString()+'</span>' : '<span class="chip">长期有效</span>';
  app.innerHTML='<div class="name">'+esc(d.name)+'</div>'+media+'<div class="row">'+open+dl+'</div><div class="meta">'+limit+expire+'</div>';
  const b=document.getElementById("dlbtn"); if(b) b.onclick=()=>dl(p);
}
function renderDir(d,p){
  let h='<div class="name">'+esc(d.name||"分享目录")+'</div>';
  if(p){ h+='<div class="crumb">'+esc(p)+'</div>'; }
  h+='<div class="muted">'+ (d.entries?d.entries.length:0)+' 项</div><div class="list">';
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
/* 首帧主题预置(N-W-3 同源):读 localStorage 的 linnas_theme,与 web/ 端 tokens.css
   的 10 套主题 + 跟随系统兜底保持一致;JS 前先设 data-theme,避免「先默认后主题」闪烁。
   主题不在白名单则按系统深浅选 blue/cloud。 */
(function(){
  var t=null;
  try{ t=localStorage.getItem('linnas_theme'); }catch(e){}
  var dark=['blue','green','amber','rose','teal'];
  var id;
  if(t && t!=='system'){ id=t; }
  else { id=(window.matchMedia&&window.matchMedia('(prefers-color-scheme: dark)').matches)?'blue':'cloud'; }
  document.documentElement.dataset.theme=id;
})();
load("");
</script></body></html>`
