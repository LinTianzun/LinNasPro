//go:build windows

package main

import (
	"context"
	"os/exec"
	"strings"
	"time"
)

// Windows 上可以自动把证书装进本机信任库,用的是系统自带的 certutil。
//
// 选当前用户(CurrentUser)而不是本机(LocalMachine)有两个原因:
//  1. 装当前用户不需要管理员权限,服务端以普通用户身份运行时也能成功;
//  2. 只影响「跑服务端这台电脑的这个用户」,不会动整机的信任库,风险可控。
//
// 浏览器(Chrome / Edge)读的是当前用户的证书库,所以装到 CurrentUser\Root
// 正好生效;Firefox 有自己的库,需要在它内部单独导入(见 docs/TLS.md §六)。

// tlsTrustStoreName 是写入的证书库名(CurrentUser\Root)。
const tlsTrustStoreName = "CurrentUser\\Root"

// tlsTrustSupported 报告当前平台能否自动安装证书。
func tlsTrustSupported() bool { return true }

// tlsTrustInstall 用 certutil 把证书装进当前用户的受信任根证书库。
//
// 返回写入的库名、命令输出与错误;失败时 output 仍带 certutil 的原始输出,
// 便于用户判断是「权限不足」还是「证书本身有问题」。
func tlsTrustInstall(certPath string) (store string, output string, err error) {
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	// certutil -user -addstore Root <file>
	cmd := exec.CommandContext(ctx, "certutil.exe", "-user", "-addstore", "Root", certPath)
	cmd.SysProcAttr = hiddenProcAttr()
	// certutil 的成功/失败都写在 stdout,stderr 只是附加说明,两边都收。
	out, runErr := cmd.CombinedOutput()
	text := strings.TrimSpace(string(out))
	if len(text) > 2000 {
		text = text[:2000] + "…"
	}
	if runErr != nil {
		return tlsTrustStoreName, text, runErr
	}
	// certutil 失败时也会返回 0(它把结果写在输出里),所以还要看输出里的关键字。
	lowered := strings.ToLower(text)
	if strings.Contains(lowered, "error") || strings.Contains(lowered, "失败") {
		return tlsTrustStoreName, text, errTLSTrustFailed(text)
	}
	return tlsTrustStoreName, text, nil
}
