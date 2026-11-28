package main

import (
	"os"
	"path/filepath"
)

// 数据目录的命名与解析规则。详见 docs/COEXISTENCE.md §5。
//
// 目标:全新安装一律落在 linnaspro-data/,与上游 LinNAS 的 linnas-data/ 分开;
// 已经部署过旧版本的机器则继续沿用旧目录,避免升级后「数据看起来丢了」。
const (
	dataDirName       = "linnaspro-data"
	legacyDataDirName = "linnas-data"

	dataDirEnv       = "LINNASPRO_DATA"
	legacyDataDirEnv = "LINNAS_DATA"
)

// resolveDataDir 按以下优先级返回数据目录:
//
//  1. LINNASPRO_DATA            —— 新变量,最高优先级
//  2. LINNAS_DATA               —— 旧变量,保留兼容
//  3. <exe 目录>/linnaspro-data —— 新默认
//  4. <exe 目录>/linnas-data    —— 仅当 3 不存在且 4 存在时沿用(旧版升级)
func resolveDataDir() string {
	if dir := os.Getenv(dataDirEnv); dir != "" {
		return dir
	}
	if dir := os.Getenv(legacyDataDirEnv); dir != "" {
		return dir
	}

	base := "."
	if exe, err := os.Executable(); err == nil {
		base = filepath.Dir(exe)
	}
	return resolveDataDirIn(base)
}

// resolveDataDirIn 是 resolveDataDir 的纯函数内核,便于单测。
func resolveDataDirIn(base string) string {
	next := filepath.Join(base, dataDirName)
	if dirExists(next) {
		return next
	}
	legacy := filepath.Join(base, legacyDataDirName)
	if dirExists(legacy) {
		return legacy
	}
	return next
}

func dirExists(path string) bool {
	st, err := os.Stat(path)
	return err == nil && st.IsDir()
}
