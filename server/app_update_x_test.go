package main

import (
	"os"
	"path/filepath"
	"testing"
)

// 回归 1.9.82/1.9.83:release.ps1(PS 5.1 ConvertTo-Json)会把单元素 history[].notes
// 压平成字符串;Go 端按 []string 解析会整份失败,readAppVersion 回退成 versionCode=0,
// App 内「检查更新」于是永远显示已是最新版。这里用临时目录自建清单,两种形态都要能读。
func TestReadAppVersionToleratesFlatNotes(t *testing.T) {
	dir := t.TempDir()
	flat := `{
    "versionName":  "9.9.9",
    "versionCode":  999,
    "file":  "linNasPro-9.9.9-release.apk",
    "notes":  "单条更新说明",
    "history":  [
                    {
                        "version":  "9.9.8",
                        "notes":  "被压平成字符串的一条日志"
                    },
                    {
                        "version":  "9.9.7",
                        "notes":  ["数组形态的第一条", "数组形态的第二条"]
                    }
                ]
}`
	if err := os.WriteFile(filepath.Join(dir, "android-version.json"), []byte(flat), 0o644); err != nil {
		t.Fatal(err)
	}
	info, ok := readAppVersion(dir)
	if !ok {
		t.Fatal("readAppVersion 应成功(notes 为字符串时也不能整份丢弃)")
	}
	if info.VersionName != "9.9.9" || info.VersionCode != 999 {
		t.Fatalf("got %s %d", info.VersionName, info.VersionCode)
	}
	if len(info.History) != 2 {
		t.Fatalf("history 条数 got %d", len(info.History))
	}
	if len(info.History[0].Notes) != 1 || info.History[0].Notes[0] != "被压平成字符串的一条日志" {
		t.Fatalf("字符串形态 notes 解析失败: %#v", info.History[0].Notes)
	}
	if len(info.History[1].Notes) != 2 {
		t.Fatalf("数组形态 notes 解析失败: %#v", info.History[1].Notes)
	}
}
