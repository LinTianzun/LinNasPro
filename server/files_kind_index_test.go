package main

import (
	"strings"
	"testing"
)

// idx_files_kind_modtime 必须真被翻页查询用上,否则「按类型列文件」仍会把命中行
// 全取出来再建临时 B 树排序。这里用 EXPLAIN QUERY PLAN 锁定该计划。
func TestFilesByKindUsesModTimeIndex(t *testing.T) {
	s := newFilesKindTestServer(t)
	if _, err := s.index.db.Exec(`PRAGMA optimize`); err != nil {
		t.Fatal(err)
	}

	where, args := filesKindWhere("video")
	base := "is_dir = 0 AND " + where
	rows, err := s.index.db.Query(
		`EXPLAIN QUERY PLAN SELECT lib_id, path, name, size, mod_time, kind FROM files
		 WHERE `+base+` ORDER BY mod_time DESC LIMIT ? OFFSET ?`, append(args, 120, 0)...)
	if err != nil {
		t.Fatal(err)
	}
	defer rows.Close()
	var plan strings.Builder
	for rows.Next() {
		var id, parent, notUsed int
		var detail string
		if err := rows.Scan(&id, &parent, &notUsed, &detail); err != nil {
			t.Fatal(err)
		}
		plan.WriteString(detail)
		plan.WriteString(" | ")
	}
	if !strings.Contains(plan.String(), "idx_files_kind_modtime") {
		t.Fatalf("未走 idx_files_kind_modtime, 实际计划: %s", plan.String())
	}
	// 有索引供序时不应再出现临时 B 树排序。
	if strings.Contains(plan.String(), "USE TEMP B-TREE FOR ORDER BY") {
		t.Fatalf("仍存在临时排序, 实际计划: %s", plan.String())
	}
}

// 本页没装满时 total 由「偏移 + 条数」直接得出;装满了才需要精确计数。
// 两种分支的 total 都必须正确,否则前端分页会错。
func TestFilesByKindTotalWithoutCountScan(t *testing.T) {
	s := newFilesKindTestServer(t)

	// 未满页:offset=0, limit=120, doc 只有 2 条。
	_, body, items := callFilesByKind(t, s, "kind=doc")
	if len(items) != 2 {
		t.Fatalf("items = %d, want 2", len(items))
	}
	if total, _ := body["total"].(float64); int(total) != 2 {
		t.Fatalf("未满页 total = %v, want 2", body["total"])
	}

	// 未满页 + 偏移:offset=1, limit=120, doc 剩 1 条 → total 应为 2。
	_, body, items = callFilesByKind(t, s, "kind=doc&offset=1")
	if len(items) != 1 {
		t.Fatalf("offset 后 items = %d, want 1", len(items))
	}
	if total, _ := body["total"].(float64); int(total) != 2 {
		t.Fatalf("带偏移未满页 total = %v, want 2", body["total"])
	}

	// 正好装满:limit=2 且 doc 恰好 2 条 → 走精确计数分支,仍应为 2。
	_, body, items = callFilesByKind(t, s, "kind=doc&limit=2")
	if len(items) != 2 {
		t.Fatalf("满页 items = %d, want 2", len(items))
	}
	if total, _ := body["total"].(float64); int(total) != 2 {
		t.Fatalf("满页 total = %v, want 2", body["total"])
	}

	// 空结果:total 必须是 0,不能因为没跑 COUNT 就留空。
	_, body, items = callFilesByKind(t, s, "kind=doc&lib=lib2")
	if len(items) != 0 {
		t.Fatalf("应无结果, 得到 %d", len(items))
	}
	if total, _ := body["total"].(float64); int(total) != 0 {
		t.Fatalf("空结果 total = %v, want 0", body["total"])
	}
}
