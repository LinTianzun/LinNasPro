package main

//  保险箱解锁会话持久化的单元测试。
//  覆盖:登录(解锁)后写盘、同进程 reload 后 token 仍有效且能取回同一 VMK、
//  过期会话不恢复、锁定保险箱后持久化文件消失、无数据目录时保持纯内存。
//  测试用 t.TempDir() 与「必然失败」的 DPAPI 注入覆盖 AES-GCM 退化分支,
//  不依赖真实 DPAPI;另有一个 Windows 专用 DPAPI 往返测试(不可用时 skip)。
// ============================================================

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"net/http/httptest"
	"os"
	"path/filepath"
	"runtime"
	"testing"
	"time"
)

// forceAESKeyStore 让持久化层走「DPAPI 不可用」的 AES-GCM 退化分支:
// 把平台函数替换为必然失败,测试结束后恢复。
func forceAESKeyStore(t *testing.T) {
	t.Helper()
	origProtect, origUnprotect := vaultSessionProtectKey, vaultSessionUnprotectKey
	vaultSessionProtectKey = func([]byte) ([]byte, error) { return nil, errVaultDPAPIUnsupported }
	vaultSessionUnprotectKey = func([]byte) ([]byte, error) { return nil, errVaultDPAPIUnsupported }
	t.Cleanup(func() {
		vaultSessionProtectKey, vaultSessionUnprotectKey = origProtect, origUnprotect
	})
}

// bindVaultPersistDir 临时绑定持久化目录,测试结束解绑。
func bindVaultPersistDir(t *testing.T, dir string) {
	t.Helper()
	vaultSessionBindDir(dir)
	t.Cleanup(func() { vaultSessionBindDir("") })
}

// clearVaultPersistMemory 清空内存里的解锁会话,模拟「进程重启」。
func clearVaultPersistMemory(t *testing.T) {
	t.Helper()
	vault.mu.Lock()
	for key, vmk := range vault.keys {
		zeroKeyBytes(vmk)
		delete(vault.keys, key)
	}
	vault.sessions = map[string]int64{}
	vault.mu.Unlock()
}

// readVaultPersistDoc 读取落盘的会话文件。
func readVaultPersistDoc(t *testing.T, dir string) vaultSessionsDoc {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join(dir, vaultSessionsFileName))
	if err != nil {
		t.Fatalf("读取 %s 失败: %v", vaultSessionsFileName, err)
	}
	var doc vaultSessionsDoc
	if err := json.Unmarshal(raw, &doc); err != nil {
		t.Fatalf("解析 %s 失败: %v", vaultSessionsFileName, err)
	}
	return doc
}

// writeVaultPersistDoc 直接改写落盘文件(测试造过期会话用)。
func writeVaultPersistDoc(t *testing.T, dir string, doc vaultSessionsDoc) {
	t.Helper()
	raw, err := json.MarshalIndent(doc, "", "  ")
	if err != nil {
		t.Fatalf("序列化测试会话失败: %v", err)
	}
	if err := os.WriteFile(filepath.Join(dir, vaultSessionsFileName), raw, 0o600); err != nil {
		t.Fatalf("写入测试会话失败: %v", err)
	}
}

// TestVaultSessionPersistLoginWritesFile 解锁成功后应落盘,且盘上没有明文 VMK。
func TestVaultSessionPersistLoginWritesFile(t *testing.T) {
	dir := t.TempDir()
	bindVaultPersistDir(t, dir)
	clearVaultPersistMemory(t)
	forceAESKeyStore(t)

	vmk := testMasterKey(t)
	tok := "tok-persist-login"
	exp := time.Now().Add(time.Hour).Unix()
	setVaultSession(tok, exp, vmk)

	doc := readVaultPersistDoc(t, dir)
	if doc.Version != vaultSessionsDocVersion {
		t.Fatalf("version = %d, want %d", doc.Version, vaultSessionsDocVersion)
	}
	if len(doc.Sessions) != 1 {
		t.Fatalf("sessions 条数 = %d, want 1", len(doc.Sessions))
	}
	entry := doc.Sessions[0]
	if entry.TokenHash != vaultSessionKey(tok) {
		t.Fatalf("tokenHash 不是 token 的 sha256: %q", entry.TokenHash)
	}
	if entry.Exp != exp {
		t.Fatalf("exp = %d, want %d", entry.Exp, exp)
	}
	raw, err := os.ReadFile(filepath.Join(dir, vaultSessionsFileName))
	if err != nil {
		t.Fatalf("复读落盘文件失败: %v", err)
	}
	if bytes.Contains(raw, vmk) {
		t.Fatalf("落盘文件里出现了明文 VMK")
	}
	sealed, err := base64.StdEncoding.DecodeString(entry.KeyB64)
	if err != nil {
		t.Fatalf("keyB64 不是合法 base64: %v", err)
	}
	if len(sealed) < 2 || sealed[0] != vaultSealedAESGCM {
		t.Fatalf("退化方案密文标签 = %v, want %d(AES-GCM)", firstByte(sealed), vaultSealedAESGCM)
	}
	// 退化方案必须生成 0600 权限的密钥文件。
	if _, err := os.Stat(filepath.Join(dir, vaultSessionsKeyFileName)); err != nil {
		t.Fatalf("AES 退化分支缺少密钥文件: %v", err)
	}
	got, err := unsealVaultSessionKey(dir, entry.TokenHash, sealed)
	if err != nil {
		t.Fatalf("解封存盘 VMK 失败: %v", err)
	}
	if !bytes.Equal(got, vmk) {
		t.Fatalf("解封得到的 VMK 与内存不一致")
	}

	// 内存里的键是 token 的哈希,不是原始 token。
	if _, ok := vault.sessions[vaultSessionKey(tok)]; !ok {
		t.Fatalf("内存会话没有使用哈希键")
	}
	if _, ok := vault.sessions[tok]; ok {
		t.Fatalf("内存里不应再出现原始 token 键")
	}
}

