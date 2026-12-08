package main

import (
	"database/sql"
	"os"
	"path/filepath"
	"testing"
)

// TestIsSQLiteFile 验证文件头判定:真库识别、文本不识别、缺文件不报错。
// 备份脚本会用它决定「走 VACUUM INTO」还是「按普通文件复制」,判错会让
// 测试用的假 space.db 直接让整次备份失败。
func TestIsSQLiteFile(t *testing.T) {
	dir := t.TempDir()

	realDB := filepath.Join(dir, "real.db")
	db, err := sql.Open("sqlite", "file:"+filepath.ToSlash(realDB))
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	if _, err := db.Exec("CREATE TABLE t(x INTEGER)"); err != nil {
		t.Fatalf("create: %v", err)
	}
	_ = db.Close()

	if ok, err := isSQLiteFile(realDB); err != nil || !ok {
		t.Fatalf("真实 SQLite 文件应被识别: ok=%v err=%v", ok, err)
	}

	fake := filepath.Join(dir, "fake.db")
	if err := os.WriteFile(fake, []byte("space-db-content"), 0o644); err != nil {
		t.Fatal(err)
	}
	if ok, _ := isSQLiteFile(fake); ok {
		t.Fatal("普通文本不应被识别为 SQLite")
	}

	if ok, err := isSQLiteFile(filepath.Join(dir, "missing.db")); err != nil || ok {
		t.Fatalf("不存在的文件应返回 false/nil: ok=%v err=%v", ok, err)
	}
}

// TestVacuumIntoProducesStandaloneCopy 验证快照是一个「不依赖 -wal/-shm」的独立库。
// 源库故意保持打开(模拟服务运行中),确认在线快照可行且数据完整。
func TestVacuumIntoProducesStandaloneCopy(t *testing.T) {
	dir := t.TempDir()
	src := filepath.Join(dir, "index.db")
	db, err := sql.Open("sqlite", "file:"+filepath.ToSlash(src)+"?_pragma=journal_mode(WAL)")
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	defer db.Close()
	if _, err := db.Exec("CREATE TABLE items(id INTEGER PRIMARY KEY, name TEXT)"); err != nil {
		t.Fatalf("create: %v", err)
	}
	for _, n := range []string{"a", "b", "c"} {
		if _, err := db.Exec("INSERT INTO items(name) VALUES(?)", n); err != nil {
			t.Fatalf("insert: %v", err)
		}
	}

	outDir := filepath.Join(dir, "snap")
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		t.Fatal(err)
	}
	dst := filepath.Join(outDir, "index.db")
	if err := snapshotDBTo(src, dst); err != nil {
		t.Fatalf("snapshotDBTo: %v", err)
	}

	if _, err := os.Stat(dst + "-wal"); !os.IsNotExist(err) {
		t.Fatalf("快照不应产生 -wal 文件")
	}
	if _, err := os.Stat(dst + "-shm"); !os.IsNotExist(err) {
		t.Fatalf("快照不应产生 -shm 文件")
	}

	copyDB, err := sql.Open("sqlite", "file:"+filepath.ToSlash(dst))
	if err != nil {
		t.Fatalf("打开快照失败: %v", err)
	}
	defer copyDB.Close()
	var n int
	if err := copyDB.QueryRow("SELECT COUNT(*) FROM items").Scan(&n); err != nil {
		t.Fatalf("查询快照失败: %v", err)
	}
	if n != 3 {
		t.Fatalf("快照行数 = %d, want 3", n)
	}
}
