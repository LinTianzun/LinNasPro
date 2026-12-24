//go:build windows

package main

import (
	"os/exec"
	"syscall"
)

// platformSupportsApply Windows 才能自替换正在运行的 exe。
func platformSupportsApply() bool { return true }

// updateHelperCreationFlags 控制更新助手 PowerShell 的进程创建方式：
// CREATE_NO_WINDOW 让助手没有可见控制台窗口，CREATE_NEW_PROCESS_GROUP 让它独立于服务端进程组。
// 注意不能用 DETACHED_PROCESS（0x8）：Windows PowerShell 5.1 在没有控制台时启动后会立刻静默退出，
// 脚本一行都不会执行，导致「服务端已退出但 exe 没被替换」。
const updateHelperCreationFlags = 0x08000000 | 0x00000200 // CREATE_NO_WINDOW | CREATE_NEW_PROCESS_GROUP

// spawnUpdateHelper 用 PowerShell 启动后台替换脚本：无黑框、独立进程组，服务端退出后继续执行。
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
		CreationFlags: updateHelperCreationFlags,
	}
	return cmd.Start()
}