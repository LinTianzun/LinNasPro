package main

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

// newWritableOverviewServer 构造一个带真实文件系统库与索引的服务,供聚合缓存失效测试。
func newWritableOverviewServer(t *testing.T) (*Server, *Index, *Library) {
	t.Helper()
	root := t.TempDir()
	libDir := filepath.Join(root, "lib")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
		t.Fatal(err)
	}
	ix, err := OpenIndex(filepath.Join(root, "index"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ix.Close() })
	cfg := &Config{
		DataDir:             root,
		IndexRefreshSeconds: 120,
		Libraries: []Library{{
			ID: "lib1", Name: "测试库", Path: libDir, Enabled: true,
		}},
	}
	s := &Server{cfg: cfg, index: ix}
	return s, ix, &cfg.Libraries[0]
}

// scanStatsLib 把库扫进索引并把索引标记为新鲜。
func scanStatsLib(t *testing.T, ix *Index, cfg *Config, lib *Library) {
	t.Helper()
	if err := ix.scanLib(cfg, *lib, vaultDirForConfig(cfg)); err != nil {
		t.Fatalf("scanLib: %v", err)
	}
	ix.mu.Lock()
	ix.lastScan = time.Now()
	ix.lastActivity = time.Now()
	ix.mu.Unlock()
}

func waitFileCount(t *testing.T, ix *Index, want int) {
	t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	for {
		if ix.currentFileCount() == want {
			return
		}
		if time.Now().After(deadline) {
			t.Fatalf("fileCount != %d after timeout (got %d)", want, ix.currentFileCount())
		}
		time.Sleep(10 * time.Millisecond)
	}
}

func waitIndexSize(t *testing.T, ix *Index, vpath string, want int64) {
	t.Helper()
	deadline := time.Now().Add(5 * time.Second)
	for {
		var sz int64
		if err := ix.db.QueryRow(`SELECT size FROM files WHERE path = ?`, vpath).Scan(&sz); err == nil && sz == want {
			return
		}
		if time.Now().After(deadline) {
			t.Fatalf("index size of %q != %d after timeout", vpath, want)
		}
		time.Sleep(10 * time.Millisecond)
	}
}

func assertLibAgg(t *testing.T, s *Server, libID string, wantFiles, wantBytes int64) {
	t.Helper()
	byLib, _ := s.overviewAggregates()
	got := byLib[libID]
	if got.files != wantFiles || got.bytes != wantBytes {
		t.Fatalf("overview(%s) = (files=%d, bytes=%d), want (%d, %d)", libID, got.files, got.bytes, wantFiles, wantBytes)
	}
}

// TestOverviewAggCacheInvalidatesOnWrite 验证总览聚合缓存在上传 / 覆盖 / 删除 / 移动后
// 数字都会变化,不会读到旧值。重点是「文件数不变但字节数变化」的覆盖场景:此时
// fileCount 兜底校验不会触发重建,只有显式的按库失效才能让数字更新。
func TestOverviewAggCacheInvalidatesOnWrite(t *testing.T) {
	s, ix, lib := newWritableOverviewServer(t)
	aPath := filepath.Join(lib.Path, "a.txt")
	if err := os.WriteFile(aPath, []byte("abc"), 0o644); err != nil { // 3B
		t.Fatal(err)
	}
	scanStatsLib(t, ix, s.cfg, lib)
	assertLibAgg(t, s, "lib1", 1, 3)

	// 1) 覆盖同一文件(文件数不变、字节数变大)→ 必须依赖按库失效刷新。
	if err := os.WriteFile(aPath, []byte("0123456789"), 0o644); err != nil { // 10B
		t.Fatal(err)
	}
	ix.UpdatePaths(s.cfg, IndexChange{Add: "/lib1/a.txt"})
	waitIndexSize(t, ix, "/lib1/a.txt", 10)
	assertLibAgg(t, s, "lib1", 1, 10) // 若缓存未失效会仍是 3

	// 2) 上传新文件(文件数增加)。
	bPath := filepath.Join(lib.Path, "b.txt")
	if err := os.WriteFile(bPath, []byte("12345"), 0o644); err != nil { // 5B
		t.Fatal(err)
	}
	ix.UpdatePaths(s.cfg, IndexChange{Add: "/lib1/b.txt"})
	waitFileCount(t, ix, 2)
	waitIndexPath(t, ix, "/lib1/b.txt", true)
	assertLibAgg(t, s, "lib1", 2, 15)

	// 3) 删除文件(文件数减少)。
	if err := os.Remove(aPath); err != nil {
		t.Fatal(err)
	}
	ix.UpdatePaths(s.cfg, IndexChange{Remove: "/lib1/a.txt"})
	waitFileCount(t, ix, 1)
	waitIndexPath(t, ix, "/lib1/a.txt", false)
	assertLibAgg(t, s, "lib1", 1, 5)

	// 4) 重命名 / 移动(文件数与字节数都不变,但路径变了)。
	cPath := filepath.Join(lib.Path, "c.txt")
	if err := os.Rename(bPath, cPath); err != nil {
		t.Fatal(err)
	}
	ix.UpdatePaths(s.cfg, IndexChange{Remove: "/lib1/b.txt", Add: "/lib1/c.txt"})
	waitIndexPath(t, ix, "/lib1/c.txt", true)
	waitIndexPath(t, ix, "/lib1/b.txt", false)
	waitFileCount(t, ix, 1)
	assertLibAgg(t, s, "lib1", 1, 5)
}
