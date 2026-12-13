package main

// 保险箱多根加固回归：删除/写入/导入去重/导出失败/并发增删库。
// 对应 2026-12-13 只读审计报告的 5 个 P0 项(A/B/C/D/J)。

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"sync"
	"testing"
)

// A: 任何一根(含二级根)都不能被 delete 整体删掉。
func TestVaultDeleteRejectsAnyRoot(t *testing.T) {
	s := newVaultTestServer(t)
	lib2Dir := filepath.Join(filepath.Dir(s.cfg.Libraries[0].Path), "library2")
	if err := os.MkdirAll(filepath.Join(lib2Dir, ".linNasVault"), 0o755); err != nil {
		t.Fatalf("mkdir lib2 vault: %v", err)
	}
	if err := os.WriteFile(filepath.Join(lib2Dir, ".linNasVault", "keep.bin"), []byte("keep"), 0o600); err != nil {
		t.Fatalf("write keep: %v", err)
	}
	s.cfg.Libraries = append(s.cfg.Libraries, Library{ID: "lib2", Name: "two", Path: lib2Dir, Enabled: true})
	mustSetupVault(t, s, "rootpass")
	tok := mustUnlockVault(t, s, "rootpass")

	for _, rel := range []string{"lib:lib2", "lib:lib2/.", "lib:lib2/"} {
		rec := callVaultHandler(t, s.handleVaultDelete, http.MethodPost, "/api/vault/delete?vt="+tok,
			map[string]any{"paths": []string{rel}})
		if rec.Code != http.StatusOK {
			t.Fatalf("delete %q status = %d; body: %s", rel, rec.Code, rec.Body.String())
		}
		var out struct {
			Count int `json:"count"`
		}
		if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
			t.Fatalf("decode: %v", err)
		}
		if out.Count != 0 {
			t.Fatalf("delete %q 删掉了 %d 项,应当全部拒绝", rel, out.Count)
		}
	}
	if _, err := os.Stat(filepath.Join(lib2Dir, ".linNasVault", "keep.bin")); err != nil {
		t.Fatalf("二级根内容被删除: %v", err)
	}
}

// B: 只读存储库的保险箱根不能建目录/上传/删除。
func TestVaultWriteRejectsReadOnlyRoot(t *testing.T) {
	s := newVaultTestServer(t)
	lib2Dir := filepath.Join(filepath.Dir(s.cfg.Libraries[0].Path), "ro")
	if err := os.MkdirAll(filepath.Join(lib2Dir, ".linNasVault"), 0o755); err != nil {
		t.Fatalf("mkdir: %v", err)
	}
	s.cfg.Libraries = append(s.cfg.Libraries, Library{ID: "lib2", Name: "ro", Path: lib2Dir, Enabled: true, ReadOnly: true})
	mustSetupVault(t, s, "ropass")
	tok := mustUnlockVault(t, s, "ropass")

	rec := callVaultHandler(t, s.handleVaultMkdir, http.MethodPost, "/api/vault/mkdir?vt="+tok,
		map[string]string{"path": "lib:lib2/newdir"})
	if rec.Code != http.StatusForbidden {
		t.Fatalf("只读根 mkdir status = %d, want 403; body: %s", rec.Code, rec.Body.String())
	}
	if _, err := os.Stat(filepath.Join(lib2Dir, ".linNasVault", "newdir")); err == nil {
		t.Fatal("只读根下不应真的创建目录")
	}
	// 删除同样被拒
	rec = callVaultHandler(t, s.handleVaultDelete, http.MethodPost, "/api/vault/delete?vt="+tok,
		map[string]any{"paths": []string{"lib:lib2/x"}})
	var out struct {
		Count int `json:"count"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if out.Count != 0 {
		t.Fatalf("只读根删除 count = %d, want 0", out.Count)
	}
}

// D: 导入去重要同名同大小;同名不同大小必须照常导入(不能静默丢文件)。
func TestVaultImportDedupeRequiresSameSize(t *testing.T) {
	s := newVaultTestServer(t)
	mustSetupVault(t, s, "duppass")
	tok := mustUnlockVault(t, s, "duppass")

	// 保险箱里已有 dup.txt(3 字节)。
	up := httptest.NewRequest(http.MethodPost, "/api/vault/upload?name=dup.txt&path=&vt="+tok, bytes.NewReader([]byte("abc")))
	w := httptest.NewRecorder()
	s.handleVaultUpload(w, up)
	if w.Code != http.StatusOK {
		t.Fatalf("upload status = %d; body: %s", w.Code, w.Body.String())
	}

	libPath := s.cfg.Libraries[0].Path
	writeLib := func(content string) {
		if err := os.WriteFile(filepath.Join(libPath, "dup.txt"), []byte(content), 0o644); err != nil {
			t.Fatalf("write lib dup: %v", err)
		}
	}
	// 同名但 7 字节 → 必须导入(count=1)
	writeLib("1234567")
	rec := callVaultHandler(t, s.handleVaultImport, http.MethodPost, "/api/vault/import?vt="+tok,
		map[string]any{"vpaths": []string{"lib1/dup.txt"}})
	var out struct {
		Count int `json:"count"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if out.Count != 1 {
		t.Fatalf("同名不同大小应导入,实际 count=%d; body=%s", out.Count, rec.Body.String())
	}
	// 再放一个同名同 7 字节 → 跳过(count=0,源文件仍在)
	writeLib("abcdefg")
	rec = callVaultHandler(t, s.handleVaultImport, http.MethodPost, "/api/vault/import?vt="+tok,
		map[string]any{"vpaths": []string{"lib1/dup.txt"}})
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if out.Count != 0 {
		t.Fatalf("同名同大小应跳过,实际 count=%d", out.Count)
	}
	if _, err := os.Stat(filepath.Join(libPath, "dup.txt")); err != nil {
		t.Fatalf("跳过时源文件不应被删除: %v", err)
	}
}

// C: 源库被移除后导出任务必须失败,不能记满进度假装成功。
func TestVaultExportFailsWhenLibGone(t *testing.T) {
	s := newVaultTestServer(t)
	s.vaultTasks = newVaultTaskManager(t.TempDir())
	task := &vaultTask{ID: "t-gone", Kind: "export", Dest: "lib1", TotalBytes: 5,
		Items: []vaultTaskItem{{Source: "lib:ghost/x", Name: "x", Size: 5}}}
	s.runVaultExportTask(task, testMasterKey(t))
	if task.State != vaultTaskFailed {
		t.Fatalf("state = %v, want failed", task.State)
	}
	if task.DoneBytes != 0 {
		t.Fatalf("DoneBytes = %d, 不可解析的源不应计入进度", task.DoneBytes)
	}
	if len(task.Errors) == 0 {
		t.Fatal("应记录错误")
	}
}

// J: 并发增删库与根解析不得数据竞争/panic。
func TestVaultRootsConcurrentWithLibraryChanges(t *testing.T) {
	s := newVaultTestServer(t)
	var wg sync.WaitGroup
	stop := make(chan struct{})
	wg.Add(1)
	go func() {
		defer wg.Done()
		for i := 0; i < 200; i++ {
			s.cfgMu.Lock()
			s.cfg.Libraries = []Library{{ID: "lib1", Name: "test", Path: s.cfg.Libraries[0].Path, Enabled: true}}
			s.cfg.Libraries = append(s.cfg.Libraries, Library{ID: "libX", Name: "x", Path: s.cfg.Libraries[0].Path, Enabled: i%2 == 0})
			s.cfgMu.Unlock()
		}
		close(stop)
	}()
	for i := 0; i < 4; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for {
				select {
				case <-stop:
					return
				default:
					_ = s.vaultRoots()
					_ = s.vaultDirsAll()
				}
			}
		}()
	}
	wg.Wait()
}

