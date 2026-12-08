package main

import (
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

var _ = time.Now

func TestIsVaultCoversPath(t *testing.T) {
	yes := []string{".linNasCovers", "/.linNasCovers", ".linNasCovers/a.jpg", `\` + `.linNasCovers\x.jpg`, ".linNasCovers/x/.linNasCovers"}
	no := []string{"", "a", "SP", "SP/.linNasCovers", ".linNasCovers2", "x.linNasCovers"}
	for _, p := range yes {
		if !isVaultCoversPath(p) {
			t.Fatalf("%q 应判定为封面目录", p)
		}
	}
	for _, p := range no {
		if isVaultCoversPath(p) {
			t.Fatalf("%q 不应判定为封面目录", p)
		}
	}
}

func TestVaultCoverFileName(t *testing.T) {
	cases := map[string]string{
		"封面.PNG":              "封面.PNG",
		`C:\Users\a\pic.jpeg`: "pic.jpeg",
		"/tmp/x.webp":         "x.webp",
		"a:b?.gif":            "a-b-.gif",
		"note.txt":            "note.txt.img",
		".hidden":             "hidden.img", // 去掉点前缀后没有扩展名
		"   ":                 "cover.img",
		"cover":               "cover.img",
	}
	for in, want := range cases {
		in, want := in, want
		if got := vaultCoverFileName(in); got != want {
			t.Fatalf("vaultCoverFileName(%q)=%q want %q", in, got, want)
		}
	}
}

// 保险箱列表不显示封面目录,但封面文件本身仍可按路径读取(缩略图需要)。
func TestVaultListHidesCoversDir(t *testing.T) {
	root := t.TempDir()
	s := &Server{cfg: &Config{DataDir: filepath.Join(root, "data"), VaultDir: filepath.Join(root, "vault")}}
	_ = os.MkdirAll(filepath.Join(s.vaultDir(), vaultCoversDir), 0o755)
	if err := os.WriteFile(filepath.Join(s.vaultDir(), vaultCoversDir, "a.jpg"), []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	_ = os.MkdirAll(filepath.Join(s.vaultDir(), "SP"), 0o755)
	if err := os.WriteFile(filepath.Join(s.vaultDir(), "SP", "keep.txt"), []byte("k"), 0o644); err != nil {
		t.Fatal(err)
	}
	key := []byte("0123456789abcdef0123456789abcdef")
	tok := "tok-covers-list"
	setVaultSession(tok, time.Now().Add(time.Hour).Unix(), key)
	t.Cleanup(func() { dropVaultSession(tok) })

	w := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/vault/ls?path=", nil)
	req.Header.Set("X-Vault-Token", tok)
	s.handleVaultList(w, req)
	if w.Code != 200 {
		t.Fatalf("ls status=%d body=%s", w.Code, w.Body.String())
	}
	body := w.Body.String()
	if strings.Contains(body, vaultCoversDir) {
		t.Fatalf("列表不应出现封面目录: %s", body)
	}
	if !strings.Contains(body, "SP") {
		t.Fatalf("普通目录应照常列出: %s", body)
	}
	// 直接进封面目录应被拒绝
	w = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/vault/ls?path="+vaultCoversDir, nil)
	req.Header.Set("X-Vault-Token", tok)
	s.handleVaultList(w, req)
	if w.Code == 200 {
		t.Fatalf("封面目录不应可浏览")
	}
}

// ?purpose=cover 的写入落在封面目录,不混进指定目录;普通上传仍落在指定目录。
func TestVaultUploadCoverPurpose(t *testing.T) {
	root := t.TempDir()
	s := &Server{cfg: &Config{DataDir: filepath.Join(root, "data"), VaultDir: filepath.Join(root, "vault")}}
	_ = os.MkdirAll(s.vaultDir(), 0o755)
	key := []byte("0123456789abcdef0123456789abcdef")
	tok := "tok-covers-upload"
	setVaultSession(tok, time.Now().Add(time.Hour).Unix(), key)
	t.Cleanup(func() { dropVaultSession(tok) })

	req := httptest.NewRequest(http.MethodPost, "/api/vault/upload", strings.NewReader("img"))
	req.URL.RawQuery = "path=SP&name=pic.png&purpose=cover"
	req.Header.Set("X-Vault-Token", tok)
	w := httptest.NewRecorder()
	s.handleVaultUpload(w, req)
	if w.Code != 200 {
		t.Fatalf("upload status=%d body=%s", w.Code, w.Body.String())
	}
	if !strings.Contains(w.Body.String(), vaultCoversDir) {
		t.Fatalf("响应路径应在封面目录: %s", w.Body.String())
	}
	if ents, err := os.ReadDir(filepath.Join(s.vaultDir(), vaultCoversDir)); err != nil || len(ents) != 1 {
		t.Fatalf("封面应写入专用目录: err=%v ents=%v", err, ents)
	}
	if _, err := os.Stat(filepath.Join(s.vaultDir(), "SP")); err == nil {
		t.Fatalf("封面写入不应顺带在 SP 建目录")
	}
	req2 := httptest.NewRequest(http.MethodPost, "/api/vault/upload", strings.NewReader("img"))
	req2.URL.RawQuery = "path=SP&name=pic.png"
	req2.Header.Set("X-Vault-Token", tok)
	w2 := httptest.NewRecorder()
	s.handleVaultUpload(w2, req2)
	if w2.Code != 200 {
		t.Fatalf("普通 upload status=%d body=%s", w2.Code, w2.Body.String())
	}
	if ents, err := os.ReadDir(filepath.Join(s.vaultDir(), "SP")); err != nil || len(ents) != 1 {
		t.Fatalf("普通上传应写入 SP: err=%v ents=%v", err, ents)
	}
}
