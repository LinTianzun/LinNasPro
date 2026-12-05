package main

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"os"
	"path/filepath"
	"sort"
	"sync"
	"time"
)

// ============================================================
//  保险箱解锁会话持久化(DataDir/vault-sessions.json)
//
//  登录会话(sessions.json)本来就跨重启恢复,但保险箱的解锁状态和 VMK
//  以前只存在内存里,服务重启后用户点开保险箱必须重新输一次密码。
//  这里把「token 散列 → (过期时间, VMK)」落盘,重启后在原会话的 24 小时
//  有效期内(沿用 vaultSessionTTL,访问时照常滑动续期)无需再次解锁。
//
//  文件格式 {version, sessions:[{tokenHash, exp, keyB64}]}:
//   - tokenHash 是解锁 token 的 sha256 十六进制,与内存键、sessions.json 一致;
//     文件里不出现原始 token,所以拿到文件也反推不出可用的解锁 token。
//   - keyB64 是「32 字节 VMK 的包裹结果」,不是明文:
//       Windows 优先用 DPAPI(CryptProtectData,当前用户作用域);
//       DPAPI 不可用(非 Windows 构建或调用失败,如服务换用户运行)时退化为
//       DataDir/vault-sessions.key 里 0600 权限的随机 32 字节密钥做 AES-256-GCM。
//
//  安全边界(重要):
//   - DPAPI 方案把 VMK 绑定到「当前 Windows 用户 + 本机」。把 vault-sessions.json
//     拷到别的机器、或换一个 Windows 用户解,都解不开;拿到该用户的数据目录读权限
//     仍可解密,但此时攻击者本就能读同一目录下的 vault.json 等数据。
//   - 退化方案(密钥文件 + AES-GCM)只防误删 / 误拷:密钥和密文都放在 DataDir,
//     同机同用户能读到 DataDir 就能解密,不防本机攻击者。仅在无法使用 DPAPI 时启用,
//     生产发布版(Windows 单 exe)始终走 DPAPI。
//   - 无论哪种方案,解锁会话的有效期都不会超过原会话的 exp;用户「锁定保险箱」或
//     改密码会删除本文件并清零内存密钥,重启后也不会复活解锁状态。
//   - 落盘失败只记日志,不影响当前请求(内存里的解锁状态仍然有效)。
// ============================================================

const (
	vaultSessionsFileName    = "vault-sessions.json"
	vaultSessionsKeyFileName = "vault-sessions.key"
	// vaultSessionsDocVersion 是当前落盘格式版本;未知版本原样保留、不恢复。
	vaultSessionsDocVersion = 1
	// vaultSessionsMaxBytes 防止异常文件把内存吃满(正常只有几十到几百字节)。
	vaultSessionsMaxBytes = 1 << 20
)

// 落盘密文的方案标签,位于 keyB64 解码后的首字节。
const (
	vaultSealedDPAPI  byte = 1 // 1 + DPAPI blob
	vaultSealedAESGCM byte = 2 // 2 + 12 字节 nonce + AES-256-GCM 密文
)

// errVaultDPAPIUnsupported 表示当前平台没有 Windows DPAPI(非 Windows 构建),
// 调用方据此退化为「DataDir 下 0600 密钥文件 + AES-256-GCM」方案。
var errVaultDPAPIUnsupported = errors.New("当前平台不支持 Windows DPAPI")

// vaultSessionEntry 是 vault-sessions.json 里的一条解锁会话。
type vaultSessionEntry struct {
	TokenHash string `json:"tokenHash"`
	Exp       int64  `json:"exp"`
	KeyB64    string `json:"keyB64"`
}

// vaultSessionsDoc 是 DataDir/vault-sessions.json 的落盘结构。
type vaultSessionsDoc struct {
	Version  int                 `json:"version"`
	Sessions []vaultSessionEntry `json:"sessions"`
}

// vaultSessionSnapshot 是写盘时从内存复制的会话快照(不持锁做加解密)。
type vaultSessionSnapshot struct {
	tokenHash string
	exp       int64
	key       []byte
}

