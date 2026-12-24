//go:build windows

package main

import "testing"

// 回归：更新助手曾用 DETACHED_PROCESS（0x8），PowerShell 5.1 在无控制台时会静默退出、不执行脚本。
// 必须使用 CREATE_NO_WINDOW（0x08000000）并保留 CREATE_NEW_PROCESS_GROUP（0x200）。
func TestUpdateHelperCreationFlagsNoDetachedProcess(t *testing.T) {
	const detachedProcess = 0x00000008
	const createNoWindow = 0x08000000
	const createNewProcessGroup = 0x00000200
	if updateHelperCreationFlags&detachedProcess != 0 {
		t.Fatalf("update helper must not use DETACHED_PROCESS: 0x%X", updateHelperCreationFlags)
	}
	if updateHelperCreationFlags&createNoWindow == 0 {
		t.Fatalf("update helper must use CREATE_NO_WINDOW: 0x%X", updateHelperCreationFlags)
	}
	if updateHelperCreationFlags&createNewProcessGroup == 0 {
		t.Fatalf("update helper must use CREATE_NEW_PROCESS_GROUP: 0x%X", updateHelperCreationFlags)
	}
}