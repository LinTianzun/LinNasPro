package main

import (
	"bytes"
	"errors"
	"io"
	"log"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"testing"
)

type failingWebDAVBody struct {
	sent bool
}

func (b *failingWebDAVBody) Read(p []byte) (int, error) {
	if !b.sent {
		b.sent = true
		return copy(p, []byte("partial")), nil
	}
	return 0, errors.New("injected request body failure")
}

func (b *failingWebDAVBody) Close() error { return nil }

func newWebDAVTestServer(t *testing.T, readOnly bool) (*Server, string) {
	t.Helper()
	root := t.TempDir()
	libPath := filepath.Join(root, "library")
	if err := os.MkdirAll(libPath, 0o755); err != nil {
		t.Fatal(err)
	}
	cfg := &Config{
		DataDir: root,
		Libraries: []Library{{
			ID: "lib1", Name: "test", Path: libPath, Enabled: true, ReadOnly: readOnly,
		}},
	}
	return NewServer(cfg), libPath
}

func TestWebDAVPutAndGet(t *testing.T) {
	s, libPath := newWebDAVTestServer(t, false)
	put := httptest.NewRequest(http.MethodPut, "/dav/lib1/hello.txt", bytes.NewBufferString("hello"))
	putRec := httptest.NewRecorder()
	s.Handler().ServeHTTP(putRec, put)
	if putRec.Code != http.StatusCreated && putRec.Code != http.StatusNoContent {
		t.Fatalf("PUT status = %d, want 201 or 204: %s", putRec.Code, putRec.Body.String())
	}
	data, err := os.ReadFile(filepath.Join(libPath, "hello.txt"))
	if err != nil {
		t.Fatal(err)
	}
	if string(data) != "hello" {
		t.Fatalf("uploaded content = %q, want %q", data, "hello")
	}

	get := httptest.NewRequest(http.MethodGet, "/dav/lib1/hello.txt", nil)
	getRec := httptest.NewRecorder()
	s.Handler().ServeHTTP(getRec, get)
	if getRec.Code != http.StatusOK || getRec.Body.String() != "hello" {
		t.Fatalf("GET = %d %q, want 200 %q", getRec.Code, getRec.Body.String(), "hello")
	}
}

func TestWebDAVOverwriteMovesPreviousFileToTrash(t *testing.T) {
	s, libPath := newWebDAVTestServer(t, false)
	target := filepath.Join(libPath, "existing.txt")
	if err := os.WriteFile(target, []byte("old"), 0o644); err != nil {
		t.Fatal(err)
	}

	put := httptest.NewRequest(http.MethodPut, "/dav/lib1/existing.txt", bytes.NewBufferString("new"))
	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, put)
	if rec.Code != http.StatusCreated {
		t.Fatalf("PUT status = %d, want 201: %s", rec.Code, rec.Body.String())
	}
	data, err := os.ReadFile(target)
	if err != nil {
		t.Fatal(err)
	}
	if string(data) != "new" {
		t.Fatalf("overwritten content = %q, want %q", data, "new")
	}

	trashEntries, err := os.ReadDir(filepath.Join(libPath, ".linNasTrash"))
	if err != nil {
		t.Fatal(err)
	}
	var trashedName string
	for _, entry := range trashEntries {
		if !entry.IsDir() {
			trashedName = entry.Name()
		}
	}
	if trashedName == "" {
		t.Fatal("trash does not contain the replaced file")
	}
	trashed, err := os.ReadFile(filepath.Join(libPath, ".linNasTrash", trashedName))
	if err != nil {
		t.Fatal(err)
	}
	if string(trashed) != "old" {
		t.Fatalf("trashed content = %q, want %q", trashed, "old")
	}
}

func TestWebDAVIncompletePutPreservesPreviousFile(t *testing.T) {
	s, libPath := newWebDAVTestServer(t, false)
	target := filepath.Join(libPath, "existing.txt")
	if err := os.WriteFile(target, []byte("old"), 0o644); err != nil {
		t.Fatal(err)
	}

	put := httptest.NewRequest(http.MethodPut, "/dav/lib1/existing.txt", nil)
	put.Body = &failingWebDAVBody{}
	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, put)
	if rec.Code != http.StatusMethodNotAllowed {
		t.Fatalf("PUT status = %d, want 405: %s", rec.Code, rec.Body.String())
	}
	data, err := os.ReadFile(target)
	if err != nil {
		t.Fatal(err)
	}
	if string(data) != "old" {
		t.Fatalf("existing content after incomplete PUT = %q, want %q", data, "old")
	}
	staged, err := filepath.Glob(filepath.Join(libPath, ".existing.txt-*.part"))
	if err != nil {
		t.Fatal(err)
	}
	if len(staged) != 0 {
		t.Fatalf("unexpected staged upload remains: %v", staged)
	}
}

