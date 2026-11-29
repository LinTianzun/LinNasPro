package main

import (
	"os"
	"path/filepath"
	"testing"
)

func TestCompareVersion(t *testing.T) {
	cases := []struct {
		a, b string
		want int
	}{
		{"1.8.0", "1.8.0", 0},
		{"1.8.0", "1.7.0", 1},
		{"1.7.0", "1.8.0", -1},
		{"1.10.0", "1.9.9", 1},
		{"2.0", "1.99.99", 1},
		{"1.8", "1.8.0", 0},
		{"1.8.1", "1.8", 1},
	}
	for _, c := range cases {
		if got := compareVersion(c.a, c.b); got != c.want {
			t.Errorf("compareVersion(%q,%q)=%d want %d", c.a, c.b, got, c.want)
		}
	}
}

func TestVersionFromAPKName(t *testing.T) {
	cases := []struct {
		name string
		want string
	}{
		{"linNasPro-1.8.16-debug.apk", "1.8.16"},
		{"linNasPro-1.10.2-release.apk", "1.10.2"},
		// 品牌改名前的旧前缀产物仍被兼容
		{"linNas-1.8.0-debug.apk", "1.8.0"},
		{"linNas-1.7.0-debug.apk", "1.7.0"},
		{"linNas-1.10.2-debug.apk", "1.10.2"},
		{"weird.apk", ""},
	}
	for _, c := range cases {
		if got := versionFromAPKName(c.name); got != c.want {
			t.Errorf("versionFromAPKName(%q)=%q want %q", c.name, got, c.want)
		}
	}
}

func TestPickReleaseDirSkipsDirsWithoutArtifacts(t *testing.T) {
	empty := t.TempDir()
	full := t.TempDir()
	if err := os.WriteFile(filepath.Join(full, "android-version.json"), []byte(`{"versionName":"1.8.22","versionCode":31}`), 0o644); err != nil {
		t.Fatal(err)
	}
	if got := pickReleaseDir([]string{empty, full}); got != full {
		t.Fatalf("pickReleaseDir = %q, want %q", got, full)
	}
	if got := pickReleaseDir([]string{empty}); got != "" {
		t.Fatalf("pickReleaseDir = %q, want empty", got)
	}
}

func TestFindAPKAcceptsNewAndLegacyPrefix(t *testing.T) {
	dir := t.TempDir()
	for _, n := range []string{
		"linnas-1.8.15-debug.apk",      // 改名前旧命名
		"linNasPro-1.8.16-debug.apk",   // 新命名
		"linNasPro-1.8.16-release.txt", // 非 APK,应忽略
		"otherapp-9.9.9.apk",           // 其他前缀,应忽略
	} {
		if err := os.WriteFile(filepath.Join(dir, n), []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	if got := findAPK(dir); got != "linNasPro-1.8.16-debug.apk" {
		t.Fatalf("findAPK = %q, want linNasPro-1.8.16-debug.apk", got)
	}
}
