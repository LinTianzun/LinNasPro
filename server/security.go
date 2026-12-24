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
		BrandTitle    string `json:"brandTitle"`
		BrandTagline  string `json:"brandTagline"`
		CoverVPath    string `json:"coverVPath"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if req.ExpiresHours < 0 || req.ExpiresHours > 24*365 {
		writeErr(w, 400, "有效期超出范围")
		return
	}
	if req.MaxDownloads < 0 {
		writeErr(w, 400, "下载次数上限不能为负数")
		return
	}
	if len(req.Password) > 128 {
		writeErr(w, 400, "访问密码过长")
		return
	}
	brandTitle, brandTagline, coverVPath, berr := s.normalizeShareBrand(req.BrandTitle, req.BrandTagline, req.CoverVPath)
	if berr != nil {
		writeErr(w, 400, berr.Error())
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
	id := randHex(6)
	for s.shares.get(id) != nil {
		id = randHex(6)
	}
	sh := Share{
		ID: id, VPath: req.VPath, Name: BaseVirtual(req.VPath), IsDir: info.IsDir(),
		CreatedBy: currentUserName(r), CreatedAt: time.Now().Unix(), AllowDownload: req.AllowDownload,
		BrandTitle: brandTitle, BrandTagline: brandTagline, CoverVPath: coverVPath,
	}
	if req.ExpiresHours > 0 {
		sh.ExpiresAt = time.Now().Unix() + int64(req.ExpiresHours)*3600
	}
	if strings.TrimSpace(req.Password) != "" {
		sh.PasswordSalt, sh.PasswordHash = hashPassword(req.Password)
	}
	// 与 SetPolicy 的归一化口径保持一致:不允许下载时次数/单次链接无意义;
	// 单次链接与次数上限互斥。旧实现原样保存,导致列表展示与行为不一致。
	if req.AllowDownload {
		if req.OneTime {
			sh.OneTime = true
		} else if req.MaxDownloads > 0 {
			sh.MaxDownloads = req.MaxDownloads
		}
	}
	if err := s.shares.Add(sh); err != nil {
		writeErr(w, 500, "保存分享失败: "+err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{
		"id": sh.ID, "url": "/s/" + sh.ID, "name": sh.Name, "isDir": sh.IsDir,
		"expiresAt": sh.ExpiresAt, "hasPassword": sh.PasswordHash != "",
		"brandTitle": sh.BrandTitle, "brandTagline": sh.BrandTagline, "coverVPath": sh.CoverVPath,
	})
}

func (s *Server) handleSharesList(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	p := parsePageSpec(q)
	f := parseAggFilter(q)
	state := strings.ToLower(strings.TrimSpace(q.Get("state")))
	if !ValidShareState(state) {
		state = ""
	}
	if !p.paged && !f.active() && state == "" {
		writeJSON(w, 200, s.hideForeignShareDetail(s.shares.List(), r))
		return
	}
	if !p.paged {
		items, total := s.shares.ListPageFiltered(0, 0, f, state)
		writePageJSON(w, s.hideForeignShareDetail(items, r), total, p, true)
		return
	}
	items, total := s.shares.ListPageFiltered(p.offset, p.limit, f, state)
	writePageJSON(w, s.hideForeignShareDetail(items, r), total, p, f.active() || state != "")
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
	sh := s.shares.get(id)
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
		sh := s.shares.get(id)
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

// ShareCoverExts 允许作为分享封面的图片扩展名。
var ShareCoverExts = map[string]bool{
	".jpg": true, ".jpeg": true, ".png": true, ".gif": true,
	".webp": true, ".bmp": true, ".avif": true,
}

const shareCoverMaxBytes = 20 << 20

// normalizeShareBrand 规整并校验自定义品牌与封面字段。
// 封面必须是存储库内存在且可见的图片文件(不允许保险箱 / 回收站 / 排除项)。
func (s *Server) normalizeShareBrand(title, tagline, cover string) (string, string, string, error) {
	title = strings.TrimSpace(title)
	tagline = strings.TrimSpace(tagline)
	cover = strings.TrimSpace(cover)
	if len([]rune(title)) > 40 {
		return "", "", "", fmt.Errorf("品牌标题最多 40 个字符")
	}
	if len([]rune(tagline)) > 60 {
		return "", "", "", fmt.Errorf("品牌副标题最多 60 个字符")
	}
	if cover == "" {
		return title, tagline, "", nil
	}
	if !strings.HasPrefix(cover, "/") {
		return "", "", "", fmt.Errorf("封面路径应以 / 开头,例如 /lib1/cover.jpg")
	}
	lib, abs, err := s.cfg.Resolve(cover)
	if err != nil {
		return "", "", "", fmt.Errorf("封面路径无效: %s", err.Error())
	}
	if s.inVault(abs) || s.inTrash(abs) || s.excluded(lib, abs) {
		return "", "", "", fmt.Errorf("该路径不可作为封面")
	}
	info, err := os.Stat(abs)
	if err != nil || info.IsDir() {
		return "", "", "", fmt.Errorf("封面图片不存在")
	}
	if !ShareCoverExts[strings.ToLower(filepath.Ext(abs))] {
		return "", "", "", fmt.Errorf("封面仅支持 jpg / png / gif / webp / bmp / avif 图片")
	}
	if info.Size() > shareCoverMaxBytes {
		return "", "", "", fmt.Errorf("封面图片不能超过 20 MB")
	}
	return title, tagline, cover, nil
}

// resolveShareCover 解析分享封面到磁盘绝对路径(权限过滤与 normalizeShareBrand 一致)。
// 未自定义封面时,回退到分享目标里的第一张可见图片。
func (s *Server) resolveShareCover(sh *Share) (string, error) {
	if sh == nil {
		return "", fmt.Errorf("未设置封面")
	}
	if sh.CoverVPath != "" {
		lib, abs, err := s.cfg.Resolve(sh.CoverVPath)
		if err != nil {
			return "", err
		}
		if s.inVault(abs) || s.inTrash(abs) || s.excluded(lib, abs) {
			return "", fmt.Errorf("越权路径")
		}
		info, err := os.Stat(abs)
		if err != nil || info.IsDir() {
			return "", fmt.Errorf("封面不存在")
		}
		if !ShareCoverExts[strings.ToLower(filepath.Ext(abs))] {
			return "", fmt.Errorf("不是图片")
		}
		if info.Size() > shareCoverMaxBytes {
			return "", fmt.Errorf("封面过大")
		}
		return abs, nil
	}
	return s.fallbackShareCover(sh)
}

// fallbackShareCover 在未自定义封面时挑第一张可见图片:单文件分享本身是图片就用自己;
// 目录分享读根目录,按名称排序取第一张图片(只看根目录,不递归,避免大目录扫盘)。
func (s *Server) fallbackShareCover(sh *Share) (string, error) {
	full, err := s.shareAbs(sh, "")
	if err != nil {
		return "", err
	}
	fi, err := os.Stat(full)
	if err != nil {
		return "", err
	}
	if !fi.IsDir() {
		ext := strings.ToLower(filepath.Ext(full))
		// 单文件分享是图片直接用自己;是视频则交给 handleShareCover 抽首帧当封面。
		if ShareCoverExts[ext] || isVideoExt(strings.TrimPrefix(ext, ".")) {
			return full, nil
		}
		return "", fmt.Errorf("单文件非图片")
	}
	lib, _, err := s.cfg.Resolve(sh.VPath)
	if err != nil {
		return "", err
	}
	des, err := os.ReadDir(full)
	if err != nil {
		return "", err
	}
	type cand struct{ name, abs string }
	var images, videos []cand
	for _, de := range des {
		if strings.HasPrefix(de.Name(), ".") {
			continue
		}
		child := filepath.Join(full, de.Name())
		if s.excluded(lib, child) || s.inTrash(child) || s.inVault(child) || de.IsDir() {
			continue
		}
		ext := strings.ToLower(filepath.Ext(de.Name()))
		switch {
		case ShareCoverExts[ext]:
			images = append(images, cand{de.Name(), child})
		case isVideoExt(strings.TrimPrefix(ext, ".")):
			videos = append(videos, cand{de.Name(), child})
		}
	}
	sort.Slice(images, func(i, j int) bool { return strings.ToLower(images[i].name) < strings.ToLower(images[j].name) })
	if len(images) > 0 {
		return images[0].abs, nil
	}
	// 没有图片时退回第一段视频,由 handleShareCover 用 ffmpeg 抽首帧展示。
	sort.Slice(videos, func(i, j int) bool { return strings.ToLower(videos[i].name) < strings.ToLower(videos[j].name) })
	if len(videos) > 0 {
		return videos[0].abs, nil
	}
	return "", fmt.Errorf("目录内无图片或视频")
}

// handleShareCover GET /api/share/{id}/cover?pw= — 公开分享页的封面图。
// 带密码的分享必须同时通过密码校验;封面请求不记访问次数。
func (s *Server) handleShareCover(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	sh, state := s.shares.Resolve(id)
	if sh == nil {
		writeErr(w, 404, "分享不存在")
		return
	}
	if ok, retry := s.allowShareTarget(sh.ID, clientIP(r)); !ok {
		s.shareRateLimited(w, r, sh.ID, shareActionVisit, retry)
		return
	}
	if state == "expired" {
		writeErr(w, 404, "分享已过期")
		return
	}
	if state == "disabled" {
		writeErr(w, 403, "分享链接已失效")
		return
	}
	if !sh.checkPw(r.URL.Query().Get("pw")) {
		writeErr(w, 403, "需要密码")
		return
	}
	abs, err := s.resolveShareCover(sh)
	if err != nil {
		writeErr(w, 404, "封面不存在")
		return
	}
	// 视频分享 / 只有视频的目录:复用缩略图缓存管线抽一帧作封面(公开页无需登录)。
	if isVideoExt(strings.TrimPrefix(strings.ToLower(filepath.Ext(abs)), ".")) {
		s.serveThumbAbs(w, r, abs, 960)
		return
	}
	f, err := os.Open(abs)
	if err != nil {
		writeErr(w, 404, "封面不存在")
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		writeErr(w, 500, "读取封面失败")
		return
	}
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("Cache-Control", "private, max-age=300")
	http.ServeContent(w, r, "cover"+strings.ToLower(filepath.Ext(abs)), info.ModTime(), f)
}

func (s *Server) handleSharesUpdate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID            string  `json:"id"`
		Code          *string `json:"code"`
		BrandTitle    *string `json:"brandTitle"`
		BrandTagline  *string `json:"brandTagline"`
		CoverVPath    *string `json:"coverVPath"`
		ExpiresHours  *int    `json:"expiresHours"`
		Password      *string `json:"password"`
		AllowDownload *bool   `json:"allowDownload"`
		MaxDownloads  *int64  `json:"maxDownloads"`
		OneTime       *bool   `json:"oneTime"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if req.ID == "" {
		writeErr(w, 400, "缺少分享 ID")
		return
	}
	// 先校验策略字段:SetCode / SetBrand 与 SetPolicy 分三步落盘,如果等到最后
	// SetPolicy 才报错,前面的分享码/品牌修改已经生效,接口却返回 400。
	if req.ExpiresHours != nil && (*req.ExpiresHours < 0 || *req.ExpiresHours > 24*365) {
		writeErr(w, 400, "有效期超出范围")
		return
	}
	if req.MaxDownloads != nil && *req.MaxDownloads < 0 {
		writeErr(w, 400, "下载次数上限不能为负数")
		return
	}
	if req.Password != nil && *req.Password != "" && len(*req.Password) > 128 {
		writeErr(w, 400, "访问密码过长")
		return
	}
	sh := s.shares.get(req.ID)
	if sh == nil {
		// 兼容按自定义分享码解析
		if resolved, _ := s.shares.Resolve(req.ID); resolved != nil {
			sh = s.shares.get(resolved.ID)
		}
	}
	if sh == nil {
		writeErr(w, 404, "分享不存在")
		return
	}
	if !s.canManageShare(r, sh) {
		writeErr(w, 403, "无权修改这个分享")
		return
	}
	newCode := sh.Code
	if req.Code != nil {
		newCode = strings.TrimSpace(*req.Code)
		if newCode != "" && !validShareCode(newCode) {
			writeErr(w, 400, "分享码只能是 4~32 位字母、数字、- 或 _")
			return
		}
		if newCode == sh.ID {
			newCode = ""
		}
	}
	newTitle, newTagline, newCover := sh.BrandTitle, sh.BrandTagline, sh.CoverVPath
	if req.BrandTitle != nil || req.BrandTagline != nil || req.CoverVPath != nil {
		t, tg, cv := sh.BrandTitle, sh.BrandTagline, sh.CoverVPath
		if req.BrandTitle != nil {
			t = *req.BrandTitle
		}
		if req.BrandTagline != nil {
			tg = *req.BrandTagline
		}
		if req.CoverVPath != nil {
			cv = *req.CoverVPath
		}
		nt, ntg, ncv, berr := s.normalizeShareBrand(t, tg, cv)
		if berr != nil {
			writeErr(w, 400, berr.Error())
			return
		}
		newTitle, newTagline, newCover = nt, ntg, ncv
	}
	if req.Code != nil {
		if err := s.shares.SetCode(sh.ID, newCode); err != nil {
			writeStoreErr(w, err)
			return
		}
	}
	if req.BrandTitle != nil || req.BrandTagline != nil || req.CoverVPath != nil {
		if err := s.shares.SetBrand(sh.ID, newTitle, newTagline, newCover); err != nil {
			writeStoreErr(w, err)
			return
		}
	}
	final := sh
	policyChanged := req.ExpiresHours != nil || req.Password != nil || req.AllowDownload != nil || req.MaxDownloads != nil || req.OneTime != nil
	if policyChanged {
		updated, err := s.shares.SetPolicy(sh.ID, sharePolicyPatch{
			ExpiresHours:  req.ExpiresHours,
			Password:      req.Password,
			AllowDownload: req.AllowDownload,
			MaxDownloads:  req.MaxDownloads,
			OneTime:       req.OneTime,
		})
		if err != nil {
			writeStoreErr(w, err)
			return
		}
		final = updated
	}
	respCode, respTitle, respTagline, respCover := newCode, newTitle, newTagline, newCover
	if policyChanged {
		respCode, respTitle, respTagline, respCover = final.Code, final.BrandTitle, final.BrandTagline, final.CoverVPath
	}
	writeJSON(w, 200, map[string]any{
		"id": final.ID, "code": respCode, "url": "/s/" + firstNonEmpty(respCode, final.ID),
		"brandTitle": respTitle, "brandTagline": respTagline, "coverVPath": respCover,
		"hasCover": respCover != "", "hasPassword": final.PasswordHash != "",
		"expiresAt": final.ExpiresAt, "allowDownload": final.AllowDownload,
		"maxDownloads": final.MaxDownloads, "oneTime": final.OneTime,
		"disabled": final.Disabled, "disabledReason": final.DisabledReason,
	})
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
		writeJSON(w, 200, map[string]any{
			"needPassword": true, "name": sh.Name, "isDir": sh.IsDir,
			"brandTitle": sh.BrandTitle, "brandTagline": sh.BrandTagline,
		})
		return
	}
	// ?p= 子路径:目录分享可逐级浏览子目录。
	rel := r.URL.Query().Get("p")
	// 访问统计只在打开分享根页面(?p 为空)时记录一次:目录内逐级下钻只是浏览行为,
	// 不应把「访问次数」和最近访问明细刷成 N 次(此前每切一层子目录都会 +1)。
	// 密码错误 / 已过期 / 已停用等异常访问仍按次记录,便于安全审计。
	if rel == "" {
		s.shares.RecordVisitUA(sh.ID, clientIP(r), r.UserAgent())
		s.shares.RecordAccess(sh.ID, clientIP(r), r.UserAgent(), shareActionVisit, shareResultOK)
	}
	resp := map[string]any{
		"name": sh.Name, "isDir": sh.IsDir, "allowDownload": sh.AllowDownload,
		"expiresAt": sh.ExpiresAt, "password": sh.PasswordHash != "",
		"brandTitle": sh.BrandTitle, "brandTagline": sh.BrandTagline,
	}
	if _, coverErr := s.resolveShareCover(sh); coverErr == nil {
		resp["cover"] = "/api/share/" + sh.ID + "/cover"
	}
	if sh.MaxDownloads > 0 {
		resp["maxDownloads"] = sh.MaxDownloads
		resp["downloads"] = sh.Downloads
		resp["remaining"] = sh.MaxDownloads - sh.Downloads
	}
	if sh.OneTime {
		resp["oneTime"] = true
	}
	if !sh.IsDir {
		// 单文件分享:先确认目标文件仍存在,并回传大小 / 修改时间给落地页展示。
		// 以前目标被删后仍返回 200,落地页会渲染一个永远 404 的死播放器。
		full, err := s.shareAbs(sh, "")
		if err != nil {
			writeErr(w, 404, "分享的文件已不存在")
			return
		}
		info, err := os.Stat(full)
		if err != nil || info.IsDir() {
			writeErr(w, 404, "分享的文件已不存在")
			return
		}
		resp["size"] = info.Size()
		resp["modTime"] = info.ModTime().Unix()
	}
	if sh.IsDir {
		// 目录分享的 ?p= 子路径必须走 shareAbs 的同一套
		// 校验(词法 Clean + withinRoot + realPathInRoot + Exclude/回收站/保险箱),
		// 否则「完全隐藏」的子目录可借目录分享被读出。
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
			if os.IsNotExist(err) {
				writeErr(w, 404, "分享的目录已不存在")
				return
			}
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
			if s.excluded(lib, child) || s.inTrash(child) || s.inVault(child) {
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
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("X-Robots-Tag", "noindex, nofollow")
	w.Header().Set("Referrer-Policy", "no-referrer")
	nonce := randHex(16)
	w.Header().Set("Content-Security-Policy", sharePageCSP(nonce))
	// 页面本身只作为静态壳,数据由同源 /api/share/{id} 拉取(便于密码/目录处理)。
	page := strings.ReplaceAll(sharePageHTML, "__ID__", html.EscapeString(id))
	page = strings.ReplaceAll(page, "__NONCE__", nonce)
	_, _ = w.Write([]byte(page))
}
