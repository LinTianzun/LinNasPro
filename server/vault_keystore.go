package main

import (
	"crypto/hmac"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"errors"
	"net/http"
	"time"
)

// ============================================================
//  保险箱密钥管理:信封加密(见 docs/VAULT_ENCRYPTION.md §4)
//
//  vault.json 只保存「被口令派生密钥包裹的随机主密钥 VMK」,
//  磁盘上不存在能直接解密文件的明文密钥:
//
//    口令 + salt + iter --PBKDF2-HMAC-SHA256--> KEK(32B)
//    vault.json:  wrapped(VMK, KEK) + nonce
//    .lvault:     wrapped(CEK, VMK) + nonce(每个文件一个随机 CEK)
//
//  因此「改密码」只需用新 KEK 重新包裹同一个 VMK,不需要重写任何
//  .lvault 文件;VMK 只在解锁会话内存里存在,只有会话持久化落盘时才会用
//  DPAPI(或退化的 AES-GCM)包裹一份(见 vault_session_persist.go)。
//
//  v1 旧格式的 hash 字段就是 PBKDF2 派生值本身(等同明文主密钥),
//  解锁时检测到 v1 会自动升级为 v2 并移除 hash。M1 之前没有任何
//  .lvault 文件,所以升级时直接换一个全新的随机 VMK(旧派生值随之作废)。
// ============================================================

const (
	vaultKeyVersion = 2
	// vaultKDFIter 是新配置的 PBKDF2 迭代次数(与旧版保持一致的量级)。
	vaultKDFIter = 120000
	// 由 VMK 派生的子密钥用途标签(不同用途用不同 label,互不通用)。
	vaultLabelNameEnc = "linNas-vault-name-enc-v1"
	vaultLabelNameTok = "linNas-vault-name-token-v1"
)

var (
	// errVaultPassword 表示口令校验失败。
	errVaultPassword = errors.New("保险箱:密码不正确")
	// errVaultKeyCfg 表示 vault.json 的密钥字段损坏/缺字段。
	errVaultKeyCfg = errors.New("保险箱:密钥配置损坏")
)

// zeroKeyBytes 尽力清零内存里的密钥,减少驻留时间(Go 无法保证编译器不复制)。
func zeroKeyBytes(b []byte) {
	for i := range b {
		b[i] = 0
	}
}

// vaultKEK 由口令 + salt 派生 32 字节密钥加密密钥。
func vaultKEK(password, salt string, iter int) []byte {
	if iter <= 0 {
		iter = vaultKDFIter
	}
	return pbkdf2Key([]byte(password), []byte(salt), iter, 32)
}

// vaultSubkey 用 HMAC-SHA256(VMK, label) 派生用途隔离的子密钥。
// 文件名加密键与文件名 token 键都用它派生,均不直接复用 VMK。
func vaultSubkey(mk []byte, label string) []byte {
	h := hmac.New(sha256.New, mk)
	h.Write([]byte(label))
	return h.Sum(nil)
}

// newVaultConfigFor 用口令派生的 KEK 包裹 vmk,生成 v2 配置(每次新 salt)。
func newVaultConfigFor(vmk []byte, password string) (*vaultConfig, error) {
	salt := randHex(16)
	iter := vaultKDFIter
	kek := vaultKEK(password, salt, iter)
	wrapped, nonce, err := wrapCEK(kek, vmk)
	zeroKeyBytes(kek)
	if err != nil {
		return nil, err
	}
	return &vaultConfig{
		Version:    vaultKeyVersion,
		Salt:       salt,
		Iter:       iter,
		WrappedKey: wrapped,
		KeyNonce:   nonce,
	}, nil
}

// newVaultConfig 生成全新随机 VMK 的 v2 配置(首次创建保险箱)。
func newVaultConfig(password string) (*vaultConfig, error) {
	vmk, err := newCEK()
	if err != nil {
		return nil, err
	}
	cfg, err := newVaultConfigFor(vmk, password)
	zeroKeyBytes(vmk)
	return cfg, err
}

