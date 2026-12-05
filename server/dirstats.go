package main

import (
	"context"
	"io/fs"
	"path/filepath"
)

// dirStats 递归统计一个目录下的文件数 / 目录数 / 总字节数,
// 跳过隐私保险箱、回收站与「已排除」子目录。
//
// 说明:/api/size 与 /api/info 原来各自维护一份完全相同的 WalkDir 逻辑,
// 任何过滤规则调整都要改两处,极易漏改导致两条路径的统计口径不一致。
// 这里统一成一份实现。
//
// 为什么不用索引库(server/files 表)做汇总:索引是「上次扫描时」的快照,
// 直接拿它回答「这个目录现在多大」会返回过期数字;而 Windows 上
// filepath.WalkDir 走的是 FindFirstFile/FindNextFile,每个目录一次系统调用,
// 目录项里已带文件大小,d.Info() 不再额外 stat——因此按目录遍历本身并不慢,
// 换索引拿不到性能收益却要付出正确性代价。
//
// ctx 用于在客户端断开时中止遍历:超大目录(十万级)遍历耗时可达数秒,
// 用户切走页面后没必要继续烧磁盘。
func (s *Server) dirStats(ctx context.Context, lib *Library, abs string) (files, dirs, bytes int64) {
	vaultDir := s.vaultDir()
	_ = filepath.WalkDir(abs, func(p string, d fs.DirEntry, werr error) error {
		if werr != nil {
			return nil // 读不到的条目跳过,不影响其余统计
		}
		if ctx != nil {
			select {
			case <-ctx.Done():
				return filepath.SkipAll
			default:
			}
		}
		if d.IsDir() {
			if p == abs {
				return nil
			}
			if vaultDir != "" && withinRoot(vaultDir, p) {
				return filepath.SkipDir
			}
			if s.inTrash(p) || s.cfg.ExcludedAbs(lib, p) {
				return filepath.SkipDir
			}
			dirs++
			return nil
		}
		files++
		if fi, e := d.Info(); e == nil {
			bytes += fi.Size()
		}
		return nil
	})
	return files, dirs, bytes
}
