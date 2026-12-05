package main

import (
	"context"
	"os"
	"path/filepath"
	"testing"
)

// buildStatsFixture 建一棵小目录树:
//
//	lib/
//	  a.txt (3B)
//	  sub/
//	    b.txt (5B)
//	  .linNasTrash/        <- 回收站,应被跳过
//	    c.txt (100B)
//	  skipme/              <- Excluded,应被跳过
//	    d.txt (200B)
func buildStatsFixture(t *testing.T) (*Server, *Library, string) {
	t.Helper()
	root := t.TempDir()
	libDir := filepath.Join(root, "lib")
	write := func(rel string, data string) {
		p := filepath.Join(libDir, rel)
		if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(p, []byte(data), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	write("a.txt", "abc")
	write("sub/b.txt", "12345")
	write(".linNasTrash/c.txt", "1234567890")
	write("skipme/d.txt", "12345678901234567890")

	cfg := &Config{
		DataDir:   root,
		Libraries: []Library{{ID: "lib1", Name: "L", Path: libDir, Enabled: true, Exclude: []string{"skipme"}}},
	}
	s := &Server{cfg: cfg}
	return s, &cfg.Libraries[0], libDir
}

func TestDirStatsSkipsTrashAndExcluded(t *testing.T) {
	s, lib, libDir := buildStatsFixture(t)

	files, dirs, bytes := s.dirStats(context.Background(), lib, libDir)
	// a.txt + sub/b.txt 计 2 个文件;回收站与 skipme 整枝跳过。
	if files != 2 {
		t.Fatalf("files = %d, want 2", files)
	}
	if dirs != 1 { // 只有 sub
		t.Fatalf("dirs = %d, want 1", dirs)
	}
	if bytes != 8 { // 3 + 5
		t.Fatalf("bytes = %d, want 8", bytes)
	}
}

// 客户端断开后应尽快停止遍历,不再继续烧磁盘。
func TestDirStatsStopsOnCancelledContext(t *testing.T) {
	s, lib, libDir := buildStatsFixture(t)
	ctx, cancel := context.WithCancel(context.Background())
	cancel()

	files, dirs, bytes := s.dirStats(ctx, lib, libDir)
	// 根目录本身被访问后立刻中止:不应统计到任何子项。
	if files != 0 || dirs != 0 || bytes != 0 {
		t.Fatalf("已取消的 ctx 应立刻停止, got files=%d dirs=%d bytes=%d", files, dirs, bytes)
	}
}

// nil ctx 不应 panic(内部调用方可能不关心取消)。
func TestDirStatsNilContext(t *testing.T) {
	s, lib, libDir := buildStatsFixture(t)
	//lint:ignore SA1012 故意传 nil 验证健壮性
	files, _, _ := s.dirStats(nil, lib, libDir)
	if files != 2 {
		t.Fatalf("files = %d, want 2", files)
	}
}
