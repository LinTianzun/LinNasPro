//go:build windows

package main

import "syscall"

// modkernel32 是 Win32 内核 API 的入口。
//
// 所有 Windows 专有的调用都收拢在带 //go:build windows 的文件里,
// 这样 Linux / macOS 构建不会因为这些符号缺失而失败
// (CI 的 go-race job 跑在 ubuntu 上,服务端必须能在 Linux 编译通过)。
var modkernel32 = syscall.NewLazyDLL("kernel32.dll")
