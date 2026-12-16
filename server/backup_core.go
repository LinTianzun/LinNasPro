package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

const (
	backupMagic       = "LNBK"
	backupFormat      = 1
	backupChunkSize   = 1 << 20 // 1 MiB / 块
	backupHeaderSize  = 4 + 1 + 1 + 16 + 8 + 4
	backupKDFIter     = 120000
	backupKDFKeyLen   = 32
	backupTagSize     = 16 // GCM 默认 tag 长度
	backupArchiveExt  = ".lnbak"
	backupHistorySize = 20
	backupFailureWait = 30 * time.Minute
)

// backupStateFiles 与 scripts/linnas-state.ps1 的 LinnasStateFiles 保持一致
// (数据库与目录通配单独处理,见 collectBackupEntries)。
var backupStateFiles = []string{
	"config.json",
	"users.json",
	"sessions.json",
	"shares.json",
	"audit.log",
	"vault.json",
	"alerts.json",
	"patrol.json",
	"playback.json",
	"organize.json",
	"organize/jobs.json",
	"inbox.json",
	"linnas.log",
}

// backupRun 是一次备份的结果记录。
type backupRun struct {
	ID         string `json:"id"`
	StartedAt  int64  `json:"startedAt"`
	FinishedAt int64  `json:"finishedAt"`
	OK         bool   `json:"ok"`
	Trigger    string `json:"trigger"` // schedule | manual
	File       string `json:"file"`    // 目标目录下的归档文件名
	Bytes      int64  `json:"bytes"`
	Files      int    `json:"files"`
	Encrypted  bool   `json:"encrypted"`
	Error      string `json:"error,omitempty"`
}

type backupHistoryDoc struct {
	Runs      []backupRun        `json:"runs"`
	LastDrill *backupDrillResult `json:"lastDrill,omitempty"`
}

// backupDrillResult 是一次「恢复演练」(校验最近一次成功归档)的结果记录。
// 与 backupRun 不同,演练只读取归档做完整性校验,绝不写入/覆盖任何在线数据。
type backupDrillResult struct {
	StartedAt  int64  `json:"startedAt"`
	FinishedAt int64  `json:"finishedAt"`
	OK         bool   `json:"ok"`
	File       string `json:"file"`
	Files      int    `json:"files"`
	Checked    int    `json:"checked"`
	Error      string `json:"error,omitempty"`
}

// backupManager 负责备份历史、单飞状态与目标目录操作。
type backupManager struct {
	mu      sync.Mutex
	dataDir string
	path    string
	runs    []backupRun // 最新的在前
	running bool

	// 恢复演练状态:最近一次演练结果、是否正在演练。
	lastDrillRes *backupDrillResult
	drillRunning bool
	// verifyFn 允许注入校验函数(测试用);nil 时使用真实的 verifyBackupArchive。
	verifyFn func(path, password string) (*backupVerifyReport, error)
}

func newBackupManager(dataDir string) *backupManager {
	b := &backupManager{dataDir: dataDir, path: filepath.Join(dataDir, "backup_history.json")}
	b.load()
	return b
}

func (b *backupManager) load() {
	raw, err := os.ReadFile(b.path)
	if err != nil {
		return
	}
	var doc backupHistoryDoc
	if json.Unmarshal(raw, &doc) == nil {
		b.runs = doc.Runs
		b.lastDrillRes = doc.LastDrill
	}
}

func (b *backupManager) saveLocked() {
	if len(b.runs) > backupHistorySize {
		b.runs = b.runs[:backupHistorySize]
	}
	raw, err := json.MarshalIndent(backupHistoryDoc{Runs: b.runs, LastDrill: b.lastDrillRes}, "", "  ")
	if err != nil {
		return
	}
	tmp := b.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return
	}
	if err := os.Rename(tmp, b.path); err != nil {
		log.Printf("异地备份历史落盘失败: %v", err)
	}
}

func (b *backupManager) isRunning() bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.running
}

// lastRun 返回最近一次备份记录(没有则为 nil)。
func (b *backupManager) lastRun() *backupRun {
	b.mu.Lock()
	defer b.mu.Unlock()
	if len(b.runs) == 0 {
		return nil
	}
	r := b.runs[0]
	return &r
}

// lastSuccess 返回最近一次成功的备份记录。
func (b *backupManager) lastSuccess() *backupRun {
	b.mu.Lock()
	defer b.mu.Unlock()
	for _, r := range b.runs {
		if r.OK {
			rr := r
			return &rr
		}
	}
	return nil
}

// lastDrill 返回最近一次恢复演练结果(没有则为 nil)。
func (b *backupManager) lastDrill() *backupDrillResult {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.lastDrillRes == nil {
		return nil
	}
	cp := *b.lastDrillRes
	return &cp
}

// drillIsRunning 报告是否有恢复演练正在执行。
func (b *backupManager) drillIsRunning() bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.drillRunning
}

// startAsync 尝试启动一次后台备份;已有任务在运行时返回 false。
func (b *backupManager) startAsync(s *Server, trigger string) bool {
	b.mu.Lock()
	if b.running {
		b.mu.Unlock()
		return false
	}
	b.running = true
	b.mu.Unlock()
	go func() {
		run := b.execute(s, trigger)
		b.mu.Lock()
		b.runs = append([]backupRun{run}, b.runs...)
		b.saveLocked()
		b.running = false
		b.mu.Unlock()
	}()
	return true
}

