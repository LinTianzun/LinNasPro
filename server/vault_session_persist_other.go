//go:build !windows

package main

// vaultProtectKeyDPAPI 非 Windows 平台占位:一律返回不支持,触发 AES 退化分支。
func vaultProtectKeyDPAPI([]byte) ([]byte, error) {
	return nil, errVaultDPAPIUnsupported
}

// vaultUnprotectKeyDPAPI 非 Windows 平台占位:不会产生 DPAPI 密文。
func vaultUnprotectKeyDPAPI([]byte) ([]byte, error) {
	return nil, errVaultDPAPIUnsupported
}
