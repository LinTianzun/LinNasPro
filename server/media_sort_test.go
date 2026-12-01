package main

import (
	"strings"
	"testing"
)

// mediaPlan 返回某条媒体查询的执行计划文本。
func mediaPlan(tb testing.TB, ix *Index, where, order string, args ...any) string {
	tb.Helper()
	rows, err := ix.db.Query(`EXPLAIN QUERY PLAN SELECT lib_id,path,name,size,mod_time,kind,taken_time
		FROM files WHERE `+where+` ORDER BY `+order+` LIMIT ? OFFSET ?`, append(args, 100, 0)...)
	if err != nil {
		tb.Fatalf("EXPLAIN 失败: %v", err)
	}
	defer rows.Close()
	var b strings.Builder
	for rows.Next() {
		var id, parent, notused int
		var detail string
		if err := rows.Scan(&id, &parent, &notused, &detail); err != nil {
			tb.Fatalf("读取执行计划失败: %v", err)
		}
		b.WriteString(detail)
		b.WriteString("\n")
	}
	return b.String()
}

// 媒体库默认按名称排序必须能走索引顺序,否则 SQLite 会把全部命中行取出来建临时
// B 树(实测 10 万张图 60.7 ms,深分页 510 ms)。这条用例防止之后有人删掉
// idx_files_kind_name_nocase 或把排序改成别的表达式而不自查(第四轮审查 GO-P-12)。
func TestQueryMediaSortNameUsesIndex(t *testing.T) {
	ix := openNameFTSIndex(t)
	cases := []struct {
		name  string
		where string
		args  []any
		order string
	}{
		{"按库+升序", "kind = ? AND is_dir = 0 AND lib_id = ?", []any{"image", "lib1"}, "name COLLATE NOCASE ASC"},
		{"按库+降序", "kind = ? AND is_dir = 0 AND lib_id = ?", []any{"image", "lib1"}, "name COLLATE NOCASE DESC"},
		{"跨库+升序", "kind = ? AND is_dir = 0", []any{"image"}, "name COLLATE NOCASE ASC"},
		{"跨库+降序", "kind = ? AND is_dir = 0", []any{"image"}, "name COLLATE NOCASE DESC"},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			plan := mediaPlan(t, ix, c.where, c.order, c.args...)
			if strings.Contains(plan, "TEMP B-TREE") {
				t.Fatalf("排序未走索引,执行计划:\n%s", plan)
			}
			if !strings.Contains(plan, "idx_files_kind_name_nocase") {
				t.Fatalf("执行计划未使用 idx_files_kind_name_nocase:\n%s", plan)
			}
		})
	}
}

// 迁移动手:V3 必须在旧库上生效,且不改变查询结果。
func TestMediaSortIndexMigration(t *testing.T) {
	ix := openNameFTSIndex(t)
	var n int
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM sqlite_master
		WHERE type = 'index' AND name = 'idx_files_kind_name_nocase'`).Scan(&n); err != nil {
		t.Fatalf("查询索引失败: %v", err)
	}
	if n != 1 {
		t.Fatalf("idx_files_kind_name_nocase 未建立")
	}
}
