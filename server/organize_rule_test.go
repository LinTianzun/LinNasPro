package main

// normalizeOrganizeRule 的规则清洗/防穿越单测:名称、目标目录、分组、匹配条件。
// 纯函数级测试,不需要起服务。

import (
	"strings"
	"testing"
)

func newRule(name, libID, moveTo, groupBy string) *organizeRule {
	return &organizeRule{
		Name: name,
		LibID: libID,
		Action: organizeAction{MoveTo: moveTo, GroupBy: groupBy},
	}
}

func TestNormalizeOrganizeRuleRejectsBadValues(t *testing.T) {
	cfg := &Config{Libraries: []Library{{ID: "lib1", Name: "主盘", Path: `D:\data\lib1`}}}

	cases := []struct {
		name string
		rule *organizeRule
		want string
	}{
		{"空名称", newRule("  ", "lib1", "photos", "none"), "规则名称不能为空"},
		{"名称过长", newRule(strings.Repeat("字", 61), "lib1", "photos", "none"), "规则名称过长(最多 60 字)"},
		{"存储库不存在", newRule("r", "lib9", "photos", "none"), "存储库不存在"},
		{"目标目录为空", newRule("r", "lib1", "  ", "none"), "目标目录不能为空"},
		{"目标目录上跳", newRule("r", "lib1", "../etc", "none"), "目标目录必须是库内相对路径"},
		{"目标目录纯空白", newRule("r", "lib1", "   ", "none"), "目标目录不能为空"},
		{"目标目录保留名", newRule("r", "lib1", ".linnasvault", "none"), "目标目录不能是保险箱或回收站"},
		{"目标目录回收站", newRule("r", "lib1", ".linnastrash/misc", "none"), "目标目录不能是保险箱或回收站"},
		{"分组方式非法", newRule("r", "lib1", "photos", "weekday"), "分组方式必须是 ext、kind、year-month 或 none"},
	}
	for _, tc := range cases {
		got := normalizeOrganizeRule(cfg, tc.rule)
		if got != tc.want {
			t.Errorf("%s: 错误消息 = %q, want %q", tc.name, got, tc.want)
		}
	}
}

func TestNormalizeOrganizeRuleAcceptsValidValues(t *testing.T) {
	cfg := &Config{Libraries: []Library{{ID: "lib1", Name: "主盘", Path: `D:\data\lib1`}}}
	r := newRule("  照片归档  ", "lib1", `Photos\2024\`, "year-month")
	if got := normalizeOrganizeRule(cfg, r); got != "" {
		t.Fatalf("合法规则应通过,实际: %q", got)
	}
	if r.Name != "照片归档" {
		t.Errorf("名称应去除首尾空白,实际 %q", r.Name)
	}
	if r.Action.MoveTo != "Photos/2024" {
		t.Errorf("MoveTo 应规范化为 Photos/2024,实际 %q", r.Action.MoveTo)
	}
	if r.Action.GroupBy != "year-month" {
		t.Errorf("GroupBy 应保留,实际 %q", r.Action.GroupBy)
	}
	// 默认分组方式补 none。
	if got := normalizeOrganizeRule(cfg, newRule("r", "lib1", "photos", "")); got != "" {
		t.Fatalf("空分组应补 none,实际: %q", got)
	}
}

func TestSlashJoin(t *testing.T) {
	if got := slashJoin("", "b"); got != "b" {
		t.Errorf("空前段应返回 b,实际 %q", got)
	}
	if got := slashJoin("a", "b"); got != "a/b" {
		t.Errorf("应返回 a/b,实际 %q", got)
	}
}
