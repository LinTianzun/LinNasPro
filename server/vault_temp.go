package main

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  保险箱视频转码桥:/api/vault/temp + /api/temp?sid=<会话>
//
//  /api/vault/raw 只发解密后的原生字节,浏览器 / ExoPlayer 解不了的容器
//  (HEVC、AVI、WMV、RMVB、盘点多帧 MKV …)在保险箱里必然播不出来;普通文件
//  却有 /api/stream 的自动转码。转码器需要一条真实的文件路径,所以这里在
//  「保险箱已解锁」的前提下,把单个文件解密导出到临时目录,再发一个一次性
//  地址给客户端交给 /api/stream?force=1。
//
//  安全约束:
//   - 导出必须带有效的保险箱会话(vaultRequestKey)+ 登录令牌,过期即拒绝;
//   - 临时目录 0700、文件 0600,落盘前对路径打隐藏属性,后台定期清理;
//   - 临时地址绑定登录令牌(只有发起导出的人能用),且每次读取都检查过期,
//     不会被转发给别的账号使用;
//   - 删除时先按 0 覆盖长度再删,降低删除后残留在磁盘上的明文;
//   - 导出大小有上限(transcodeTempMaxBytes),避免误点导出超大原盘;
//   - 服务端关闭时立即清空整个临时目录。
// ============================================================

const (
	transcodeTempMaxBytes = int64(16) << 30 // 16 GiB
	transcodeTempTTL      = 2 * time.Hour
	transcodeTempMaxLive  = 8 // 同时存在的导出上限,防止被大量点播撑爆磁盘
)

// transcodeTempEntry 描述一个已导出的临时文件。
type transcodeTempEntry struct {
	path      string
	size      int64
	owner     string // 发起导出的登录令牌:只有同一登录态能读
	expiresAt time.Time
	// key 是 (owner, 保险箱相对路径) 的指纹:同一文件重复导出直接复用已有 sid,
	// 不再重复解密落盘,也避免重试/兜底路径吃掉临时区名额。
	key string
}

// transcodeTempStore 是保险箱视频转码桥的临时文件登记表(进程内,重启即清空)。
type transcodeTempStore struct {
	mu      sync.Mutex
	dir     string
	entries map[string]*transcodeTempEntry
	looping bool
}

var transcodeTemps = &transcodeTempStore{entries: map[string]*transcodeTempEntry{}}

// setDir 指定临时目录并启动后台清理(目录为空则不启用,导出返回 501)。
func (t *transcodeTempStore) setDir(dir string) {
	t.mu.Lock()
	t.dir = dir
	start := !t.looping && dir != ""
	t.looping = t.looping || dir != ""
	t.mu.Unlock()
	if !start {
		return
	}
	go t.sweepLoop()
}

func (t *transcodeTempStore) sweepLoop() {
	ticker := time.NewTicker(5 * time.Minute)
	defer ticker.Stop()
	for range ticker.C {
		t.sweep()
	}
}

// sweep 删除已过期或已被外部删除的登记项,并做异常占用收尾:
//   - 超时排队 / 运行卡死的后台任务标记失败并取消;
//   - 未提交(0 字节)且超过孤儿时限的保留条目释放;
//   - 临时目录里未登记且超时的残片文件擦除。
func (t *transcodeTempStore) sweep() {
	now := time.Now()
	var stale []string
	t.mu.Lock()
	for tok, e := range t.entries {
		if now.After(e.expiresAt) {
			stale = append(stale, tok)
			continue
		}
		if _, err := os.Lstat(e.path); err != nil {
			stale = append(stale, tok)
			continue
		}
		if e.size == 0 && now.Sub(e.expiresAt.Add(-transcodeTempTTL)) > vaultTempOrphanMaxAge {
			stale = append(stale, tok)
		}
	}
	t.mu.Unlock()
	for _, tok := range stale {
		t.release(tok)
	}
	cancels, toks := vaultTempJobs.sweepStale(now)
	for _, c := range cancels {
		c()
	}
	for _, tok := range toks {
		t.release(tok)
	}
	vaultTempJobs.prune(now)
	t.sweepOrphans(now)
}

