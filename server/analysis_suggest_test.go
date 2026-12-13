package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

// ---- 测试辅助 ----

// insertSuggestRow 向索引库插入一个文件行(is_dir=0),parent/name 用虚拟路径推导。
func insertSuggestRow(t *testing.T, ix *Index, lib, path, kind string, size, mod int64) {
	t.Helper()
	if _, err := ix.db.Exec(
		`INSERT INTO files (lib_id,path,parent,name,is_dir,size,mod_time,kind) VALUES (?,?,?,?,0,?,?,?)`,
		lib, path, DirVirtual(path), BaseVirtual(path), size, mod, kind,
	); err != nil {
		t.Fatalf("插入索引行 %s 失败: %v", path, err)
	}
}

// suggestTestItem 与接口返回结构对齐,便于断言。
type suggestTestItem struct {
	ID     string   `json:"id"`
	Kind   string   `json:"kind"`
	Title  string   `json:"title"`
	Detail string   `json:"detail"`
	Bytes  int64    `json:"bytes"`
	Count  int      `json:"count"`
	Paths  []string `json:"paths"`
}

type suggestTestResp struct {
	Items             []suggestTestItem `json:"items"`
	TotalReclaimBytes int64             `json:"totalReclaimBytes"`
	GeneratedAt       int64             `json:"generatedAt"`
}

// callSuggest 直接调用 handler 并解析响应(断言 200)。
func callSuggest(t *testing.T, s *Server, query string) suggestTestResp {
	t.Helper()
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/storage/suggestions?"+query, nil)
	s.handleStorageSuggestions(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("status=%d body=%s", rec.Code, rec.Body.String())
	}
	var resp suggestTestResp
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("响应解析失败: %v body=%s", err, rec.Body.String())
	}
	return resp
}

// filterKind 返回指定 kind 的条目。
func filterKind(items []suggestTestItem, kind string) []suggestTestItem {
	out := []suggestTestItem{}
	for _, it := range items {
		if it.Kind == kind {
			out = append(out, it)
		}
	}
	return out
}

func newSuggestTestServer(t *testing.T) *Server {
	t.Helper()
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatalf("OpenIndex: %v", err)
	}
	t.Cleanup(func() { ix.Close() })
	return &Server{index: ix, dup: newDupScanState()}
}

// ---- 测试 ----

// TestStorageSuggestionsDuplicateSortedAndBytes 校验重复建议按浪费体积降序、
// bytes=sum-max、count 与 paths 正确。
func TestStorageSuggestionsDuplicateSortedAndBytes(t *testing.T) {
	s := newSuggestTestServer(t)
	group := func(size int64, paths ...string) dupGroup {
		g := dupGroup{Size: size}
		for _, p := range paths {
			g.Files = append(g.Files, dupFile{LibID: "lib1", Path: p, Name: BaseVirtual(p), Size: size})
		}
		return g
	}
	s.dup.groups = []dupGroup{
		group(10, "/lib1/d/1.jpg", "/lib1/d/2.jpg", "/lib1/d/3.jpg"),                 // 浪费 20
		group(100, "/lib1/e/1.mkv", "/lib1/e/2.mkv"),                                 // 浪费 100
		group(5, "/lib1/f/1.bin", "/lib1/f/2.bin", "/lib1/f/3.bin", "/lib1/f/4.bin"), // 浪费 15
		group(7, "/lib1/g/1.bin", "/lib1/g/2.bin"),                                   // 浪费 7
	}

	resp := callSuggest(t, s, "lib=lib1")
	dups := filterKind(resp.Items, "duplicate")
	if len(dups) != 4 {
		t.Fatalf("重复建议应为 4 组,得到 %d: %#v", len(dups), resp.Items)
	}
	// 降序:100,20,15,7
	wantBytes := []int64{100, 20, 15, 7}
	for i, w := range wantBytes {
		if dups[i].Bytes != w {
			t.Fatalf("第 %d 组 bytes=%d, want %d (整体顺序 %v)", i, dups[i].Bytes, w, dups)
		}
	}
	if dups[0].ID != "dup-1" || dups[0].Kind != "duplicate" {
		t.Errorf("首条 id/kind 异常: %#v", dups[0])
	}
	if dups[0].Count != 2 || len(dups[0].Paths) != 2 {
		t.Errorf("首组 count=%d paths=%v, want 2/2", dups[0].Count, dups[0].Paths)
	}
	if dups[0].Title == "" || dups[0].Detail == "" {
		t.Errorf("标题/详情不应为空: %#v", dups[0])
	}
	// g1: 3 个文件 size=10 => sum-max=20, count=3
	if dups[1].Count != 3 || dups[1].Bytes != 20 {
		t.Errorf("3 文件组 count=%d bytes=%d, want 3/20", dups[1].Count, dups[1].Bytes)
	}
	// total 只累计 duplicate 组
	if resp.TotalReclaimBytes != 142 {
		t.Errorf("totalReclaimBytes=%d, want 142", resp.TotalReclaimBytes)
	}
	if resp.GeneratedAt <= 0 {
		t.Errorf("generatedAt 应 > 0,得到 %d", resp.GeneratedAt)
	}
}

