//go:build !windows

package main

import (
	"os"
	"path/filepath"
)

// finalPath 解析路径中的符号链接,返回真实路径。
//
// Windows 侧用 GetFinalPathNameByHandleW(能解析 junction);Unix 侧
// filepath.EvalSymlinks 足够——它对不存在的路径返回 *PathError,
// 满足 errors.Is(err, os.ErrNotExist),与 store.go 的 resolveRealPath 配合不变。
func finalPath(p string) (string, error) {
	real, err := filepath.EvalSymlinks(p)
	if err != nil {
		return "", err
	}
	return filepath.Clean(real), nil
}

// isReparsePath 在非 Windows 平台恒为 false:reparse point 是 Windows 的概念。
func isReparsePath(p string) bool { return false }

// isLinkOrReparse 判断一个条目是否应被视为链接。
//
// Unix 侧只看 mode 位(符号链接);Windows 侧还要看 reparse point 属性,
// 因为 junction 在 mode 上通常显示为目录。
func isLinkOrReparse(p string, info os.FileInfo) bool {
	if info != nil && info.Mode()&os.ModeSymlink != 0 {
		return true
	}
	return isReparsePath(p)
}