// sweepOrphans 删除临时目录里没有对应登记项、且超过孤儿时限的残留文件。
// 活跃任务在 entries 中登记,不会被误删。
func (t *transcodeTempStore) sweepOrphans(now time.Time) (removed int) {
	t.mu.Lock()
	dir := t.dir
	registered := make(map[string]bool, len(t.entries))
	for _, e := range t.entries {
		registered[e.path] = true
	}
	t.mu.Unlock()
	if dir == "" {
		return 0
	}
	ents, err := os.ReadDir(dir)
	if err != nil {
		return 0
	}
	for _, de := range ents {
		if de.IsDir() {
			continue
		}
		p := filepath.Join(dir, de.Name())
		if registered[p] {
			continue
		}
		info, ierr := de.Info()
		if ierr != nil || now.Sub(info.ModTime()) < vaultTempOrphanMaxAge {
			continue
		}
		if f, oerr := os.OpenFile(p, os.O_RDWR, 0o600); oerr == nil {
			_ = f.Truncate(0)
			_ = f.Close()
		}
		if os.Remove(p) == nil {
			removed++
		}
	}
	return removed
}

// reserve 为一个新导出登记一个会话令牌;超出并发上限时返回 "" 与 http.StatusServiceUnavailable。
// 同一 owner 已在用满名额时先淘汰自己最早的一条(连看多集不会卡在第 9 集)。
func (t *transcodeTempStore) reserve(owner string, ttl time.Duration) (string, int) {
	t.mu.Lock()
	if t.dir == "" {
		t.mu.Unlock()
		return "", http.StatusNotImplemented
	}
	now := time.Now()
	for tok, e := range t.entries {
		if now.After(e.expiresAt) {
			delete(t.entries, tok)
		}
	}
	var evictedPath string
	if len(t.entries) >= transcodeTempMaxLive {
		oldestTok, oldestAt := "", time.Time{}
		for tok, e := range t.entries {
			if e.owner == owner && (oldestTok == "" || e.expiresAt.Before(oldestAt)) {
				oldestTok, oldestAt = tok, e.expiresAt
			}
		}
		if oldestTok != "" {
			evictedPath = t.entries[oldestTok].path
			delete(t.entries, oldestTok)
		}
	}
	if len(t.entries) >= transcodeTempMaxLive {
		t.mu.Unlock()
		return "", http.StatusServiceUnavailable
	}
	raw := make([]byte, 24)
	if _, err := rand.Read(raw); err != nil {
		t.mu.Unlock()
		return "", http.StatusInternalServerError
	}
	tok := base64.RawURLEncoding.EncodeToString(raw)
	t.entries[tok] = &transcodeTempEntry{
		path:      t.dir + string(os.PathSeparator) + tok + ".media",
		owner:     owner,
		expiresAt: now.Add(ttl),
	}
	t.mu.Unlock()
	// 淘汰旧导出时擦除明文残片(与 release 一致:先截断再删)。
	if evictedPath != "" {
		if f, err := os.OpenFile(evictedPath, os.O_RDWR, 0o600); err == nil {
			_ = f.Truncate(0)
			_ = f.Close()
		}
		_ = os.Remove(evictedPath)
	}
	return tok, 0
}