// TestStorageSuggestionsLargeThresholdAndTop10 校验大文件 500MB 阈值与 Top10 截断。
func TestStorageSuggestionsLargeThresholdAndTop10(t *testing.T) {
	s := newSuggestTestServer(t)
	now := time.Now().Unix()
	const mb = int64(1) << 20
	// 12 个 >=500MB 的文件(500..511MB)
	for i := 0; i < 12; i++ {
		size := int64(500+i) * mb
		p := "/lib1/large/l" + itoaTest(500+i) + ".bin"
		insertSuggestRow(t, s.index, "lib1", p, "video", size, now)
	}
	// 低于阈值的 499MB,不应入选
	insertSuggestRow(t, s.index, "lib1", "/lib1/large/below.bin", "video", 499*mb, now)

	resp := callSuggest(t, s, "lib=lib1")
	large := filterKind(resp.Items, "large")
	if len(large) != 10 {
		t.Fatalf("大文件建议应截断为 10 条,得到 %d", len(large))
	}
	// 降序且均 >= 500MB
	for i := 1; i < len(large); i++ {
		if large[i-1].Bytes < large[i].Bytes {
			t.Fatalf("大文件未按体积降序: %d < %d", large[i-1].Bytes, large[i].Bytes)
		}
	}
	for _, it := range large {
		if it.Bytes < 500*mb {
			t.Errorf("大文件条目低于阈值: %d", it.Bytes)
		}
	}
	// 最大的应是 511MB
	if large[0].Bytes != 511*mb {
		t.Errorf("首条应为 511MB,得到 %d", large[0].Bytes)
	}
	// 499MB 不应出现
	for _, it := range large {
		for _, p := range it.Paths {
			if p == "/lib1/large/below.bin" {
				t.Error("499MB 不应进入大文件建议(Top10 且低于阈值)")
			}
		}
	}
	// 大文件不计入 totalReclaimBytes
	if resp.TotalReclaimBytes != 0 {
		t.Errorf("大文件不应计入 totalReclaimBytes,得到 %d", resp.TotalReclaimBytes)
	}
}