func firstByte(b []byte) []byte {
	if len(b) == 0 {
		return nil
	}
	return b[:1]
}

// TestVaultSessionPersistReloadKeepsUnlock 模拟重启:清内存后 reload 仍能解锁,
// 且取回同一把 VMK;续期结果也会落盘。
func TestVaultSessionPersistReloadKeepsUnlock(t *testing.T) {
	dir := t.TempDir()
	bindVaultPersistDir(t, dir)
	clearVaultPersistMemory(t)
	forceAESKeyStore(t)

	vmk := testMasterKey(t)
	tok := "tok-persist-reload"
	exp := time.Now().Add(time.Minute).Unix()
	setVaultSession(tok, exp, vmk)

	// 模拟服务重启:内存清空,磁盘保留。
	clearVaultPersistMemory(t)
	if _, ok := vaultSessionExpiry(tok); ok {
		t.Fatalf("清空内存后不应还有会话")
	}
	vaultSessionRestore()

	if got, ok := vaultKeyForToken(tok); !ok {
		t.Fatalf("reload 后 token 应仍然有效")
	} else if !bytes.Equal(got, vmk) {
		t.Fatalf("reload 后取回的 VMK 与原值不一致")
	}

	req := httptest.NewRequest("GET", "/api/vault/status", nil)
	req.Header.Set("X-Vault-Token", tok)
	if !vaultAuthed(req) {
		t.Fatalf("reload 后 vaultAuthed 应通过")
	}

	// 滑动续期后落盘 exp 应已更新(接近 now+20min),不是原来剩下的 1min。
	doc := readVaultPersistDoc(t, dir)
	if len(doc.Sessions) != 1 {
		t.Fatalf("续期后 sessions 条数 = %d, want 1", len(doc.Sessions))
	}
	if doc.Sessions[0].Exp <= exp {
		t.Fatalf("滑动续期没有落盘: exp=%d <= 旧值 %d", doc.Sessions[0].Exp, exp)
	}
	if doc.Sessions[0].Exp < time.Now().Add(vaultSessionTTL-time.Minute).Unix() {
		t.Fatalf("滑动续期后的 exp 太小: %d", doc.Sessions[0].Exp)
	}
}

// TestVaultSessionPersistExpiredNotRestored 过期会话不恢复,并被从落盘文件里清掉。
func TestVaultSessionPersistExpiredNotRestored(t *testing.T) {
	dir := t.TempDir()
	bindVaultPersistDir(t, dir)
	clearVaultPersistMemory(t)
	forceAESKeyStore(t)

	tok := "tok-persist-expired"
	setVaultSession(tok, time.Now().Add(time.Hour).Unix(), testMasterKey(t))

	// 把落盘 exp 改成过去,模拟关机很久之后重启。
	doc := readVaultPersistDoc(t, dir)
	doc.Sessions[0].Exp = time.Now().Add(-time.Minute).Unix()
	writeVaultPersistDoc(t, dir, doc)

	clearVaultPersistMemory(t)
	vaultSessionRestore()

	if _, ok := vaultSessionExpiry(tok); ok {
		t.Fatalf("过期会话不应被恢复")
	}
	if _, ok := vaultKeyForToken(tok); ok {
		t.Fatalf("过期会话不应能取回 VMK")
	}
	if _, err := os.Stat(filepath.Join(dir, vaultSessionsFileName)); !os.IsNotExist(err) {
		t.Fatalf("过期条目清理后落盘文件应被删除, Stat err = %v", err)
	}
}

