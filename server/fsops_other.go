//go:build !windows

package main

// logicalDrives 在非 Windows 平台返回空列表。
//
// 盘符枚举是 Windows 特有的能力(「添加目录」对话框用),
// Linux 只用于 CI,没有对应的盘符概念。
func logicalDrives() []map[string]any {
	return []map[string]any{}
}
