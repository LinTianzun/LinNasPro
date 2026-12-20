package main

// P1-1 回归：写路径必须与读路径一样拦住回收站目录（.linNasTrash 及其子路径）。
// 改前 handleMkdir / handleRename / fsOp(move,copy) / handleSpaceAttachmentSave /
// handleInboxArchive / handleVaultImport / handleVaultExport 都只校验了保险箱、排除目录、
// 只读，漏了 inTrash：普通 user 能重命名 .linNasTrash/.meta 让回收站恢复失效，或把文件搬进/搬出回收站。
// 改后统一走 resolveWritable，这里做 handler 级 + 源码护栏两层断言。

import (
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func newWritableGuardServer(t *testing.T) (*Server, string) {
	t.Helper()
	root := t.TempDir()
	for _, rel := range []string{
		".linNasTrash/.meta/old.json",
		".linNasTrash/old.txt",
		"normal/a.txt",
		"normal/b.txt",
		"secret/s.txt",
	} {
		p := filepath.Join(root, filepath.FromSlash(rel))
		if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(p, []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	s := NewServer(&Config{
		DataDir: t.TempDir(),
		Libraries: []Library{{
			ID: "lib1", Name: "测试库", Path: root, Enabled: true,
			Exclude: []string{"secret"},
		}},
	})
	t.Cleanup(func() {
		s.uploads.closeAll()
		if s.space != nil {
			_ = s.space.Close()
		}
	})
	return s, root
}

func writableExists(t *testing.T, p string) bool {
	t.Helper()
	_, err := os.Stat(p)
	return err == nil
}

func writablePost(t *testing.T, fn http.HandlerFunc, target string, body any) *httptest.ResponseRecorder {
	t.Helper()
	return hardeningPost(t, fn, target, body)
}

func TestResolveWritableGuards(t *testing.T) {
	s, _ := newWritableGuardServer(t)
	if _, _, status, msg := s.resolveWritable("/lib1/normal"); status != 0 {
		t.Fatalf("正常目录应通过, got status=%d msg=%q", status, msg)
	}
	denied := map[string]int{
		"/lib1/.linNasTrash":       http.StatusForbidden,
		"/lib1/.linNasTrash/.meta": http.StatusForbidden,
		"/lib1/secret":             http.StatusForbidden,
		"/lib9/nope":               http.StatusBadRequest,
	}
	for vp, want := range denied {
		if _, _, status, _ := s.resolveWritable(vp); status != want {
			t.Errorf("resolveWritable(%q) status=%d, want %d", vp, status, want)
		}
	}
}

func TestWriteHandlersRejectTrashMkdirRename(t *testing.T) {
	s, root := newWritableGuardServer(t)

	// mkdir：回收站目录本身与其中子目录都必须 403，且不落盘。
	for _, vp := range []string{"/lib1/.linNasTrash", "/lib1/.linNasTrash/newdir", "/lib1/.linNasTrash/.meta/sub"} {
		rec := writablePost(t, s.handleMkdir, "/api/mkdir", map[string]any{"vpath": vp})
		if rec.Code != http.StatusForbidden {
			t.Fatalf("mkdir %s => %d, want 403 (body=%s)", vp, rec.Code, rec.Body.String())
		}
	}
	if writableExists(t, filepath.Join(root, ".linNasTrash", "newdir")) {
		t.Fatal("回收站里不应被创建 newdir")
	}

	// rename：.meta / 回收站内文件 / 回收站目录本身都必须 403，磁盘无变化。
	renames := []struct{ vp, newName string }{
		{"/lib1/.linNasTrash/.meta", "meta2"},
		{"/lib1/.linNasTrash/old.txt", "renamed.txt"},
		{"/lib1/.linNasTrash", "trash2"},
	}
	for _, c := range renames {
		rec := writablePost(t, s.handleRename, "/api/rename", map[string]any{"vpath": c.vp, "newName": c.newName})
		if rec.Code != http.StatusForbidden {
			t.Fatalf("rename %s => %d, want 403 (body=%s)", c.vp, rec.Code, rec.Body.String())
		}
	}
	for _, rel := range []string{".linNasTrash/.meta", ".linNasTrash/old.txt", ".linNasTrash"} {
		if !writableExists(t, filepath.Join(root, filepath.FromSlash(rel))) {
			t.Fatalf("回收站路径 %s 不应被改名", rel)
		}
	}

	// 正常目录不受影响。
	rec := writablePost(t, s.handleMkdir, "/api/mkdir", map[string]any{"vpath": "/lib1/normal/newdir"})
	if rec.Code != http.StatusOK {
		t.Fatalf("正常 mkdir => %d, want 200 (body=%s)", rec.Code, rec.Body.String())
	}
	rec = writablePost(t, s.handleRename, "/api/rename", map[string]any{"vpath": "/lib1/normal/b.txt", "newName": "c.txt"})
	if rec.Code != http.StatusOK {
		t.Fatalf("正常 rename => %d, want 200 (body=%s)", rec.Code, rec.Body.String())
	}
}

func TestWriteHandlersRejectTrashMoveCopy(t *testing.T) {
	s, root := newWritableGuardServer(t)

	// 目标为回收站：整次请求拒绝，源文件原地不动、回收站无新增。
	rec := writablePost(t, s.handleMove, "/api/move", map[string]any{
		"vpaths": []string{"/lib1/normal/a.txt"}, "dest": "/lib1/.linNasTrash",
	})
	if rec.Code != http.StatusForbidden {
		t.Fatalf("move 到回收站 => %d, want 403 (body=%s)", rec.Code, rec.Body.String())
	}
	if !writableExists(t, filepath.Join(root, "normal", "a.txt")) || writableExists(t, filepath.Join(root, ".linNasTrash", "a.txt")) {
		t.Fatal("move 到回收站被拒后源文件应原地不动、回收站不应出现 a.txt")
	}

	rec = writablePost(t, s.handleCopy, "/api/copy", map[string]any{
		"vpaths": []string{"/lib1/normal/a.txt"}, "dest": "/lib1/.linNasTrash",
	})
	if rec.Code != http.StatusForbidden {
		t.Fatalf("copy 到回收站 => %d, want 403 (body=%s)", rec.Code, rec.Body.String())
	}
	if writableExists(t, filepath.Join(root, ".linNasTrash", "a.txt")) {
		t.Fatal("copy 到回收站被拒后回收站不应出现副本")
	}

	// 源在回收站：逐项报错（HTTP 200 + ok:false），不能把文件搬出/拷出。
	rec = writablePost(t, s.handleMove, "/api/move", map[string]any{
		"vpaths": []string{"/lib1/.linNasTrash/old.txt"}, "dest": "/lib1/normal",
	})
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"ok":false`) {
		t.Fatalf("move 出回收站应逐项拒绝: code=%d body=%s", rec.Code, rec.Body.String())
	}
	if !writableExists(t, filepath.Join(root, ".linNasTrash", "old.txt")) || writableExists(t, filepath.Join(root, "normal", "old.txt")) {
		t.Fatal("回收站内的文件不应被 move 出去")
	}
	rec = writablePost(t, s.handleCopy, "/api/copy", map[string]any{
		"vpaths": []string{"/lib1/.linNasTrash/old.txt"}, "dest": "/lib1/normal",
	})
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"ok":false`) {
		t.Fatalf("copy 出回收站应逐项拒绝: code=%d body=%s", rec.Code, rec.Body.String())
	}
	if writableExists(t, filepath.Join(root, "normal", "old.txt")) {
		t.Fatal("回收站内的文件不应被 copy 出去")
	}

	// 正常目录之间 copy 仍可用；目标是排除目录时整体拒绝（403）。
	rec = writablePost(t, s.handleCopy, "/api/copy", map[string]any{
		"vpaths": []string{"/lib1/normal/a.txt"}, "dest": "/lib1/normal",
	})
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"ok":true`) {
		t.Fatalf("正常 copy 应成功: code=%d body=%s", rec.Code, rec.Body.String())
	}
	rec = writablePost(t, s.handleMove, "/api/move", map[string]any{
		"vpaths": []string{"/lib1/normal/a.txt"}, "dest": "/lib1/secret",
	})
	if rec.Code != http.StatusForbidden {
		t.Fatalf("move 到排除目录应拒绝: code=%d body=%s", rec.Code, rec.Body.String())
	}
}

func TestSpaceAttachmentSaveRejectsTrashDir(t *testing.T) {
	root := t.TempDir()
	for _, d := range []string{filepath.Join(root, ".linNasTrash"), filepath.Join(root, "normal")} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			t.Fatal(err)
		}
	}
	s := newConvTestServer(t)
	s.cfg.Libraries = []Library{{ID: "lib1", Name: "测试库", Path: root, Enabled: true}}
	alice := convSession(t, s, "alice")
	const attID = "fa-save-trash-guard"
	seedThumbAttachment(t, s, convKey(t, s, "alice"), attID, "note.txt", "text/plain", []byte("hello-attachment"))

	rec := convDo(t, alice, http.MethodPost, "/api/space/attachments/save",
		map[string]any{"id": attID, "vpath": "/lib1/.linNasTrash"}, "", s.handleSpaceAttachmentSave)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("另存到回收站目录应 403,得到 %d body=%s", rec.Code, rec.Body.String())
	}
	ents, err := os.ReadDir(filepath.Join(root, ".linNasTrash"))
	if err != nil {
		t.Fatal(err)
	}
	for _, e := range ents {
		if strings.HasPrefix(e.Name(), "note") {
			t.Fatalf("回收站目录不应落盘附件,实际=%v", ents)
		}
	}

	// 正常目录仍可保存。
	rec = convDo(t, alice, http.MethodPost, "/api/space/attachments/save",
		map[string]any{"id": attID, "vpath": "/lib1/normal"}, "", s.handleSpaceAttachmentSave)
	if rec.Code != http.StatusOK {
		t.Fatalf("正常目录另存应 200,得到 %d body=%s", rec.Code, rec.Body.String())
	}
}

// 源码护栏：写路径 handler 必须走 resolveWritable（禁止再退回手写 Resolve + 漏守卫的形态）。
func TestWriteHandlersUseResolveWritable(t *testing.T) {
	type target struct{ file, fn string }
	targets := []target{
		{"api.go", "handleMkdir"},
		{"api.go", "handleRename"},
		{"fsops.go", "fsOp"},
		{"space_attachments.go", "handleSpaceAttachmentSave"},
		{"inbox.go", "handleInboxArchive"},
		{"vault.go", "handleVaultImport"},
		{"vault.go", "handleVaultExport"},
	}
	for _, tg := range targets {
		raw, err := os.ReadFile(tg.file)
		if err != nil {
			t.Fatalf("读取 %s 失败: %v", tg.file, err)
		}
		body := writeGuardFuncBody(string(raw), tg.fn)
		if body == "" {
			t.Errorf("在 %s 中找不到函数 %s", tg.file, tg.fn)
			continue
		}
		if !strings.Contains(body, "resolveWritable(") {
			t.Errorf("%s:%s 未调用 resolveWritable，写路径可能漏掉回收站守卫", tg.file, tg.fn)
		}
	}
}

func writeGuardFuncBody(src, name string) string {
	marker := "func (s *Server) " + name + "("
	start := strings.Index(src, marker)
	if start < 0 {
		return ""
	}
	rest := src[start+len(marker):]
	if end := strings.Index(rest, "\nfunc "); end >= 0 {
		return rest[:end]
	}
	return rest
}
