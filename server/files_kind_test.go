package main

// 「我的文件 → 按类型」跨库查询的单测:类型归一到 SQL、MediaHide 排除、分页与统计。
import (
	"encoding/json"
	"net/http/httptest"
	"sort"
	"testing"
)

func TestFilesKindWhere(t *testing.T) {
	cases := []struct {
		kind     string
		wantSQL  bool
		wantArgs int
	}{
		{"video", true, 1},
		{"image", true, 1},
		{"audio", true, 1},
		{"doc", true, 0},
		{"archive", true, 0},
		{"other", true, 0},
		{"", false, 0},
		{"bogus", false, 0},
	}
	for _, c := range cases {
		sql, args := filesKindWhere(c.kind)
		if (sql != "") != c.wantSQL {
			t.Fatalf("kind=%q sql=%q, wantSQL=%v", c.kind, sql, c.wantSQL)
		}
		if len(args) != c.wantArgs {
			t.Fatalf("kind=%q args=%d, want %d", c.kind, len(args), c.wantArgs)
		}
	}
}

func TestFilesKindHiddenClauseEscapesLike(t *testing.T) {
	clause, args := filesKindHiddenClause([]string{"/lib1/照片 100%/sub"})
	if clause == "" {
		t.Fatal("clause 不应为空")
	}
	if len(args) != 2 {
		t.Fatalf("args = %d, want 2", len(args))
	}
	if got, ok := args[1].(string); !ok || got == "" || got[len(got)-2:] != "/%" {
		t.Fatalf("LIKE 参数 = %#v,应以 /%% 结尾", args[1])
	}
	if s, _ := args[1].(string); s == "/lib1/照片 100%/sub/%" {
		t.Fatal("LIKE 参数未转义 %")
	}
	if clause, _ := filesKindHiddenClause(nil); clause != "" {
		t.Fatalf("空前缀应返回空条件,得到 %q", clause)
	}
}

func newFilesKindTestServer(t *testing.T) *Server {
	t.Helper()
	dir := t.TempDir()
	ix, err := OpenIndex(dir)
	if err != nil {
		t.Fatalf("OpenIndex: %v", err)
	}
	t.Cleanup(func() { _ = ix.Close() })
	rows := [][6]any{
		{"/lib1/文档/报告.pdf", "/lib1/文档", "报告.pdf", 1024, "other"},
		{"/lib1/文档/说明.txt", "/lib1/文档", "说明.txt", 32, "other"},
		{"/lib1/压缩/备份.zip", "/lib1/压缩", "备份.zip", 2048, "other"},
		{"/lib1/视频/电影.mp4", "/lib1/视频", "电影.mp4", 4096, "video"},
		{"/lib2/私有/秘密.pdf", "/lib2/私有", "秘密.pdf", 512, "other"},
		{"/lib2/音乐/歌.flac", "/lib2/音乐", "歌.flac", 8192, "audio"},
	}
	for _, r := range rows {
		if _, err := ix.db.Exec(
			`INSERT INTO files(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time)
			 VALUES(?,?,?,?,0,?,?,?,?)`,
			// lib_id 从 path 前缀取
			libIDOf(r[0].(string)), r[0], r[1], r[2], r[3], int64(1700000000), r[4], int64(1700000000),
		); err != nil {
			t.Fatalf("insert: %v", err)
		}
	}
	cfg := &Config{
		Libraries: []Library{
			{ID: "lib1", Name: "媒体库", Path: t.TempDir()},
			{ID: "lib2", Name: "归档", Path: t.TempDir(), MediaHide: []string{"私有"}},
		},
	}
	return &Server{cfg: cfg, index: ix}
}

func callFilesByKind(t *testing.T, s *Server, query string) (int, map[string]any, []filesKindHit) {
	t.Helper()
	rec := httptest.NewRecorder()
	req := httptest.NewRequest("GET", "/api/files/by-kind?"+query, nil)
	s.handleFilesByKind(rec, req)
	var body map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &body)
	var typed struct {
		Items []filesKindHit `json:"items"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &typed)
	return rec.Code, body, typed.Items
}

func pathsOf(items []filesKindHit) []string {
	out := make([]string, 0, len(items))
	for _, it := range items {
		out = append(out, it.VPath)
	}
	sort.Strings(out)
	return out
}

func TestHandleFilesByKindDocExcludesMediaHide(t *testing.T) {
	s := newFilesKindTestServer(t)
	code, body, items := callFilesByKind(t, s, "kind=doc")
	if code != 200 {
		t.Fatalf("status = %d body=%v", code, body)
	}
	// lib2/私有 被 MediaHide 隐藏,只剩 lib1 的两份文档
	if got, want := pathsOf(items), []string{"/lib1/文档/报告.pdf", "/lib1/文档/说明.txt"}; len(got) != len(want) {
		t.Fatalf("文档 %v, want %v", got, want)
	} else {
		for i := range want {
			if got[i] != want[i] {
				t.Fatalf("文档 %v, want %v", got, want)
			}
		}
	}
	if total, _ := body["total"].(float64); int(total) != 2 {
		t.Fatalf("total = %v, want 2", body["total"])
	}
	if items[0].LibName == "" || items[0].Dir == "" {
		t.Fatalf("应带库名与目录: %+v", items[0])
	}
}

func TestHandleFilesByKindKindsAndPaging(t *testing.T) {
	s := newFilesKindTestServer(t)
	if _, _, items := callFilesByKind(t, s, "kind=video"); len(items) != 1 || items[0].Name != "电影.mp4" {
		t.Fatalf("视频 = %+v", items)
	}
	if _, _, items := callFilesByKind(t, s, "kind=audio"); len(items) != 1 || items[0].LibName != "归档" {
		t.Fatalf("音频 = %+v", items)
	}
	if _, _, items := callFilesByKind(t, s, "kind=archive"); len(items) != 1 || items[0].Name != "备份.zip" {
		t.Fatalf("压缩包 = %+v", items)
	}
	// other = 既不是文档也不是压缩包的视频/音频/其它
	if _, _, items := callFilesByKind(t, s, "kind=bogus"); len(items) != 0 {
		t.Fatalf("非法 kind 应无结果")
	}
	code, body, items := callFilesByKind(t, s, "kind=doc&limit=1&offset=1")
	if code != 200 || len(items) != 1 {
		t.Fatalf("分页 items=%d code=%d", len(items), code)
	}
	if total, _ := body["total"].(float64); int(total) != 2 {
		t.Fatalf("分页时 total 仍应是 2,得到 %v", body["total"])
	}
	if _, _, items := callFilesByKind(t, s, "kind=doc&lib=lib2"); len(items) != 0 {
		t.Fatalf("lib2 的文档全部被 MediaHide 隐藏,应无结果,得到 %+v", items)
	}
}