// runNow 同步执行一次备份,只用于测试与内部调用。
func (b *backupManager) runNow(s *Server, trigger string) backupRun {
	run := b.execute(s, trigger)
	b.mu.Lock()
	b.runs = append([]backupRun{run}, b.runs...)
	b.saveLocked()
	b.mu.Unlock()
	return run
}

// runDrill 对最近一次成功备份做一次恢复演练:只读校验归档,不覆盖在线数据。
// 结果写入 lastDrillRes(落盘),并返回。任何失败都会写入 res.Error,不会 panic。
func (b *backupManager) runDrill(s *Server, now time.Time) backupDrillResult {
	res := backupDrillResult{StartedAt: now.Unix()}
	verify := b.verifyFn
	if verify == nil {
		verify = verifyBackupArchive
	}
	finish := func(err error) {
		res.FinishedAt = time.Now().Unix()
		if err != nil {
			res.OK = false
			res.Error = err.Error()
		}
		b.recordDrill(res)
	}
	success := b.lastSuccess()
	if success == nil {
		finish(errors.New("还没有可校验的备份归档"))
		return res
	}
	res.File = success.File
	target, err := prepareBackupTarget(s.cfg.BackupTarget, s.cfg.DataDir)
	if err != nil {
		finish(err)
		return res
	}
	report, err := verify(filepath.Join(target, success.File), s.cfg.BackupPassword)
	if err != nil {
		finish(err)
		return res
	}
	res.Files = report.Files
	res.Checked = report.Checked
	if !report.OK {
		msg := "归档校验未通过"
		if len(report.Mismatches) > 0 {
			msg = "校验不一致: " + strings.Join(report.Mismatches, ", ")
		}
		finish(errors.New(msg))
		return res
	}
	res.OK = true
	finish(nil)
	return res
}

// recordDrill 保存最近一次演练结果并落盘(受 mu 保护)。
func (b *backupManager) recordDrill(res backupDrillResult) {
	b.mu.Lock()
	defer b.mu.Unlock()
	cp := res
	b.lastDrillRes = &cp
	b.saveLocked()
}

// startDrillAsync 启动一次后台演练(单飞);已有演练在跑时返回 false。
func (b *backupManager) startDrillAsync(s *Server, now time.Time) bool {
	b.mu.Lock()
	if b.drillRunning {
		b.mu.Unlock()
		return false
	}
	b.drillRunning = true
	b.mu.Unlock()
	go func() {
		b.runDrill(s, now)
		b.mu.Lock()
		b.drillRunning = false
		b.mu.Unlock()
	}()
	return true
}

// execute 执行一次完整备份:收集状态 → 打包加密 → 原子改名 → 轮换旧归档。
// 任何失败都会写入 run.Error 并记录日志,不会 panic。
func (b *backupManager) execute(s *Server, trigger string) backupRun {
	run := backupRun{ID: randHex(6), StartedAt: time.Now().Unix(), Trigger: trigger}
	fail := func(err error) backupRun {
		run.FinishedAt = time.Now().Unix()
		run.OK = false
		run.Error = err.Error()
		log.Printf("异地备份失败(%s): %v", trigger, err)
		return run
	}
	target, err := prepareBackupTarget(s.cfg.BackupTarget, s.cfg.DataDir)
	if err != nil {
		return fail(err)
	}
	run.Encrypted = strings.TrimSpace(s.cfg.BackupPassword) != ""

	tmpDir, err := os.MkdirTemp("", "linnas-backup-")
	if err != nil {
		return fail(err)
	}
	defer os.RemoveAll(tmpDir)

	entries, err := s.collectBackupEntries(tmpDir)
	if err != nil {
		return fail(err)
	}

	name := nextBackupName(target, time.Now())
	tmpPath := filepath.Join(target, "."+name+".part")
	f, err := os.OpenFile(tmpPath, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o600)
	if err != nil {
		return fail(fmt.Errorf("无法写入备份目录: %w", err))
	}
	if err := writeBackupStream(f, s.cfg.BackupPassword, entries); err != nil {
		_ = f.Close()
		_ = os.Remove(tmpPath)
		return fail(err)
	}
	if err := f.Sync(); err != nil {
		_ = f.Close()
		_ = os.Remove(tmpPath)
		return fail(err)
	}
	if err := f.Close(); err != nil {
		_ = os.Remove(tmpPath)
		return fail(err)
	}
	finalPath := filepath.Join(target, name)
	if err := os.Rename(tmpPath, finalPath); err != nil {
		_ = os.Remove(tmpPath)
		return fail(err)
	}

	run.FinishedAt = time.Now().Unix()
	run.OK = true
	run.File = name
	run.Files = len(entries)
	if info, statErr := os.Stat(finalPath); statErr == nil {
		run.Bytes = info.Size()
	}
	pruneBackups(target, s.cfg.BackupKeep)
	log.Printf("异地备份完成: %s (%d 个文件, %.1f MB, 加密=%v)",
		finalPath, run.Files, float64(run.Bytes)/(1024*1024), run.Encrypted)
	return run
}

// prepareBackupTarget 校验并准备备份目录,返回绝对路径。
