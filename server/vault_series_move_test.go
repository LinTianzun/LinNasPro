package main

import (
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

// ============================================================
//  保险箱系列「路径跟随」回归测试
//
//  系列只存保险箱内相对路径;当文件 / 目录被移动、重命名或跨库移动后,
//  系列里的旧路径必须自动改写到新位置,否则打开系列会「文件不存在」。
//  复制不迁移源文件,系列保持不变。
// ============================================================

const seriesTestUser = "alice"

// callVaultAsSeries 用 httptest 调 handler,并带上 X-Series-User 头(与 seriesOwner 一致)。
func callVaultAsSeries(t *testing.T, fn http.HandlerFunc, method, target string, body any, user string) *httptest.ResponseRecorder {
	t.Helper()
	var rdr io.Reader
	if body != nil {
		raw, err := json.Marshal(body)
		if err != nil {
			t.Fatalf("marshal request body: %v", err)
		}
		rdr = bytes.NewReader(raw)
	}
	req := httptest.NewRequest(method, target, rdr)
	if user != "" {
		req.Header.Set("X-Series-User", user)
	}
	rec := httptest.NewRecorder()
	fn(rec, req)
	return rec
}

// mustSeriesWithPaths 初始化系列存储并建一条含指定路径的系列。
func mustSeriesWithPaths(t *testing.T, s *Server, user string, paths ...string) vaultSeries {
	t.Helper()
	s.vaultSeries = newVaultSeriesStore(s.cfg.DataDir)
	ser, err := s.vaultSeries.create(user, "测试系列")
	if err != nil {
		t.Fatalf("create series: %v", err)
	}
	if len(paths) > 0 {
		if _, err := s.vaultSeries.addPaths(user, ser.ID, paths); err != nil {
			t.Fatalf("add series paths: %v", err)
		}
	}
	return ser
}

// rawSeries 读取该用户唯一一条系列的原始存储内容(不加锁对外,只供断言)。
func rawSeries(t *testing.T, s *Server, user string) vaultSeries {
	t.Helper()
	s.vaultSeries.mu.Lock()
	defer s.vaultSeries.mu.Unlock()
	list := s.vaultSeries.users[user]
	if len(list) != 1 {
		t.Fatalf("want 1 series, got %d", len(list))
	}
	return cloneVaultSeries(list[0])
}

func mustHavePaths(t *testing.T, got []string, want ...string) {
	t.Helper()
	if len(got) != len(want) {
		t.Fatalf("series paths = %#v, want %#v", got, want)
	}
	for i := range want {
		if got[i] != want[i] {
			t.Fatalf("series paths[%d] = %q, want %q (all=%#v)", i, got[i], want[i], got)
		}
	}
}

// TestVaultSeriesFollowsFileMove: 移动单文件到子目录 → 系列路径更新、新位置可读、旧路径失效、落盘持久。
func TestVaultSeriesFollowsFileMove(t *testing.T) {
	libA, _ := twoWritableLibs(t)
	s := newCrossRootVaultServer(t, []Library{{ID: "a", Name: "A", Path: libA, Enabled: true}})
	mustSetupVault(t, s, "series-pass")
	tok := mustUnlockVault(t, s, "series-pass")

	dataA := []byte("alpha-content")
	uploadVaultFile(t, s, tok, "", "a.txt", dataA)
	uploadVaultFile(t, s, tok, "", "b.txt", []byte("beta-content"))
	mustSeriesWithPaths(t, s, seriesTestUser, "/a.txt", "/b.txt")

	if err := os.MkdirAll(filepath.Join(s.vaultDir(), "sub"), 0o755); err != nil {
		t.Fatalf("mkdir sub: %v", err)
	}
	rec := callVaultAsSeries(t, s.handleVaultMove, http.MethodPost, "/api/vault/move?vt="+tok,
		map[string]any{"paths": []string{"a.txt"}, "dest": "sub"}, seriesTestUser)
	if rec.Code != http.StatusOK {
		t.Fatalf("move status = %d, want 200; body: %s", rec.Code, rec.Body.String())
	}

	ser := rawSeries(t, s, seriesTestUser)
	mustHavePaths(t, ser.Paths, "/sub/a.txt", "/b.txt")

	if got := mustFetchVault(t, s, tok, "sub/a.txt"); !bytes.Equal(got, dataA) {
		t.Fatalf("moved content = %q, want %q", got, dataA)
	}
	if rec := fetchVaultRaw(t, s, tok, "a.txt"); rec.Code != http.StatusNotFound {
		t.Fatalf("old path status = %d, want 404", rec.Code)
	}

	// 重新从磁盘加载,确认改写确实落盘(有变化才写)。
	reloaded := newVaultSeriesStore(s.cfg.DataDir)
	items := reloaded.list(seriesTestUser)
	if len(items) != 1 {
		t.Fatalf("reloaded series count = %d, want 1", len(items))
	}
	mustHavePaths(t, items[0].Paths, "/sub/a.txt", "/b.txt")
}

// TestVaultSeriesFollowsDirectoryMove: 移动整个目录 → 目录下所有系列条目前缀一起更新。
func TestVaultSeriesFollowsDirectoryMove(t *testing.T) {
	libA, _ := twoWritableLibs(t)
	s := newCrossRootVaultServer(t, []Library{{ID: "a", Name: "A", Path: libA, Enabled: true}})
	mustSetupVault(t, s, "series-pass")
	tok := mustUnlockVault(t, s, "series-pass")

	if err := os.MkdirAll(filepath.Join(s.vaultDir(), "album"), 0o755); err != nil {
		t.Fatalf("mkdir album: %v", err)
	}
	uploadVaultFile(t, s, tok, "album", "x.txt", []byte("x-data"))
	uploadVaultFile(t, s, tok, "album", "y.txt", []byte("y-data"))
	uploadVaultFile(t, s, tok, "", "keep.txt", []byte("keep-data"))
	mustSeriesWithPaths(t, s, seriesTestUser, "/album/x.txt", "/album/y.txt", "/keep.txt")

	if err := os.MkdirAll(filepath.Join(s.vaultDir(), "archive"), 0o755); err != nil {
		t.Fatalf("mkdir archive: %v", err)
	}
	rec := callVaultAsSeries(t, s.handleVaultMove, http.MethodPost, "/api/vault/move?vt="+tok,
		map[string]any{"paths": []string{"album"}, "dest": "archive"}, seriesTestUser)
	if rec.Code != http.StatusOK {
		t.Fatalf("move dir status = %d, want 200; body: %s", rec.Code, rec.Body.String())
	}

	ser := rawSeries(t, s, seriesTestUser)
	mustHavePaths(t, ser.Paths, "/archive/album/x.txt", "/archive/album/y.txt", "/keep.txt")
	if got := mustFetchVault(t, s, tok, "archive/album/x.txt"); !bytes.Equal(got, []byte("x-data")) {
		t.Fatalf("moved dir content = %q", got)
	}
}

// TestVaultSeriesFollowsRename: 重命名 → Paths / Order / Cover 一起更新。
func TestVaultSeriesFollowsRename(t *testing.T) {
	libA, _ := twoWritableLibs(t)
	s := newCrossRootVaultServer(t, []Library{{ID: "a", Name: "A", Path: libA, Enabled: true}})
	mustSetupVault(t, s, "series-pass")
	tok := mustUnlockVault(t, s, "series-pass")

	uploadVaultFile(t, s, tok, "", "a.txt", []byte("alpha"))
	uploadVaultFile(t, s, tok, "", "b.txt", []byte("beta"))
	mustSeriesWithPaths(t, s, seriesTestUser, "/a.txt", "/b.txt")

	// 造一条非空 Order(手动排序)与一个「@/路径」封面,验证它们也被改写。
	s.vaultSeries.mu.Lock()
	s.vaultSeries.users[seriesTestUser][0].Order = []string{"/b.txt", "/a.txt"}
	s.vaultSeries.mu.Unlock()
	if _, err := s.vaultSeries.setCover(seriesTestUser, s.vaultSeries.list(seriesTestUser)[0].ID, "@/a.txt", ""); err != nil {
		t.Fatalf("set cover: %v", err)
	}

	rec := callVaultAsSeries(t, s.handleVaultRename, http.MethodPost, "/api/vault/rename?vt="+tok,
		map[string]any{"path": "a.txt", "newName": "c.txt"}, seriesTestUser)
	if rec.Code != http.StatusOK {
		t.Fatalf("rename status = %d, want 200; body: %s", rec.Code, rec.Body.String())
	}

	ser := rawSeries(t, s, seriesTestUser)
	mustHavePaths(t, ser.Paths, "/c.txt", "/b.txt")
	if len(ser.Order) != 2 || ser.Order[0] != "/b.txt" || ser.Order[1] != "/c.txt" {
		t.Fatalf("series order = %#v, want [/b.txt /c.txt]", ser.Order)
	}
	if ser.Cover != "@/c.txt" {
		t.Fatalf("series cover = %q, want @/c.txt", ser.Cover)
	}
	if got := mustFetchVault(t, s, tok, "c.txt"); !bytes.Equal(got, []byte("alpha")) {
		t.Fatalf("renamed content = %q", got)
	}
}

// TestVaultSeriesCrossLibMove: 跨库移动 → 系列路径带上 lib:<id>/ 前缀并可读。
func TestVaultSeriesCrossLibMove(t *testing.T) {
	libA, libB := twoWritableLibs(t)
	s := newCrossRootVaultServer(t, []Library{
		{ID: "a", Name: "A", Path: libA, Enabled: true},
		{ID: "b", Name: "B", Path: libB, Enabled: true},
	})
	mustSetupVault(t, s, "series-pass")
	tok := mustUnlockVault(t, s, "series-pass")

	dataA := []byte("cross-lib-data")
	uploadVaultFile(t, s, tok, "", "a.txt", dataA)
	mustSeriesWithPaths(t, s, seriesTestUser, "/a.txt")

	calls := forceCrossDeviceRename(t) // 强制走 EXDEV → 复制 + 删源分支
	rec := callVaultAsSeries(t, s.handleVaultMove, http.MethodPost, "/api/vault/move?vt="+tok,
		map[string]any{"paths": []string{"a.txt"}, "dest": "lib:b"}, seriesTestUser)
	if rec.Code != http.StatusOK {
		t.Fatalf("cross-lib move status = %d, want 200; body: %s", rec.Code, rec.Body.String())
	}
	if *calls == 0 {
		t.Fatalf("expected cross-device rename attempt, got 0")
	}

	ser := rawSeries(t, s, seriesTestUser)
	mustHavePaths(t, ser.Paths, "/lib:b/a.txt")
	if got := mustFetchVault(t, s, tok, "lib:b/a.txt"); !bytes.Equal(got, dataA) {
		t.Fatalf("cross-lib content = %q, want %q", got, dataA)
	}
	if rec := fetchVaultRaw(t, s, tok, "a.txt"); rec.Code != http.StatusNotFound {
		t.Fatalf("old path status = %d, want 404", rec.Code)
	}
}

// TestVaultSeriesCopyDoesNotChange: 复制不迁移源文件,系列保持不变。
func TestVaultSeriesCopyDoesNotChange(t *testing.T) {
	libA, _ := twoWritableLibs(t)
	s := newCrossRootVaultServer(t, []Library{{ID: "a", Name: "A", Path: libA, Enabled: true}})
	mustSetupVault(t, s, "series-pass")
	tok := mustUnlockVault(t, s, "series-pass")

	uploadVaultFile(t, s, tok, "", "a.txt", []byte("alpha"))
	mustSeriesWithPaths(t, s, seriesTestUser, "/a.txt")

	if err := os.MkdirAll(filepath.Join(s.vaultDir(), "copy"), 0o755); err != nil {
		t.Fatalf("mkdir copy: %v", err)
	}
	rec := callVaultAsSeries(t, s.handleVaultCopy, http.MethodPost, "/api/vault/copy?vt="+tok,
		map[string]any{"paths": []string{"a.txt"}, "dest": "copy"}, seriesTestUser)
	if rec.Code != http.StatusOK {
		t.Fatalf("copy status = %d, want 200; body: %s", rec.Code, rec.Body.String())
	}

	ser := rawSeries(t, s, seriesTestUser)
	mustHavePaths(t, ser.Paths, "/a.txt")
	if got := mustFetchVault(t, s, tok, "a.txt"); !bytes.Equal(got, []byte("alpha")) {
		t.Fatalf("source content = %q", got)
	}
}