// unlockVaultKey 校验口令并返回保险箱主密钥 VMK。
// next != nil 表示读到的是 v1 旧配置,调用方应把 next 写回磁盘完成升级。
func (vc *vaultConfig) unlockVaultKey(password string) (vmk []byte, next *vaultConfig, err error) {
	if vc == nil || vc.Salt == "" {
		return nil, nil, errVaultKeyCfg
	}
	kek := vaultKEK(password, vc.Salt, vc.Iter)
	defer zeroKeyBytes(kek)
	if vc.WrappedKey != "" {
		key, uerr := unwrapCEK(kek, vc.WrappedKey, vc.KeyNonce)
		if uerr != nil {
			return nil, nil, errVaultPassword
		}
		return key, nil, nil
	}
	// v1 遗留:hash 即 PBKDF2 派生值(明文主密钥),校验通过后立刻升级。
	want, herr := hex.DecodeString(vc.Hash)
	if herr != nil || len(want) != 32 {
		return nil, nil, errVaultKeyCfg
	}
	if subtle.ConstantTimeCompare(kek, want) != 1 {
		return nil, nil, errVaultPassword
	}
	key, kerr := newCEK()
	if kerr != nil {
		return nil, nil, kerr
	}
	cfg, cerr := newVaultConfigFor(key, password)
	if cerr != nil {
		zeroKeyBytes(key)
		return nil, nil, cerr
	}
	return key, cfg, nil
}

// ---- 解锁会话(token → VMK) ----

// vaultToken 取请求里的解锁 token:查询参数 vt 优先,其次 X-Vault-Token 头。
func vaultToken(r *http.Request) string {
	tok := r.URL.Query().Get("vt")
	if tok == "" {
		tok = r.Header.Get("X-Vault-Token")
	}
	return tok
}

// vaultOwnerKey 返回当前请求所属登录会话的 TokenHash(用于把保险箱票据
// 绑定到登录会话)。非会话上下文返回空串。
func vaultOwnerKey(r *http.Request) string {
	if r == nil {
		return ""
	}
	if sess := userFrom(r); sess != nil {
		return sess.TokenHash
	}
	return ""
}

// vaultKeyForRequest 按「解锁票据 + 当前登录会话」取主密钥。
// 票据上记录了签发它的登录会话,换一个登录会话拿同一票据会被拒绝。
func vaultKeyForRequest(r *http.Request) ([]byte, bool) {
	return vaultKeyForTokenOwner(vaultToken(r), vaultOwnerKey(r))
}

// setVaultSession 记录解锁会话:过期时间 + 该会话的主密钥副本。
// 同时把会话落盘(DataDir/vault-sessions.json),服务重启后 24 小时内无需
// 重新解锁;写盘失败只记日志,不影响本次解锁。
func setVaultSession(tok string, exp int64, vmk []byte) {
	setVaultSessionFor(tok, exp, vmk, "")
}

// setVaultSessionFor 记录解锁会话并把它绑定到签发它的登录会话(ownerKey 为
// 登录会话的 TokenHash)。ownerKey 为空表示不绑定(仅测试 / 无会话上下文)。
func setVaultSessionFor(tok string, exp int64, vmk []byte, ownerKey string) {
	if tok == "" {
		return
	}
	key := vaultSessionKey(tok)
	vault.mu.Lock()
	if vault.sessions == nil {
		vault.sessions = map[string]int64{}
	}
	if vault.keys == nil {
		vault.keys = map[string][]byte{}
	}
	if vault.owners == nil {
		vault.owners = map[string]string{}
	}
	vault.sessions[key] = exp
	vault.owners[key] = ownerKey
	vault.keys[key] = append([]byte(nil), vmk...)
	// 新会话立即落盘,并把续期节流锚点重置到此刻。
	vault.sessionSaveAt = time.Now()
	vault.mu.Unlock()
	vaultPersistSave()
}

// vaultSessionExpiry 返回 token 当前的过期 unix 秒(只读,不续期)。
// 供 /api/vault/status 把有效期同步给前端,让它在本地判断会话是否过期。
func vaultSessionExpiry(tok string) (int64, bool) {
	if tok == "" {
		return 0, false
	}
	key := vaultSessionKey(tok)
	vault.mu.Lock()
	defer vault.mu.Unlock()
	exp, ok := vault.sessions[key]
	return exp, ok
}

