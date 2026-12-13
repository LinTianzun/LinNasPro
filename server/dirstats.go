package main

import (
	"context"
	"io/fs"
	"path/filepath"
	"strings"
)

// dirStats 递归统计一个目录下的文件数 / 目录数 / 总字节数,
// 跳过隐私保险箱、回收站、系统隐藏项与「已排除」子目录。
//
// 说明:/api/size 与 /api/info 共用这一份实现,保证两条路径数字完全一致。
//
// 性能:优先查 index.db 的 files 表按虚拟路径前缀汇总(只读索引,不遍历磁盘),
// 索引缺失 / 未就绪(未扫描或正在扫描)/ 过期(IndexRefreshSeconds 窗口的 3 倍,
// 至少 10 分钟无写入活动)/ 查询失败时,回落到 dirStatsWalk 走文件系统遍历。
// 两条路径使用完全相同的过滤语义(保险箱 / 回收站 / 系统隐藏项 / Exclude / .part),
// 因此给出的 files / dirs / bytes 必然一致。
//
// ctx 用于在客户端断开时中止遍历或提前放弃查询。
func (s *Server) dirStats(ctx context.Context, lib *Library, abs string) (files, dirs, bytes int64) {
	if s.dirStatsIndexReady() {
		if f, d, b, ok := s.dirStatsFromIndex(ctx, lib, abs); ok {
			return f, d, b
		}
	}
	return s.dirStatsWalk(ctx, lib, abs)
}

// dirStatsIndexReady 判断索引是否可用于目录统计:索引存在、未在扫描、已扫描过,
// 且最近有活动(避免拿很久以前、可能与磁盘不符的快照回答「现在多大」)。
func (s *Server) dirStatsIndexReady() bool {
	if s.index == nil {
		return false
	}
	refresh := 0
	if s.cfg != nil {
		refresh = s.cfg.IndexRefreshSeconds
	}
	return s.index.dirStatsIndexReady(refresh)
}

// dirStatsFromIndex 用 index.db 的 files 表按虚拟路径前缀汇总。
//
// base 为该目录的虚拟路径;其下所有条目 path 都以 "base/" 开头。用
// path >= base+"/" AND path < base+"0" 的区间(ASCII 中 '/'+1 == '0')取代
// LIKE 'base/%'，既能走 (lib_id, path) 索引避免前导通配全表扫，
// 又天然排除库根自身那一行。索引中已不含保险箱 / 回收站 / 系统隐藏项 /
// Exclude 子树 / .part 文件,与 WalkDir 路径口径一致。
func (s *Server) dirStatsFromIndex(ctx context.Context, lib *Library, abs string) (files, dirs, bytes int64, ok bool) {
	if ctx != nil {
		select {
		case <-ctx.Done():
			return 0, 0, 0, false
		default:
		}
	}
	base := VirtualPath(lib, abs)
	prefix := base + "/"
	const q = `SELECT COALESCE(SUM(CASE WHEN is_dir = 0 THEN 1 ELSE 0 END), 0),
	                  COALESCE(SUM(CASE WHEN is_dir = 1 THEN 1 ELSE 0 END), 0),
	                  COALESCE(SUM(CASE WHEN is_dir = 0 THEN size ELSE 0 END), 0)
	           FROM files WHERE lib_id = ? AND path >= ? AND path < ?`
	if err := s.index.db.QueryRow(q, lib.ID, prefix, base+"0").Scan(&files, &dirs, &bytes); err != nil {
		return 0, 0, 0, false
	}
	return files, dirs, bytes, true
}

// dirStatsWalk 是索引不可用时的兜底实现:遍历文件系统统计。
func (s *Server) dirStatsWalk(ctx context.Context, lib *Library, abs string) (files, dirs, bytes int64) {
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
			// 与索引口径对齐:系统隐藏目录也不计入。
			if isSystemHiddenEntry(d.Name(), true) {
				return filepath.SkipDir
			}
			dirs++
			return nil
		}
		// 与索引口径对齐:系统隐藏文件与 .part 上传临时文件都不计入。
		if isSystemHiddenEntry(d.Name(), false) {
			return nil
		}
		if strings.HasSuffix(strings.ToLower(d.Name()), ".part") {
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
