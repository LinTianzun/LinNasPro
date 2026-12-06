package main

import "testing"

// 回归 1.9.82:release.ps1(PS 5.1 ConvertTo-Json)会把单元素 history[].notes 压平成
// 字符串,Go 端 []string 解析失败导致整个 android-version.json 被丢弃、回退成
// versionCode=0,App 内检查更新永远「已是最新版」。notes 两种形态都要能解析。
func TestReadAppVersionToleratesFlatNotes(t *testing.T) {
	info, ok := readAppVersion("E:/project/LinNasPro/release")
	if !ok {
		t.Fatal("readAppVersion 应成功")
	}
	if info.VersionName != "1.9.82" {
		t.Fatalf("name got %s", info.VersionName)
	}
	if info.VersionCode != 184 {
		t.Fatalf("versionCode got %d(应为 184)", info.VersionCode)
	}
	if len(info.History) == 0 {
		t.Fatal("history 不应为空")
	}
	if len(info.History[0].Notes) == 0 {
		t.Fatal("history[0].notes 应能从字符串解析出一条")
	}
}
