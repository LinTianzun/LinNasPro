package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func TestSaveConfigAtomic(t *testing.T) {
	dir := t.TempDir()
	cfg := &Config{DataDir: dir, Port: 18000, Token: "secret-token"}
	if err := cfg.SaveConfig(); err != nil {
		t.Fatalf("SaveConfig() error = %v", err)
	}
	path := filepath.Join(dir, configFileName)
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read config: %v", err)
	}
	var got Config
	if err := json.Unmarshal(raw, &got); err != nil {
		t.Fatalf("config is not valid JSON: %v", err)
	}
	if got.Port != 18000 || got.Token != "secret-token" {
		t.Fatalf("unexpected config: port=%d token=%q", got.Port, got.Token)
	}
	if _, err := os.Stat(path + ".tmp"); !os.IsNotExist(err) {
		t.Fatalf("temporary config file was not cleaned up: %v", err)
	}
}

// 旧版默认 30 分钟闲置锁定的配置,加载时应自动放宽到 7 天。
func TestLoadConfigMigratesLegacyIdleLock(t *testing.T) {
	dir := t.TempDir()
	raw := []byte(`{"port":18080,"idleLockMinutes":30}`)
	if err := os.WriteFile(filepath.Join(dir, configFileName), raw, 0o600); err != nil {
		t.Fatal(err)
	}
	cfg, err := LoadConfig(dir)
	if err != nil {
		t.Fatalf("LoadConfig() error = %v", err)
	}
	if cfg.IdleLockMinutes != defaultIdleLockMinutes {
		t.Fatalf("idle lock = %d, want %d", cfg.IdleLockMinutes, defaultIdleLockMinutes)
	}
	// 迁移结果应写回磁盘,避免每次启动重复迁移。
	back, err := os.ReadFile(filepath.Join(dir, configFileName))
	if err != nil {
		t.Fatal(err)
	}
	var saved Config
	if err := json.Unmarshal(back, &saved); err != nil {
		t.Fatal(err)
	}
	if saved.IdleLockMinutes != defaultIdleLockMinutes {
		t.Fatalf("persisted idle lock = %d, want %d", saved.IdleLockMinutes, defaultIdleLockMinutes)
	}
}

// S2:新装默认 10GB;老配置缺 trashMaxMB 键必须读成 0(不限制),
// 否则升级后回收站里超过 10GB 的历史文件会被自动淘汰。
func TestLoadConfigMigratesMissingTrashMaxMBToUnlimited(t *testing.T) {
	dir := t.TempDir()
	// 模拟升级前的配置文件:根本没有 trashMaxMB 这个键。
	raw := []byte(`{"port":18080,"trashRetentionDays":7}`)
	if err := os.WriteFile(filepath.Join(dir, configFileName), raw, 0o600); err != nil {
		t.Fatal(err)
	}
	cfg, err := LoadConfig(dir)
	if err != nil {
		t.Fatalf("LoadConfig() error = %v", err)
	}
	if cfg.TrashMaxMB != 0 {
		t.Fatalf("老配置缺键时 TrashMaxMB = %d, want 0(不限制)", cfg.TrashMaxMB)
	}
}

// 显式写 0 / 负值都应解释成「不限制」,不能被预填的默认值覆盖。
func TestLoadConfigTrashMaxMBExplicitValues(t *testing.T) {
	for _, tc := range []struct {
		name string
		raw  string
		want int
	}{
		{"zero", `{"trashMaxMB":0}`, 0},
		{"negative", `{"trashMaxMB":-1}`, 0},
		{"explicit", `{"trashMaxMB":2048}`, 2048},
	} {
		t.Run(tc.name, func(t *testing.T) {
			dir := t.TempDir()
			if err := os.WriteFile(filepath.Join(dir, configFileName), []byte(tc.raw), 0o600); err != nil {
				t.Fatal(err)
			}
			cfg, err := LoadConfig(dir)
			if err != nil {
				t.Fatalf("LoadConfig() error = %v", err)
			}
			if cfg.TrashMaxMB != tc.want {
				t.Fatalf("TrashMaxMB = %d, want %d", cfg.TrashMaxMB, tc.want)
			}
		})
	}
}

// 全新安装(没有 config.json)仍保留 10GB 默认值。
func TestLoadConfigFreshInstallKeepsDefaultTrashMaxMB(t *testing.T) {
	dir := t.TempDir()
	cfg, err := LoadConfig(dir)
	if err != nil {
		t.Fatalf("LoadConfig() error = %v", err)
	}
	if defaultTrashMaxMB != 10240 {
		t.Fatalf("defaultTrashMaxMB = %d, want 10240", defaultTrashMaxMB)
	}
	if cfg.TrashMaxMB != 10240 {
		t.Fatalf("新装 TrashMaxMB = %d, want 10240", cfg.TrashMaxMB)
	}
}
