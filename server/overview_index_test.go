package main

// 总览页的两条聚合查询必须能走覆盖索引(V4),否则 /api/overview 会随文件数线性
// 变慢——首页仪表盘会周期性轮询它(第四轮端到端基准 GO-P-18:2 千文件 1.0 ms,
// 2 万文件 9.1 ms;加索引后 2 万文件降到 4.9 ms)。

import (
	"strings"
	"testing"
)

// overviewPlan 返回一条总览聚合查询的执行计划文本。
func overviewPlan(tb testing.TB, ix *Index, query string) string {
	tb.Helper()
	rows, err := ix.db.Query(`EXPLAIN QUERY PLAN ` + query)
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

func TestOverviewAggregatesUseCoveringIndex(t *testing.T) {
	ix := openNameFTSIndex(t)
	// mustUse 允许列出多条等价索引:只要选中其中之一且是 index-only scan 即可。
	// 空库上各索引代价都接近 0,规划器在等价候选之间如何取舍并无保证;
	// 真正要守住的底线是「不走全表扫描、且索引覆盖所需列」。
	cases := []struct {
		name    string
		query   string
		mustUse []string
	}{
		{
			name:    "各库文件数与字节",
			query:   `SELECT lib_id, COUNT(*), COALESCE(SUM(size), 0) FROM files WHERE is_dir = 0 GROUP BY lib_id`,
			mustUse: []string{"idx_files_lib_nodir"},
		},
		{
			name:    "各类型条目数",
			query:   `SELECT kind, COUNT(*) FROM files GROUP BY kind`,
			mustUse: []string{"idx_files_kind_only", "idx_files_kind_modtime"},
		},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			plan := overviewPlan(t, ix, c.query)
			used := false
			for _, name := range c.mustUse {
				if strings.Contains(plan, name) {
					used = true
					break
				}
			}
			if !used {
				t.Fatalf("执行计划未使用 %v 之一:\n%s", c.mustUse, plan)
			}
			// 命中的索引必须覆盖所需列,否则仍要回表 —— 计划里出现 "USING INDEX"
			// 而缺少 "COVERING" 时,SQLite 只是按索引定位再读表,省不下多少。
			if !strings.Contains(plan, "COVERING") {
				t.Fatalf("索引未覆盖查询所需列(不是 index-only scan):\n%s", plan)
			}
		})
	}
}
