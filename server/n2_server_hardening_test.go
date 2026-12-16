package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// hardeningPost 绕过鉴权路由直接调用 handler,专测 handler 自身的状态码与副作用。
func hardeningPost(t *testing.T, fn http.HandlerFunc, target string, body any) *httptest.ResponseRecorder {
	t.Helper()
	var raw []byte
	if body != nil {
		var err error
		raw, err = json.Marshal(body)
		if err != nil {
			t.Fatalf("marshal body: %v", err)
		}
	}
	req := httptest.NewRequest(http.MethodPost, target, bytes.NewReader(raw))
	req.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	fn(rec, req)
	return rec
}

// hardeningAssertCfgMuReleased 请求返回后 2 秒内必须能拿到 cfgMu 写锁。
// 拿不到说明该错误分支 return 前漏了 Unlock,会把全站配置管理永久锁死。
func hardeningAssertCfgMuReleased(t *testing.T, s *Server) {
	t.Helper()
	done := make(chan struct{})
	go func() {
		s.cfgMu.Lock()
		s.cfgMu.Unlock()
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("cfgMu 在错误响应返回后仍被占用:错误分支疑似漏掉 Unlock")
	}
}

// A. handleLibUpdate 的每条错误分支都必须释放 cfgMu。
// filepath.Abs 出错分支在本机难以构造,跳过;其余分支逐一验证。
func TestLibUpdateErrorReleasesCfgMu(t *testing.T) {
	makeServer := func(t *testing.T, libs ...Library) *Server {
		t.Helper()
		// index 留 nil(错误分支不会走到 RescanLib),DataDir 用临时目录。
		return &Server{cfg: &Config{DataDir: t.TempDir(), Libraries: libs}}
	}
	rootA := t.TempDir()
	rootB := t.TempDir()

	t.Run("path_missing_or_not_dir_400", func(t *testing.T) {
		s := makeServer(t, Library{ID: "lib1", Name: "库A", Path: rootA, Enabled: true})
		missing := filepath.Join(rootA, "definitely-missing-dir")
		rec := hardeningPost(t, s.handleLibUpdate, "/api/libs/update",
			map[string]any{"id": "lib1", "path": missing})
		if rec.Code != http.StatusBadRequest {
			t.Fatalf("期望 400,得到 %d body=%s", rec.Code, rec.Body.String())
		}
		hardeningAssertCfgMuReleased(t, s)
	})

	t.Run("duplicate_path_409", func(t *testing.T) {
		s := makeServer(t,
			Library{ID: "lib1", Name: "库A", Path: rootA, Enabled: true},
			Library{ID: "lib2", Name: "库B", Path: rootB, Enabled: true},
		)
		rec := hardeningPost(t, s.handleLibUpdate, "/api/libs/update",
			map[string]any{"id": "lib1", "path": rootB})
		if rec.Code != http.StatusConflict {
			t.Fatalf("期望 409,得到 %d body=%s", rec.Code, rec.Body.String())
		}
		hardeningAssertCfgMuReleased(t, s)
	})

	t.Run("missing_library_404", func(t *testing.T) {
		s := makeServer(t, Library{ID: "lib1", Name: "库A", Path: rootA, Enabled: true})
		rec := hardeningPost(t, s.handleLibUpdate, "/api/libs/update",
			map[string]any{"id": "no-such-lib", "path": rootA})
		if rec.Code != http.StatusNotFound {
			t.Fatalf("期望 404,得到 %d body=%s", rec.Code, rec.Body.String())
		}
		hardeningAssertCfgMuReleased(t, s)
	})
}

