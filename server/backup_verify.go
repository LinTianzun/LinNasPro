package main

import (
	"archive/tar"
	"bufio"
	"compress/gzip"
	"crypto/aes"
	"crypto/cipher"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

func openBackupStream(src io.Reader, password string) (io.Reader, bool, error) {
	br := bufio.NewReader(src)
	hdr := make([]byte, backupHeaderSize)
	if _, err := io.ReadFull(br, hdr); err != nil {
		return nil, false, errors.New("不是有效的 LinNasPro 备份归档")
	}
	if string(hdr[:4]) != backupMagic {
		return nil, false, errors.New("不是有效的 LinNasPro 备份归档")
	}
	if hdr[4] != backupFormat {
		return nil, false, fmt.Errorf("不支持的备份格式版本: %d", hdr[4])
	}
	encrypted := hdr[5]&1 == 1
	if !encrypted {
		return br, false, nil
	}
	password = strings.TrimSpace(password)
	if password == "" {
		return nil, true, errors.New("归档已加密,请先设置备份口令")
	}
	salt := hdr[6:22]
	prefix := hdr[22:30]
	key := pbkdf2Key([]byte(password), salt, backupKDFIter, backupKDFKeyLen)
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, true, err
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		return nil, true, err
	}
	return &backupChunkReader{r: br, aead: aead, prefix: prefix}, true, nil
}

// ---- 恢复演练(校验归档完整性,不覆盖任何在线数据) ----

type backupVerifyReport struct {
	OK         bool     `json:"ok"`
	File       string   `json:"file"`
	Encrypted  bool     `json:"encrypted"`
	CreatedAt  int64    `json:"createdAt"`
	Files      int      `json:"files"`
	Bytes      int64    `json:"bytes"`
	Checked    int      `json:"checked"`
	Mismatches []string `json:"mismatches"`
}

// verifyBackupArchive 解密并逐个校验归档内文件的大小与 SHA-256。
func verifyBackupArchive(path, password string) (*backupVerifyReport, error) {
	f, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	stream, encrypted, err := openBackupStream(f, password)
	if err != nil {
		return nil, err
	}
	report := &backupVerifyReport{File: filepath.Base(path), Encrypted: encrypted, Mismatches: []string{}}
	gz, err := gzip.NewReader(stream)
	if err != nil {
		return nil, errors.New("备份归档内容无法解压,请检查口令或文件是否损坏")
	}
	tr := tar.NewReader(gz)
	seen := map[string]backupManifestFile{}
	var manifest *backupManifest
	for {
		hdr, err := tr.Next()
		if err == io.EOF {
			break
		}
		if err != nil {
			return nil, err
		}
		if hdr.Typeflag != tar.TypeReg {
			continue
		}
		name := filepath.ToSlash(hdr.Name)
		if name == "manifest.json" {
			raw, err := io.ReadAll(tr)
			if err != nil {
				return nil, err
			}
			var m backupManifest
			if err := json.Unmarshal(raw, &m); err != nil {
				return nil, errors.New("manifest.json 无法解析")
			}
			manifest = &m
			continue
		}
		h := sha256.New()
		n, err := io.Copy(h, tr)
		if err != nil {
			return nil, err
		}
		seen[name] = backupManifestFile{Path: name, Size: n, SHA256: hex.EncodeToString(h.Sum(nil))}
	}
	if manifest == nil {
		return nil, errors.New("归档缺少 manifest.json")
	}
	report.CreatedAt = manifest.CreatedAt
	report.Files = len(manifest.Files)
	listed := map[string]bool{}
	for _, mf := range manifest.Files {
		listed[mf.Path] = true
		report.Bytes += mf.Size
		got, ok := seen[mf.Path]
		if !ok {
			report.Mismatches = appendMismatch(report.Mismatches, mf.Path+"(缺失)")
			continue
		}
		if got.Size != mf.Size || !strings.EqualFold(got.SHA256, mf.SHA256) {
			report.Mismatches = appendMismatch(report.Mismatches, mf.Path+"(校验不一致)")
		}
	}
	for name := range seen {
		if !listed[name] {
			report.Mismatches = appendMismatch(report.Mismatches, name+"(未登记)")
		}
	}
	report.Checked = len(seen)
	report.OK = len(report.Mismatches) == 0
	return report, nil
}

func appendMismatch(list []string, item string) []string {
	if len(list) >= 20 {
		return list
	}
	return append(list, item)
}

// ---- HTTP 接口 ----

