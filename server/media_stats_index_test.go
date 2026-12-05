package main

import (
	"strings"
	"testing"
)

// indexSchemaV5 的索引只有真被查询用上才有意义。这里用 EXPLAIN QUERY PLAN
// 锁定「媒体时间轴统计的三条聚合都走 idx_files_media_stats」,
// 避免以后改动 WHERE 子句顺序或索引列序时静默退化成全表扫描。
func TestMediaStatsUsesCoveringIndex(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ix.Close() })

	const ins = `INSERT INTO files (lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time)
		VALUES (?,?,?,?,?,?,?,?,?)`
	for i := 0; i < 200; i++ {
		if _, err := ix.db.Exec(ins, "lib1", "/lib1/a"+itoa(i)+".jpg", "/lib1", "a"+itoa(i)+".jpg",
			0, 100, 1_700_000_000, "image", 1_700_000_000+int64(i)); err != nil {
			t.Fatal(err)
		}
	}

	if _, err := ix.db.Exec(`PRAGMA optimize`); err != nil {
		t.Fatal(err)
	}

	// 两种过滤组合都要走覆盖索引:跨库浏览(libID 为空)与单库浏览。
	filters := []struct {
		name   string
		libID  string
		prefix string
		hidden []string
	}{
		{"跨库", "", "", nil},
		{"单库", "lib1", "", nil},
	}
	for _, f := range filters {
		where, args := mediaStatsWhere("image", f.libID, f.prefix, f.hidden)
		cases := []struct{ name, query string }{
			{"count", `SELECT COUNT(*) FROM files WHERE ` + where},
			{"month", `SELECT strftime('%Y', taken_time, 'unixepoch', 'localtime') AS y,
				strftime('%m', taken_time, 'unixepoch', 'localtime') AS m, COUNT(*)
				FROM files WHERE ` + where + ` GROUP BY y, m`},
		}
		for _, c := range cases {
			rows, err := ix.db.Query(`EXPLAIN QUERY PLAN `+c.query, args...)
			if err != nil {
				t.Fatalf("%s/%s: %v", f.name, c.name, err)
			}
			var plan strings.Builder
			for rows.Next() {
				var id, parent, notUsed int
				var detail string
				if err := rows.Scan(&id, &parent, &notUsed, &detail); err != nil {
					_ = rows.Close()
					t.Fatalf("%s/%s: scan plan: %v", f.name, c.name, err)
				}
				plan.WriteString(detail)
				plan.WriteString(" | ")
			}
			_ = rows.Close()
			if !strings.Contains(plan.String(), "idx_files_media_stats") {
				t.Fatalf("%s/%s 未走 idx_files_media_stats, 实际计划: %s", f.name, c.name, plan.String())
			}
		}
	}
}

// 索引必须是 is_dir = 0 的部分索引:目录行不该被写进这条索引。
func TestMediaStatsIndexIsPartial(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ix.Close() })

	var sql string
	if err := ix.db.QueryRow(
		`SELECT sql FROM sqlite_master WHERE type = 'index' AND name = 'idx_files_media_stats'`).Scan(&sql); err != nil {
		t.Fatalf("idx_files_media_stats 不存在: %v", err)
	}
	if !strings.Contains(strings.ToLower(sql), "where is_dir = 0") {
		t.Fatalf("索引应为部分索引, 实际 DDL: %s", sql)
	}
}