// B. 三个写接口对排除目录必须 403,且磁盘上没有任何副作用;正常目录不受影响。
func TestWriteHandlersRejectExcludedPath(t *testing.T) {
	root := t.TempDir()
	excludedDir := filepath.Join(root, "secret")
	normalDir := filepath.Join(root, "normal")
	for _, d := range []string{excludedDir, normalDir} {
		if err := os.MkdirAll(d, 0o755); err != nil {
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

	assertStatus := func(t *testing.T, rec *httptest.ResponseRecorder, want int) {
		t.Helper()
		if rec.Code != want {
			t.Fatalf("期望 %d,得到 %d body=%s", want, rec.Code, rec.Body.String())
		}
	}
	assertExists := func(t *testing.T, p string, want bool) {
		t.Helper()
		_, err := os.Stat(p)
		if want && err != nil {
			t.Fatalf("期望存在 %s: %v", p, err)
		}
		if !want && !os.IsNotExist(err) {
			t.Fatalf("期望不存在 %s,实际 err=%v", p, err)
		}
	}

	t.Run("mkdir", func(t *testing.T) {
		exTarget := filepath.Join(excludedDir, "newdir")
		rec := hardeningPost(t, s.handleMkdir, "/api/mkdir",
			map[string]any{"vpath": "/lib1/secret/newdir"})
		assertStatus(t, rec, http.StatusForbidden)
		assertExists(t, exTarget, false) // 拦截必须发生在 MkdirAll 之前

		okTarget := filepath.Join(normalDir, "newdir")
		rec = hardeningPost(t, s.handleMkdir, "/api/mkdir",
			map[string]any{"vpath": "/lib1/normal/newdir"})
		assertStatus(t, rec, http.StatusOK)
		assertExists(t, okTarget, true)
	})

	t.Run("rename", func(t *testing.T) {
		exSrc := filepath.Join(excludedDir, "old.txt")
		exDst := filepath.Join(excludedDir, "renamed.txt")
		if err := os.WriteFile(exSrc, []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
		rec := hardeningPost(t, s.handleRename, "/api/rename",
			map[string]any{"vpath": "/lib1/secret/old.txt", "newName": "renamed.txt"})
		assertStatus(t, rec, http.StatusForbidden)
		assertExists(t, exSrc, true)
		assertExists(t, exDst, false) // 既没改名,也没生成新文件

		okSrc := filepath.Join(normalDir, "old.txt")
		okDst := filepath.Join(normalDir, "renamed.txt")
		if err := os.WriteFile(okSrc, []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
		rec = hardeningPost(t, s.handleRename, "/api/rename",
			map[string]any{"vpath": "/lib1/normal/old.txt", "newName": "renamed.txt"})
		assertStatus(t, rec, http.StatusOK)
		assertExists(t, okSrc, false)
		assertExists(t, okDst, true)
	})

	t.Run("delete", func(t *testing.T) {
		exSrc := filepath.Join(excludedDir, "gone.txt")
		if err := os.WriteFile(exSrc, []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
		rec := hardeningPost(t, s.handleDelete, "/api/delete",
			map[string]any{"vpath": "/lib1/secret/gone.txt"})
		assertStatus(t, rec, http.StatusForbidden)
		assertExists(t, exSrc, true) // 没有被移入回收站,也没有被彻底删除

		okSrc := filepath.Join(normalDir, "gone.txt")
		if err := os.WriteFile(okSrc, []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
		rec = hardeningPost(t, s.handleDelete, "/api/delete",
			map[string]any{"vpath": "/lib1/normal/gone.txt"})
		assertStatus(t, rec, http.StatusOK)
		assertExists(t, okSrc, false)
	})
}

// C. VPath 附件事后被移动进排除 / 回收站 / 保险箱,缩略图取绝对路径时必须复核三守卫。
func TestSpaceThumbAttachmentGuardsAfterMove(t *testing.T) {
	root := t.TempDir()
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
	sp := s.spaceStore()

	const attID = "fa-vpath-guard"
	const baseVP = "/lib1/photo.png"
	normalAbs := filepath.Join(root, "photo.png")
	if err := os.WriteFile(normalAbs, []byte("png"), 0o644); err != nil {
		t.Fatal(err)
	}
	// 模拟分享瞬间:写一条带 vpath 的附件(seedThumbAttachment 写死 vpath='',这里自己 INSERT)。
	if _, err := sp.db.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, vpath, created)
		VALUES(?, ?, 0, ?, ?, ?, '', ?, ?)`, attID, "id:u1", "photo.png", 3, "image/png", baseVP, time.Now().Unix()); err != nil {
		t.Fatal(err)
	}
	att, err := sp.attachmentByID(attID)
	if err != nil {
		t.Fatal(err)
	}
	if att.VPath != baseVP {
		t.Fatalf("附件 vpath = %q,期望 %q", att.VPath, baseVP)
	}
	got, err := s.spaceAttachmentAbsPath(sp, att)
	if err != nil || got != filepath.Clean(normalAbs) {
		t.Fatalf("基准 vpath 应解析为 %s 且无错: got=%q err=%v", normalAbs, got, err)
	}

	// 事后移动:同一附件 id 的 vpath 改指向受限目录,每次都必须被守卫拒绝。
	cases := []struct {
		name string
		rel  string
	}{
		{"excluded", "secret/photo.png"},
		{"trash", ".linNasTrash/photo.png"},
		{"vault", ".linNasVault/photo.png"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			abs := filepath.Join(root, filepath.FromSlash(tc.rel))
			if err := os.MkdirAll(filepath.Dir(abs), 0o755); err != nil {
				t.Fatal(err)
			}
			if err := os.WriteFile(abs, []byte("png"), 0o644); err != nil {
				t.Fatal(err)
			}
			vp := "/lib1/" + tc.rel
			if _, err := sp.db.Exec(`UPDATE space_attachments SET vpath=? WHERE id=?`, vp, attID); err != nil {
				t.Fatal(err)
			}
			moved, err := sp.attachmentByID(attID)
			if err != nil {
				t.Fatal(err)
			}
			// 前置证明:Resolve 本身不拦(修复前 spaceAttachmentAbsPath 会直接返回该 abs)。
			if _, _, rerr := s.cfg.Resolve(vp); rerr != nil {
				t.Fatalf("前置条件失败:Resolve(%q) 应成功, err=%v", vp, rerr)
			}
			got, err := s.spaceAttachmentAbsPath(sp, moved)
			if err == nil {
				t.Fatalf("事后移动到 %s 后应被守卫拒绝,却返回 abs=%q", tc.rel, got)
			}
		})
	}
}

// D. 附件「另存到」普通库目录时,排除目录必须 403 且磁盘无副作用;正常目录仍可保存。
func TestSpaceAttachmentSaveRejectsExcludedDir(t *testing.T) {
	root := t.TempDir()
	excludedDir := filepath.Join(root, "secret")
	normalDir := filepath.Join(root, "normal")
	for _, d := range []string{excludedDir, normalDir} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			t.Fatal(err)
		}
	}
	s := newConvTestServer(t)
	s.cfg.Libraries = []Library{{
		ID: "lib1", Name: "测试库", Path: root, Enabled: true,
		Exclude: []string{"secret"},
	}}
	alice := convSession(t, s, "alice")
	const attID = "fa-save-guard"
	seedThumbAttachment(t, s, convKey(t, s, "alice"), attID, "note.txt", "text/plain", []byte("hello-attachment"))

	// 排除目录:必须 403,且目录里不应落盘任何文件。
	rec := convDo(t, alice, http.MethodPost, "/api/space/attachments/save",
		map[string]any{"id": attID, "vpath": "/lib1/secret"}, "", s.handleSpaceAttachmentSave)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("排除目录应 403,得到 %d body=%s", rec.Code, rec.Body.String())
	}
	if ents, err := os.ReadDir(excludedDir); err != nil {
		t.Fatal(err)
	} else if len(ents) != 0 {
		t.Fatalf("排除目录不应落盘任何文件,实际=%v", ents)
	}

	// 正常目录:应成功,且附件内容确实落盘。
	rec = convDo(t, alice, http.MethodPost, "/api/space/attachments/save",
		map[string]any{"id": attID, "vpath": "/lib1/normal"}, "", s.handleSpaceAttachmentSave)
	if rec.Code != http.StatusOK {
		t.Fatalf("正常目录应 200,得到 %d body=%s", rec.Code, rec.Body.String())
	}
	ents, err := os.ReadDir(normalDir)
	if err != nil {
		t.Fatal(err)
	}
	found := false
	for _, e := range ents {
		if !strings.HasPrefix(e.Name(), "note") {
			continue
		}
		found = true
		data, rerr := os.ReadFile(filepath.Join(normalDir, e.Name()))
		if rerr != nil || string(data) != "hello-attachment" {
			t.Fatalf("落盘内容不符: %q err=%v", data, rerr)
		}
	}
	if !found {
		t.Fatalf("正常目录未找到附件文件,目录内容=%v", ents)
	}
}