func TestWebDAVAuthenticationAndViewerWriteRestriction(t *testing.T) {
	s, _ := newWebDAVTestServer(t, false)
	if _, err := s.auth.CreateUser("viewer", "test-password", "viewer"); err != nil {
		t.Fatal(err)
	}

	unauthenticated := httptest.NewRequest(http.MethodGet, "/dav/lib1/", nil)
	unauthenticatedRec := httptest.NewRecorder()
	s.Handler().ServeHTTP(unauthenticatedRec, unauthenticated)
	if unauthenticatedRec.Code != http.StatusUnauthorized {
		t.Fatalf("unauthenticated status = %d, want 401", unauthenticatedRec.Code)
	}

	put := httptest.NewRequest(http.MethodPut, "/dav/lib1/blocked.txt", bytes.NewBufferString("no"))
	put.SetBasicAuth("viewer", "test-password")
	putRec := httptest.NewRecorder()
	s.Handler().ServeHTTP(putRec, put)
	if putRec.Code != http.StatusForbidden {
		t.Fatalf("viewer PUT status = %d, want 403: %s", putRec.Code, putRec.Body.String())
	}
}

func TestWebDAVHidesVaultTrashExcludedAndPartialFiles(t *testing.T) {
	s, libPath := newWebDAVTestServer(t, false)
	excluded := filepath.Join(libPath, "excluded")
	vault := filepath.Join(libPath, ".linNasVault")
	trash := filepath.Join(libPath, ".linNasTrash")
	for _, dir := range []string{excluded, vault, trash} {
		if err := os.MkdirAll(dir, 0o755); err != nil {
			t.Fatal(err)
		}
	}
	s.cfg.Libraries[0].Exclude = []string{"excluded"}
	fsys := &davFileSystem{server: s, libID: "lib1", role: "admin"}
	for _, name := range []string{"/excluded", "/.linNasVault", "/.linNasTrash", "/unfinished.part", "/../outside"} {
		if _, err := fsys.resolve(name, false); err == nil {
			t.Errorf("resolve(%q) unexpectedly succeeded", name)
		}
	}
}

func TestWebDAVHidesVaultReachedThroughSymlink(t *testing.T) {
	s, libPath := newWebDAVTestServer(t, false)
	vaultPath := filepath.Join(libPath, ".linNasVault")
	if err := os.MkdirAll(vaultPath, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(vaultPath, "secret.txt"), []byte("secret"), 0o644); err != nil {
		t.Fatal(err)
	}
	alias := filepath.Join(libPath, "vault-link")
	if err := os.Symlink(vaultPath, alias); err != nil {
		t.Skipf("symlink creation unavailable: %v", err)
	}

	fsys := &davFileSystem{server: s, libID: "lib1", role: "admin"}
	if _, err := fsys.resolve("/vault-link/secret.txt", false); err == nil {
		t.Fatal("resolving a symlink into the vault unexpectedly succeeded")
	}
}

func TestWebDAVRejectsBrokenSymlinkWrites(t *testing.T) {
	s, libPath := newWebDAVTestServer(t, false)
	link := filepath.Join(libPath, "broken-link")
	target := filepath.Join(t.TempDir(), "not-created.txt")
	if err := os.Symlink(target, link); err != nil {
		t.Skipf("symlink creation unavailable: %v", err)
	}

	fsys := &davFileSystem{server: s, libID: "lib1", role: "admin"}
	if _, err := fsys.resolve("/broken-link", true); err == nil {
		t.Fatal("resolving a broken symlink for writing unexpectedly succeeded")
	}
	if _, err := os.Stat(target); !os.IsNotExist(err) {
		t.Fatalf("outside symlink target unexpectedly exists: %v", err)
	}
}

func TestWebDAVReadOnlyLibraryRejectsWrites(t *testing.T) {
	s, _ := newWebDAVTestServer(t, true)
	put := httptest.NewRequest(http.MethodPut, "/dav/lib1/read-only.txt", bytes.NewBufferString("no"))
	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, put)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("read-only library PUT status = %d, want 403: %s", rec.Code, rec.Body.String())
	}
}

// S6:?token= 只允许读类方法,写操作必须走 X-Token / BasicAuth;
// 全局口令比较必须是恒定时间的 subtleEqual。
func newWebDAVTokenServer(t *testing.T) (*Server, string) {
	t.Helper()
	s, libPath := newWebDAVTestServer(t, false)
	s.cfg.Token = "dav-token"
	if err := os.WriteFile(filepath.Join(libPath, "read.txt"), []byte("hello"), 0o644); err != nil {
		t.Fatal(err)
	}
	return s, libPath
}

