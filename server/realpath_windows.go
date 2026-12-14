//go:build windows

package main

import (
	"fmt"
	"os"
	"strings"
	"syscall"
	"unsafe"
)

var procGetFinalPathNameByHandleW = modkernel32.NewProc("GetFinalPathNameByHandleW")

// finalPath 通过文件句柄获取路径的最终位置:Windows 内核会一并解析符号链接与 junction。
// filepath.EvalSymlinks 在 Windows 上既不解析 junction,穿过 junction 的路径还会报错,
// 因此统一用句柄方式判断真实边界。
func finalPath(p string) (string, error) {
	f, err := os.Open(p)
	if err != nil {
		return "", err
	}
	defer f.Close()

	h := syscall.Handle(f.Fd())
	n, _, _ := procGetFinalPathNameByHandleW.Call(uintptr(h), 0, 0, 0)
	if n == 0 {
		return "", fmt.Errorf("无法解析真实路径: %s", p)
	}
	buf := make([]uint16, int(n)+1)
	n, _, _ = procGetFinalPathNameByHandleW.Call(
		uintptr(h), uintptr(unsafe.Pointer(&buf[0])), uintptr(len(buf)), 0)
	if n == 0 || int(n) >= len(buf) {
		return "", fmt.Errorf("无法解析真实路径: %s", p)
	}
	real := syscall.UTF16ToString(buf[:n])
	// GetFinalPathNameByHandle 返回 \\?\C:\... 或 \\?\UNC\server\share\...
	if strings.HasPrefix(real, `\\?\UNC\`) {
		return `\\` + strings.TrimPrefix(real, `\\?\UNC\`), nil
	}
	if strings.HasPrefix(real, `\\?\`) {
		return strings.TrimPrefix(real, `\\?\`), nil
	}
	return real, nil
}

// isReparsePath 报告路径是否带 reparse point 属性(符号链接 / junction / mount point)。
// Go 的 mode 位在 Windows 上不一定标记 junction,必须同时看文件属性。
func isReparsePath(p string) bool {
	ptr, err := syscall.UTF16PtrFromString(p)
	if err != nil {
		return false
	}
	attrs, err := syscall.GetFileAttributes(ptr)
	if err != nil {
		return false
	}
	return attrs&syscall.FILE_ATTRIBUTE_REPARSE_POINT != 0
}

// isLinkOrReparse 判断一个条目是否应被视为链接;junction 在 mode 上通常显示为目录,
// 因此额外检查 reparse point 属性,避免递归复制时跟随到库外。
func isLinkOrReparse(p string, info os.FileInfo) bool {
	if info != nil && info.Mode()&os.ModeSymlink != 0 {
		return true
	}
	return isReparsePath(p)
}