// TestVaultSessionPersistLockRemovesFile 锁定保险箱必须删除持久化文件并清零内存密钥。
func TestVaultSessionPersistLockRemovesFile(t *testing.T) {
	dir := t.TempDir()
	bindVaultPersistDir(t, dir)
	clearVaultPersistMemory(t)
	forceAESKeyStore(t)

	tok := "tok-persist-lock"
	vmk := testMasterKey(t)
	setVaultSession(tok, time.Now().Add(time.Hour).Unix(), vmk)
	path := filepath.Join(dir, vaultSessionsFileName)
	if _, err := os.Stat(path); err != nil {
		t.Fatalf("锁定前应有持久化文件: %v", err)
	}

	dropVaultSession(tok)

	if _, err := os.Stat(path); !os.IsNotExist(err) {
		t.Fatalf("锁定时必须删除持久化文件, Stat err = %v", err)
	}
	if _, ok := vaultSessionExpiry(tok); ok {
		t.Fatalf("锁定后会话仍存在")
	}
	if _, ok := vault.keys[vaultSessionKey(tok)]; ok {
		t.Fatalf("锁定后内存密钥未删除")
	}
	// 重启也不会复活:reload 后 token 仍然无效。
	vaultSessionRestore()
	if _, ok := vaultKeyForToken(tok); ok {
		t.Fatalf("锁定后 reload 不应恢复会话")
	}

	// 锁定全部会话(改密码路径)同样要清掉文件与密钥。
	setVaultSession(tok, time.Now().Add(time.Hour).Unix(), testMasterKey(t))
	if _, err := os.Stat(path); err != nil {
		t.Fatalf("第二次解锁后应有持久化文件: %v", err)
	}
	clearVaultSessions()
	if _, err := os.Stat(path); !os.IsNotExist(err) {
		t.Fatalf("全部锁定时应删除持久化文件, Stat err = %v", err)
	}
}

// TestVaultSessionPersistTamperedKeyNotRestored 密文被篡改时不能恢复(GCM 鉴权失败)。
func TestVaultSessionPersistTamperedKeyNotRestored(t *testing.T) {
	dir := t.TempDir()
	bindVaultPersistDir(t, dir)
	clearVaultPersistMemory(t)
	forceAESKeyStore(t)

	tok := "tok-persist-tamper"
	setVaultSession(tok, time.Now().Add(time.Hour).Unix(), testMasterKey(t))

	doc := readVaultPersistDoc(t, dir)
	sealed, err := base64.StdEncoding.DecodeString(doc.Sessions[0].KeyB64)
	if err != nil {
		t.Fatalf("keyB64 不是合法 base64: %v", err)
	}
	sealed[len(sealed)-1] ^= 0xff // 翻转密文最后一个字节
	doc.Sessions[0].KeyB64 = base64.StdEncoding.EncodeToString(sealed)
	writeVaultPersistDoc(t, dir, doc)

	clearVaultPersistMemory(t)
	vaultSessionRestore()

	if _, ok := vaultKeyForToken(tok); ok {
		t.Fatalf("被篡改的密钥不应恢复出会话")
	}
	if _, err := os.Stat(filepath.Join(dir, vaultSessionsFileName)); !os.IsNotExist(err) {
		t.Fatalf("解封失败后应清掉落盘文件, Stat err = %v", err)
	}
}

// TestVaultSessionPersistNoDirKeepsMemoryOnly 未绑定数据目录时保持原来的纯内存行为。
func TestVaultSessionPersistNoDirKeepsMemoryOnly(t *testing.T) {
	bindVaultPersistDir(t, "")
	clearVaultPersistMemory(t)

	tok := "tok-persist-nodir"
	setVaultSession(tok, time.Now().Add(time.Hour).Unix(), testMasterKey(t))
	if _, ok := vaultKeyForToken(tok); !ok {
		t.Fatalf("无数据目录时解锁会话应照常有效")
	}
	if dir := vaultSessionPersistDir(); dir != "" {
		t.Fatalf("未绑定时 persist dir 应为空, got %q", dir)
	}
}

