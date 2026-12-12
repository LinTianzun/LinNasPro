package main

import (
	"os"
	"path/filepath"
	"testing"
)

// TestVaultTaskPauseResumeState 覆盖导入任务的暂停/继续状态机:
// running → paused(条目边界暂停,已完成条目保持完成、未完成条目保持未完成)→ pending(继续)。
func TestVaultTaskPauseResumeState(t *testing.T) {
	m := newVaultTaskManager(t.TempDir())

	id := "vt_test_pause"
	task := &vaultTask{
		ID:    id,
		Kind:  "import",
		Dest:  "inbox",
		State: vaultTaskRunning,
		Items: []vaultTaskItem{
			{Source: "/lib1/a", Name: "a"},
			{Source: "/lib1/b", Name: "b"},
			{Source: "/lib1/c", Name: "c"},
		},
	}
	m.add(task)

	// 模拟已完成第 1 项
	m.itemDone(task, 0)
	if !task.Items[0].Done {
		t.Fatal("itemDone 后第 1 项应为完成")
	}

	if !m.pause(id) {
		t.Fatal("pause 应成功")
	}
	if task.State != vaultTaskPaused {
		t.Fatalf("暂停后状态应为 paused,实际 %s", task.State)
	}
	// 暂停时条目进度保持:第 1 项完成,其余未完成
	if !task.Items[0].Done || task.Items[1].Done {
		t.Fatal("暂停后条目完成状态应保持不变")
	}

	if !m.resume(id) {
		t.Fatal("resume 应成功")
	}
	if task.State != vaultTaskPending {
		t.Fatalf("继续后状态应为 pending,实际 %s", task.State)
	}

	// 继续/暂停不存在的任务应失败
	if m.resume("vt_missing") {
		t.Fatal("继续不存在的任务应失败")
	}
	if m.pause("vt_missing") {
		t.Fatal("暂停不存在的任务应失败")
	}
}

// TestVaultExistingMapScansWholeVault 验证导入查重是全局的:
// 同一显示名存在于不同子目录时,map 里仍只有一条(导入到任意目录都会被跳过),
// 而不是只扫目标目录导致跨目录重复。
func TestVaultExistingMapScansWholeVault(t *testing.T) {
	dir := t.TempDir()
	sub := filepath.Join(dir, "sub")
	if err := os.MkdirAll(sub, 0o755); err != nil {
		t.Fatal(err)
	}
	// 两个「旧格式」容器:磁盘名即显示名(.lvault 后缀会被 vaultDisplayName 去掉)。
	for _, p := range []string{filepath.Join(dir, "same.lvault"), filepath.Join(sub, "same.lvault")} {
		if err := os.WriteFile(p, make([]byte, 100), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	s := &Server{cfg: &Config{VaultDir: dir}}
	mk := make([]byte, 32)
	got := s.vaultExistingMap(filepath.Join(dir, "dest"), mk)
	if len(got) != 1 {
		t.Fatalf("全局查重应收集到 1 个显示名(同名去重),实际 %d: %v", len(got), got)
	}
	if sizes := got["same.lvault"]; len(sizes) != 2 || sizes[0] != 100 {
		t.Fatalf("显示名 same.lvault 应收集到两个 100 字节条目,实际 %v", sizes)
	}
	// 不同名字的文件应各自收集
	if err := os.WriteFile(filepath.Join(dir, "other.lvault"), make([]byte, 50), 0o600); err != nil {
		t.Fatal(err)
	}
	got = s.vaultExistingMap(filepath.Join(dir, "dest"), mk)
	if len(got) != 2 {
		t.Fatalf("应收集到 2 个显示名,实际 %d: %v", len(got), got)
	}
}

// TestVaultTaskPersistAcrossRestart 验证任务落盘后重建 manager 可恢复:
// 模拟服务端重启——新 manager 从持久化文件读回任务,状态与条目进度保持。
func TestVaultTaskPersistAcrossRestart(t *testing.T) {
	dataDir := t.TempDir()
	m := newVaultTaskManager(dataDir)

	id := "vt_test_reload"
	m.add(&vaultTask{
		ID:    id,
		Kind:  "import",
		Dest:  "d",
		State: vaultTaskPending,
		Items: []vaultTaskItem{{Source: "/lib1/a", Name: "a"}},
	})
	// get() 返回深拷贝,itemDone 需真实任务指针——用 claimNext 拿。
	if t := m.claimNext(); t != nil && t.ID == id {
		m.itemDone(t, 0)
	}

	// 重建 manager(模拟重启)
	m2 := newVaultTaskManager(dataDir)
	task := m2.get(id)
	if task == nil {
		t.Fatal("重启后任务应仍在")
	}
	if task.State != vaultTaskPending {
		t.Fatalf("重启后状态应保持 pending,实际 %s", task.State)
	}
	if !task.Items[0].Done {
		t.Fatal("重启后已完成条目应保持完成")
	}
}
