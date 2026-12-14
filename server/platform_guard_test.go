package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// TestWindowsOnlySymbolsArePlatformScoped 守住「Windows 专有符号必须被平台约束」这条线。
//
// 服务端正式目标平台是 Windows,但 CI 的 go-race job 跑在 ubuntu 上:
// 一旦有人在跨平台文件里写下 syscall.NewLazyDLL / syscall.UTF16PtrFromString /
// syscall.SysProcAttr{HideWindow:...} 这类 Windows 专有符号,Linux 构建会直接编译失败,
// 而本地 Windows 开发完全看不出来(go build 一直过)。这类回退必须被挡在 CI 之前。
//
// 规则:含有 Windows 专有符号的 .go 文件必须带 //go:build windows 约束
// (显式 tag,或文件名以 _windows.go 结尾——后者本身就是 Go 的 GOOS 约束)。
func TestWindowsOnlySymbolsArePlatformScoped(t *testing.T) {
	windowsOnly := []string{
		"syscall.NewLazyDLL",
		"syscall.UTF16PtrFromString",
		"syscall.UTF16ToString",
		"syscall.GetFileAttributes",
		"syscall.SysProcAttr{",
		"golang.org/x/sys/windows",
	}
	entries, err := os.ReadDir(".")
	if err != nil {
		t.Fatalf("读取 server 目录失败: %v", err)
	}
	for _, e := range entries {
		name := e.Name()
		if e.IsDir() || !strings.HasSuffix(name, ".go") {
			continue
		}
		if strings.HasSuffix(name, "_test.go") {
			continue
		}
		data, err := os.ReadFile(filepath.Clean(name))
		if err != nil {
			t.Fatalf("读取 %s 失败: %v", name, err)
		}
		src := string(data)
		var hits []string
		for _, sym := range windowsOnly {
			if strings.Contains(src, sym) {
				hits = append(hits, sym)
			}
		}
		if len(hits) == 0 {
			continue
		}
		if !windowsScoped(name, src) {
			t.Fatalf("%s 使用了 Windows 专有符号 %v,但没有 //go:build windows 约束"+
				"(文件名前缀 _windows.go 也算);Linux 构建会因此编译失败", name, hits)
		}
	}
}

// windowsScoped 判断一个源文件是否被约束到 Windows 平台。
func windowsScoped(name, src string) bool {
	if strings.HasSuffix(name, "_windows.go") {
		return true
	}
	for _, line := range strings.Split(src, "\n") {
		line = strings.TrimSpace(line)
		if strings.HasPrefix(line, "//go:build") {
			return strings.Contains(line, "windows")
		}
	}
	return false
}

// TestPlatformStubFilesAreComplete 守住每个平台分支都有实现。
//
// 拆平台文件时最容易漏的是「某个平台少一个符号」:本地 Windows 构建照过,
// CI 的 ubuntu 构建才炸。这里直接对着符号清单检查每个平台都有对应文件。
func TestPlatformStubFilesAreComplete(t *testing.T) {
	required := map[string][]string{
		"disks_windows.go":      {"diskUsage"},
		"disks_unix.go":         {"diskUsage"},
		"disks_other.go":        {"diskUsage"},
		"fsops_windows.go":      {"logicalDrives"},
		"fsops_other.go":        {"logicalDrives"},
		"realpath_windows.go":   {"finalPath", "isReparsePath", "isLinkOrReparse"},
		"realpath_other.go":     {"finalPath", "isReparsePath", "isLinkOrReparse"},
		"win32_windows.go":      {"modkernel32"},
		"tls_trust_windows.go":  {"tlsTrustSupported", "tlsTrustInstall", "tlsTrustStoreName"},
		"tls_trust_other.go":    {"tlsTrustSupported", "tlsTrustInstall", "tlsTrustStoreName"},
		"tray_windows.go":       {"hiddenProcAttr"},
		"tray_other.go":         {"hiddenProcAttr"},
		"vault_hide_windows.go": {"hideVaultPath"},
		"vault_hide_other.go":   {"hideVaultPath"},
	}
	for file, syms := range required {
		data, err := os.ReadFile(filepath.Clean(file))
		if err != nil {
			t.Errorf("缺少平台文件 %s: %v", file, err)
			continue
		}
		src := string(data)
		for _, sym := range syms {
			if !strings.Contains(src, sym) {
				t.Errorf("%s 缺少符号 %s", file, sym)
			}
		}
	}
}