var (
	// vaultPersistDirMu 保护 vaultPersistDir:启动时由 Server 初始化绑定,
	// 测试里会换临时目录。空字符串表示不持久化(保持纯内存行为)。
	vaultPersistDirMu sync.RWMutex
	vaultPersistDir   string

	// vaultPersistSaveMu 串行化写盘/删除,避免并发请求互相覆盖文件。
	vaultPersistSaveMu sync.Mutex

	// vaultDPAPIFallbackOnce 让「DPAPI 不可用」的降级日志只出现一次。
	vaultDPAPIFallbackOnce sync.Once

	// 平台函数注入点:Windows 下是 DPAPI;其他平台返回不支持错误,
	// 上层自动走 AES-GCM 退化。测试里替换成失败实现即可覆盖退化分支。
	vaultSessionProtectKey   = vaultProtectKeyDPAPI
	vaultSessionUnprotectKey = vaultUnprotectKeyDPAPI
)

// vaultSessionBindDir 告诉持久化层数据目录。dir 为空表示关闭持久化
// (单元测试、没有数据目录的场景沿用原来的纯内存行为)。
// 必须在开始处理请求之前调用(NewServer 里完成)。
func vaultSessionBindDir(dir string) {
	vaultPersistDirMu.Lock()
	vaultPersistDir = dir
	vaultPersistDirMu.Unlock()
}

// vaultSessionPersistDir 返回当前绑定的数据目录(空则未启用持久化)。
func vaultSessionPersistDir() string {
	vaultPersistDirMu.RLock()
	defer vaultPersistDirMu.RUnlock()
	return vaultPersistDir
}

// vaultSessionRestore 在启动时恢复仍然有效的解锁会话。
// 过期、损坏或无法解密(例如换了 Windows 用户 / 机器)的条目会被跳过,
// 并在需要时重写文件;恢复失败不影响服务启动,只是需要重新解锁。
func vaultSessionRestore() {
	dir := vaultSessionPersistDir()
	if dir == "" {
		return
	}
	p := filepath.Join(dir, vaultSessionsFileName)
	raw, err := os.ReadFile(p)
	if errors.Is(err, os.ErrNotExist) {
		return
	}
	if err != nil {
		log.Printf("读取保险箱解锁会话失败(按未解锁处理): %v", err)
		return
	}
	if len(raw) > vaultSessionsMaxBytes {
		log.Printf("保险箱解锁会话文件异常(%d 字节),已忽略: %s", len(raw), p)
		return
	}
	var doc vaultSessionsDoc
	if err := json.Unmarshal(raw, &doc); err != nil {
		log.Printf("保险箱解锁会话文件损坏,已忽略(需重新解锁): %v", err)
		return
	}
	if doc.Version != vaultSessionsDocVersion {
		log.Printf("保险箱解锁会话文件版本为 %d,当前版本 %d,已忽略(需重新解锁)",
			doc.Version, vaultSessionsDocVersion)
		return
	}

	now := time.Now().Unix()
	restored, dropped := 0, 0
	for _, it := range doc.Sessions {
		if len(it.TokenHash) != 64 {
			dropped++
			continue
		}
		if it.Exp < now {
			dropped++ // 过期的不恢复(重启不会复活已失效的会话)
			continue
		}
		sealed, decErr := base64.StdEncoding.DecodeString(it.KeyB64)
		if decErr != nil {
			dropped++
			continue
		}
		vmk, openErr := unsealVaultSessionKey(dir, it.TokenHash, sealed)
		if openErr != nil {
			log.Printf("恢复一个保险箱解锁会话失败(已跳过): %v", openErr)
			dropped++
			continue
		}
		if len(vmk) != 32 {
			zeroKeyBytes(vmk)
			dropped++
			continue
		}
		vault.mu.Lock()
		if vault.sessions == nil {
			vault.sessions = map[string]int64{}
		}
		if vault.keys == nil {
			vault.keys = map[string][]byte{}
		}
		if old, ok := vault.keys[it.TokenHash]; ok {
			zeroKeyBytes(old)
		}
		vault.sessions[it.TokenHash] = it.Exp
		vault.keys[it.TokenHash] = vmk
		vault.mu.Unlock()
		restored++
	}
	if restored > 0 {
		// 恢复出来的会话按「刚续期过」处理:把节流锚点清零,让恢复后的
		// 第一次带 token 请求(必然续期)立刻落盘,而不是被 30 秒节流挡住。
		vault.mu.Lock()
		vault.sessionSaveAt = time.Time{}
		vault.mu.Unlock()
		log.Printf("已恢复 %d 个保险箱解锁会话:重启后 24 小时内无需重新输入保险箱密码", restored)
	}
	if dropped > 0 {
		// 顺手清掉过期 / 损坏条目,避免文件里一直留着历史会话。
		vaultPersistSave()
	}
}

