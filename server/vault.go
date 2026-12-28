package main

import (
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  隐私保险箱:密码门禁 + 隐藏目录 + 静态加密
//  目录默认在存储库内的隐藏子目录 .linNasVault,支持多级文件夹;
//  访问需要密码解锁后拿到的会话 token(默认 24 小时过期,访问时滑动续期)。
//  解锁会话同时持有主密钥 VMK,文件以 .lvault 容器加密落盘,
//  密钥管理与容器格式见 vault_keystore.go / vault_container.go。
//  解锁会话本身会落盘到 DataDir/vault-sessions.json(VMK 用 DPAPI 或 AES-GCM
//  包裹,不存明文),重启后 24 小时内无需重新输密码,见 vault_session_persist.go。
// ============================================================

// vaultSessionTTL 解锁会话(短期票据)有效期。每次带 token 的请求都会滑动续期,
// 因此只要一直在操作就不会中途掉锁;一旦闲置超过这个时长就自动上锁。
//
// 2026-12-13 起按「B 档」收紧:24 小时 → 20 分钟。配合 Web 端 15 分钟无操作
// 主动调用 /api/vault/lock,即使有人拿到管理员账号,也无法在未再输口令的情况下
// 长时间翻看保险箱。票据还绑定签发它的登录会话(sessionKey),换一个登录会话
// 用同一个票据会被拒绝。
const vaultSessionTTL = 20 * time.Minute

// vaultSessionSaveInterval 滑动续期落盘的最小间隔。每次带 token 的请求都会续期,
// 但每个请求都全量重写 vault-sessions.json(DPAPI 包裹每个 VMK)是纯浪费:
// 节流到 30 秒一次,进程崩溃最多丢最近 30 秒的续期,重启后按旧 exp 判断——
// 会话仍在其有效期内,只是可能提前要求重新解锁,不会误判为已解锁。
const vaultSessionSaveInterval = 30 * time.Second

type vaultState struct {
	mu            sync.Mutex
	sessions      map[string]int64  // token 的 sha256 -> 过期 unix 秒
	keys          map[string][]byte // token 的 sha256 -> 32 字节 VMK(仅内存)
	owners        map[string]string // token 的 sha256 -> 签发它的登录会话 TokenHash(票据绑定)
	sessionSaveAt time.Time         // 上次因续期而落盘的时间(节流锚点)
}

var vault = &vaultState{sessions: map[string]int64{}, keys: map[string][]byte{}, owners: map[string]string{}}

// vaultSessionKey 返回解锁 token 在内存与 vault-sessions.json 中使用的键。
// 存 sha256 摘要而不是原始 token:内存与磁盘都不保留可直接使用的解锁凭据,
// 与登录会话 sessions.json 的做法一致(见 security.go 的 sessionKey)。
func vaultSessionKey(tok string) string { return sessionKey(tok) }

// pruneVaultSessions 清理已过期的保险箱解锁会话(连同主密钥),返回清理数量。
func pruneVaultSessions() int {
	now := time.Now().Unix()
	vault.mu.Lock()
	removed := 0
	for key, exp := range vault.sessions {
		if exp < now {
			delete(vault.sessions, key)
			delete(vault.owners, key)
			if k, ok := vault.keys[key]; ok {
				zeroKeyBytes(k)
				delete(vault.keys, key)
			}
			removed++
		}
	}
	vault.mu.Unlock()
	if removed > 0 {
		// 过期会话从内存清掉后同步重写落盘文件,重启不会把它们再带回来。
		vaultPersistSave()
	}
	return removed
}

// vaultConfig 是 DataDir/vault.json 的内容。
// v2：WrappedKey/KeyNonce 保存被 KEK 包裹的随机主密钥 VMK；
// v1(遗留)：Hash 字段就是 PBKDF2 派生值本身,解锁时会自动升级并清除。
type vaultConfig struct {
	Version    int    `json:"version,omitempty"`
	Salt       string `json:"salt"`
	Iter       int    `json:"iter"`
	Hash       string `json:"hash,omitempty"`
	WrappedKey string `json:"wrappedKey,omitempty"`
	KeyNonce   string `json:"keyNonce,omitempty"`
}

func (s *Server) vaultDir() string {
	if s.vaultRoot != "" {
		return s.vaultRoot
	}
	return vaultDirForConfig(s.cfg)
}

// vaultDirForConfig 计算保险箱目录:显式配置优先;否则放在第一个可写存储库的
// 隐藏子目录 .linNasVault;没有存储库时退回 DataDir/vault。
func vaultDirForConfig(cfg *Config) string {
	if strings.TrimSpace(cfg.VaultDir) != "" {
		return filepath.Clean(cfg.VaultDir)
	}
	var fallback string
	for _, l := range cfg.Libraries {
		if !l.Enabled {
			continue
		}
		if fallback == "" {
			fallback = l.Path
		}
		if !l.ReadOnly {
			return filepath.Join(l.Path, ".linNasVault")
		}
	}
	if fallback != "" {
		return filepath.Join(fallback, ".linNasVault")
	}
	return filepath.Join(cfg.DataDir, "vault")
}

func (s *Server) defaultVaultDir() string { return vaultDirForConfig(s.cfg) }

// inVault reports whether abs is inside any vault root.
func (s *Server) inVault(abs string) bool {
	for _, dir := range s.vaultDirsAll() {
		if withinRoot(dir, abs) {
			return true
		}
	}
	return false
}

func (s *Server) vaultCfgPath() string { return filepath.Join(s.cfg.DataDir, "vault.json") }

func (s *Server) readVaultCfg() (*vaultConfig, error) {
	raw, err := os.ReadFile(s.vaultCfgPath())
	if errors.Is(err, os.ErrNotExist) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	var vc vaultConfig
	if err := json.Unmarshal(raw, &vc); err != nil {
		return nil, err
	}
	return &vc, nil
}

func (s *Server) writeVaultCfg(vc *vaultConfig) error {
	raw, _ := json.MarshalIndent(vc, "", "  ")
	return writeFile0600Atomic(s.vaultCfgPath(), raw)
}

// pbkdf2Key derives a key from password+salt with HMAC-SHA256.
func pbkdf2Key(password, salt []byte, iter, keyLen int) []byte {
	prf := hmac.New(sha256.New, password)
	var out []byte
	blocks := (keyLen + sha256.Size - 1) / sha256.Size
	for block := 1; block <= blocks; block++ {
		prf.Reset()
		prf.Write(salt)
		prf.Write([]byte{byte(block >> 24), byte(block >> 16), byte(block >> 8), byte(block)})
		u := prf.Sum(nil)
		t := make([]byte, len(u))
		copy(t, u)
		for i := 1; i < iter; i++ {
			prf.Reset()
			prf.Write(u)
			u = prf.Sum(nil)
			for j := range t {
				t[j] ^= u[j]
			}
		}
		out = append(out, t...)
	}
	return out[:keyLen]
}

func randHex(n int) string {
	b := make([]byte, n)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

// vaultAuthed reports whether the request carries a valid unlocked session.
func vaultAuthed(r *http.Request) bool {
	_, ok := vaultKeyForRequest(r)
	return ok
}

// vaultRequestKey 校验解锁会话并返回主密钥;失败时已写好 401 响应。
func (s *Server) vaultRequestKey(w http.ResponseWriter, r *http.Request) ([]byte, bool) {
	vmk, ok := vaultKeyForRequest(r)
	if !ok {
		writeErr(w, 401, "保险箱未解锁")
		return nil, false
	}
	return vmk, true
}

// vaultAbs 把"相对保险箱根的路径"解析成安全的绝对路径(防穿越)。
// 多根之后逻辑路径可能带 "lib:<库ID>/" 前缀,解析见 vaultResolve。
func (s *Server) vaultAbs(rel string) (string, error) {
	abs, _, err := s.vaultResolve(rel)
	return abs, err
}

func joinRel(dir, name string) string {
	dir = strings.Trim(dir, "/")
	if dir == "" {
		return name
	}
	return dir + "/" + name
}

// handleVaultStatus GET /api/vault/status
func (s *Server) handleVaultStatus(w http.ResponseWriter, r *http.Request) {
	vc, err := s.readVaultCfg()
	if err != nil {
		writeErr(w, 500, "读取保险箱配置失败")
		return
	}
	resp := map[string]any{
		"exists":   vc != nil,
		"unlocked": vaultAuthed(r),
	}
	// 把当前令牌的剩余有效期告诉前端,让它能在本地判断过期,
	// 不必等下一次 401 才发现会话已失效。
	if tok := vaultToken(r); tok != "" {
		if exp, ok := vaultSessionExpiry(tok); ok {
			resp["expires"] = exp
		}
	}
	writeJSON(w, 200, resp)
}

// handleVaultSetup POST /api/vault/setup {password}
func (s *Server) handleVaultSetup(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Password string `json:"password"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if len(strings.TrimSpace(req.Password)) < 4 {
		writeErr(w, 400, "密码至少 4 位")
		return
	}
	if vc, _ := s.readVaultCfg(); vc != nil {
		writeErr(w, 409, "保险箱已存在,请使用「修改密码」")
		return
	}
	// 首次创建:把保险箱目录固定到存储库里(默认第一个可写库的 .linNasVault)
	// P0-2:写 cfg.VaultDir + vaultRoot + SaveConfig 整段持 cfgMu 写锁。
	s.cfgMu.Lock()
	if strings.TrimSpace(s.cfg.VaultDir) == "" {
		s.cfg.VaultDir = s.defaultVaultDir()
	}
	// 无论是否首次创建,都让运行期缓存跟上配置:否则改了 VaultDir 后写入仍落旧目录。
	s.vaultRoot = s.cfg.VaultDir
	if err := s.cfg.SaveConfig(); err != nil {
		s.cfgMu.Unlock()
		writeErr(w, 500, "保存配置失败: "+err.Error())
		return
	}
	s.cfgMu.Unlock()
	_ = os.MkdirAll(s.vaultDir(), 0o755)
	// 目录里已经有旧版加密数据时,优先接管旧密钥,而不是新建一把解不开它们的密钥。
	if _, ok := s.adoptLegacyVaultKey(req.Password); ok {
		_ = hideVaultPath(s.vaultDir())
		writeJSON(w, 200, map[string]any{"ok": true, "adopted": true})
		return
	}
	vc, err := newVaultConfig(req.Password)
	if err != nil {
		writeErr(w, 500, "生成保险箱密钥失败: "+err.Error())
		return
	}
	if err := s.writeVaultCfg(vc); err != nil {
		writeErr(w, 500, "保存失败: "+err.Error())
		return
	}
	_ = hideVaultPath(s.vaultDir())
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// handleVaultChangePassword POST /api/vault/password {oldPassword,newPassword}
// 信封加密:只重新包裹主密钥 VMK,不重写任何 .lvault 文件。
func (s *Server) handleVaultChangePassword(w http.ResponseWriter, r *http.Request) {
	var req struct {
		OldPassword string `json:"oldPassword"`
		NewPassword string `json:"newPassword"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	vc, err := s.readVaultCfg()
	if err != nil || vc == nil {
		writeErr(w, 404, "保险箱尚未创建")
		return
	}
	if len(strings.TrimSpace(req.NewPassword)) < 4 {
		writeErr(w, 400, "新密码至少 4 位")
		return
	}
	vmk, _, uerr := vc.unlockVaultKey(req.OldPassword)
	if uerr != nil {
		if errors.Is(uerr, errVaultPassword) {
			writeErr(w, 403, "原密码不正确")
			return
		}
		writeErr(w, 500, "保险箱密钥不可用")
		return
	}
	defer zeroKeyBytes(vmk)
	next, cerr := newVaultConfigFor(vmk, req.NewPassword)
	if cerr != nil {
		writeErr(w, 500, "生成新密钥失败")
		return
	}
	if err := s.writeVaultCfg(next); err != nil {
		writeErr(w, 500, "保存失败")
		return
	}
	clearVaultSessions() // 改密码后所有会话失效,需要用新密码重新解锁
	resetVaultThumbCache()
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// handleVaultUnlock POST /api/vault/unlock {password} -> {token,expires}
func (s *Server) handleVaultUnlock(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Password string `json:"password"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	vc, err := s.readVaultCfg()
	if err != nil {
		writeErr(w, 500, "读取保险箱配置失败")
		return
	}
	var vmk []byte
	var next *vaultConfig
	var uerr error
	if vc != nil {
		vmk, next, uerr = vc.unlockVaultKey(req.Password)
	}
	// 没有配置 / 口令对不上 / 当前密钥解不开保险箱里的旧容器时,
	// 尝试接管旧版安装留下的 vault.json(旧数据用原口令即可无缝打开)。
	if vc == nil || uerr != nil || !s.vaultKeyOpensAnyRoot(vmk) {
		if vmk != nil {
			zeroKeyBytes(vmk)
			vmk, next, uerr = nil, nil, nil
		}
		if adopted, ok := s.adoptLegacyVaultKey(req.Password); ok {
			vc = adopted
			vmk, next, uerr = vc.unlockVaultKey(req.Password)
		}
	}
	if vc == nil {
		writeErr(w, 404, "保险箱尚未创建")
		return
	}
	if uerr != nil {
		if errors.Is(uerr, errVaultPassword) {
			s.vaultAudit(r, "unlock", "fail", "密码不正确")
			writeErr(w, 403, "密码不正确")
			return
		}
		writeErr(w, 500, "保险箱密钥配置损坏")
		return
	}
	defer zeroKeyBytes(vmk)
	if !s.vaultKeyOpensAnyRoot(vmk) {
		writeErr(w, 409, "保险箱里有来自旧版 LinNAS 的加密数据,当前口令解不开:请改用旧版保险箱口令,或把旧数据目录里的 vault.json 复制到本机数据目录后重试")
		return
	}
	if next != nil {
		// v1 旧配置:换成随机 VMK 并清除明文派生值。
		if err := s.writeVaultCfg(next); err != nil {
			writeErr(w, 500, "升级保险箱密钥配置失败: "+err.Error())
			return
		}
	}
	tok := randHex(24)
	exp := time.Now().Add(vaultSessionTTL).Unix()
	setVaultSessionFor(tok, exp, vmk, vaultOwnerKey(r))
	s.vaultAudit(r, "unlock", "ok", "")
	_ = hideVaultPath(s.vaultDir())
	// 解锁后立刻唤醒后台队列(导入/导出续跑)与自动加密。
	if s.vaultTasks != nil {
		s.vaultTasks.notify()
	}
	s.kickVaultAutoEncrypt()
	writeJSON(w, 200, map[string]any{"token": tok, "expires": exp})
}

// handleVaultLock POST /api/vault/lock {token}
func (s *Server) handleVaultLock(w http.ResponseWriter, r *http.Request) {
	tok := vaultToken(r)
	if tok == "" {
		var req struct {
			Token string `json:"token"`
		}
		_ = readJSON(r, &req)
		tok = req.Token
	}
	dropVaultSession(tok)
	resetVaultThumbCache() // 锁定后不再保留解密缩略图
	// 锁定后立即撤销该登录态的转码临时明文与导出任务,避免旧的 /api/temp 地址
	// 在 TTL 内仍能读到已锁定保险箱的解密内容。
	transcodeTemps.purgeOwner(transcodeTempOwner(r))
	s.vaultAudit(r, "lock", "ok", "")
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// vaultEntry describes one item in the vault.
type vaultEntry struct {
	Name      string `json:"name"`
	Path      string `json:"path"` // 相对保险箱根的路径(/分隔),显示名不含 .lvault
	Size      int64  `json:"size"`
	ModTime   int64  `json:"modTime"`
	IsDir     bool   `json:"isDir"`
	Encrypted bool   `json:"encrypted,omitempty"` // false = 旧明文文件(未迁移)
	// Lib/LibName:多根之后该条目属于哪个存储库的保险箱;主根为空。
	Lib     string `json:"lib,omitempty"`
	LibName string `json:"libName,omitempty"`
}

// listVaultDir 列出保险箱单层目录,返回相对根的显示路径。
// 供 /api/vault/ls 与 /api/vault/flat 共用,保证两条入口的显示名/封面过滤口径一致。
// 封面专用文件夹返回 os.ErrNotExist,调用方据此回 404。
func (s *Server) listVaultDir(mk []byte, rel, user string) ([]vaultEntry, error) {
	if isVaultCoversPath(rel) {
		return nil, os.ErrNotExist
	}
	if rel == "" {
		// 根层:把所有存储库的保险箱汇总成一个列表。
		out := make([]vaultEntry, 0, 16)
		for _, root := range s.vaultRoots() {
			prefix := ""
			if root.ID != "" {
				prefix = vaultLibRelPrefix + root.ID
			}
			ents, err := s.listVaultDirAt(mk, root, prefix, user)
			if err != nil {
				continue // 某个库的保险箱还没建 / 暂时读不到,不影响其他库
			}
			out = append(out, ents...)
		}
		sortVaultEntries(out)
		return out, nil
	}
	abs, root, err := s.vaultResolve(rel)
	if err != nil {
		return nil, errBadPath
	}
	_ = abs
	out, err := s.listVaultDirAt(mk, root, strings.TrimSuffix(rel, "/"), user)
	if err != nil {
		return nil, err
	}
	return out, nil
}

func sortVaultEntries(out []vaultEntry) {
	sort.Slice(out, func(i, j int) bool {
		if out[i].IsDir != out[j].IsDir {
			return out[i].IsDir
		}
		li, lj := strings.ToLower(out[i].Name), strings.ToLower(out[j].Name)
		if li != lj {
			return li < lj
		}
		return out[i].Lib < out[j].Lib
	})
}

// listVaultDirAt 列出某个根下的一层目录;logicalDir 是该目录的逻辑路径
// ("" 或 "lib:<库ID>/sub"),用来生成条目的 Path。
func (s *Server) listVaultDirAt(mk []byte, root vaultRoot, logicalDir, user string) ([]vaultEntry, error) {
	dirAbs := root.Dir
	if inner := strings.TrimPrefix(logicalDir, vaultLibRelPrefix+root.ID); strings.TrimPrefix(inner, "/") != "" {
		clean := strings.TrimPrefix(path.Clean("/"+strings.TrimPrefix(inner, "/")), "/")
		dirAbs = filepath.Join(root.Dir, filepath.FromSlash(clean))
	}
	if !withinRoot(root.Dir, dirAbs) {
		return nil, errBadPath
	}
	ents, err := os.ReadDir(dirAbs)
	if err != nil {
		return nil, err
	}
	type listed struct {
		entry vaultEntry
		raw   string
		enc   bool
	}
	// 被系列用作封面的文件不在文件列表里显示:封面是「系列的配图」,不该混进
	// 用户的文件清单(旧版「从电脑选」上传的封面还留在保险箱目录里)。
	coverPaths := map[string]bool{}
	if s.vaultSeries != nil {
		for _, sr := range s.vaultSeries.list(user) {
			if strings.HasPrefix(sr.Cover, vaultSeriesCoverVaultPrefix) {
				coverPaths[strings.TrimPrefix(sr.Cover, vaultSeriesCoverVaultPrefix)] = true
			}
		}
	}
	items := make([]listed, 0, len(ents))
	displayCount := map[string]int{}
	for _, e := range ents {
		// 跳过导入/加密过程中的半成品临时文件。
		low := strings.ToLower(e.Name())
		if strings.HasSuffix(low, ".part") || strings.HasSuffix(low, ".tmp") {
			continue
		}
		// 系列封面专用文件夹只在主根根目录,不对用户展示(封面本身仍可按路径读取)。
		if root.ID == "" && logicalDir == "" && e.IsDir() && isVaultCoversPath(e.Name()) {
			continue
		}
		info, ierr := e.Info()
		if ierr != nil {
			continue
		}
		it := listed{raw: e.Name()}
		if e.IsDir() {
			it.entry = vaultEntry{Name: e.Name(), ModTime: info.ModTime().Unix(), IsDir: true}
		} else {
			full := filepath.Join(dirAbs, e.Name())
			display, size, encrypted := vaultEntryInfo(mk, full, e.Name(), info)
			it.enc = encrypted
			it.entry = vaultEntry{Name: display, Size: size, ModTime: info.ModTime().Unix(), Encrypted: encrypted}
		}
		if !it.entry.IsDir && coverPaths[joinRel(logicalDir, it.entry.Name)] {
			continue
		}
		displayCount[it.entry.Name]++
		items = append(items, it)
	}
	out := make([]vaultEntry, 0, len(items))
	for _, it := range items {
		display := it.entry.Name
		// 极端情况:显示名与其他条目撞车(旧明文 x 与容器并存)。
		// 此时加密项退回磁盘名,保证列表里的路径仍能定位到文件。
		if it.enc && displayCount[display] > 1 {
			display = it.raw
		}
		it.entry.Name = display
		it.entry.Path = joinRel(logicalDir, display)
		it.entry.Lib = root.ID
		it.entry.LibName = root.Name
		out = append(out, it.entry)
	}
	sortVaultEntries(out)
	return out, nil
}

// handleVaultList GET /api/vault/ls?vt=&path=
// 文件大小取容器头里的明文长度;v2 容器从 header 解出显示名(磁盘名是 token)。
func (s *Server) handleVaultList(w http.ResponseWriter, r *http.Request) {
	mk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(mk)
	out, err := s.listVaultDir(mk, r.URL.Query().Get("path"), currentUserName(r))
	if err == os.ErrNotExist {
		writeErr(w, 404, "文件不存在")
		return
	}
	if err != nil {
		if err == errBadPath {
			writeErr(w, 400, "路径无效")
			return
		}
		writeErr(w, 500, "读取失败: "+err.Error())
		return
	}
	writeJSON(w, 200, out)
}

// handleVaultMkdir POST /api/vault/mkdir {path}  在保险箱内新建文件夹
func (s *Server) handleVaultMkdir(w http.ResponseWriter, r *http.Request) {
	if !vaultAuthed(r) {
		writeErr(w, 401, "保险箱未解锁")
		return
	}
	var req struct {
		Path string `json:"path"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	abs, err := s.vaultAbs(req.Path)
	if err != nil || s.isVaultRootAbs(abs) {
		writeErr(w, 400, "路径无效")
		return
	}
	if werr := s.vaultWritable(abs); werr != nil {
		writeErr(w, 403, werr.Error())
		return
	}
	if err := os.MkdirAll(abs, 0o755); err != nil {
		writeErr(w, 500, "创建失败: "+err.Error())
		return
	}
	_ = hideVaultPath(abs)
	writeJSON(w, 200, map[string]string{"path": req.Path})
}

// handleVaultUpload POST /api/vault/upload?name=&path=&vt=  (原始字节流;path=目标文件夹)
// 明文字节流按 64KB 分块加密,落盘为 <name>.lvault。
func (s *Server) handleVaultUpload(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	name := strings.TrimSpace(r.URL.Query().Get("name"))
	if !SafeName(name) {
		writeErr(w, 400, "文件名不合法")
		return
	}
	relDir := r.URL.Query().Get("path")
	dirAbs, err := s.vaultAbs(relDir)
	if err != nil {
		writeErr(w, 400, "路径无效")
		return
	}
	if werr := s.vaultWritable(dirAbs); werr != nil {
		writeErr(w, 403, werr.Error())
		return
	}
	// ?purpose=cover:系列封面统一写进保险箱根目录的隐藏文件夹,不混进用户文件里。
	if r.URL.Query().Get("purpose") == "cover" {
		dirAbs, err = s.ensureVaultCoversDir()
		if err != nil {
			writeErr(w, 500, "创建封面目录失败")
			return
		}
		relDir = vaultCoversDir
		name = vaultCoverFileName(name)
	}
	if err := os.MkdirAll(dirAbs, 0o755); err != nil {
		writeErr(w, 500, "创建目录失败")
		return
	}
	display, dst, release := s.reserveVaultDisplay(dirAbs, vmk, name)
	defer release()
	n, cerr := writeEncryptedStreamNamed(dst, r.Body, vmk, display)
	if cerr != nil {
		_ = os.Remove(dst)
		writeErr(w, 500, "加密写入失败: "+cerr.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"name": display, "path": joinRel(relDir, display), "size": n})
}

// handleVaultRaw GET /api/vault/raw?path=&vt=  支持 Range(视频可拖动)
func (s *Server) handleVaultRaw(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	rel := r.URL.Query().Get("path")
	if rel == "" {
		rel = r.URL.Query().Get("name") // 兼容旧参数
	}
	abs, encrypted, disp, err := s.vaultLookup(rel, vmk)
	if err != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	info, ierr := os.Stat(abs)
	if ierr != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	if r.URL.Query().Get("dl") != "" {
		w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+urlPathEscape(disp))
	}
	w.Header().Set("Accept-Ranges", "bytes")
	if encrypted {
		ef, oerr := openEncryptedFile(abs, vmk)
		if oerr != nil {
			writeErr(w, 500, "解密失败: "+oerr.Error())
			return
		}
		defer ef.Close()
		http.ServeContent(w, r, disp, info.ModTime(), ef)
		return
	}
	// 兼容旧明文文件(M3 迁移前):直接按文件流读取。
	f, oerr := os.Open(abs)
	if oerr != nil {
		writeErr(w, 500, "打开失败")
		return
	}
	defer f.Close()
	http.ServeContent(w, r, disp, info.ModTime(), f)
}

// handleVaultDelete POST /api/vault/delete {paths:[], names:[]}
func (s *Server) handleVaultDelete(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	var req struct {
		Path  string   `json:"path"`
		Paths []string `json:"paths"`
		Names []string `json:"names"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	list := append(append([]string{}, req.Paths...), req.Names...)
	if req.Path != "" {
		list = append(list, req.Path)
	}
	count := 0
	for _, rel := range list {
		abs, _, _, err := s.vaultLookup(rel, vmk)
		if err != nil || s.isVaultRootAbs(abs) {
			// 绝不能整体删除任何一根(含二级根):lib:<id> 一条请求就会清空整库加密文件。
			continue
		}
		if werr := s.vaultWritable(abs); werr != nil {
			continue
		}
		if err := os.RemoveAll(abs); err == nil {
			purgeVaultThumbFor(abs)
			count++
		}
	}
	if count > 0 {
		invalidateVaultDupScan()
		invalidateVaultIntegrityScan()
	}
	writeJSON(w, 200, map[string]any{"ok": true, "count": count})
}

// handleVaultImport POST /api/vault/import {vpaths:[], dest, async}
// 把存储库里的文件/文件夹加密移入保险箱指定子目录(源文件随后删除)。
// 只导入所选条目本身,不再带入它在存储库里的父目录链。
// async=true 时立即返回 taskId,由后台队列搬运(先落明文再自动加密),进度可查询/续跑。
func (s *Server) handleVaultImport(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	var req struct {
		VPaths []string `json:"vpaths"`
		Dest   string   `json:"dest"` // 相对保险箱的目标文件夹(""=根)
		Async  bool     `json:"async"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if len(req.VPaths) == 0 {
		writeErr(w, 400, "没有选择要导入的文件")
		return
	}
	// Dest 为空 = 每个条目落回它来源存储库自己的保险箱根(多根模式)。
	fixedDest := ""
	if req.Dest != "" {
		abs, derr := s.vaultAbs(req.Dest)
		if derr != nil {
			writeErr(w, 400, "目标文件夹无效")
			return
		}
		if werr := s.vaultWritable(abs); werr != nil {
			writeErr(w, 403, werr.Error())
			return
		}
		if err := os.MkdirAll(abs, 0o755); err != nil {
			writeErr(w, 500, "创建目录失败")
			return
		}
		fixedDest = abs
	}
	if req.Async && s.vaultTasks != nil {
		t := s.enqueueVaultImport(req.VPaths, req.Dest)
		s.vaultTasks.add(t)
		s.vaultTasks.start(s)
		writeJSON(w, 200, map[string]any{"ok": true, "async": true, "taskId": t.ID, "count": len(t.Items)})
		return
	}
	count := 0
	errs := []string{}
	var indexChanges []IndexChange
	removedDirs := map[string]struct{}{}
	existing := s.vaultExistingMap("", vmk)
	for _, vp := range req.VPaths {
		lib, abs, sstatus, smsg := s.resolveWritable(vp)
		if sstatus != 0 {
			errs = append(errs, smsg)
			continue
		}
		// 只读存储库不允许被移出(导入等价于删除源文件),与导出时的只读校验保持一致
		if lib.ReadOnly {
			errs = append(errs, "源存储库为只读: "+lib.Name)
			continue
		}
		itemDest := fixedDest
		if itemDest == "" {
			root, rok := s.vaultRootForLibPath(lib.Path)
			if !rok {
				errs = append(errs, "该存储库未启用保险箱: "+lib.Name)
				continue
			}
			if err := os.MkdirAll(root.Dir, 0o755); err != nil {
				errs = append(errs, "创建目录失败: "+err.Error())
				continue
			}
			itemDest = root.Dir
		}
		// 同名同大小视为已存在(与后台导入任务口径一致);同名不同大小是合法新文件,照常导入。
		importedFile := false
		var importedSize int64
		if info, serr := os.Stat(abs); serr == nil && !info.IsDir() {
			importedFile = true
			importedSize = info.Size()
			if vaultIsDuplicate(existing, info.Name(), info.Size()) {
				errs = append(errs, info.Name()+": 已存在,跳过")
				continue
			}
		}
		// 只导入所选条目本身:文件直接进目标目录,文件夹保留自己的名字。
		if _, err := s.vaultImportOne(vmk, abs, itemDest); err != nil {
			errs = append(errs, "导入失败: "+err.Error())
			continue
		}
		// 同一批里再出现同名同大小的条目时也按已存在处理,避免重复导入。
		if importedFile {
			name := vaultBaseDisplay(filepath.Base(vp))
			existing[name] = append(existing[name], importedSize)
		}
		indexChanges = append(indexChanges, IndexChange{Remove: vp})
		removedDirs[filepath.Dir(abs)] = struct{}{}
		count++
	}
	if len(removedDirs) > 0 {
		dirs := make([]string, 0, len(removedDirs))
		for d := range removedDirs {
			dirs = append(dirs, d)
		}
		invalidateDirCache(dirs...)
	}
	s.indexUpdate(indexChanges...)
	for _, dir := range s.vaultDirsAll() {
		s.hideVaultTree(dir)
	}
	writeJSON(w, 200, map[string]any{"ok": len(errs) == 0, "count": count, "errors": errs})
}

// handleVaultExport POST /api/vault/export {paths:[], names:[], dest, async}
// 从保险箱解密移出到存储库(旧的明文文件原样搬出)。
// async=true 时立即返回 taskId,由后台队列搬运并报告进度。
func (s *Server) handleVaultExport(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	var req struct {
		Paths []string `json:"paths"`
		Names []string `json:"names"`
		Dest  string   `json:"dest"`
		Async bool     `json:"async"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	lib, destAbs, status, msg := s.resolveWritable(req.Dest)
	if status != 0 {
		writeErr(w, 400, "目标目录无效: "+msg)
		return
	}
	if lib.ReadOnly {
		writeErr(w, 403, "目标存储库为只读")
		return
	}
	if info, err := os.Stat(destAbs); err != nil || !info.IsDir() {
		writeErr(w, 404, "目标目录不存在")
		return
	}
	list := append(append([]string{}, req.Paths...), req.Names...)
	if len(list) == 0 {
		writeErr(w, 400, "没有选择要导出的条目")
		return
	}
	if req.Async && s.vaultTasks != nil {
		t := s.enqueueVaultExport(list, req.Dest, vmk)
		s.vaultTasks.add(t)
		s.vaultTasks.start(s)
		writeJSON(w, 200, map[string]any{"ok": true, "async": true, "taskId": t.ID, "count": len(t.Items)})
		return
	}
	count := 0
	errs := []string{}
	var indexChanges []IndexChange
	for _, rel := range list {
		src, _, _, err := s.vaultLookup(rel, vmk)
		if err != nil || filepath.Clean(src) == filepath.Clean(s.vaultDir()) {
			continue
		}
		if _, serr := os.Stat(src); serr != nil {
			errs = append(errs, "不存在: "+rel)
			continue
		}
		dst, xerr := s.vaultExportOne(vmk, src, destAbs)
		if xerr != nil {
			errs = append(errs, "导出失败: "+xerr.Error())
			continue
		}
		indexChanges = append(indexChanges, IndexChange{Add: VirtualPath(lib, dst)})
		count++
	}
	if count > 0 {
		invalidateDirCache(destAbs)
	}
	s.indexUpdate(indexChanges...)
	writeJSON(w, 200, map[string]any{"ok": len(errs) == 0, "count": count, "errors": errs})
}
