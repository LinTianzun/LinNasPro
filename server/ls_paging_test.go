package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

// newListTestServer 造一个 25 个文件的库,用于验证 /api/ls 的分页与 total。
func newListTestServer(t *testing.T, files int) *Server {
	t.Helper()
	root := t.TempDir()
	libDir := filepath.Join(root, "library")
	if err := os.MkdirAll(filepath.Join(libDir, "子目录"), 0o755); err != nil {
		t.Fatal(err)
	}
	for i := 0; i < files; i++ {
		name := filepath.Join(libDir, "f"+pad3(i)+".txt")
		if err := os.WriteFile(name, []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	s := &Server{cfg: &Config{
		DataDir:   root,
		Libraries: []Library{{ID: "lib1", Name: "测试库", Path: libDir, Enabled: true}},
	}}
	return s
}

func pad3(n int) string {
	s := "000"
	d := []byte(s)
	for i, c := 2, n; c > 0 && i >= 0; i, c = i-1, c/10 {
		d[i] = byte('0' + c%10)
	}
	return string(d)
}

func doList(t *testing.T, s *Server, query string) lsResp {
	t.Helper()
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/ls?"+query, nil)
	s.handleList(rec, req)
	if rec.Code != 200 {
		t.Fatalf("status = %d, body = %s", rec.Code, rec.Body.String())
	}
	var resp lsResp
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode: %v", err)
	}
	return resp
}

func TestListTotalWithoutPaging(t *testing.T) {
	s := newListTestServer(t, 25)
	resp := doList(t, s, "vpath=/lib1")
	if resp.Total != 26 { // 25 个文件 + 1 个子目录
		t.Fatalf("total = %d, want 26", resp.Total)
	}
	if len(resp.Entries) != 26 {
		t.Fatalf("entries = %d, want 全量 26", len(resp.Entries))
	}
	if resp.Limit != 0 || resp.Offset != 0 {
		t.Fatalf("分页参数应回显 0,得到 offset=%d limit=%d", resp.Offset, resp.Limit)
	}
}

func TestListPaging(t *testing.T) {
	s := newListTestServer(t, 25)
	first := doList(t, s, "vpath=/lib1&offset=0&limit=10")
	if first.Total != 26 || len(first.Entries) != 10 || first.Offset != 0 || first.Limit != 10 {
		t.Fatalf("第一页不对: total=%d len=%d off=%d lim=%d", first.Total, len(first.Entries), first.Offset, first.Limit)
	}
	// 目录优先:第一页应是「子目录」+ 前 9 个文件
	if !first.Entries[0].IsDir {
		t.Fatalf("第一页第一条应为目录,得到 %q", first.Entries[0].Name)
	}
	last := doList(t, s, "vpath=/lib1&offset=20&limit=10")
	if last.Total != 26 || len(last.Entries) != 6 {
		t.Fatalf("末页应为 6 条剩余,得到 total=%d len=%d", last.Total, len(last.Entries))
	}
	// 越界 offset 返回空页而不是报错
	beyond := doList(t, s, "vpath=/lib1&offset=999&limit=10")
	if beyond.Total != 26 || len(beyond.Entries) != 0 {
		t.Fatalf("越界页 total=%d len=%d", beyond.Total, len(beyond.Entries))
	}
	// 非法 limit 视作不分页
	bad := doList(t, s, "vpath=/lib1&limit=abc")
	if len(bad.Entries) != 26 {
		t.Fatalf("非法 limit 应退化为全量,得到 %d", len(bad.Entries))
	}
}

func TestListPagingPagesAreStable(t *testing.T) {
	s := newListTestServer(t, 25)
	seen := map[string]bool{}
	for off := 0; off < 30; off += 5 {
		page := doList(t, s, "vpath=/lib1&offset="+itoa(off)+"&limit=5")
		for _, e := range page.Entries {
			if seen[e.Name] {
				t.Fatalf("条目 %q 在分页里重复出现", e.Name)
			}
			seen[e.Name] = true
		}
	}
	if len(seen) != 26 {
		t.Fatalf("分页累计条目 = %d, want 26", len(seen))
	}
}

// TestListPagingHugeLimitDoesNotOverflow 回归:limit=MaxInt 时 off+limit 会整数溢出
// 变负数,切片越界 panic。任何 offset 下都必须安全返回。
func TestListPagingHugeLimitDoesNotOverflow(t *testing.T) {
	s := newListTestServer(t, 25)
	for _, tc := range []struct {
		query string
		want  int
	}{
		{"vpath=/lib1&limit=9223372036854775807", 26},
		{"vpath=/lib1&offset=1&limit=9223372036854775807", 25},
	} {
		resp := doList(t, s, tc.query)
		if resp.Total != 26 {
			t.Fatalf("%s: total = %d, want 26", tc.query, resp.Total)
		}
		if len(resp.Entries) != tc.want {
			t.Fatalf("%s: entries = %d, want %d", tc.query, len(resp.Entries), tc.want)
		}
	}
}
