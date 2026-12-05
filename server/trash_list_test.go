package main

import (
	"strings"
	"testing"
)

// listTrash 改成「并发读 meta + 按下标组装」后,最大的风险是 meta 与条目错位
// (把 A 的原始路径挂到 B 上)。这里用 40 个条目逐条校验 ID 与 OrigPath 的配对关系,
// 同时覆盖「部分条目没有 meta」的回退分支。
func TestListTrashMetasStayPairedWithEntries(t *testing.T) {
	const n = 40
	s, _ := seedTrash(t, n)

	items := s.listTrash("lib1")
	if len(items) != n {
		t.Fatalf("条目数 = %d, want %d", len(items), n)
	}

	seen := map[string]bool{}
	for _, it := range items {
		if it.ID == "" {
			t.Fatalf("条目缺少 ID: %+v", it)
		}
		if seen[it.ID] {
			t.Fatalf("重复条目 ID: %s", it.ID)
		}
		seen[it.ID] = true
		if it.LibID != "lib1" {
			t.Fatalf("LibID = %q, want lib1", it.LibID)
		}

		// seedTrash 里 id=id0007 ↔ name=f0007.bin。
		wantName := "f" + strings.TrimPrefix(it.ID, "id") + ".bin"
		if it.Name != wantName {
			t.Fatalf("%s 的 Name = %q, want %q(meta 与条目错位)", it.ID, it.Name, wantName)
		}
		// 有 meta 的条目 OrigPath 必须指向自己的名字;没有 meta 的条目 OrigPath 为空。
		if it.OrigPath != "" && it.OrigPath != "/lib1/"+wantName {
			t.Fatalf("%s 的 OrigPath = %q, want /lib1/%s(meta 与条目错位)", it.ID, it.OrigPath, wantName)
		}
	}
}

// 结果按 TrashedAt 倒序;同一秒内并列时顺序不作要求,但必须稳定可重复。
func TestListTrashSortedByTrashedAtDesc(t *testing.T) {
	s, _ := seedTrash(t, 12)
	items := s.listTrash("lib1")
	if len(items) != 12 {
		t.Fatalf("条目数 = %d, want 12", len(items))
	}
	for i := 1; i < len(items); i++ {
		if items[i-1].TrashedAt < items[i].TrashedAt {
			t.Fatalf("未按 TrashedAt 倒序: [%d]=%d < [%d]=%d",
				i-1, items[i-1].TrashedAt, i, items[i].TrashedAt)
		}
	}
}

// 指定 lib 时只返回该库;不存在的库返回空切片而不是 nil(前端直接取 length)。
func TestListTrashFiltersByLib(t *testing.T) {
	s, _ := seedTrash(t, 5)
	if got := s.listTrash("lib9"); got == nil || len(got) != 0 {
		t.Fatalf("不存在的库应返回空切片, 得到 %#v", got)
	}
	if got := s.listTrash("lib1"); len(got) != 5 {
		t.Fatalf("lib1 条目数 = %d, want 5", len(got))
	}
}
