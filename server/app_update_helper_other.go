//go:build !windows

package main

import "errors"

// 非 Windows 平台没有可执行的 Windows 服务端 exe，也不支持自替换/回滚。
func platformSupportsApply() bool { return false }

func spawnUpdateHelper(scriptPath string, args []string) error {
	return errors.New("当前平台不支持自动替换")
}
