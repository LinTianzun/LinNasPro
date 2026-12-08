package main

import (
	"bytes"
	"database/sql"
	"fmt"
	"os"
	"path/filepath"
)

// ============================================================
//  -snapshot-data 离线 / 在线一致的 SQLite 快照模式
//
//      linNasPro-server.exe -snapshot-data <数据目录> <输出目录>
//
//  背景:scripts/backup-data.ps1 过去直接 Copy-Item 复制 index.db + -wal + -shm。
//  三个文件是在不同瞬间复制的,服务正在写入时可能拼出一个撕裂的数据库
//  (WAL 里有一部分页、主库里没有),恢复后表现为索引损坏或校验失败。
//
//  这里复用 backup.go 的 VACUUM INTO 生成快照:它在一个读事务里导出完整数据库,
//  产出的单文件不依赖 -wal / -shm,天然一致。WAL 模式允许并发读,所以服务正在
//  运行时也能用,不需要停服。
//
//  不是 SQLite 数据库(或文件不存在)的项直接跳过,由备份脚本按普通文件复制兜底,
//  这样既兼容测试用的假文件,也不会因为一个坏文件让整次备份失败。
// ============================================================

// snapshotDBFiles 是需要做一致性快照的 SQLite 数据库(相对数据目录)。
var snapshotDBFiles = []string{"index.db", "space.db"}

// sqliteHeader 是 SQLite 文件头前 16 字节。
var sqliteHeader = []byte("SQLite format 3\x00")

// runSnapshotCommand 处理 -snapshot-data。返回 true 表示已经接管进程(调用方应直接退出)。
func runSnapshotCommand(args []string) bool {
	if len(args) == 0 || args[0] != "-snapshot-data" {
		return false
	}
	if len(args) < 3 {
		fmt.Fprintln(os.Stderr, "用法: linNasPro-server.exe -snapshot-data <数据目录> <输出目录>")
		os.Exit(2)
	}
	srcDir, dstDir := args[1], args[2]
	if err := os.MkdirAll(dstDir, 0o755); err != nil {
		fmt.Fprintf(os.Stderr, "创建快照输出目录失败: %v\n", err)
		os.Exit(1)
	}

	done := 0
	for _, name := range snapshotDBFiles {
		srcPath := filepath.Join(srcDir, name)
		if ok, err := isSQLiteFile(srcPath); err != nil || !ok {
			continue // 不存在或不是 SQLite:交给备份脚本按普通文件处理
		}
		if err := snapshotDBTo(srcPath, filepath.Join(dstDir, name)); err != nil {
			fmt.Fprintf(os.Stderr, "快照 %s 失败: %v\n", name, err)
			os.Exit(1)
		}
		done++
	}
	fmt.Printf("已生成 %d 个数据库快照\n", done)
	os.Exit(0)
	return true
}

// isSQLiteFile 通过文件头判断是否为 SQLite 数据库,避免对假文件执行 VACUUM INTO。
func isSQLiteFile(path string) (bool, error) {
	f, err := os.Open(path)
	if err != nil {
		if os.IsNotExist(err) {
			return false, nil
		}
		return false, err
	}
	defer f.Close()
	head := make([]byte, len(sqliteHeader))
	n, err := f.Read(head)
	if err != nil && n < len(sqliteHeader) {
		return false, nil // 空文件 / 太短:不是数据库
	}
	return bytes.Equal(head, sqliteHeader), nil
}

// snapshotDBTo 打开 srcPath 并把完整数据库导出为单文件 dstPath(不含 WAL)。
// 服务运行时也可调用:VACUUM INTO 走读事务,WAL 允许并发读。
func snapshotDBTo(srcPath, dstPath string) error {
	dsn := "file:" + filepath.ToSlash(srcPath) + "?_pragma=busy_timeout(15000)"
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return err
	}
	defer db.Close()
	if err := db.Ping(); err != nil {
		return fmt.Errorf("打开数据库失败: %w", err)
	}
	return vacuumInto(db, dstPath)
}
