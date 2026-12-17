package main

import (
	"os"
	"strings"
	"testing"
)

// TestIndexSplitGuard 防止 index 域拆分成果被回抄回 index_store.go
// (与 security_split_test.go / android 端各 SplitGuard 同款棘轮):
// index_store.go 只留入口 / 结构体 / 共享助手与 schema 迁移,
// 扫描(index_scan.go) / 增量(index_update.go) / 对账(index_reconcile.go) 各守其文件。
func TestIndexSplitGuard(t *testing.T) {
	mustContain := func(file, sym string) {
		t.Helper()
		raw, err := os.ReadFile(file)
		if err != nil {
			t.Fatalf("读 %s 失败: %v", file, err)
		}
		if !strings.Contains(string(raw), sym) {
			t.Errorf("%s 缺少关键符号 %q —— 逻辑可能被回抄或另起一份实现", file, sym)
		}
	}

	mustContain("index_store.go", "type Index struct")
	mustContain("index_store.go", "func OpenIndex")
	mustContain("index_store.go", "func (ix *Index) withWrite")
	mustContain("index_store.go", "func (ix *Index) Snapshot")
	mustContain("index_store.go", "func (ix *Index) SetAfterIndex")
	mustContain("index_store.go", "var indexMigrations")
	mustContain("index_store.go", "func indexSchemaV1")
	mustContain("index_store.go", "func indexSchemaV6")

	mustContain("index_scan.go", "func (ix *Index) ScanAll")
	mustContain("index_scan.go", "func (ix *Index) scanLib")
	mustContain("index_scan.go", "func (ix *Index) swapStaging")
	mustContain("index_scan.go", "func indexWalkDecision")
	mustContain("index_scan.go", "func (ix *Index) RescanLib")

	mustContain("index_update.go", "type IndexChange struct")
	mustContain("index_update.go", "func (ix *Index) UpdatePaths")
	mustContain("index_update.go", "func likeEscape")
	mustContain("index_update.go", "func (ix *Index) insertSubtree")

	mustContain("index_reconcile.go", "type reconcileRow struct")
	mustContain("index_reconcile.go", "func (ix *Index) ReconcileLib")
	mustContain("index_reconcile.go", "func (ix *Index) ReconcileAll")
	mustContain("index_reconcile.go", "func (ix *Index) RemoveLibRows")

	// 已拆三文件也一并钉住(补此前缺口的棘轮)。
	mustContain("index_search.go", "func (ix *Index) Search")
	mustContain("index_search.go", "func (ix *Index) QueryMedia")
	mustContain("index_search.go", "func scanHits")
	mustContain("index_search.go", "func naturalLess")
	mustContain("index_media.go", "func (ix *Index) BackfillTakenTimes")
	mustContain("index_media.go", "func (ix *Index) MediaUnderPaths")
	mustContain("index_media.go", "func (ix *Index) MediaUnderPathsOrdered")
	mustContain("index_agg.go", "type overviewAggCache struct")
	mustContain("index_agg.go", "func (ix *Index) cachedOverviewAgg")
	mustContain("index_agg.go", "func (ix *Index) touchActivity")

	// index_store.go 不得再把扫描 / 增量 / 对账实现堆回来。
	raw, err := os.ReadFile("index_store.go")
	if err != nil {
		t.Fatalf("读 index_store.go 失败: %v", err)
	}
	for _, sym := range []string{
		"func (ix *Index) ScanAll",
		"func (ix *Index) UpdatePaths",
		"func (ix *Index) ReconcileLib",
		"func (ix *Index) insertSubtree",
	} {
		if strings.Contains(string(raw), sym) {
			t.Errorf("index_store.go 不应再包含 %q —— 领域实现应留在各自文件", sym)
		}
	}

	// 行数上限(拆分完成后的现值 + 50,只减不增)。
	for _, tc := range []struct {
		file string
		max  int
	}{
		{"index_store.go", 468},
		{"index_scan.go", 454},
		{"index_update.go", 330},
		{"index_reconcile.go", 291},
		{"index_search.go", 429},
		{"index_media.go", 285},
		{"index_agg.go", 277},
	} {
		b, err := os.ReadFile(tc.file)
		if err != nil {
			t.Fatalf("读 %s 失败: %v", tc.file, err)
		}
		if lines := strings.Count(string(b), "\n") + 1; lines > tc.max {
			t.Errorf("%s %d 行,超过 %d 上限 —— 请继续按领域外移", tc.file, lines, tc.max)
		}
	}
}
