//go:build windows

package main

import (
	"os/exec"
	"syscall"
)

// platformSupportsApply Windows 才能自替换正在运行的 exe。
func platformSupportsApply() bool { return true }

// spawnUpdateHelper 用 PowerShell 启动后台替换脚本；CREATE_NO_WINDOW 避免弹出黑框，
// DETACHED_PROCESS 让助手不随服务端退出而结束。
func spawnUpdateHelper(scriptPath string, args []string) error {
	cmdArgs := append([]string{
		"-NoProfile",
		"-ExecutionPolicy", "Bypass",
		"-WindowStyle", "Hidden",
		"-File", scriptPath,
	}, args...)
	cmd := exec.Command("powershell.exe", cmdArgs...)
	cmd.SysProcAttr = &syscall.SysProcAttr{
		HideWindow:    true,
		CreationFlags: 0x00000008 | 0x00000200, // DETACHED_PROCESS | CREATE_NEW_PROCESS_GROUP
	}
	return cmd.Start()
}
