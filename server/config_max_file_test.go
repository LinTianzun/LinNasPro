package main

import (
	"os"
	"path/filepath"
	"testing"
)

// N-34:全局单文件上限 MaxFileMB 必须真的有默认值。
// 新装(没有 config.json)→ defaultMaxFileMB(10 GB);
// 升级(老配置里没有 maxFileMB 键)→ 0(不限制),免得老用户突然被拦;
// 升级(老配置里已有 maxFileMB 键)→ 保留用户自己的值。

// 全新安装(没有 config.json)应带上默认单文件上限。
func TestLoadConfigFreshInstallKeepsDefaultMaxFileMB(t *testing.T) {
	dir := t.TempDir()
	cfg, err := LoadConfig(dir)
	if err != nil {
		t.Fatalf("LoadConfig() error = %v", err)
	}
	if defaultMaxFileMB != 10240 {
		t.Fatalf("defaultMaxFileMB = %d, want 10240", defaultMaxFileMB)
	}
	if cfg.MaxFileMB != defaultMaxFileMB {
		t.Fatalf("新装 MaxFileMB = %d, want %d", cfg.MaxFileMB, defaultMaxFileMB)
	}
}

// 老配置里没有 maxFileMB 键 → 按 0(不限制)解释,升级不突然拦人。
func TestLoadConfigMigratesMissingMaxFileMBToUnlimited(t *testing.T) {
	dir := t.TempDir()
	raw := []byte(`{"port":18080,"trashRetentionDays":7}`)
	if err := os.WriteFile(filepath.Join(dir, configFileName), raw, 0o600); err != nil {
		t.Fatal(err)
	}
	cfg, err := LoadConfig(dir)
	if err != nil {
		t.Fatalf("LoadConfig() error = %v", err)
	}
	if cfg.MaxFileMB != 0 {
		t.Fatalf("老配置缺键时 MaxFileMB = %d, want 0(不限制)", cfg.MaxFileMB)
	}
}

// 配置里已有 maxFileMB 键 → 原样保留(自定义值不丢,显式 0 仍是不限制)。
func TestLoadConfigKeepsExplicitMaxFileMB(t *testing.T) {
	for _, tc := range []struct {
		name string
		raw  string
		want int
	}{
		{"zero", `{"maxFileMB":0}`, 0},
		{"negative", `{"maxFileMB":-1}`, 0},
		{"explicit", `{"maxFileMB":2048}`, 2048},
		{"large", `{"maxFileMB":104857600}`, 104857600},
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
			if cfg.MaxFileMB != tc.want {
				t.Fatalf("MaxFileMB = %d, want %d", cfg.MaxFileMB, tc.want)
			}
		})
	}
}
