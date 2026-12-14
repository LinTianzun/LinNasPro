//go:build !windows && !linux && !darwin

package main

import "fmt"

// diskUsage 在未适配的平台上不支持容量探测。
//
// 服务端正式目标平台是 Windows;Linux 仅用于 CI(race / 交叉编译),
// 这里返回错误而不是编造数字,调用方(概览 / 上传水位)会按「探测失败」处理。
func diskUsage(dir string) (free uint64, total uint64, err error) {
	return 0, 0, fmt.Errorf("当前平台不支持磁盘容量探测: %s", dir)
}