// TestStorageSuggestionsStale730Days 校验 stale 的 100MB 与 730 天双重阈值。
func TestStorageSuggestionsStale730Days(t *testing.T) {
	s := newSuggestTestServer(t)
	now := time.Now().Unix()
	const day = int64(86400)
	const mb = int64(1) << 20

	insertSuggestRow(t, s.index, "lib1", "/lib1/stale/old-big.mkv", "video", 200*mb, now-800*day)    // stale
	insertSuggestRow(t, s.index, "lib1", "/lib1/stale/old-small.mkv", "video", 50*mb, now-800*day)   // 太小
	insertSuggestRow(t, s.index, "lib1", "/lib1/stale/recent-big.mkv", "video", 200*mb, now-400*day) // 太新
	insertSuggestRow(t, s.index, "lib1", "/lib1/stale/boundary.mkv", "video", 150*mb, now-731*day)   // 刚好超过 730 天

	resp := callSuggest(t, s, "lib=lib1")
	stale := filterKind(resp.Items, "stale")
	if len(stale) != 2 {
		t.Fatalf("stale 建议应为 2 条,得到 %d: %#v", len(stale), resp.Items)
	}
	// 降序:200MB 在前,150MB 在后
	if stale[0].Bytes != 200*mb || stale[1].Bytes != 150*mb {
		t.Fatalf("stale 排序/体积异常: %v", stale)
	}
	if stale[0].Count != 1 || len(stale[0].Paths) != 1 {
		t.Errorf("stale 单文件条目 count=%d paths=%v", stale[0].Count, stale[0].Paths)
	}
	// total 累计 stale 字节
	if resp.TotalReclaimBytes != 350*mb {
		t.Errorf("totalReclaimBytes=%d, want %d", resp.TotalReclaimBytes, 350*mb)
	}
	// 大文件为空
	if len(filterKind(resp.Items, "large")) != 0 {
		t.Error("不应出现大文件建议")
	}
}

// TestStorageSuggestionsLibFilter 校验 lib 过滤(单值/逗号/重复参数)对三类来源都生效。
func TestStorageSuggestionsLibFilter(t *testing.T) {
	s := newSuggestTestServer(t)
	now := time.Now().Unix()
	const mb = int64(1) << 20

	insertSuggestRow(t, s.index, "lib1", "/lib1/big1.bin", "video", 600*mb, now)
	insertSuggestRow(t, s.index, "lib2", "/lib2/big2.bin", "video", 700*mb, now)
	s.dup.groups = []dupGroup{
		{Size: 10, Files: []dupFile{
			{LibID: "lib1", Path: "/lib1/dup/a.bin", Name: "a.bin", Size: 10},
			{LibID: "lib1", Path: "/lib1/dup/b.bin", Name: "b.bin", Size: 10},
		}},
		{Size: 20, Files: []dupFile{
			{LibID: "lib2", Path: "/lib2/dup/c.bin", Name: "c.bin", Size: 20},
			{LibID: "lib2", Path: "/lib2/dup/d.bin", Name: "d.bin", Size: 20},
		}},
	}

	checkLib := func(resp suggestTestResp, wantLibs map[string]bool, wantDupTotal int64) {
		t.Helper()
		for _, it := range resp.Items {
			for _, p := range it.Paths {
				lib := p[1:] // "/lib1/..." -> "lib1/..."
				if i := indexByteTest(lib, '/'); i >= 0 {
					lib = lib[:i]
				}
				if !wantLibs[lib] {
					t.Errorf("条目 %s 路径 %s 不属于期望库 %v", it.ID, p, wantLibs)
				}
			}
		}
		if resp.TotalReclaimBytes != wantDupTotal {
			t.Errorf("totalReclaimBytes=%d, want %d (仅 duplicate)", resp.TotalReclaimBytes, wantDupTotal)
		}
	}

	// 单值 lib=lib1
	resp := callSuggest(t, s, "lib=lib1")
	checkLib(resp, map[string]bool{"lib1": true}, 10)
	if n := len(filterKind(resp.Items, "large")); n != 1 {
		t.Errorf("lib=lib1 应只有 1 个大文件,得到 %d", n)
	}
	if n := len(filterKind(resp.Items, "duplicate")); n != 1 {
		t.Errorf("lib=lib1 应只有 1 个重复组,得到 %d", n)
	}
	if filterKind(resp.Items, "large")[0].Paths[0] != "/lib1/big1.bin" {
		t.Errorf("lib=lib1 大文件路径异常: %v", filterKind(resp.Items, "large")[0].Paths)
	}

	// 逗号分隔 lib=lib1,lib2
	resp = callSuggest(t, s, "lib=lib1,lib2")
	checkLib(resp, map[string]bool{"lib1": true, "lib2": true}, 30)
	if n := len(filterKind(resp.Items, "large")); n != 2 {
		t.Errorf("lib=lib1,lib2 应有 2 个大文件,得到 %d", n)
	}
	if n := len(filterKind(resp.Items, "duplicate")); n != 2 {
		t.Errorf("lib=lib1,lib2 应有 2 个重复组,得到 %d", n)
	}

	// 重复参数 lib=lib1&lib=lib2
	resp = callSuggest(t, s, "lib=lib1&lib=lib2")
	checkLib(resp, map[string]bool{"lib1": true, "lib2": true}, 30)
	if n := len(filterKind(resp.Items, "duplicate")); n != 2 {
		t.Errorf("重复 lib 参数应等同逗号,得到 %d 个重复组", n)
	}
}