// vaultPersistSave 把当前有效的解锁会话写入 DataDir/vault-sessions.json。
// 没有有效会话时删除文件(锁定 / 改密码后重启不会恢复)。
//
// 调用者不能在持有 vault.mu 时调用本函数(内部会再去拿 vault.mu 做快照)。
func vaultPersistSave() {
	dir := vaultSessionPersistDir()
	if dir == "" {
		return
	}
	vaultPersistSaveMu.Lock()
	defer vaultPersistSaveMu.Unlock()
	// 等锁期间目录可能已被换掉(测试),重新读一次。
	dir = vaultSessionPersistDir()
	if dir == "" {
		return
	}

	snapshot := vaultSessionSnapshotLocked()
	defer func() {
		for _, it := range snapshot {
			zeroKeyBytes(it.key)
		}
	}()
	doc := vaultSessionsDoc{Version: vaultSessionsDocVersion}
	for _, it := range snapshot {
		sealed, err := sealVaultSessionKey(dir, it.tokenHash, it.key)
		if err != nil {
			// 不写半成品:保留上一次的文件,本次只记日志。
			log.Printf("保险箱解锁会话落盘失败(不影响当前解锁状态,下次再试): %v", err)
			return
		}
		doc.Sessions = append(doc.Sessions, vaultSessionEntry{
			TokenHash: it.tokenHash,
			Exp:       it.exp,
			KeyB64:    base64.StdEncoding.EncodeToString(sealed),
		})
	}

	p := filepath.Join(dir, vaultSessionsFileName)
	if len(doc.Sessions) == 0 {
		if err := os.Remove(p); err != nil && !errors.Is(err, os.ErrNotExist) {
			log.Printf("删除保险箱解锁会话文件失败: %v", err)
		}
		return
	}
	raw, err := json.MarshalIndent(doc, "", "  ")
	if err != nil {
		log.Printf("编码保险箱解锁会话失败: %v", err)
		return
	}
	raw = append(raw, '\n')
	if err := writeFile0600Atomic(p, raw); err != nil {
		log.Printf("写入保险箱解锁会话文件失败(不影响当前解锁状态,下次再试): %v", err)
	}
}

// vaultSessionSnapshotLocked 复制一份仍然有效的会话(含 VMK 副本)用于写盘。
func vaultSessionSnapshotLocked() []vaultSessionSnapshot {
	now := time.Now().Unix()
	vault.mu.Lock()
	defer vault.mu.Unlock()
	out := make([]vaultSessionSnapshot, 0, len(vault.sessions))
	for tokenHash, exp := range vault.sessions {
		key, ok := vault.keys[tokenHash]
		// 过期或没有密钥的会话没有恢复价值,不落盘;内存清理交给访问路径 / prune。
		if !ok || len(key) != 32 || exp < now {
			continue
		}
		out = append(out, vaultSessionSnapshot{
			tokenHash: tokenHash,
			exp:       exp,
			key:       append([]byte(nil), key...),
		})
	}
	sort.Slice(out, func(i, j int) bool { return out[i].tokenHash < out[j].tokenHash })
	return out
}

// sealVaultSessionKey 把 32 字节 VMK 包裹成可以落盘的字节(首字节是方案标签)。
// 优先 DPAPI;不可用时退化为 DataDir 密钥文件的 AES-256-GCM。
func sealVaultSessionKey(dir, tokenHash string, vmk []byte) ([]byte, error) {
	if len(vmk) != 32 {
		return nil, fmt.Errorf("保险箱:密钥长度异常(%d 字节)", len(vmk))
	}
	sealed, dpErr := vaultSessionProtectKey(vmk)
	if dpErr == nil && len(sealed) > 0 {
		return append([]byte{vaultSealedDPAPI}, sealed...), nil
	}
	if dpErr == nil {
		dpErr = errors.New("DPAPI 返回空数据")
	}
	vaultDPAPIFallbackOnce.Do(func() {
		log.Printf("DPAPI 不可用,保险箱解锁会话改用数据目录密钥加密(安全边界见 vault_session_persist.go): %v", dpErr)
	})

	key, err := loadOrCreateVaultSessionCipherKey(dir)
	if err != nil {
		return nil, err
	}
	defer zeroKeyBytes(key)
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	nonce := make([]byte, gcm.NonceSize())
	if _, err := io.ReadFull(rand.Reader, nonce); err != nil {
		return nil, err
	}
	// AAD 绑定 tokenHash:把某个会话的密文挪到另一个 token 条目下会解密失败。
	out := gcm.Seal(nil, nonce, vmk, []byte(tokenHash))
	return append(append([]byte{vaultSealedAESGCM}, nonce...), out...), nil
}

