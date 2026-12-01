package main

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"testing"
)

// seedTrash 构造一个含文件条目、目录条目、缺失 meta 的条目以及若干干扰项的回收站。
func seedTrash(tb testing.TB, n int) (*Server, string) {
	tb.Helper()
	dir := tb.TempDir()
	libDir := filepath.Join(dir, "lib")
	td := filepath.Join(libDir, ".linNasTrash")
	if err := os.MkdirAll(filepath.Join(td, ".meta"), 0o755); err != nil {
		tb.Fatalf("mkdir: %v", err)
	}
	for i := 0; i < n; i++ {
		id := fmt.Sprintf("id%04d", i)
		name := fmt.Sprintf("f%04d.bin", i)
		abs := filepath.Join(td, id+"__"+name)
		size := 100 + i
		if i%10 == 0 {
			// 每 10 个里有 1 个是目录条目。
			if err := os.MkdirAll(abs, 0o755); err != nil {
				tb.Fatalf("mkdir entry: %v", err)
			}
			size = 0
		} else if err := os.WriteFile(abs, make([]byte, size), 0o600); err != nil {
			tb.Fatalf("write entry: %v", err)
		}
		if i%5 == 0 {
			// 一部分条目故意不写 meta,覆盖 listTrash 回退到目录项信息的分支。
			continue
		}
		raw, err := json.Marshal(trashItem{
			ID: id, Name: name, OrigPath: "/lib1/" + name,
			LibID: "lib1", Size: int64(size), IsDir: size == 0,
		})
		if err != nil {
			tb.Fatalf("marshal meta: %v", err)
		}
		if err := os.WriteFile(trashMetaPath(td, id), raw, 0o644); err != nil {
			tb.Fatalf("write meta: %v", err)
		}
	}
	// 干扰项:不含 "__" 的普通文件应被两种实现都忽略。
	if err := os.WriteFile(filepath.Join(td, "junk.txt"), []byte("x"), 0o600); err != nil {
		tb.Fatalf("write junk: %v", err)
	}
	s := &Server{cfg: &Config{
		DataDir:   dir,
		Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir}},
	}}
	return s, td
}

// TestTrashUsageMatchesListTrash 确认轻量统计与 listTrash 汇总结果完全一致,
// 避免首页仪表盘的回收站数字与回收站列表页对不上。
func TestTrashUsageMatchesListTrash(t *testing.T) {
	const n = 40
	s, _ := seedTrash(t, n)

	var wantCount int
	var wantBytes int64
	for _, it := range s.listTrash("") {
		wantCount++
		if !it.IsDir {
			wantBytes += it.Size
		}
	}
	gotCount, gotBytes := s.trashUsage()

	if gotCount != wantCount || gotBytes != wantBytes {
		t.Fatalf("trashUsage()=(%d,%d), listTrash 汇总=(%d,%d)", gotCount, gotBytes, wantCount, wantBytes)
	}
	if wantCount != n {
		t.Fatalf("应统计到 %d 条,实际 %d 条", n, wantCount)
	}
	// 干扰项不应被计入。
	if gotCount != n {
		t.Fatalf("不含 __ 的干扰文件被计入: count=%d", gotCount)
	}
}

// TestTrashUsageEmpty 覆盖没有库、库没有回收站目录的情况。
func TestTrashUsageEmpty(t *testing.T) {
	s := &Server{cfg: &Config{DataDir: t.TempDir()}}
	if c, b := s.trashUsage(); c != 0 || b != 0 {
		t.Fatalf("空配置应为 (0,0),得到 (%d,%d)", c, b)
	}
}

// BenchmarkTrashUsage 对比两种汇总方式:listTrash 每条都要 ReadFile 一个 meta,
// trashUsage 只读目录项。
// go test -bench TrashUsage -benchmem -run '^$' .
func BenchmarkTrashUsage(b *testing.B) {
	const n = 500
	s, _ := seedTrash(b, n)

	b.Run("listTrash", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; i < b.N; i++ {
			if got := len(s.listTrash("")); got != n {
				b.Fatalf("listTrash %d, want %d", got, n)
			}
		}
	})
	b.Run("trashUsage", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; i < b.N; i++ {
			if c, _ := s.trashUsage(); c != n {
				b.Fatalf("trashUsage %d, want %d", c, n)
			}
		}
	})
}
