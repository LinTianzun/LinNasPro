package main

import (
	"os"
	"path/filepath"
	"testing"
)

// probeVaultDirs 并发探测多个候选目录,结果必须与入参顺序一一对应——
// 调用方用下标把结果映射回候选目录,顺序错位就会把保险箱切到错误的路径。
func TestProbeVaultDirsKeepsOrder(t *testing.T) {
	root := t.TempDir()

	mk := func(name string, files int) string {
		dir := filepath.Join(root, name)
		if err := os.MkdirAll(dir, 0o755); err != nil {
			t.Fatal(err)
		}
		for i := 0; i < files; i++ {
			p := filepath.Join(dir, name+"-"+itoa(i)+vaultExt)
			if err := os.WriteFile(p, []byte("0123456789"), 0o600); err != nil {
				t.Fatal(err)
			}
		}
		return dir
	}

	a := mk("a", 1) // 1 个容器 × 10 字节
	b := mk("b", 3) // 3 个容器 × 10 字节
	missing := filepath.Join(root, "nope")

	dirs := []string{a, b, missing}
	got := probeVaultDirs(dirs)
	if len(got) != len(dirs) {
		t.Fatalf("返回 %d 项, want %d", len(got), len(dirs))
	}
	if got[0].files != 1 || got[0].containers != 1 || got[0].bytes != 10 {
		t.Fatalf("a = %+v", got[0])
	}
	if got[1].files != 3 || got[1].containers != 3 || got[1].bytes != 30 {
		t.Fatalf("b = %+v", got[1])
	}
	if got[2].files != 0 || got[2].containers != 0 || got[2].bytes != 0 {
		t.Fatalf("不存在的目录应全 0, 得到 %+v", got[2])
	}
}

// 空输入不应 panic,也不应起 goroutine。
func TestProbeVaultDirsEmpty(t *testing.T) {
	if got := probeVaultDirs(nil); len(got) != 0 {
		t.Fatalf("空输入返回 %d 项", len(got))
	}
}

// .part / .tmp 是上传/加密过程中的临时文件,不该计入数据量。
func TestProbeVaultDirsSkipsTempFiles(t *testing.T) {
	dir := t.TempDir()
	for _, name := range []string{"a" + vaultExt, "b" + vaultExt + ".part", "c" + vaultExt + ".tmp"} {
		if err := os.WriteFile(filepath.Join(dir, name), []byte("0123456789"), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	got := probeVaultDirs([]string{dir})
	if got[0].files != 1 || got[0].containers != 1 || got[0].bytes != 10 {
		t.Fatalf("临时文件应被忽略, 得到 %+v", got[0])
	}
}