// unsealVaultSessionKey 按方案标签解开 keyB64,返回 VMK 副本。
func unsealVaultSessionKey(dir, tokenHash string, sealed []byte) ([]byte, error) {
	if len(sealed) < 2 {
		return nil, errors.New("保险箱:解锁会话密文损坏")
	}
	switch sealed[0] {
	case vaultSealedDPAPI:
		return vaultSessionUnprotectKey(sealed[1:])
	case vaultSealedAESGCM:
		key, err := readVaultSessionCipherKey(dir)
		if err != nil {
			return nil, err
		}
		defer zeroKeyBytes(key)
		block, err := aes.NewCipher(key)
		if err != nil {
			return nil, err
		}
		gcm, err := cipher.NewGCM(block)
		if err != nil {
			return nil, err
		}
		body := sealed[1:]
		if len(body) < gcm.NonceSize()+gcm.Overhead() {
			return nil, errors.New("保险箱:解锁会话密文长度异常")
		}
		nonce, ciphertext := body[:gcm.NonceSize()], body[gcm.NonceSize():]
		return gcm.Open(nil, nonce, ciphertext, []byte(tokenHash))
	default:
		return nil, fmt.Errorf("保险箱:未知的解锁会话加密格式 %d", sealed[0])
	}
}

// loadOrCreateVaultSessionCipherKey 读取(必要时生成)AES-GCM 退化方案的数据目录密钥。
// 文件权限 0600;密钥与密文同在 DataDir,只防误删/误拷,不防同机读盘。
func loadOrCreateVaultSessionCipherKey(dir string) ([]byte, error) {
	if key, err := readVaultSessionCipherKey(dir); err == nil {
		return key, nil
	} else if !errors.Is(err, os.ErrNotExist) {
		return nil, err
	}
	key := make([]byte, 32)
	if _, err := io.ReadFull(rand.Reader, key); err != nil {
		return nil, err
	}
	if err := writeFile0600Atomic(filepath.Join(dir, vaultSessionsKeyFileName), key); err != nil {
		// 并发首次写:别的协程可能已经建好密钥文件,读它的即可。
		if existing, readErr := readVaultSessionCipherKey(dir); readErr == nil {
			zeroKeyBytes(key)
			return existing, nil
		}
		return nil, err
	}
	return key, nil
}

// readVaultSessionCipherKey 读取数据目录下的 AES-GCM 密钥文件(不存在时返回 os.ErrNotExist)。
func readVaultSessionCipherKey(dir string) ([]byte, error) {
	p := filepath.Join(dir, vaultSessionsKeyFileName)
	raw, err := os.ReadFile(p)
	if err != nil {
		return nil, err
	}
	if len(raw) != 32 {
		return nil, fmt.Errorf("保险箱:密钥文件 %s 长度异常(%d 字节)", p, len(raw))
	}
	key := make([]byte, 32)
	copy(key, raw)
	return key, nil
}

// writeFile0600Atomic 以 0600 权限原子写文件(先写 .tmp,fsync 后 rename 覆盖)。
// Windows 上权限位不生效,但 rename 覆盖语义由 Go 的 MoveFileEx 保证。
func writeFile0600Atomic(p string, data []byte) error {
	tmp := p + ".tmp"
	_ = os.Remove(tmp) // 上次异常退出留下的临时文件
	f, err := os.OpenFile(tmp, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o600)
	if err != nil {
		return err
	}
	if _, err := f.Write(data); err != nil {
		_ = f.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := f.Sync(); err != nil {
		_ = f.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := f.Close(); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	if err := os.Rename(tmp, p); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}
