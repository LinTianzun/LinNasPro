package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func TestSaveConfigAtomic(t *testing.T) {
	dir := t.TempDir()
	cfg := &Config{DataDir: dir, Port: 52700, Token: "secret-token"}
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
	if got.Port != 52700 || got.Token != "secret-token" {
		t.Fatalf("unexpected config: port=%d token=%q", got.Port, got.Token)
	}
	if _, err := os.Stat(path + ".tmp"); !os.IsNotExist(err) {
		t.Fatalf("temporary config file was not cleaned up: %v", err)
	}
}

// 旧版默认 30 分钟闲置锁定的配置,加载时应自动放宽到 7 天。
func TestLoadConfigMigratesLegacyIdleLock(t *testing.T) {
	dir := t.TempDir()
	raw := []byte(`{"port":52780,"idleLockMinutes":30}`)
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
