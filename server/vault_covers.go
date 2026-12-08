package main

// 系列封面的专属目录。
//
// 「从电脑选」的封面此前直接上传到保险箱当前目录,和用户的文件混在一起——
// 既会被系列里的文件夹展开收录,也得靠 tag 标记才能对 CPU 隐藏。
// 现在从电脑选的封面统一写进保险箱根目录下的专用隐藏文件夹 vaultCoversDir,
// 该文件夹在保险箱列表 / 其他浏览入口里一律不显示,只能经由封面对应的路径读取。

import (
	"os"
	"path"
	"path/filepath"
	"strings"
)

// vaultCoversDir 封面专用文件夹名(保险箱根目录下)。以点开头,与存储库里的
// .linNasVault 一样属于系统目录,不对用户展示。
const vaultCoversDir = ".linNasCovers"

// isVaultCoversPath 判断保险箱内相对路径是否落在封面专用文件夹或其子目录里。
func isVaultCoversPath(rel string) bool {
	r := strings.TrimPrefix(strings.ReplaceAll(rel, "\\", "/"), "/")
	return r == vaultCoversDir || strings.HasPrefix(r, vaultCoversDir+"/")
}

// vaultCoverFileName 把用户本地图片的文件名收敛成保险箱里能安全落盘的名字:
// 去掉路径与点前缀、替换 Windows 非法字符、扩展名不在图片白名单里时补 .img。
// 去重交给 vaultUniqueDisplay,这里只保证「名字合法且看得出是图片」。
func vaultCoverFileName(orig string) string {
	base := strings.ReplaceAll(orig, "\\", "/")
	if i := strings.LastIndex(base, "/"); i >= 0 {
		base = base[i+1:]
	}
	base = strings.TrimPrefix(base, ".")
	base = strings.Map(func(r rune) rune {
		switch r {
		case '<', '>', ':', '"', '/', '\\', '|', '?', '*':
			return '-'
		}
		if r < 0x20 {
			return -1
		}
		return r
	}, base)
	if strings.TrimSpace(base) == "" {
		base = "cover"
	}
	ext := path.Ext(base)
	switch strings.ToLower(ext) {
	case ".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp", ".avif":
		return base
	}
	return strings.TrimSuffix(base, ext) + ext + ".img"
}

// ensureVaultCoversDir 创建封面专用文件夹并打上隐藏属性(尽力,失败不影响写入)。
func (s *Server) ensureVaultCoversDir() (string, error) {
	dir := filepath.Join(s.vaultDir(), vaultCoversDir)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return "", err
	}
	_ = hideVaultPath(dir)
	return dir, nil
}