// TestVaultRootsOverview 校验「存储库总览」接口:未解锁 401;解锁后主根排第一,
// 用量按根内真实文件统计,且容量口径返回字节。
func TestVaultRootsOverview(t *testing.T) {
	s := newVaultTestServer(t)
	if rec := callVaultHandler(t, s.handleVaultRoots, http.MethodGet, "/api/vault/roots", nil); rec.Code != http.StatusUnauthorized {
		t.Fatalf("locked roots status = %d, want 401", rec.Code)
	}
	mustSetupVault(t, s, "pw1234")
	tok := mustUnlockVault(t, s, "pw1234")

	root := s.vaultRoots()[0]
	if err := os.MkdirAll(root.Dir, 0o755); err != nil {
		t.Fatalf("mkdir root: %v", err)
	}
	payload := bytes.Repeat([]byte("x"), 4096)
	if err := os.WriteFile(filepath.Join(root.Dir, "a.bin"), payload, 0o600); err != nil {
		t.Fatalf("write file: %v", err)
	}

	rec := callVaultHandler(t, s.handleVaultRoots, http.MethodGet, "/api/vault/roots?vt="+tok, nil)
	if rec.Code != http.StatusOK {
		t.Fatalf("roots status = %d, body: %s", rec.Code, rec.Body.String())
	}
	var resp struct {
		Roots []struct {
			ID         string `json:"id"`
			Name       string `json:"name"`
			LibID      string `json:"libId"`
			UsedBytes  int64  `json:"usedBytes"`
			TotalBytes int64  `json:"totalBytes"`
			FreeBytes  int64  `json:"freeBytes"`
			Files      int64  `json:"files"`
			Available  bool   `json:"available"`
		} `json:"roots"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode roots: %v", err)
	}
	if len(resp.Roots) == 0 {
		t.Fatal("roots empty")
	}
	if first := resp.Roots[0]; first.ID != "" {
		t.Fatalf("primary root should be first, got id=%q", first.ID)
	}
	first := resp.Roots[0]
	if first.UsedBytes < int64(len(payload)) {
		t.Fatalf("usedBytes = %d, want >= %d", first.UsedBytes, len(payload))
	}
	if first.Files < 1 {
		t.Fatalf("files = %d, want >= 1", first.Files)
	}
	if !first.Available {
		t.Fatal("primary root should be available")
	}
	if first.TotalBytes <= 0 {
		t.Fatalf("totalBytes = %d, want > 0", first.TotalBytes)
	}
}
