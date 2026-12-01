package main

import (
	"fmt"
	"testing"
)

// seedMediaRows 直接写入 files 表,用于媒体库排序基准。
// 只关心 kind/lib_id/name/taken_time 这几个被 QueryMedia 用到的列。
func seedMediaRows(tb testing.TB, ix *Index, n int) {
	tb.Helper()
	tx, err := ix.db.Begin()
	if err != nil {
		tb.Fatalf("开启事务失败: %v", err)
	}
	stmt, err := tx.Prepare(`INSERT INTO files(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time)
		VALUES (?,?,?,?,?,?,?,?,?)`)
	if err != nil {
		tb.Fatalf("准备插入失败: %v", err)
	}
	defer func() { _ = stmt.Close() }()
	for i := 0; i < n; i++ {
		// 名字打散顺序,避免插入序恰好等于排序序而让基准看起来过快。
		name := fmt.Sprintf("IMG_%06d.jpg", (i*7919)%n)
		if _, err := stmt.Exec("lib1", fmt.Sprintf("/lib1/dir%03d/%s", i%500, name),
			"/lib1", name, 0, 1024, 1000+int64(i), "image", 1000+int64(n-i)); err != nil {
			tb.Fatalf("写入第 %d 行失败: %v", i, err)
		}
	}
	if err := stmt.Close(); err != nil {
		tb.Fatalf("关闭语句失败: %v", err)
	}
	if err := tx.Commit(); err != nil {
		tb.Fatalf("提交失败: %v", err)
	}
}

// 媒体库默认排序(name COLLATE NOCASE)与 idx_files_kind(lib_id,kind,name) 的
// BINARY 序不匹配,SQLite 只能取全量再排序(第四轮审查 GO-P-12)。
func BenchmarkQueryMediaSortName(b *testing.B) {
	ix := openNameFTSIndex(b)
	seedMediaRows(b, ix, 100000)
	q := MediaQuery{Kind: "image", LibID: "lib1", SortBy: "name", Limit: 100}
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		hits, err := ix.QueryMedia(q)
		if err != nil {
			b.Fatalf("查询失败: %v", err)
		}
		if len(hits) != 100 {
			b.Fatalf("返回 %d 条, want 100", len(hits))
		}
	}
}

// 深分页:偏移越大,排序 + 跳过的代价越能暴露问题。
func BenchmarkQueryMediaSortNameDeep(b *testing.B) {
	ix := openNameFTSIndex(b)
	seedMediaRows(b, ix, 100000)
	q := MediaQuery{Kind: "image", LibID: "lib1", SortBy: "name", Limit: 100, Offset: 50000}
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if _, err := ix.QueryMedia(q); err != nil {
			b.Fatalf("查询失败: %v", err)
		}
	}
}

// 时间序是对照组:idx_files_kind_taken(kind,taken_time) 能直接供序。
func BenchmarkQueryMediaSortTaken(b *testing.B) {
	ix := openNameFTSIndex(b)
	seedMediaRows(b, ix, 100000)
	q := MediaQuery{Kind: "image", LibID: "lib1", SortBy: "taken", Limit: 100}
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if _, err := ix.QueryMedia(q); err != nil {
			b.Fatalf("查询失败: %v", err)
		}
	}
}
