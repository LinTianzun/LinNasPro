package main

import (
	"strings"
	"testing"
)

// 候选查询必须带 LIMIT:没有上限时 SQLite 会把所有「同大小 ≥2」的行全物化再排序,
// 下游却只收集 maxDupCandidateFiles 条,多读的全是白费。
func TestDupCandidateQueryRespectsLimit(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ix.Close() })

	const ins = `INSERT INTO files (lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time)
		VALUES (?,?,?,?,0,?,?,?,?)`
	// 30 个大小完全相同的文件 → 全部是重复候选。
	const n = 30
	for i := 0; i < n; i++ {
		name := "dup" + itoa(i) + ".bin"
		if _, err := ix.db.Exec(ins, "lib1", "/lib1/"+name, "/lib1", name, 4096, 1, "other", 1); err != nil {
			t.Fatal(err)
		}
	}

	base := "is_dir = 0 AND size >= ?"
	inner := "SELECT size FROM files WHERE is_dir = 0 AND size >= ?"
	query := dupCandidateQuery(base, inner)
	if !strings.Contains(strings.ToLower(query), "limit ?") {
		t.Fatalf("候选查询缺少 LIMIT 占位符: %s", query)
	}

	count := func(limit int) int {
		rows, err := ix.db.Query(query, 0, 0, limit)
		if err != nil {
			t.Fatalf("query: %v", err)
		}
		defer rows.Close()
		got := 0
		for rows.Next() {
			var libID, path, name, kind string
			var size, modTime int64
			if err := rows.Scan(&libID, &path, &name, &size, &modTime, &kind); err != nil {
				t.Fatalf("scan: %v", err)
			}
			got++
		}
		if err := rows.Err(); err != nil {
			t.Fatalf("rows: %v", err)
		}
		return got
	}

	if got := count(10); got != 10 {
		t.Fatalf("limit=10 时返回 %d 行", got)
	}
	if got := count(n); got != n {
		t.Fatalf("limit=%d 时返回 %d 行", n, got)
	}
	// 上限大于实际候选数时不应截断。
	if got := count(n + 100); got != n {
		t.Fatalf("limit 超出候选数时返回 %d 行, want %d", got, n)
	}
}

// 唯一 size 的文件不是重复候选,应被 HAVING COUNT(*) >= 2 过滤掉。
func TestDupCandidateQuerySkipsUniqueSizes(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ix.Close() })

	const ins = `INSERT INTO files (lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time)
		VALUES (?,?,?,?,0,?,?,?,?)`
	if _, err := ix.db.Exec(ins, "lib1", "/lib1/only.bin", "/lib1", "only.bin", 777, 1, "other", 1); err != nil {
		t.Fatal(err)
	}
	base := "is_dir = 0 AND size >= ?"
	inner := "SELECT size FROM files WHERE is_dir = 0 AND size >= ?"
	rows, err := ix.db.Query(dupCandidateQuery(base, inner), 0, 0, maxDupCandidateFiles)
	if err != nil {
		t.Fatal(err)
	}
	defer rows.Close()
	if rows.Next() {
		t.Fatal("唯一大小的文件不应成为重复候选")
	}
}
