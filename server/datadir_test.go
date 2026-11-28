package main

import (
	"os"
	"path/filepath"
	"testing"
)

func TestResolveDataDirEnvPrecedence(t *testing.T) {
	dir := t.TempDir()
	t.Setenv(dataDirEnv, filepath.Join(dir, "explicit"))
	t.Setenv(legacyDataDirEnv, filepath.Join(dir, "legacy-env"))
	if got := resolveDataDir(); got != filepath.Join(dir, "explicit") {
		t.Fatalf("%s 应优先于 %s, got %q", dataDirEnv, legacyDataDirEnv, got)
	}

	t.Setenv(dataDirEnv, "")
	if got := resolveDataDir(); got != filepath.Join(dir, "legacy-env") {
		t.Fatalf("%s 应作为兜底, got %q", legacyDataDirEnv, got)
	}
}

func TestResolveDataDirInFreshInstall(t *testing.T) {
	base := t.TempDir()
	if got, want := resolveDataDirIn(base), filepath.Join(base, dataDirName); got != want {
		t.Fatalf("全新安装应使用 %q, got %q", want, got)
	}
}

func TestResolveDataDirInKeepsLegacyOnUpgrade(t *testing.T) {
	base := t.TempDir()
	legacy := filepath.Join(base, legacyDataDirName)
	if err := os.MkdirAll(legacy, 0o700); err != nil {
		t.Fatal(err)
	}
	if got := resolveDataDirIn(base); got != legacy {
		t.Fatalf("旧目录存在时应沿用 %q, got %q", legacy, got)
	}
}

func TestResolveDataDirInPrefersNewWhenBothExist(t *testing.T) {
	base := t.TempDir()
	next := filepath.Join(base, dataDirName)
	for _, d := range []string{next, filepath.Join(base, legacyDataDirName)} {
		if err := os.MkdirAll(d, 0o700); err != nil {
			t.Fatal(err)
		}
	}
	if got := resolveDataDirIn(base); got != next {
		t.Fatalf("两者都存在时应优先 %q, got %q", next, got)
	}
}

func TestDataDirNamesDifferFromUpstream(t *testing.T) {
	if dataDirName == legacyDataDirName {
		t.Fatal("新数据目录名不得与上游 linnas-data 相同")
	}
	if dataDirEnv == legacyDataDirEnv {
		t.Fatal("新环境变量名不得与上游 LINNAS_DATA 相同")
	}
}
