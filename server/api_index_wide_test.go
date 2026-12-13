package main

import (
	"fmt"
	"os"
	"path/filepath"
	"testing"
)

func equalStrings(a, b []string) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if a[i] != b[i] {
			return false
		}
	}
	return true
}

// TestFilterHitsWideBatchPreservesOrder 用一个较宽的命中集合(40 文件 + 目录 +
// 不存在项 + 保险箱项)验证批量 stat 后的过滤与排序行为与原来逐条 stat 完全一致:
// 只保留真实存在、非保险箱、且匹配 mode 的条目,顺序严格保持输入顺序。
func TestFilterHitsWideBatchPreservesOrder(t *testing.T) {
	root := t.TempDir()
	libDir := filepath.Join(root, "lib")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
		t.Fatal(err)
	}
	var hits []IndexHit
	var filePaths []string
	for i := 0; i < 40; i++ {
		name := fmt.Sprintf("f%02d.mp4", i)
		if err := os.WriteFile(filepath.Join(libDir, name), []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
		p := "/lib1/" + name
		hits = append(hits, IndexHit{Path: p, Name: name, Kind: "video"})
		filePaths = append(filePaths, p)
	}
	for _, d := range []string{"d1", "d2"} {
		if err := os.MkdirAll(filepath.Join(libDir, d), 0o755); err != nil {
			t.Fatal(err)
		}
	}
	// 目录、不存在项、保险箱项(应分别按 mode 保留 / 剔除)。
	hits = append(hits,
		IndexHit{Path: "/lib1/d1", Name: "d1", Kind: "dir"},
		IndexHit{Path: "/lib1/d2", Name: "d2", Kind: "dir"},
		IndexHit{Path: "/lib1/missing.mp4", Name: "missing.mp4", Kind: "video"},
	)
	if err := os.MkdirAll(filepath.Join(libDir, ".linNasVault"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(libDir, ".linNasVault", "secret.bin"), []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	hits = append(hits, IndexHit{Path: "/lib1/.linNasVault/secret.bin", Name: "secret.bin", Kind: "other"})

	s := &Server{cfg: &Config{DataDir: root, Libraries: []Library{{ID: "lib1", Name: "L", Path: libDir, Enabled: true}}}}

	// file:只剩 40 个文件,顺序与输入一致。
	gotFiles := hitPaths(s.filterHits(hits, SearchModeFile))
	if !equalStrings(gotFiles, filePaths) {
		t.Fatalf("file 模式结果不符:\n got=%v\nwant=%v", gotFiles, filePaths)
	}

	// dir:只剩两个目录,顺序一致。
	gotDirs := hitPaths(s.filterHits(hits, SearchModeDir))
	if want := []string{"/lib1/d1", "/lib1/d2"}; !equalStrings(gotDirs, want) {
		t.Fatalf("dir 模式 = %v, want %v", gotDirs, want)
	}

	// all:40 文件 + 两个目录,顺序一致(不存在项与保险箱项被剔除)。
	wantAll := append(append([]string{}, filePaths...), "/lib1/d1", "/lib1/d2")
	gotAll := hitPaths(s.filterHits(hits, SearchModeAll))
	if !equalStrings(gotAll, wantAll) {
		t.Fatalf("all 模式结果不符:\n got=%v\nwant=%v", gotAll, wantAll)
	}

	// 全部被剔除时应返回非 nil 空切片(与旧行为一致,前端按数组处理)。
	empty := s.filterHits([]IndexHit{{Path: "/lib1/does-not-exist.mp4"}}, SearchModeFile)
	if empty == nil || len(empty) != 0 {
		t.Fatalf("应返回非 nil 空切片, got %#v", empty)
	}
}
