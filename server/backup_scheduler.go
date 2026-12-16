package main

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"
)

func archiveStats(target string) (int, int64) {
	target = strings.TrimSpace(target)
	if target == "" {
		return 0, 0
	}
	matches, err := filepath.Glob(filepath.Join(target, "linnas-backup-*"+backupArchiveExt))
	if err != nil {
		return 0, 0
	}
	var bytes int64
	for _, p := range matches {
		if info, err := os.Stat(p); err == nil {
			bytes += info.Size()
		}
	}
	return len(matches), bytes
}

// backupStaleLimit 是没有成功备份多久后判定为异常:取 2 倍间隔,且不少于 48 小时。
func backupStaleLimit(cfg *Config) time.Duration {
	limit := time.Duration(cfg.BackupIntervalHours) * 2 * time.Hour
	if limit < 48*time.Hour {
		limit = 48 * time.Hour
	}
	return limit
}

// backupDrillDays 返回配置的演练周期(天),并夹到 [0, maxBackupDrillDays]。
func backupDrillDays(cfg *Config) int {
	if cfg == nil {
		return 0
	}
	d := cfg.BackupDrillDays
	if d < 0 {
		d = 0
	}
	if d > maxBackupDrillDays {
		d = maxBackupDrillDays
	}
	return d
}

// backupAlerts 根据配置与最近结果生成健康告警与完成通知:
//   - 未配置目标目录 / 最近一次失败 → warn(一直保留到恢复或成功)
//   - 最近成功距今超过 backupStaleLimit → warn(stale)
//   - 成功发生在 1 小时内 → info(完成通知,随后自动恢复)
//   - 恢复演练失败 → warn(含原因);演练通过且发生在 1 小时内 → info
//
// 演练告警使用固定 ID(backup:drill-failed / backup:drill-ok),因此反复
// 计算不会产生重复条目;info 只在演练后 1 小时内出现,避免周期性刷屏。
func (s *Server) backupAlerts() []overviewAlert {
	if s.cfg == nil || s.backup == nil || !s.cfg.BackupEnabled {
		return nil
	}
	var out []overviewAlert
	if strings.TrimSpace(s.cfg.BackupTarget) == "" {
		return []overviewAlert{{ID: "backup:config", Level: "warn", Text: "异地备份已启用,但未设置目标目录"}}
	}
	last := s.backup.lastRun()
	if last != nil && !last.OK {
		text := "异地备份失败"
		if last.Error != "" {
			text += ": " + last.Error
		}
		text += "(最近尝试 " + time.Unix(last.FinishedAt, 0).Format("01-02 15:04") + ")"
		out = append(out, overviewAlert{ID: "backup:failed", Level: "warn", Text: text})
	} else if success := s.backup.lastSuccess(); success != nil {
		age := time.Since(time.Unix(success.FinishedAt, 0))
		if age >= backupStaleLimit(s.cfg) {
			out = append(out, overviewAlert{
				ID:    "backup:stale",
				Level: "warn",
				Text:  fmt.Sprintf("异地备份已 %d 小时未成功,请检查备份目录与调度是否正常", int(age.Hours())),
			})
		} else if age < time.Hour {
			out = append(out, overviewAlert{
				ID:    "backup:success",
				Level: "info",
				Text: fmt.Sprintf("异地备份完成:%s(%d 个文件,%.1f MB)",
					time.Unix(success.FinishedAt, 0).Format("01-02 15:04"), success.Files,
					float64(success.Bytes)/(1024*1024)),
			})
		}
	}
	out = append(out, s.backupDrillAlerts()...)
	return out
}

// backupDrillAlerts 把最近一次恢复演练结果转换成告警:
//   - 演练失败 → warn,带上失败原因,直到下一次演练成功;
//   - 演练通过且发生在 1 小时内 → 一条 info(成功通知,1 小时内不重复)。
func (s *Server) backupDrillAlerts() []overviewAlert {
	if s.cfg == nil || s.backup == nil {
		return nil
	}
	if backupDrillDays(s.cfg) <= 0 {
		return nil
	}
	last := s.backup.lastDrill()
	if last == nil {
		return nil
	}
	if !last.OK {
		text := "备份恢复演练失败"
		if last.Error != "" {
			text += ": " + last.Error
		}
		text += "(最近演练 " + time.Unix(last.FinishedAt, 0).Format("01-02 15:04") + ")"
		return []overviewAlert{{ID: "backup:drill-failed", Level: "warn", Text: text}}
	}
	if time.Since(time.Unix(last.FinishedAt, 0)) < time.Hour {
		return []overviewAlert{{
			ID:    "backup:drill-ok",
			Level: "info",
			Text: fmt.Sprintf("备份恢复演练通过:%s(%d 个文件)",
				time.Unix(last.FinishedAt, 0).Format("01-02 15:04"), last.Files),
		}}
	}
	return nil
}

// ---- 定时调度 ----

// startBackupScheduler 启动后台调度:每 5 分钟检查一次是否到点。
// 同一个循环里也检查「恢复演练」是否到点,避免再起一个后台协程。
func (s *Server) startBackupScheduler() {
	go func() {
		time.Sleep(3 * time.Minute)
		for {
			s.maybeRunScheduledBackup()
			s.maybeRunScheduledDrill(time.Now())
			time.Sleep(5 * time.Minute)
		}
	}()
}

// maybeRunScheduledBackup 在启用且到点(或上次失败已过 30 分钟)时启动一次备份。
func (s *Server) maybeRunScheduledBackup() {
	if s.cfg == nil || s.backup == nil || !s.cfg.BackupEnabled {
		return
	}
	if strings.TrimSpace(s.cfg.BackupTarget) == "" {
		return
	}
	if s.backup.isRunning() {
		return
	}
	interval := time.Duration(s.cfg.BackupIntervalHours) * time.Hour
	last := s.backup.lastRun()
	if last != nil {
		ref := time.Unix(last.FinishedAt, 0)
		if last.OK {
			if time.Since(ref) < interval {
				return
			}
		} else if time.Since(ref) < backupFailureWait {
			return
		}
	}
	s.backup.startAsync(s, "schedule")
}

// drillDue 判断当前是否该做一次恢复演练(纯判定,now 可注入便于测试)。
//   - 演练开关关闭(<=0)→ 不演练;
//   - 还没有成功快照 → 没东西可校验,不演练;
//   - 上次演练距今不足 N 天 → 不演练;
//   - 备份/演练正在运行 → 让路。
func (s *Server) drillDue(now time.Time) bool {
	if s.cfg == nil || s.backup == nil {
		return false
	}
	days := backupDrillDays(s.cfg)
	if days <= 0 {
		return false
	}
	if s.backup.isRunning() || s.backup.drillIsRunning() {
		return false
	}
	if s.backup.lastSuccess() == nil {
		return false
	}
	if last := s.backup.lastDrill(); last != nil {
		interval := time.Duration(days) * 24 * time.Hour
		if now.Sub(time.Unix(last.FinishedAt, 0)) < interval {
			return false
		}
	}
	return true
}

// maybeRunScheduledDrill 在到点且无并发任务时后台启动一次恢复演练,返回是否已触发。
func (s *Server) maybeRunScheduledDrill(now time.Time) bool {
	if !s.drillDue(now) {
		return false
	}
	return s.backup.startDrillAsync(s, now)
}
