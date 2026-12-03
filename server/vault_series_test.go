package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

// 系列存储是纯内存 + JSON 落盘,这里直接测 store 层,不牵扯保险箱解锁。
func newSeriesStore(t *testing.T) *vaultSeriesStore {
	t.Helper()
	return newVaultSeriesStore(t.TempDir())
}

func TestVaultSeriesCreateListDelete(t *testing.T) {
	st := newSeriesStore(t)
	a, err := st.create("alice", "春节精选")
	if err != nil {
		t.Fatal(err)
	}
	if a.ID == "" || a.Name != "春节精选" || len(a.Paths) != 0 {
		t.Fatalf("新建结果不对: %+v", a)
	}
	b, err := st.create("alice", "旅行")
	if err != nil {
		t.Fatal(err)
	}
	if a.ID == b.ID {
		t.Fatalf("同秒新建应拿到不同 id,得到 %q", a.ID)
	}
	items := st.list("alice")
	if len(items) != 2 {
		t.Fatalf("list = %d, want 2", len(items))
	}
	// 按更新时间倒序,最后创建的在前
	if items[0].ID != b.ID {
		t.Fatalf("最新创建应排最前,得到 %q", items[0].ID)
	}
	// 账号隔离
	if got := st.list("bob"); len(got) != 0 {
		t.Fatalf("bob 不应该看到 alice 的系列,得到 %d", len(got))
	}
	if err := st.remove("alice", a.ID); err != nil {
		t.Fatal(err)
	}
	if got := st.list("alice"); len(got) != 1 {
		t.Fatalf("删除后剩 %d, want 1", len(got))
	}
	if err := st.remove("alice", a.ID); err == nil {
		t.Fatal("重复删除应报错")
	}
}

func TestVaultSeriesPathsDedupeAndTrim(t *testing.T) {
	st := newSeriesStore(t)
	s, _ := st.create("alice", "线")
	got, err := st.addPaths("alice", s.ID, []string{"/a.jpg", "/b.jpg", "/a.jpg"})
	if err != nil {
		t.Fatal(err)
	}
	if len(got.Paths) != 2 {
		t.Fatalf("去重后应为 2,得到 %v", got.Paths)
	}
	got, err = st.removePaths("alice", s.ID, []string{"/a.jpg"})
	if err != nil {
		t.Fatal(err)
	}
	if len(got.Paths) != 1 || got.Paths[0] != "/b.jpg" {
		t.Fatalf("移除后应为 /b.jpg,得到 %v", got.Paths)
	}
	// 未命中的移除不报错
	if _, err := st.removePaths("alice", s.ID, []string{"/zzz.jpg"}); err != nil {
		t.Fatalf("未知路径不应报错: %v", err)
	}
}

func TestVaultSeriesRenameAndPersist(t *testing.T) {
	dir := t.TempDir()
	st := newVaultSeriesStore(dir)
	s, _ := st.create("alice", "旧名")
	up, err := st.update("alice", s.ID, "新名")
	if err != nil {
		t.Fatal(err)
	}
	if up.Name != "新名" {
		t.Fatalf("name = %q", up.Name)
	}
	// 重新打开同一目录应读回
	again := newVaultSeriesStore(dir)
	items := again.list("alice")
	if len(items) != 1 || items[0].Name != "新名" {
		t.Fatalf("落盘读回不对: %+v", items)
	}
}

func TestVaultSeriesLimits(t *testing.T) {
	st := newSeriesStore(t)
	s, _ := st.create("alice", "满")
	long := make([]string, vaultSeriesMaxItems+50)
	for i := range long {
		long[i] = "/p" + itoa(i) + ".jpg"
	}
	got, err := st.addPaths("alice", s.ID, long)
	if err != nil {
		t.Fatal(err)
	}
	if len(got.Paths) != vaultSeriesMaxItems {
		t.Fatalf("条目上限应为 %d,得到 %d", vaultSeriesMaxItems, len(got.Paths))
	}
	if _, err := normalizeSeriesName("  "); err == nil {
		t.Fatal("空名称应报错")
	}
	if _, err := normalizeSeriesName(string(make([]rune, vaultSeriesMaxName+1))); err == nil {
		t.Fatal("超长名称应报错")
	}
	if _, ok := normalizeSeriesPath("/../etc/passwd"); ok {
		t.Fatal("含 .. 的路径应被拒绝")
	}
	if p, ok := normalizeSeriesPath("家庭/春节.jpg"); !ok || p != "/家庭/春节.jpg" {
		t.Fatalf("相对路径应补前导斜杠,得到 %q ok=%v", p, ok)
	}
}

// 端到端走一遍 HTTP:未解锁 401;解锁后能建系列、加条目。
func TestVaultSeriesHTTPRequiresUnlock(t *testing.T) {
	s := &Server{cfg: &Config{DataDir: t.TempDir()}, vaultSeries: newVaultSeriesStore(t.TempDir())}
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/vault/series", nil)
	s.handleVaultSeriesList(rec, req)
	if rec.Code != 401 {
		t.Fatalf("未解锁应 401,得到 %d: %s", rec.Code, rec.Body.String())
	}

	// 模拟已解锁:直接塞一个 vault key,并用带用户上下文的请求
	key := []byte("0123456789abcdef0123456789abcdef")
	tok := "tok-series-test"
	setVaultSession(tok, time.Now().Add(time.Hour).Unix(), key)
	t.Cleanup(func() { dropVaultSession(tok) })

	sess := &Session{Username: "alice", Role: "admin"}
	mkReq := func(method, target string, body any) *http.Request {
		var buf []byte
		if body != nil {
			buf, _ = json.Marshal(body)
		}
		r := httptest.NewRequest(method, target, strings.NewReader(string(buf)))
		r = r.WithContext(withUser(r.Context(), sess))
		r.Header.Set("X-Vault-Token", tok)
		return r
	}
	rec = httptest.NewRecorder()
	s.handleVaultSeriesCreate(rec, mkReq(http.MethodPost, "/api/vault/series", map[string]string{"name": "春节"}))
	if rec.Code != 200 {
		t.Fatalf("创建失败 %d: %s", rec.Code, rec.Body.String())
	}
	var created vaultSeries
	if err := json.Unmarshal(rec.Body.Bytes(), &created); err != nil {
		t.Fatal(err)
	}
	rec = httptest.NewRecorder()
	s.handleVaultSeriesEntries(rec, mkReq(http.MethodPost, "/api/vault/series/entries", map[string]any{
		"id": created.ID, "paths": []string{"/家庭/春节.jpg", "/../bad.jpg"},
	}))
	if rec.Code != 200 {
		t.Fatalf("加条目失败 %d: %s", rec.Code, rec.Body.String())
	}
	var updated vaultSeries
	_ = json.Unmarshal(rec.Body.Bytes(), &updated)
	if len(updated.Paths) != 1 || updated.Paths[0] != "/家庭/春节.jpg" {
		t.Fatalf("条目应为 1 条且过滤非法路径,得到 %v", updated.Paths)
	}
}
