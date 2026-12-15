package main

import (
	"io/fs"
	"log"
	"path/filepath"
	"strings"
	"time"
)

// startHousekeeping 启动后台维护任务:进程启动 2 分钟后执行一次,之后每 6 小时执行一次。
// 负责:按保留天数自动清理回收站、按上限淘汰转码缓存、清理过期的保险箱会话。
// 这些任务都是「尽力而为」,失败只记录日志,不影响主服务。
func (s *Server) startHousekeeping() {
	go func() {
		time.Sleep(2 * time.Minute)
		s.runHousekeeping()
		ticker := time.NewTicker(6 * time.Hour)
		defer ticker.Stop()
		for range ticker.C {
			s.runHousekeeping()
		}
	}()
}

// runHousekeeping 立即执行一轮维护清理。
func (s *Server) runHousekeeping() {
	if days := s.cfg.TrashRetentionDays; days > 0 {
		if n := s.cleanTrashByAge(days); n > 0 {
			log.Printf("回收站自动清理: 删除 %d 项(保留 %d 天)", n, days)
		}
	}
	// 容量上限:按最旧优先淘汰,始终保留最新一项(见 cleanTrashBySize)。
	if mb := s.cfg.TrashMaxMB; mb > 0 {
		if n, freed := s.cleanTrashBySize(int64(mb) * 1024 * 1024); n > 0 {
			log.Printf("回收站超出容量上限 %d MB: 淘汰 %d 项,释放 %.1f MB", mb, n, float64(freed)/(1024*1024))
		}
	}
	if mb := s.cfg.TranscodeCacheMB; mb > 0 {
		if r, freed := s.trimTranscodeCache(mb); r > 0 {
			log.Printf("转码缓存自动淘汰: %d 个文件,释放 %.1f MB", r, float64(freed)/(1024*1024))
		}
	}
	if n := pruneVaultSessions(); n > 0 {
		log.Printf("清理过期保险箱会话: %d 个", n)
	}
	if legacy, stale := s.cleanThumbCache(); legacy+stale > 0 {
		log.Printf("缩略图缓存清理: 旧版明文 %d 个,长期未访问 %d 个", legacy, stale)
	}
	// 清理 24 小时没有活动的上传会话及其 .part 临时文件。
	if s.uploads != nil {
		if n := s.uploads.cleanupIdle(time.Now().Add(-24 * time.Hour), func(ownerKey, taskID string) {
			// 会话超时回收后 .part 已删、无法续传,任务标记 failed(进度保留)。
			s.tasks.setState(ownerKey, taskID, TaskFailed, "上传会话超时被清理")
		}); n > 0 {
			log.Printf("清理超时上传会话: %d 个", n)
		}
	}
	// 清理已过期的上传收集箱及其待审核文件。
	if s.inbox != nil {
		if n := s.inbox.purgeExpired(time.Now()); n > 0 {
			log.Printf("清理过期上传收集箱: %d 个", n)
		}
	}
	// 清理超过 24h 的打包下载临时 zip(transfers/)。
	if n := s.cleanupTransfers(24 * time.Hour); n > 0 {
		log.Printf("清理过期打包下载临时文件: %d 个", n)
	}
	// 清理对话空间孤立附件;设置保留期时即使尚未访问会话也打开数据库执行过期清理。
	sp := s.space
	if s.cfg.SpaceRetentionDays > 0 {
		sp = s.spaceStore()
	}
	if sp != nil {
		if n, err := sp.cleanupOrphans(time.Now().Add(-spaceOrphanTTL)); err != nil {
			log.Printf("清理对话空间孤立附件失败: %v", err)
		} else if n > 0 {
			log.Printf("清理未发送的对话附件: %d 个", n)
		}
		if days := s.cfg.SpaceRetentionDays; days > 0 {
			messages, atts, err := sp.cleanup("", time.Now().AddDate(0, 0, -days), false)
			if err != nil {
				log.Printf("清理过期对话失败: %v", err)
			} else if messages > 0 || len(atts) > 0 {
				freed := sp.removeAttachmentFiles(atts)
				log.Printf("过期对话清理: %d 条消息,%d 个附件,释放 %.1f MB",
					messages, len(atts), float64(freed)/(1024*1024))
			}
		}
	}
	// 清理各存储库中 7 天内没有任何修改的孤立 .part 文件(崩溃/强制关闭的残留)。
	if n := s.cleanOrphanParts(7 * 24 * time.Hour); n > 0 {
		log.Printf("清理孤立上传临时文件: %d 个", n)
	}
	// 定期压实索引 WAL,避免 -wal 文件无限增长;失败只记日志。
	_ = s.checkpointIndex()
}

// cleanOrphanParts 遍历所有存储库根目录,清理修改时间早于 maxAge 的孤立 *.part 文件。
// 遍历中的错误一律忽略,返回实际处理(移入回收站)的文件数量。
//
// P0-3 白名单:① 活跃上传会话正在写的 .part(会话的 DestAbs+".part")一律跳过,不管多旧;
// ② 回收站(.linNasTrash)与保险箱(.linNasVault)内部的文件不由这里清理,整棵子树跳过;
// ③ 命中文件不再 os.Remove 硬删,而是 moveToTrash 进回收站(可恢复)并写审计。
func (s *Server) cleanOrphanParts(maxAge time.Duration) int {
	if s.cfg == nil {
		return 0
	}
	cutoff := time.Now().Add(-maxAge)
	active := map[string]bool{}
	if s.uploads != nil {
		active = s.uploads.activePartPaths()
	}
	vaultDirs := s.vaultDirsAll()
	removed := 0
	for i := range s.cfg.Libraries {
		lib := s.cfg.Libraries[i]
		if strings.TrimSpace(lib.Path) == "" {
			continue
		}
		trash := trashDirForLib(lib)
		_ = filepath.WalkDir(lib.Path, func(path string, d fs.DirEntry, err error) error {
			if err != nil {
				return nil
			}
			if d.IsDir() {
				if trash != "" && withinRoot(trash, path) {
					return filepath.SkipDir
				}
				for _, vd := range vaultDirs {
					if vd != "" && withinRoot(vd, path) {
						return filepath.SkipDir
					}
				}
				return nil
			}
			if !strings.EqualFold(filepath.Ext(path), ".part") {
				return nil
			}
			if active[strings.ToLower(filepath.Clean(path))] {
				return nil // 活跃上传会话正在写,不管多旧都保留
			}
			info, statErr := d.Info()
			if statErr != nil || info.ModTime().After(cutoff) {
				return nil
			}
			if _, err := s.moveToTrash(&lib, path); err == nil {
				removed++
				if s.audit != nil {
					s.audit.Add(AuditEntry{Time: time.Now().Unix(), User: "system", Action: "清理孤立临时文件", Target: path, Status: 200})
				}
			}
			return nil
		})
	}
	return removed
}

// checkpointIndex 对索引数据库做 WAL 检查点与查询计划优化(失败只记录日志)。
// database/sql 的连接池本身是并发安全的,这里不需要额外加 Index.mu。
func (s *Server) checkpointIndex() error {
	if s.index == nil {
		return nil
	}
	var busy, logFrames, checkpointed int
	if err := s.index.db.QueryRow(`PRAGMA wal_checkpoint(TRUNCATE)`).Scan(&busy, &logFrames, &checkpointed); err != nil {
		log.Printf("索引 WAL 检查点失败: %v", err)
		return err
	}
	if _, err := s.index.db.Exec(`PRAGMA optimize`); err != nil {
		log.Printf("索引 PRAGMA optimize 失败: %v", err)
		return err
	}
	return nil
}
