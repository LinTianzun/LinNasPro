package main

import (
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// TestZipJobManagerTargetsDoNotCollide 校验两个任务同时往同一目录解压同名文件时,
// 产物名不会撞在一起:后来者会自动挑下一个名字("a (1).txt"),
// 不会出现「后写的那份把先写好的覆盖掉」。
func TestZipJobManagerTargetsDoNotCollide(t *testing.T) {
	mgr := newZipJobManager()
	parent := t.TempDir()

	first, ok := mgr.claimTarget(parent, "a.txt", "job1", "rename")
	if !ok {
		t.Fatal("第一个任务应拿到产物名")
	}
	second, ok := mgr.claimTarget(parent, "a.txt", "job2", "rename")
	if !ok {
		t.Fatal("第二个任务应拿到产物名")
	}
	if first == second {
		t.Fatalf("两个任务算出了同一个产物名 %q", first)
	}
	if first != "a.txt" {
		t.Errorf("第一个任务应保留原名,得到 %q", first)
	}
	if !strings.HasPrefix(second, "a (") {
		t.Errorf("第二个任务应自动改名,得到 %q", second)
	}

	// 跳过模式:名字被人占了就跳过,不跟人抢。
	mgr2 := newZipJobManager()
	if _, ok := mgr2.claimTarget(parent, "a.txt", "job1", "skip"); !ok {
		t.Fatal("跳过模式下第一个任务应拿到产物名")
	}
	if _, ok := mgr2.claimTarget(parent, "a.txt", "job2", "skip"); ok {
		t.Error("跳过模式下第二个任务应放弃该名字")
	}
}

// TestZipJobManagerPartsDoNotCollide 校验两个任务不会写到同一个临时文件。
func TestZipJobManagerPartsDoNotCollide(t *testing.T) {
	mgr := newZipJobManager()
	base := filepath.Join(t.TempDir(), "a.txt.part")
	p1 := mgr.claimPart(base, "job1")
	p2 := mgr.claimPart(base, "job2")
	if p1 == p2 {
		t.Fatalf("两个任务占到了同一个临时文件 %q", p1)
	}
	if mgr.partOwner(p1) != "job1" {
		t.Errorf("临时文件 %q 的主人应是 job1,得到 %q", p1, mgr.partOwner(p1))
	}
	if mgr.partOwner(p2) != "job2" {
		t.Errorf("临时文件 %q 的主人应是 job2,得到 %q", p2, mgr.partOwner(p2))
	}
	mgr.releasePart(p1)
	if mgr.partOwner(p1) != "" {
		t.Errorf("释放后临时文件 %q 应无主", p1)
	}
}

// TestZipJobManagerDestUseTracksSharedDirs 校验目录占用登记:
// 第二个任务登记同一目录时必须知道「这个目录不止我一个人在用」。
func TestZipJobManagerDestUseTracksSharedDirs(t *testing.T) {
	mgr := newZipJobManager()
	dir := filepath.Join(t.TempDir(), "out")
	if !mgr.registerDestUse(dir, "job1") {
		t.Error("第一个任务登记目录时应返回「独占」")
	}
	if mgr.registerDestUse(dir, "job2") {
		t.Error("第二个任务登记同一目录时应返回「共用」")
	}
	if !mgr.otherDestUsers(dir, "job1") {
		t.Error("job1 应看到还有 job2 在用这个目录")
	}
	if !mgr.otherDestUsers(dir, "job2") {
		t.Error("job2 应看到 job1 还在用这个目录")
	}
	mgr.releaseDestUse(dir, "job2")
	if mgr.otherDestUsers(dir, "job1") {
		t.Error("job2 释放后目录应只剩 job1 在用")
	}
}

// TestZipExtractConcurrentSameDestKeepsBothFiles 校验两个解压任务并发写同一目录时,
// 两份产物都在、内容都完整(修复前:一个任务的失败清理会把另一个任务正在写的
// 临时文件或已产出的文件一起删掉)。
func TestZipExtractConcurrentSameDestKeepsBothFiles(t *testing.T) {
	s, libDir := newZipTestServer(t)
	body := strings.Repeat("payload-", 200)
	writeSeedZip(t, filepath.Join(libDir, "arc.zip"), []zipSeed{{name: "a.txt", body: body}})

	dest := filepath.Join(libDir, "out")
	if err := os.MkdirAll(dest, 0o755); err != nil {
		t.Fatal(err)
	}

	ids := make([]string, 0, 2)
	for i := 0; i < 2; i++ {
		rec := startZipExtract(t, s, map[string]any{"vpath": "/lib1/arc.zip", "dest": "/lib1/out"})
		if rec.Code != http.StatusOK {
			t.Fatalf("启动失败 %d: %s", rec.Code, rec.Body.String())
		}
		var start map[string]any
		if err := json.Unmarshal(rec.Body.Bytes(), &start); err != nil {
			t.Fatal(err)
		}
		id, _ := start["id"].(string)
		if id == "" {
			t.Fatal("响应里缺少任务 ID")
		}
		ids = append(ids, id)
	}

	for _, id := range ids {
		if st := waitZipJob(t, s, id); st.State != "done" {
			t.Fatalf("任务 %s 状态 = %s (%s)", id, st.State, st.Error)
		}
	}

	entries, err := os.ReadDir(dest)
	if err != nil {
		t.Fatal(err)
	}
	var files []string
	for _, e := range entries {
		if !e.IsDir() {
			files = append(files, e.Name())
		}
	}
	if len(files) != 2 {
		t.Fatalf("并发解压应产出 2 个文件,得到 %d 个: %v", len(files), files)
	}
	for _, name := range files {
		data, err := os.ReadFile(filepath.Join(dest, name))
		if err != nil {
			t.Fatalf("读取产物 %s 失败: %v", name, err)
		}
		if string(data) != body {
			t.Errorf("产物 %s 内容不完整(长度 %d,期望 %d)", name, len(data), len(body))
		}
	}
}

// TestZipExtractRetryKeepsOtherTaskPart 校验失败任务重试前的残留清理,
// 不得删掉别的任务正在写的临时文件。
func TestZipExtractRetryKeepsOtherTaskPart(t *testing.T) {
	s, libDir := newZipTestServer(t)
	dest := filepath.Join(libDir, "out")
	if err := os.MkdirAll(dest, 0o755); err != nil {
		t.Fatal(err)
	}
	part := filepath.Join(dest, "a.txt.part")
	if err := os.WriteFile(part, []byte("in-flight"), 0o644); err != nil {
		t.Fatal(err)
	}

	mgr := s.zipJobsMgr()
	// 别的任务正在写这个临时文件。
	mgr.registerPart(part, "other-job")
	defer mgr.releasePart(part)

	s.cleanupExtractResidue(dest, false, "self-job")
	if _, err := os.Stat(part); err != nil {
		t.Fatalf("重试清理不得删掉别的任务在途的临时文件: %v", err)
	}
}
