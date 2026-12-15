package main

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// configFileName is the JSON config file inside DataDir.
const configFileName = "config.json"

// LoadConfig reads config from dataDir/config.json, creating defaults if absent.
func LoadConfig(dataDir string) (*Config, error) {
	if err := os.MkdirAll(dataDir, 0o755); err != nil {
		return nil, err
	}
	cfg := &Config{
		Port:                   DefaultPort,
		Host:                   "",
		DataDir:                dataDir,
		Tray:                   true,
		IdleLockMinutes:        defaultIdleLockMinutes,
		SessionMaxDays:         defaultSessionMaxDays,
		TrashRetentionDays:     defaultTrashRetentionDays,
		TrashMaxMB:             defaultTrashMaxMB,
		TranscodeCacheMB:       defaultTranscodeCacheMB,
		IndexRefreshSeconds:    120,
		SpaceWarnPercent:       defaultSpaceWarnPercent,
		SpaceCriticalPercent:   defaultSpaceCriticalPercent,
		SpaceQuotaMB:           defaultSpaceQuotaMB,
		SpaceMaxFileMB:         defaultSpaceMaxFileMB,
		MaxFileMB:              defaultMaxFileMB,
		SpaceRetentionDays:     0,
		BackupIntervalHours:    defaultBackupIntervalHours,
		BackupKeep:             defaultBackupKeep,
		BackupDrillDays:        defaultBackupDrillDays,
		MaxUploads:             defaultMaxUploads,
		MaxDownloads:           defaultMaxDownloads,
		ThrottleDuringPlayback: true,
	}
	raw, err := os.ReadFile(filepath.Join(dataDir, configFileName))
	if errors.Is(err, os.ErrNotExist) {
		return cfg, nil // first run: defaults, no libraries yet
	}
	if err != nil {
		return nil, err
	}
	if err := json.Unmarshal(raw, cfg); err != nil {
		return nil, err
	}
	// TrashMaxMB 是有意区分「新装」与「升级」的配置:新装默认 10240(10GB),
	// 但老配置文件里没有这个键时必须按 0(不限制)解释——否则老用户升级后
	// 回收站里超过 10GB 的内容会在 6 小时内被自动淘汰,等于数据损失。
	// cfg 已预填默认值,json.Unmarshal 只覆盖存在的键,所以这里用原始 map 判断键。
	var rawKeys map[string]json.RawMessage
	if err := json.Unmarshal(raw, &rawKeys); err != nil {
		return nil, err
	}
	// 老配置没有这些键:并发按默认 3,播放时自动降速默认开启,bool 的零值 false
	// 会被误认为「用户关了」,所以按原始 map 判断键是否存在。
	if _, present := rawKeys["throttleDuringPlayback"]; !present {
		cfg.ThrottleDuringPlayback = true
	}
	if cfg.MaxUploads <= 0 {
		cfg.MaxUploads = defaultMaxUploads
	}
	if cfg.MaxDownloads <= 0 {
		cfg.MaxDownloads = defaultMaxDownloads
	}
	if cfg.UploadLimitKBps < 0 {
		cfg.UploadLimitKBps = 0
	}
	if cfg.DownloadLimitKBps < 0 {
		cfg.DownloadLimitKBps = 0
	}
	if _, present := rawKeys["trashMaxMB"]; !present {
		cfg.TrashMaxMB = 0
	} else if cfg.TrashMaxMB < 0 {
		// 负值非法,按不限制处理,绝不能变成负数容量。
		cfg.TrashMaxMB = 0
	}
	// MaxFileMB 同样要区分「新装」与「升级」:新装默认 10 GB,但老配置文件里
	// 没有这个键时必须按 0(不限制)解释——老用户升级后不应该突然被拦下,
	// 否则之前能传的几十 GB 大文件会直接传不上去。
	if _, present := rawKeys["maxFileMB"]; !present {
		cfg.MaxFileMB = 0
	} else if cfg.MaxFileMB < 0 {
		// 负值非法,按不限制处理。
		cfg.MaxFileMB = 0
	}
	cfg.DataDir = dataDir // never trust persisted DataDir
	migrated := false
	// 全局访问口令的签发时刻:老配置没有这个键。若用户确实设了口令,
	// 就把「升级这一刻」当作签发时刻,让 90 天的绝对寿命从升级开始算——
	// 既有用户不会因为升级当场被踢下线,又不会让一把泄露的万能钥匙
	// 永远不过期。没设口令的用户不受影响(等他们第一次设口令时再记时刻)。
	if _, present := rawKeys["tokenSetAt"]; !present && cfg.Token != "" {
		cfg.TokenSetAt = time.Now().Unix()
		migrated = true
	}
	if cfg.IdleLockMinutes <= 0 {
		cfg.IdleLockMinutes = defaultIdleLockMinutes
		migrated = true
	} else if cfg.IdleLockMinutes == legacyIdleLockMinutes {
		// 旧版默认 30 分钟:用户从未改过时自动放宽到 7 天,免得过一夜就掉登录。
		cfg.IdleLockMinutes = defaultIdleLockMinutes
		migrated = true
	}
	if cfg.SessionMaxDays < 0 {
		// 负数视为非法输入,回落到默认 30 天;0 是合法值(= 不限制),不能覆盖。
		cfg.SessionMaxDays = defaultSessionMaxDays
		migrated = true
	}
	if migrated {
		_ = cfg.SaveConfig()
	}
	if cfg.SpaceWarnPercent <= 0 {
		cfg.SpaceWarnPercent = defaultSpaceWarnPercent
	}
	if cfg.SpaceCriticalPercent <= 0 {
		cfg.SpaceCriticalPercent = defaultSpaceCriticalPercent
	}
	if cfg.BackupIntervalHours <= 0 {
		cfg.BackupIntervalHours = defaultBackupIntervalHours
	}
	if cfg.BackupKeep <= 0 {
		cfg.BackupKeep = defaultBackupKeep
	}
	if cfg.BackupDrillDays < 0 {
		cfg.BackupDrillDays = 0
	}
	if cfg.BackupDrillDays > maxBackupDrillDays {
		cfg.BackupDrillDays = maxBackupDrillDays
	}
	return cfg, nil
}