func TestWebDAVQueryTokenReadsOnly(t *testing.T) {
	s, libPath := newWebDAVTokenServer(t)

	get := httptest.NewRequest(http.MethodGet, "/dav/lib1/read.txt?token=dav-token", nil)
	getRec := httptest.NewRecorder()
	s.Handler().ServeHTTP(getRec, get)
	if getRec.Code != http.StatusOK || getRec.Body.String() != "hello" {
		t.Fatalf("GET ?token= = %d %q, want 200 hello", getRec.Code, getRec.Body.String())
	}

	put := httptest.NewRequest(http.MethodPut, "/dav/lib1/query-token.txt?token=dav-token", bytes.NewBufferString("no"))
	putRec := httptest.NewRecorder()
	s.Handler().ServeHTTP(putRec, put)
	if putRec.Code != http.StatusUnauthorized {
		t.Fatalf("PUT ?token= status = %d, want 401: %s", putRec.Code, putRec.Body.String())
	}
	if _, err := os.Stat(filepath.Join(libPath, "query-token.txt")); !os.IsNotExist(err) {
		t.Fatalf("query token must not create a file: %v", err)
	}

	// WebDAV 原有鉴权方式不能被破坏。
	headerPut := httptest.NewRequest(http.MethodPut, "/dav/lib1/header-token.txt", bytes.NewBufferString("yes"))
	headerPut.Header.Set("X-Token", "dav-token")
	headerRec := httptest.NewRecorder()
	s.Handler().ServeHTTP(headerRec, headerPut)
	if headerRec.Code != http.StatusCreated {
		t.Fatalf("PUT X-Token status = %d, want 201: %s", headerRec.Code, headerRec.Body.String())
	}

	basicPut := httptest.NewRequest(http.MethodPut, "/dav/lib1/basic-token.txt", bytes.NewBufferString("yes"))
	basicPut.SetBasicAuth("token", "dav-token")
	basicRec := httptest.NewRecorder()
	s.Handler().ServeHTTP(basicRec, basicPut)
	if basicRec.Code != http.StatusCreated {
		t.Fatalf("PUT BasicAuth status = %d, want 201: %s", basicRec.Code, basicRec.Body.String())
	}
}

// 近似口令必须被拒:末尾多一个空格、差一个字母、大小写不同都不行。
// 「恒定时间」本身无法从 HTTP 响应外部观测,已作为代码评审项在 webdav.go
// 的 subtleEqual 调用处注明,不再用读源码字符串的方式假装做行为测试。
func TestWebDAVRejectsNearMissTokens(t *testing.T) {
	s, _ := newWebDAVTokenServer(t)
	for _, tok := range []string{"dav-toke", "dav-token ", "DAV-TOKEN", "xav-token"} {
		req := httptest.NewRequest(http.MethodGet,
			"/dav/lib1/read.txt?token="+url.QueryEscape(tok), nil)
		rec := httptest.NewRecorder()
		s.Handler().ServeHTTP(rec, req)
		if rec.Code != http.StatusUnauthorized {
			t.Fatalf("近似口令 %q 应 401, got %d", tok, rec.Code)
		}
	}
	basic := httptest.NewRequest(http.MethodGet, "/dav/lib1/read.txt", nil)
	basic.SetBasicAuth("token", "dav-toke")
	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, basic)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("BasicAuth 近似口令应 401, got %d", rec.Code)
	}
}

// S6:/dav/ 链也必须在鉴权前限流。用真实高频请求跑满滑动窗口,
// 不往 hits map 塞假时间戳,连限流窗口算法一起验证。
func TestWebDAVRateLimited(t *testing.T) {
	s, _ := newWebDAVTokenServer(t)
	prev := log.Writer()
	log.SetOutput(io.Discard)
	t.Cleanup(func() { log.SetOutput(prev) })

	call := func() int {
		req := httptest.NewRequest(http.MethodGet, "/dav/lib1/read.txt?token=dav-token", nil)
		req.RemoteAddr = "203.0.113.21:1234"
		rec := httptest.NewRecorder()
		s.Handler().ServeHTTP(rec, req)
		return rec.Code
	}
	for i := 0; i < rateNormalMax; i++ {
		if got := call(); got != http.StatusOK {
			t.Fatalf("第 %d 次请求应放行, got %d", i+1, got)
		}
	}
	if got := call(); got != http.StatusTooManyRequests {
		t.Fatalf("第 %d 次请求应 429, got %d", rateNormalMax+1, got)
	}
}