// handleBackupStatus GET /api/system/backup/status — 配置、最近结果与归档统计。
func (s *Server) handleBackupStatus(w http.ResponseWriter, r *http.Request) {
	resp := map[string]any{
		"enabled":       s.cfg.BackupEnabled,
		"target":        s.cfg.BackupTarget,
		"intervalHours": s.cfg.BackupIntervalHours,
		"keep":          s.cfg.BackupKeep,
		"hasPassword":   strings.TrimSpace(s.cfg.BackupPassword) != "",
		"running":       s.backup.isRunning(),
	}
	b := s.backup
	b.mu.Lock()
	history := make([]backupRun, 0, 10)
	for i, run := range b.runs {
		if i >= 10 {
			break
		}
		history = append(history, run)
	}
	var last *backupRun
	if len(b.runs) > 0 {
		cp := b.runs[0]
		last = &cp
	}
	b.mu.Unlock()
	resp["lastRun"] = last
	resp["history"] = history
	success := b.lastSuccess()
	var nextAt int64
	if s.cfg.BackupEnabled && strings.TrimSpace(s.cfg.BackupTarget) != "" && success != nil {
		nextAt = success.FinishedAt + int64(s.cfg.BackupIntervalHours)*3600
	}
	resp["nextRunAt"] = nextAt
	var lastSuccessAt int64
	if success != nil {
		lastSuccessAt = success.FinishedAt
	}
	resp["lastSuccessAt"] = lastSuccessAt
	resp["staleAfterHours"] = int(backupStaleLimit(s.cfg).Hours())
	// 恢复演练状态(新增字段,全部为附加键;老客户端解析时忽略未知键即可,
	// 老服务端不返回这些键也不会影响新客户端回退)。
	lastDrill := b.lastDrill()
	resp["drillDays"] = s.cfg.BackupDrillDays
	resp["drillRunning"] = b.drillIsRunning()
	resp["lastDrill"] = lastDrill
	var lastDrillAt int64
	var lastDrillOK bool
	var lastDrillErr string
	if lastDrill != nil {
		lastDrillAt = lastDrill.FinishedAt
		lastDrillOK = lastDrill.OK
		lastDrillErr = lastDrill.Error
	}
	resp["lastDrillAt"] = lastDrillAt
	resp["lastDrillOK"] = lastDrillOK
	resp["lastDrillError"] = lastDrillErr
	var nextDrillAt int64
	if s.cfg.BackupDrillDays > 0 {
		if lastDrill != nil {
			nextDrillAt = lastDrill.FinishedAt + int64(backupDrillDays(s.cfg))*86400
		} else if success != nil {
			nextDrillAt = time.Now().Unix() // 已具备成功快照,首个调度周期到点即演练
		}
	}
	resp["nextDrillAt"] = nextDrillAt
	health := "idle"
	switch {
	case !s.cfg.BackupEnabled:
		health = "disabled"
	case strings.TrimSpace(s.cfg.BackupTarget) == "":
		health = "unconfigured"
	case last != nil && !last.OK:
		health = "failed"
	case success != nil && time.Since(time.Unix(success.FinishedAt, 0)) >= backupStaleLimit(s.cfg):
		health = "stale"
	case success != nil:
		health = "ok"
	}
	resp["health"] = health
	count, bytes := archiveStats(s.cfg.BackupTarget)
	resp["archiveCount"] = count
	resp["archiveBytes"] = bytes
	writeJSON(w, 200, resp)
}

// handleBackupRun POST /api/system/backup/run — 异步启动一次手工备份。
func (s *Server) handleBackupRun(w http.ResponseWriter, r *http.Request) {
	if strings.TrimSpace(s.cfg.BackupTarget) == "" {
		writeErr(w, 400, "请先在设置中填写备份目标目录")
		return
	}
	if !s.backup.startAsync(s, "manual") {
		writeErr(w, 409, "已有备份任务正在运行")
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "running": true})
}

// handleBackupVerify POST /api/system/backup/verify {file?} — 校验归档(恢复演练)。
func (s *Server) handleBackupVerify(w http.ResponseWriter, r *http.Request) {
	var req struct {
		File string `json:"file"`
	}
	_ = readJSON(r, &req)
	name := strings.TrimSpace(req.File)
	if name != "" {
		name = filepath.Base(name)
		if !strings.HasSuffix(strings.ToLower(name), backupArchiveExt) {
			writeErr(w, 400, "只能校验 .lnbak 备份归档")
			return
		}
	} else {
		if last := s.backup.lastSuccess(); last != nil {
			name = last.File
		}
	}
	if name == "" {
		writeErr(w, 400, "还没有可校验的备份归档")
		return
	}
	target, err := prepareBackupTarget(s.cfg.BackupTarget, s.cfg.DataDir)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	report, err := verifyBackupArchive(filepath.Join(target, name), s.cfg.BackupPassword)
	if err != nil {
		writeErr(w, 400, "校验失败: "+err.Error())
		return
	}
	writeJSON(w, 200, report)
}

// archiveStats 统计目标目录里的归档数量与总字节数(目录不可用时返回 0)。