// SaveConfig persists config to dataDir/config.json atomically.
// 配置里包含访问口令，因此使用 0600；临时文件与 rename 避免断电留下半份 JSON。
//
// 并发语义（P0-2）：SaveConfig 本身不带锁——调用方必须持有 Server.cfgMu
// （写锁）再调用，保证「改 cfg 字段 → 落盘」整段序列化。临时文件用
// os.CreateTemp 随机名，两个进程/线程即使同时写也不会互相截断对方的
// tmp 文件；崩溃残留的 config.json-*.tmp 由 startupCleanupConfigTmp 清掉。
func (c *Config) SaveConfig() error {
	raw, err := json.MarshalIndent(c, "", "  ")
	if err != nil {
		return err
	}
	path := filepath.Join(c.DataDir, configFileName)
	f, err := os.CreateTemp(c.DataDir, configFileName+"-*.tmp")
	if err != nil {
		return err
	}
	tmp := f.Name()
	if err := f.Chmod(0o600); err != nil {
		_ = f.Close()
		_ = os.Remove(tmp)
		return err
	}
	if _, err := f.Write(raw); err != nil {
		_ = f.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := f.Sync(); err != nil {
		_ = f.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := f.Close(); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	if err := os.Rename(tmp, path); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

// startupCleanupConfigTmp 删除崩溃残留的 config.json-*.tmp 随机临时文件。
// SaveConfig 用 os.CreateTemp 起名，被 kill -9 / 断电打断时会留下带随机后缀
// 的残件（固定名 .tmp 的旧方案会被下一次写入覆盖，随机名不会），启动时
// 清一次即可；运行中的 SaveConfig 持有 cfgMu，不会与这里竞争。
func startupCleanupConfigTmp(dataDir string) {
	entries, err := os.ReadDir(dataDir)
	if err != nil {
		return
	}
	for _, e := range entries {
		name := e.Name()
		if e.IsDir() || !strings.HasPrefix(name, configFileName+"-") || !strings.HasSuffix(name, ".tmp") {
			continue
		}
		if fi, err := e.Info(); err == nil && time.Since(fi.ModTime()) < time.Minute {
			continue // 太新，可能是别的进程正在写；下次启动再收。
		}
		_ = os.Remove(filepath.Join(dataDir, name))
	}
}