// TestStorageSuggestionsNoDoubleCountLargeStale 校验同一 path 同时命中大文件与
// stale 时,totalReclaimBytes 只计一次(大文件不计,stale 计入)。
func TestStorageSuggestionsNoDoubleCountLargeStale(t *testing.T) {
	s := newSuggestTestServer(t)
	now := time.Now().Unix()
	const mb = int64(1) << 20
	// 600MB 且 800 天未改动:同时是大文件与 stale
	insertSuggestRow(t, s.index, "lib1", "/lib1/huge-old.mkv", "video", 600*mb, now-800*86400)

	resp := callSuggest(t, s, "lib=lib1")
	if n := len(filterKind(resp.Items, "large")); n != 1 {
		t.Fatalf("应命中 1 个大文件,得到 %d", n)
	}
	if n := len(filterKind(resp.Items, "stale")); n != 1 {
		t.Fatalf("应命中 1 条 stale,得到 %d", n)
	}
	// 只按 stale 计一次 600MB,不是 1.2GB
	if resp.TotalReclaimBytes != 600*mb {
		t.Errorf("totalReclaimBytes=%d, want %d(同 path 只计一次)", resp.TotalReclaimBytes, 600*mb)
	}
}

// TestStorageSuggestionsEmptyIndex 校验空索引返回空列表且 200(不是 503)。
func TestStorageSuggestionsEmptyIndex(t *testing.T) {
	s := newSuggestTestServer(t)
	resp := callSuggest(t, s, "")
	if len(resp.Items) != 0 {
		t.Fatalf("空索引应返回空列表,得到 %#v", resp.Items)
	}
	if resp.TotalReclaimBytes != 0 {
		t.Errorf("空索引 totalReclaimBytes=%d, want 0", resp.TotalReclaimBytes)
	}
	if resp.GeneratedAt <= 0 {
		t.Errorf("generatedAt 应 > 0,得到 %d", resp.GeneratedAt)
	}
}

// TestStorageSuggestionsNilIndex 校验索引未启用时也返回 200 空列表(不 503)。
func TestStorageSuggestionsNilIndex(t *testing.T) {
	s := &Server{}
	rec := httptest.NewRecorder()
	s.handleStorageSuggestions(rec, httptest.NewRequest(http.MethodGet, "/api/storage/suggestions", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("status=%d body=%s, want 200", rec.Code, rec.Body.String())
	}
	var resp suggestTestResp
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("解析失败: %v", err)
	}
	if len(resp.Items) != 0 {
		t.Errorf("应返回空列表,得到 %#v", resp.Items)
	}
}

// ---- 极简字符串辅助(避免引入额外依赖) ----

func itoaTest(n int) string {
	if n == 0 {
		return "0"
	}
	var buf [20]byte
	i := len(buf)
	for n > 0 {
		i--
		buf[i] = byte('0' + n%10)
		n /= 10
	}
	return string(buf[i:])
}

func indexByteTest(s string, b byte) int {
	for i := 0; i < len(s); i++ {
		if s[i] == b {
			return i
		}
	}
	return -1
}