// TestNewServerBindsVaultPersistDir 启动装配:NewServer 必须绑定数据目录并恢复
// 上次运行留下的解锁会话(否则重启后会要求重新输保险箱密码)。
func TestNewServerBindsVaultPersistDir(t *testing.T) {
	dir := t.TempDir()
	bindVaultPersistDir(t, "")
	clearVaultPersistMemory(t)
	forceAESKeyStore(t)

	// 模拟上一次运行:解锁过保险箱并落盘。
	vaultSessionBindDir(dir)
	vmk := testMasterKey(t)
	setVaultSession("tok-newserver", time.Now().Add(time.Hour).Unix(), vmk)
	clearVaultPersistMemory(t)
	vaultSessionBindDir("")

	NewServer(&Config{DataDir: dir}) // 内部 vaultSessionBindDir + vaultSessionRestore

	if got := vaultSessionPersistDir(); got != dir {
		t.Fatalf("NewServer 没有绑定数据目录: got %q, want %q", got, dir)
	}
	got, ok := vaultKeyForToken("tok-newserver")
	if !ok {
		t.Fatalf("NewServer 启动后没有恢复持久化的解锁会话")
	}
	if !bytes.Equal(got, vmk) {
		t.Fatalf("NewServer 恢复的 VMK 与原值不一致")
	}
}

// TestVaultProtectKeyDPAPIRoundTrip 真实 DPAPI 往返(仅 Windows;环境不支持时跳过)。
func TestVaultProtectKeyDPAPIRoundTrip(t *testing.T) {
	if runtime.GOOS != "windows" {
		t.Skip("DPAPI 只在 Windows 可用")
	}
	vmk := testMasterKey(t)
	sealed, err := vaultProtectKeyDPAPI(vmk)
	if err != nil {
		t.Skipf("当前环境不可用 DPAPI: %v", err)
	}
	if len(sealed) == 0 || bytes.Contains(sealed, vmk) {
		t.Fatalf("DPAPI 输出异常(空或包含明文)")
	}
	got, err := vaultUnprotectKeyDPAPI(sealed)
	if err != nil {
		t.Fatalf("DPAPI 解封失败: %v", err)
	}
	if !bytes.Equal(got, vmk) {
		t.Fatalf("DPAPI 往返后的 VMK 不一致")
	}
}

// TestVaultSessionRenewalThrottlesPersist 滑动续期仍要延长 exp,但落盘按
// vaultSessionSaveInterval 节流:连续两次带 token 的请求,第二次不再重写
// vault-sessions.json(否则每个请求都全量 DPAPI 包裹所有 VMK,纯浪费);
// 把节流锚点拨回过去后,下一次请求恢复落盘。
func TestVaultSessionRenewalThrottlesPersist(t *testing.T) {
	dir := t.TempDir()
	bindVaultPersistDir(t, dir)
	clearVaultPersistMemory(t)
	forceAESKeyStore(t)

	vmk := testMasterKey(t)
	tok := "tok-renew-throttle"
	setVaultSession(tok, time.Now().Add(time.Hour).Unix(), vmk)

	p := filepath.Join(dir, vaultSessionsFileName)
	mtime := func() int64 {
		info, err := os.Stat(p)
		if err != nil {
			t.Fatalf("读取落盘文件失败: %v", err)
		}
		return info.ModTime().UnixNano()
	}

	// 第一次带 token 的请求:续期 + 落盘(新会话刚建立,锚点在 setVaultSession 已重置)。
	if _, ok := vaultKeyForToken(tok); !ok {
		t.Fatal("第一次带 token 的请求应通过校验")
	}
	before := mtime()
	expAfterFirst, _ := vaultSessionExpiry(tok)

	// 第二次:仍在节流窗口内,exp 照常滑动续期,但文件 mtime 不应变化。
	if _, ok := vaultKeyForToken(tok); !ok {
		t.Fatal("节流不应影响校验结果")
	}
	if got := mtime(); got != before {
		t.Fatalf("节流窗口内的请求不应重写落盘文件:mtime %d → %d", before, got)
	}
	expAfterSecond, _ := vaultSessionExpiry(tok)
	// 两次请求落在同一 unix 秒内时,续期后的 exp 可能与首次相同(24h 粒度),
	// 只要求不缩短。
	if expAfterSecond < expAfterFirst {
		t.Fatalf("节流不应影响续期:first=%d second=%d", expAfterFirst, expAfterSecond)
	}

	// 把节流锚点拨回 31 秒前:下一次请求应恢复落盘。
	vault.mu.Lock()
	vault.sessionSaveAt = time.Now().Add(-vaultSessionSaveInterval - time.Second)
	vault.mu.Unlock()
	if _, ok := vaultKeyForToken(tok); !ok {
		t.Fatal("锚点回拨后请求应通过校验")
	}
	if got := mtime(); got == before {
		t.Fatal("节流窗口过后应重新落盘")
	}
}
