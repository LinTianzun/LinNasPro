//go:build !windows

package main

// 非 Windows 平台上服务端不代劳装证书,只给出手动步骤。
//
// 原因:各系统的信任库入口完全不同(钥匙串 / update-ca-certificates /
// 浏览器自带证书库),在服务端里自动改写它们的信任库既不可移植、也容易
// 越权(往系统信任库写东西属于系统级操作)。这里统一回退为人工步骤,
// 由用户在浏览器所在的那台机器上完成——那才是浏览器真正读信任库的地方。

// tlsTrustStoreName 非 Windows 平台没有自动安装的目标信任库,留空即可。
const tlsTrustStoreName = ""

// tlsTrustSupported 报告当前平台能否自动安装证书。
func tlsTrustSupported() bool { return false }

// tlsTrustInstall 在非 Windows 平台不可用。
func tlsTrustInstall(certPath string) (store string, output string, err error) {
	return "", "", errTLSTrustUnsupported
}