// findKey 找同一 owner 已导出的同路径条目,返回其会话令牌(进程内复用)。
func (t *transcodeTempStore) findKey(owner, key string) (string, bool) {
	if key == "" {
		return "", false
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	now := time.Now()
	for tok, e := range t.entries {
		if now.After(e.expiresAt) || e.owner != owner || e.key != key || e.size <= 0 {
			continue
		}
		return tok, true
	}
	return "", false
}

// setKey 给刚登记的条目补上 (owner, 路径) 指纹,供 findKey 复用判断。
func (t *transcodeTempStore) setKey(tok, key string) {
	t.mu.Lock()
	if e, ok := t.entries[tok]; ok {
		e.key = key
	}
	t.mu.Unlock()
}

// tempStreamSource 解析「vpath=/api/temp?sid=<token>」形态的临时导读地址。
// 只认 owner 匹配、未过期且已 commit 的条目;返回 false 表示不是该形态。
// 调用方用 ok 区分「不是临时地址」与「是临时地址但无效」:先判断 isTempVPath。
func (t *transcodeTempStore) tempStreamSource(vp, owner string) (transcodeTempEntry, bool) {
	if !isTempVPath(vp) {
		return transcodeTempEntry{}, false
	}
	sid := strings.TrimPrefix(vp, "/api/temp?sid=")
	if sid == "" || strings.ContainsAny(sid, "/\\?&#") {
		return transcodeTempEntry{}, false
	}
	return t.lookup(sid, owner)
}

// isTempVPath 判断 vpath 是否走保险箱转码桥的临时地址形态。
func isTempVPath(vp string) bool {
	return strings.HasPrefix(vp, "/api/temp?sid=")
}

// commit 在文件写完后登记大小;大小超限时删除并返回错误。
func (t *transcodeTempStore) commit(tok string, size int64) bool {
	t.mu.Lock()
	defer t.mu.Unlock()
	e, ok := t.entries[tok]
	if !ok {
		return false
	}
	if size > transcodeTempMaxBytes {
		delete(t.entries, tok)
		_ = os.Remove(e.path)
		return false
	}
	e.size = size
	return true
}

// lookup 返回登记项副本;不存在 / 已过期 / 归属不符都返回 false。
func (t *transcodeTempStore) lookup(tok, owner string) (transcodeTempEntry, bool) {
	t.mu.Lock()
	e, ok := t.entries[tok]
	t.mu.Unlock()
	if !ok {
		return transcodeTempEntry{}, false
	}
	if time.Now().After(e.expiresAt) {
		t.release(tok)
		return transcodeTempEntry{}, false
	}
	if e.owner != owner {
		return transcodeTempEntry{}, false
	}
	return *e, true
}

// release 注销并删除临时文件(先覆盖长度再删,减少明文残留)。
func (t *transcodeTempStore) release(tok string) {
	t.mu.Lock()
	e, ok := t.entries[tok]
	delete(t.entries, tok)
	t.mu.Unlock()
	if !ok {
		return
	}
	if f, err := os.OpenFile(e.path, os.O_RDWR, 0o600); err == nil {
		_ = f.Truncate(0)
		_ = f.Close()
	}
	_ = os.Remove(e.path)
}

// purgeOwner 取消该登录态的导出任务并删除它的临时明文(锁定保险箱时调用)。
// 只清理自己的条目,不影响其他已解锁账号正在进行的转码播放。
func (t *transcodeTempStore) purgeOwner(owner string) {
	vaultTempJobs.cancelOwner(owner)
	var paths []string
	t.mu.Lock()
	for tok, e := range t.entries {
		if e.owner == owner {
			paths = append(paths, e.path)
			delete(t.entries, tok)
		}
	}
	t.mu.Unlock()
	for _, p := range paths {
		if f, err := os.OpenFile(p, os.O_RDWR, 0o600); err == nil {
			_ = f.Truncate(0)
			_ = f.Close()
		}
		_ = os.Remove(p)
	}
}

// purgeAll 删除所有登记项与目录里未登记的残片(启动 / 关机时调用)。
func (t *transcodeTempStore) purgeAll() {
	// 先取消所有后台导出任务,避免关机 / 测试清理后协程还在往临时目录写明文。
	vaultTempJobs.cancelAll()
	var paths []string
	t.mu.Lock()
	for _, e := range t.entries {
		paths = append(paths, e.path)
	}
	t.entries = map[string]*transcodeTempEntry{}
	dir := t.dir
	t.mu.Unlock()
	for _, p := range paths {
		_ = os.Remove(p)
	}
	if dir != "" {
		if ents, err := os.ReadDir(dir); err == nil {
			for _, de := range ents {
				_ = os.Remove(dir + string(os.PathSeparator) + de.Name())
			}
		}
	}
}

// transcodeTempOwner 是临时文件的归属键:优先登录令牌,其次客户端地址。
// 单用户免登录模式下没有令牌,用 "anon" —— 此时权限模型本来就是「同一台机器上的任何人」。
func transcodeTempOwner(r *http.Request) string {
	for _, tok := range []string{r.Header.Get("X-Token"), r.URL.Query().Get("token")} {
		if strings.TrimSpace(tok) != "" {
			return "t:" + strings.TrimSpace(tok)
		}
	}
	return "anon"
}

// handleVaultTemp POST|GET /api/vault/temp?vt=&path=
// 把保险箱里的单个文件解密导出为一次性地址,返回 {"url":"/api/temp?sid=<token>"}。
func (s *Server) handleVaultTemp(w http.ResponseWriter, r *http.Request) {
	vmk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(vmk)
	path := r.URL.Query().Get("path")
	if path == "" {
		path = r.FormValue("path")
	}
	abs, encrypted, _, err := s.vaultLookup(path, vmk)
	if err != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	st, serr := os.Stat(abs)
	if serr != nil || st.IsDir() {
		writeErr(w, 400, "只能导出文件")
		return
	}
	if st.Size() <= 0 {
		writeErr(w, 400, "文件为空,无需转码")
		return
	}
	if st.Size() > transcodeTempMaxBytes {
		writeErr(w, 413, "文件过大,不提供转码导出")
		return
	}
	owner := transcodeTempOwner(r)
	// 创建限流:同一登录态每分钟最多发起 vaultTempStartMaxPerMin 次导出,
	// 超限回 429 + Retry-After,避免脚本/异常客户端把磁盘和 CPU 打满。
	if ok, retry := vaultTempStartLimiter.allow(owner, vaultTempStartMaxPerMin); !ok {
		sec := int(retry.Seconds() + 0.999)
		if sec < 1 {
			sec = 1
		}
		w.Header().Set("Retry-After", strconv.Itoa(sec))
		s.addAudit(r, "vault.temp.export", http.StatusTooManyRequests, "rate-limited")
		writeErr(w, 429, "导出请求过于频繁,请稍后再试")
		return
	}
	// 缓存键必须带上解析后的磁盘路径与文件大小/mtime:用户删除后重新上传同名文件、
// 或覆盖了内容时,不能继续复用之前导出的旧明文(否则会播到已删除的旧内容)。
	key := fmt.Sprintf("%s\x00%s\x00%s\x00%d\x00%d", owner, path, abs, st.Size(), st.ModTime().UnixNano())
	// 异步模式(async=1):立即返回任务快照,客户端轮询进度并可取消。
	if wantAsyncVaultTemp(r) {
		s.startVaultTempJob(w, r, vmk, abs, encrypted, st.Size(), owner, key)
		return
	}
	// 同一登录态重复点播同一文件(重试 / 兜底 / 重进播放页):直接复用已导出的临时地址,
	// 不重复解密落盘,也不额外占临时区名额。
	if existing, ok := transcodeTemps.findKey(owner, key); ok {
		if ent, iok := transcodeTemps.lookup(existing, owner); iok {
			writeJSON(w, 200, map[string]any{"url": "/api/temp?sid=" + existing, "bytes": ent.size})
			return
		}
	}
	tok, code := transcodeTemps.reserve(owner, transcodeTempTTL)
	if code != 0 {
		writeVaultTempErr(w, code)
		return
	}
	ent, _ := transcodeTemps.lookup(tok, owner)
	transcodeTemps.setKey(tok, key)
	var size int64
	if encrypted {
		ef, oerr := openEncryptedFile(abs, vmk)
		if oerr != nil {
			transcodeTemps.release(tok)
			writeErr(w, 500, "解密失败: "+oerr.Error())
			return
		}
		size, err = writePlainFile(ent.path, ef)
		_ = ef.Close()
	} else {
		f, oerr := os.Open(abs)
		if oerr != nil {
			transcodeTemps.release(tok)
			writeErr(w, 404, "文件不存在")
			return
		}
		size, err = writePlainFile(ent.path, f)
		_ = f.Close()
	}
	if err != nil || !transcodeTemps.commit(tok, size) {
		transcodeTemps.release(tok)
		if err != nil {
			writeErr(w, 500, "导出临时文件失败: "+err.Error())
		} else {
			writeErr(w, 413, "文件过大,不提供转码导出")
		}
		return
	}
	_ = hideVaultPath(ent.path)
	s.addAudit(r, "vault.temp.export", http.StatusOK, "sync")
	writeJSON(w, 200, map[string]any{"url": "/api/temp?sid=" + tok, "bytes": size})
}

// writePlainFile 把 src 写到 dst(0600),写完 fsync,失败删残片。
func writePlainFile(dst string, src io.Reader) (int64, error) {
	return writePlainFileCtx(context.Background(), dst, src, nil)
}

// writePlainFileCtx 同 writePlainFile,支持通过 ctx 取消(每次读前检查),并在每写完一块后回调进度。
// 取消或失败都会删除残片,不留下半截明文。
func writePlainFileCtx(ctx context.Context, dst string, src io.Reader, onProgress func(int64)) (int64, error) {
	if err := os.MkdirAll(filepath.Dir(dst), 0o700); err != nil {
		return 0, err
	}
	f, err := os.OpenFile(dst, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o600)
	if err != nil {
		return 0, err
	}
	// 512 KiB 缓冲:io.Copy 默认 32 KiB 会把每个 64 KiB 加密块拆成两次读取;
	// 大缓冲一次读过多块,减少 syscall 与块边界往返,大文件导出明显更快。
	buf := make([]byte, 512<<10)
	var written int64
	var cerr error
	for {
		if e := ctx.Err(); e != nil {
			cerr = e
			break
		}
		// 有播放转码在跑时让出磁盘带宽:每块之间小睡片刻,避免后台导出把正在看的视频拖卡。
		if playbackTranscodeActive() {
			select {
			case <-ctx.Done():
				cerr = ctx.Err()
			case <-time.After(vaultExportYieldDelay):
			}
			if cerr != nil {
				break
			}
		}
		n, rerr := src.Read(buf)
		if n > 0 {
			if _, werr := f.Write(buf[:n]); werr != nil {
				cerr = werr
				break
			}
			written += int64(n)
			if onProgress != nil {
				onProgress(written)
			}
		}
		if rerr == io.EOF {
			break
		}
		if rerr != nil {
			cerr = rerr
			break
		}
	}
	if cerr == nil {
		cerr = f.Sync()
	}
	if e := f.Close(); cerr == nil {
		cerr = e
	}
	if cerr != nil {
		_ = os.Remove(dst)
		return 0, cerr
	}
	return written, nil
}

// handleTempMedia GET /api/temp?sid=<token>
// 一次性转码源:只对登记且未过期的会话放行,交给 http.ServeContent 支持 Range。
func (s *Server) handleTempMedia(w http.ResponseWriter, r *http.Request) {
	tok := r.URL.Query().Get("sid")
	if tok == "" || strings.ContainsAny(tok, "/\\") {
		writeErr(w, 404, "临时地址无效或已过期")
		return
	}
	ent, ok := transcodeTemps.lookup(tok, transcodeTempOwner(r))
	if !ok {
		writeErr(w, 404, "临时地址无效或已过期")
		return
	}
	f, err := os.Open(ent.path)
	if err != nil {
		transcodeTemps.release(tok)
		writeErr(w, 404, "临时地址无效或已过期")
		return
	}
	defer f.Close()
	info, ierr := f.Stat()
	if ierr != nil || info.IsDir() {
		writeErr(w, 404, "临时地址无效或已过期")
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	http.ServeContent(w, r, "vault-media", info.ModTime(), f)
}
