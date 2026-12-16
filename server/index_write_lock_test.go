package main

import (
	"os"
	"path/filepath"
	"sync"
	"testing"
)

// seedIndexLib 建一个带少量文件的临时存储库并写入索引行。
func seedIndexLib(t *testing.T) (ix *Index, cfg *Config, lib Library) {
	t.Helper()
	root := t.TempDir()
	libDir := filepath.Join(root, "lib1")
	sub := filepath.Join(libDir, "sub")
	if err := os.MkdirAll(sub, 0o755); err != nil {
		t.Fatal(err)
	}
	for _, f := range []string{"a.jpg", "b.txt", filepath.Join("sub", "c.mp4")} {
		if err := os.WriteFile(filepath.Join(libDir, filepath.FromSlash(f)), []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	db, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = db.db.Close() })
	lib = Library{ID: "lib1", Name: "测试库", Path: libDir, Enabled: true}
	cfg = &Config{Libraries: []Library{lib}}
	return db, cfg, lib
}

// TestIndexWriteLockSerializesWriters 并发调用全部 index.db 写者
// (快照/对账/增量/换库/清库/回填元数据),验证 writeMu 串行化后互不报错。
// 若有人在持锁路径里再调另一个持锁函数,sync.Mutex 不可重入会直接死锁,
// 由 go test 超时暴露;若漏掉某个写者,busy_timeout 30s 下高并发仍可能报
// SQLITE_BUSY,同样会失败。
func TestIndexWriteLockSerializesWriters(t *testing.T) {
	ix, cfg, lib := seedIndexLib(t)
	vaultDir := vaultDirForConfig(cfg)

	for round := 0; round < 3; round++ {
		var wg sync.WaitGroup
		errs := make([]error, 5)
		wg.Add(5)
		go func() { defer wg.Done(); errs[0] = ix.Snapshot() }()
		go func() { defer wg.Done(); errs[1] = ix.ReconcileLib(cfg, lib) }()
		go func() {
			defer wg.Done()
			ix.removeSubtreeRows(lib.ID, "/lib1/a.jpg")
			errs[2] = ix.updateSubtree(cfg, "/lib1", vaultDir)
		}()
		go func() {
			defer wg.Done()
			errs[3] = ix.removeUnconfiguredLibraries(map[string]bool{lib.ID: true})
		}()
		go func() {
			defer wg.Done()
			ix.RemoveLibRows(lib.ID)
			errs[4] = nil
		}()
		wg.Wait()
		for i, err := range errs {
			if err != nil {
				t.Fatalf("round %d writer %d: %v", round, i, err)
			}
		}
		// RemoveLibRows 是异步的,轮与轮之间等它清完再跑下一轮。
		ix.writeMu.Lock()
		ix.writeMu.Unlock()
	}
}
