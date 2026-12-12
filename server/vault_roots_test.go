package main

import (
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// addSecondLibrary 给测试服务器加一个可写的第二存储库(lib2)。
func addSecondLibrary(t *testing.T, s *Server) string {
	t.Helper()
	dir := filepath.Join(filepath.Dir(s.cfg.Libraries[0].Path), "library2")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		t.Fatalf("mkdir lib2: %v", err)
	}
	s.cfg.Libraries = append(s.cfg.Libraries, Library{ID: "lib2", Name: "第二库", Path: dir, Enabled: true})
	return dir
}

func TestVaultRootsResolveAndPrefix(t *testing.T) {
	s := newVaultTestServer(t)
	lib2 := addSecondLibrary(t, s)

	roots := s.vaultRoots()
	if len(roots) != 2 {
		t.Fatalf("roots = %d, want 2 (%+v)", len(roots), roots)
	}
	if roots[0].ID != "" {
		t.Fatalf("主根必须排第一, got %+v", roots[0])
	}
	wantPrimary := filepath.Join(s.cfg.Libraries[0].Path, ".linNasVault")
	if roots[0].Dir != wantPrimary {
		t.Fatalf("主根 = %q, want %q", roots[0].Dir, wantPrimary)
	}
	if roots[1].ID != "lib2" || roots[1].Dir != filepath.Join(lib2, ".linNasVault") {
		t.Fatalf("第二根 = %+v", roots[1])
	}

	// 无前缀 = 主根(向后兼容);lib: 前缀 = 对应库的根。
	abs, err := s.vaultAbs("")
	if err != nil || abs != wantPrimary {
		t.Fatalf("vaultAbs(\"\") = %q, %v", abs, err)
	}
	abs, err = s.vaultAbs("lib:lib2/a/b.txt")
	if err != nil {
		t.Fatalf("vaultAbs lib2: %v", err)
	}
	if want := filepath.Join(lib2, ".linNasVault", "a", "b.txt"); abs != want {
		t.Fatalf("vaultAbs lib2 = %q, want %q", abs, want)
	}
	// 穿越被清洗回根内,未知库直接报错。
	if abs, err := s.vaultAbs("lib:lib2/../../x"); err != nil || !withinRoot(filepath.Join(lib2, ".linNasVault"), abs) {
		t.Fatalf("vaultAbs 穿越清洗后应仍在根内: %q, %v", abs, err)
	}
	if _, err := s.vaultAbs("lib:nope/x"); err == nil {
		t.Fatal("未知存储库必须报错")
	}
	// 反向映射:主根无前缀,其他根带前缀。
	if got := s.vaultDirRel(wantPrimary); got != "" {
		t.Fatalf("vaultDirRel(primary) = %q, want \"\"", got)
	}
	if got := s.vaultDirRel(filepath.Join(lib2, ".linNasVault", "a")); got != "lib:lib2/a" {
		t.Fatalf("vaultDirRel(lib2/a) = %q", got)
	}
}

func TestVaultFileTokenSeparatesRoots(t *testing.T) {
	s := newVaultTestServer(t)
	lib2 := addSecondLibrary(t, s)
	mk := make([]byte, 32)
	primary := s.vaultDir()
	dirA := filepath.Join(primary, "sub")
	dirB := filepath.Join(lib2, ".linNasVault", "sub")
	tokA := s.vaultFileToken(mk, dirA, "同名.jpg")
	tokB := s.vaultFileToken(mk, dirB, "同名.jpg")
	if tokA == tokB {
		t.Fatalf("不同根里同一相对路径的 token 必须不同: %s", tokA)
	}
	// 主根内的 token 与旧版一致(相对路径不含前缀)。
	legacy := s.vaultFileToken(mk, primary, "x.jpg")
	if legacy == "" {
		t.Fatal("primary token empty")
	}
}

func TestVaultImportLandsInSourceLibraryRoot(t *testing.T) {
	s := newVaultTestServer(t)
	lib2 := addSecondLibrary(t, s)
	mustSetupVault(t, s, "multipw")
	tok := mustUnlockVault(t, s, "multipw")

	src := filepath.Join(lib2, "来自第二库.txt")
	if err := os.WriteFile(src, []byte("hello-lib2"), 0o644); err != nil {
		t.Fatal(err)
	}
	// dest 留空:按来源存储库落到它自己的保险箱根。
	rec := callVaultHandler(t, s.handleVaultImport, http.MethodPost, "/api/vault/import?vt="+tok,
		map[string]any{"vpaths": []string{"/lib2/来自第二库.txt"}, "dest": ""})
	if rec.Code != http.StatusOK {
		t.Fatalf("import status = %d body=%s", rec.Code, rec.Body.String())
	}
	var resp struct {
		OK     bool     `json:"ok"`
		Count  int      `json:"count"`
		Errors []string `json:"errors"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &resp)
	if !resp.OK || resp.Count != 1 {
		t.Fatalf("import resp = %+v", resp)
	}

	// 磁盘上必须落在 lib2/.linNasVault,并且主根里没有这个文件。
	abs, enc := vaultTestDiskPath(t, s, vaultTestKey(t, tok), "lib:lib2/来自第二库.txt")
	if !enc || !strings.HasPrefix(abs, filepath.Join(lib2, ".linNasVault")) {
		t.Fatalf("导入落点 = %q (enc=%v), 应在 lib2 的保险箱根", abs, enc)
	}
	if _, err := os.Stat(filepath.Join(s.vaultDir(), "来自第二库.txt")); !os.IsNotExist(err) {
		t.Fatalf("主根不应出现该文件, stat err = %v", err)
	}

	// 根层列表要带上库标记,且路径可直接用于后续操作。
	mk := vaultTestKey(t, tok)
	ents, err := s.listVaultDir(mk, "", "")
	if err != nil {
		t.Fatalf("listVaultDir: %v", err)
	}
	var found *vaultEntry
	for i := range ents {
		if ents[i].Name == "来自第二库.txt" {
			found = &ents[i]
		}
	}
	if found == nil {
		t.Fatalf("根层列表里没有导入的文件: %+v", ents)
	}
	if found.Lib != "lib2" || found.LibName != "第二库" || found.Path != "lib:lib2/来自第二库.txt" {
		t.Fatalf("条目多根标记不对: %+v", *found)
	}
}

func TestVaultListMergesRoots(t *testing.T) {
	s := newVaultTestServer(t)
	lib2 := addSecondLibrary(t, s)
	mustSetupVault(t, s, "mergepw")
	tok := mustUnlockVault(t, s, "mergepw")
	mk := vaultTestKey(t, tok)

	// 两个根各放一个普通目录,主根还需要有 .linNasVault 目录本身存在。
	for _, dir := range []string{
		filepath.Join(s.vaultDir(), "主根目录"),
		filepath.Join(lib2, ".linNasVault", "第二库目录"),
	} {
		if err := os.MkdirAll(dir, 0o755); err != nil {
			t.Fatal(err)
		}
	}
	ents, err := s.listVaultDir(mk, "", "")
	if err != nil {
		t.Fatalf("listVaultDir: %v", err)
	}
	got := map[string]string{}
	for _, e := range ents {
		got[e.Name] = e.Path
	}
	if got["主根目录"] != "主根目录" {
		t.Fatalf("主根条目路径 = %q, 应为无前缀", got["主根目录"])
	}
	if got["第二库目录"] != "lib:lib2/第二库目录" {
		t.Fatalf("第二库条目路径 = %q", got["第二库目录"])
	}
}
