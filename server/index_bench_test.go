package main

import (
	"fmt"
	"os"
	"path/filepath"
	"testing"
)

// seedLargeLibrary 创建一个含 n 个文件（分散在 50 个子目录）的临时存储库，
// 用于在万级规模下观察全量扫描（遍历 + staging 写库）的耗时与内存。
func seedLargeLibrary(b *testing.B, n int) (string, *Config, Library) {
	b.Helper()
	root := b.TempDir()
	payload := []byte("x")
	for i := 0; i < n; i++ {
		dir := filepath.Join(root, fmt.Sprintf("dir%02d", i%50))
		if i < 50 {
			if err := os.MkdirAll(dir, 0o755); err != nil {
				b.Fatal(err)
			}
		}
		name := filepath.Join(dir, fmt.Sprintf("file-%05d.txt", i))
		if err := os.WriteFile(name, payload, 0o644); err != nil {
			b.Fatal(err)
		}
	}
	lib := Library{ID: "lib1", Name: "large", Path: root, Enabled: true}
	cfg := &Config{Libraries: []Library{lib}}
	return root, cfg, lib
}

// BenchmarkStageLargeLibrary 衡量 5000 文件库的全量 staging 扫描（不含 swap），
// 可用 `go test ./server -run '^$' -bench BenchmarkStageLargeLibrary -benchmem` 运行。
func BenchmarkStageLargeLibrary(b *testing.B) {
	_, cfg, lib := seedLargeLibrary(b, 5000)
	ix, err := OpenIndex(b.TempDir())
	if err != nil {
		b.Fatal(err)
	}
	defer ix.Close()

	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if err := ix.clearStaging(lib.ID); err != nil {
			b.Fatal(err)
		}
		n, err := ix.stageLib(cfg, lib, "")
		if err != nil {
			b.Fatal(err)
		}
		if n < 5000 {
			b.Fatalf("staged %d rows, want >= 5000", n)
		}
	}
}

// BenchmarkUpdateSubtreeSingleFile 衡量增量更新单文件路径的开销（大库增量扫描热路径）。
func BenchmarkUpdateSubtreeSingleFile(b *testing.B) {
	root, cfg, _ := seedLargeLibrary(b, 2000)
	ix, err := OpenIndex(b.TempDir())
	if err != nil {
		b.Fatal(err)
	}
	defer ix.Close()
	if _, err := ix.stageLib(cfg, cfg.Libraries[0], ""); err != nil {
		b.Fatal(err)
	}
	if err := ix.swapStaging(cfg.Libraries[0].ID); err != nil {
		b.Fatal(err)
	}
	_ = root
	vpath := "/lib1/dir00/file-00000.txt"

	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if err := ix.updateSubtree(cfg, vpath, ""); err != nil {
			b.Fatal(err)
		}
	}
}