// vaultKeyForToken 返回 token 对应的 VMK 副本(不校验登录会话绑定)。
func vaultKeyForToken(tok string) ([]byte, bool) {
	return vaultKeyForTokenOwner(tok, "")
}

// vaultKeyForTokenOwner 同 vaultKeyForToken,但会校验票据绑定的登录会话:
// 会话绑定了 owner 时,请求必须来自同一登录会话;ownerKey 为空视为不匹配。
func vaultKeyForTokenOwner(tok, ownerKey string) ([]byte, bool) {
	if tok == "" {
		return nil, false
	}
	key := vaultSessionKey(tok)
	vault.mu.Lock()
	exp, ok := vault.sessions[key]
	if !ok {
		vault.mu.Unlock()
		return nil, false
	}
	if time.Now().Unix() > exp {
		delete(vault.sessions, key)
		delete(vault.owners, key)
		if k, has := vault.keys[key]; has {
			zeroKeyBytes(k)
			delete(vault.keys, key)
		}
		vault.mu.Unlock()
		vaultPersistSave()
		return nil, false
	}
	if owner, bound := vault.owners[key]; bound && owner != "" {
		if ownerKey == "" || subtle.ConstantTimeCompare([]byte(owner), []byte(ownerKey)) != 1 {
			vault.mu.Unlock()
			return nil, false
		}
	}
	k, has := vault.keys[key]
	if !has || len(k) != 32 {
		// 没有密钥的会话不能解密文件,直接作废(服务重启后残留的 token 等)。
		delete(vault.sessions, key)
		vault.mu.Unlock()
		vaultPersistSave()
		return nil, false
	}
	// 滑动续期:活跃使用期间不断延长会话,避免长时间操作中途掉锁。
	now := time.Now()
	vault.sessions[key] = now.Add(vaultSessionTTL).Unix()
	// 续期落盘做 30 秒节流(见 vaultSessionSaveInterval),重启后按旧 exp
	// 判断即可,不必每个请求都重写整个会话文件。
	throttled := now.Sub(vault.sessionSaveAt) < vaultSessionSaveInterval
	vault.sessionSaveAt = now
	out := append([]byte(nil), k...)
	vault.mu.Unlock()
	if !throttled {
		vaultPersistSave()
	}
	return out, true
}

// vaultAnyKey 取任意一个仍有效的解锁会话的主密钥副本。
// 供「无请求上下文」的后台任务(自动加密 / 导入导出队列)使用。
func vaultAnyKey() ([]byte, bool) {
	now := time.Now().Unix()
	vault.mu.Lock()
	defer vault.mu.Unlock()
	for tokenHash, exp := range vault.sessions {
		if exp < now {
			continue
		}
		if key, ok := vault.keys[tokenHash]; ok && len(key) == 32 {
			return append([]byte(nil), key...), true
		}
	}
	return nil, false
}

// dropVaultSession 使单个解锁会话失效并清除其密钥。
// 同步重写落盘文件:最后一个会话被移除时会删除 vault-sessions.json,
// 因此「锁定保险箱」后重启也不会恢复解锁状态。
func dropVaultSession(tok string) {
	if tok == "" {
		return
	}
	key := vaultSessionKey(tok)
	vault.mu.Lock()
	delete(vault.sessions, key)
	if k, ok := vault.keys[key]; ok {
		zeroKeyBytes(k)
		delete(vault.keys, key)
	}
	delete(vault.owners, key)
	vault.mu.Unlock()
	vaultPersistSave()
}

// clearVaultSessions 使所有解锁会话失效(改密码后调用)。
func clearVaultSessions() {
	vault.mu.Lock()
	for key, vmk := range vault.keys {
		zeroKeyBytes(vmk)
		delete(vault.keys, key)
	}
	vault.sessions = map[string]int64{}
	vault.mu.Unlock()
	// 没有会话时 vaultPersistSave 会删除落盘文件,锁死/改密后重启也不会复活。
	vaultPersistSave()
}
