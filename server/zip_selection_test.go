package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// TestZipExtractSelectionMissingEntryReturns400 校验白名单里有不存在的条目时返回 400 并列出缺失项,
// 且请求被拒绝时不产生任何解压文件。
func TestZipExtractSelectionMissingEntryReturns400(t *testing.T) {
	s, libDir := newZipTestServer(t)
	outDir := filepath.Join(libDir, "out")
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		t.Fatal(err)
	}
	writeSeedZip(t, filepath.Join(libDir, "arc.zip"), []zipSeed{
		{name: "a.txt", body: "aaa"},
		{name: "sub/b.txt", body: "bbb"},
	})
	rec := startZipExtract(t, s, map[string]any{
		"vpath": "/lib1/arc.zip", "dest": "/lib1/out",
		"entries": []string{"a.txt", "nope.txt", "sub/missing.txt"},
	})
	if rec.Code != 400 {
		t.Fatalf("缺失条目应返回 400,得到 %d: %s", rec.Code, rec.Body.String())
	}
	body := rec.Body.String()
	if !strings.Contains(body, "nope.txt") || !strings.Contains(body, "sub/missing.txt") {
		t.Errorf("缺失项应被列出,body=%s", body)
	}
	if _, err := os.Stat(filepath.Join(outDir, "a.txt")); !os.IsNotExist(err) {
		t.Error("请求被拒绝时不应解压任何条目")
	}
}

// TestZipExtractSelectionProtectsUnsafeEntries 校验白名单条目的路径穿越 / 符号链接防护仍然生效。
func TestZipExtractSelectionProtectsUnsafeEntries(t *testing.T) {
	s, libDir := newZipTestServer(t)
	outDir := filepath.Join(libDir, "out")
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		t.Fatal(err)
	}
	writeSeedZip(t, filepath.Join(libDir, "arc.zip"), []zipSeed{
		{name: "a.txt", body: "aaa"},
		{name: "../evil.txt", body: "evil"},
		{name: "link", body: "target", mode: os.ModeSymlink | 0o777},
	})
	// 白名单里的路径穿越项应被拒绝,且不写到归档外
	rec := startZipExtract(t, s, map[string]any{
		"vpath": "/lib1/arc.zip", "dest": "/lib1/out", "entries": []string{"../evil.txt"},
	})
	if rec.Code != 400 {
		t.Fatalf("白名单路径穿越应返回 400,得到 %d: %s", rec.Code, rec.Body.String())
	}
	if _, err := os.Stat(filepath.Join(libDir, "evil.txt")); !os.IsNotExist(err) {
		t.Error("越权条目不得写到目标目录之外")
	}
	// 只选符号链接:没有可安全解压的条目 -> 400,且不创建链接
	rec = startZipExtract(t, s, map[string]any{
		"vpath": "/lib1/arc.zip", "dest": "/lib1/out", "entries": []string{"link"},
	})
	if rec.Code != 400 {
		t.Fatalf("只选符号链接应返回 400,得到 %d: %s", rec.Code, rec.Body.String())
	}
	if _, err := os.Stat(filepath.Join(outDir, "link")); !os.IsNotExist(err) {
		t.Error("符号链接不应被创建")
	}
}

// TestZipExtractSelectionOnlySelectedFiles 校验白名单解压只产生选中文件及其父目录。
func TestZipExtractSelectionOnlySelectedFiles(t *testing.T) {
	s, libDir := newZipTestServer(t)
	outDir := filepath.Join(libDir, "out")
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		t.Fatal(err)
	}
	writeSeedZip(t, filepath.Join(libDir, "arc.zip"), []zipSeed{
		{name: "keep.txt", body: "keep"},
		{name: "drop.txt", body: "drop"},
		{name: "sub/keep2.txt", body: "keep2"},
	})
	rec := startZipExtract(t, s, map[string]any{
		"vpath": "/lib1/arc.zip", "dest": "/lib1/out",
		"entries": []string{"keep.txt", "sub/keep2.txt"},
	})
	if rec.Code != 200 {
		t.Fatalf("启动失败 %d: %s", rec.Code, rec.Body.String())
	}
	var start map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &start)
	st := waitZipJob(t, s, start["id"].(string))
	if st.State != "done" {
		t.Fatalf("任务状态=%s err=%s", st.State, st.Error)
	}
	if _, err := os.Stat(filepath.Join(outDir, "keep.txt")); err != nil {
		t.Errorf("keep.txt 应被解压: %v", err)
	}
	if _, err := os.Stat(filepath.Join(outDir, "sub", "keep2.txt")); err != nil {
		t.Errorf("sub/keep2.txt 应被解压(含父目录): %v", err)
	}
	if _, err := os.Stat(filepath.Join(outDir, "drop.txt")); !os.IsNotExist(err) {
		t.Error("未选中的 drop.txt 不应被解压")
	}
}
