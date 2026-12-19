package main

import (
	"encoding/json"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestNormalizeSpaceDropDir(t *testing.T) {
	cases := []struct {
		in   string
		want string
		bad  bool
	}{
		{"", spaceDropDefault, false},
		{"  ", spaceDropDefault, false},
		{"Chat/my_device", "Chat/my_device", false},
		{`Photos\设备\备份`, "Photos/设备/备份", false},
		{"/etc/passwd", "", true},
		{`C:\Windows`, "", true},
		{"a/../b", "", true},
		{"a//b", "", true},
		{"a: b", "", true},
		{"bad|name", "", true},
		{strings.Repeat("a/", 10), "", true},
	}
	for _, c := range cases {
		got, err := normalizeSpaceDropDir(c.in)
		if c.bad {
			if err == nil {
				t.Errorf("normalize(%q) 应拒绝, got %q", c.in, got)
			}
			continue
		}
		if err != nil || got != c.want {
			t.Errorf("normalize(%q) = %q, %v; want %q", c.in, got, err, c.want)
		}
	}
}

func TestSpaceDropDirSetGet(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")

	// 默认
	rec := convDo(t, alice, http.MethodGet, "/api/space/drop-dir", nil, "dev-a", s.handleSpaceDropDirGet)
	if rec.Code != http.StatusOK {
		t.Fatalf("get status=%d body=%s", rec.Code, rec.Body.String())
	}
	var got map[string]any
	if err := json.Unmarshal(rec.Body.Bytes(), &got); err != nil {
		t.Fatal(err)
	}
	if got["dir"] != spaceDropDefault {
		t.Fatalf("默认落盘目录 = %v", got["dir"])
	}

	// 设置后立即建好目录。
	rec = convDo(t, alice, http.MethodPost, "/api/space/drop-dir",
		map[string]any{"dir": "Chat/工作"}, "dev-a", s.handleSpaceDropDirSet)
	if rec.Code != http.StatusOK {
		t.Fatalf("set status=%d body=%s", rec.Code, rec.Body.String())
	}
	rec = convDo(t, alice, http.MethodGet, "/api/space/drop-dir", nil, "dev-a", s.handleSpaceDropDirGet)
	if err := json.Unmarshal(rec.Body.Bytes(), &got); err != nil || got["dir"] != "Chat/工作" {
		t.Fatalf("回读落盘目录 = %v, %v", got["dir"], err)
	}
	abs := s.spaceDropAbsDir(spaceOwnerFromSession(alice), "Chat/工作")
	if st, err := os.Stat(abs); err != nil || !st.IsDir() {
		t.Fatalf("落盘目录未创建: %s err=%v", abs, err)
	}

	// 非法路径拒绝。
	rec = convDo(t, alice, http.MethodPost, "/api/space/drop-dir",
		map[string]any{"dir": "../escape"}, "dev-a", s.handleSpaceDropDirSet)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("非法路径应 400, got %d", rec.Code)
	}
}

// spaceOwnerFromSession 与 handler 的 spaceOwner(r) 等价:测试里直接按 session 构造 key。
func spaceOwnerFromSession(ses *Session) string {
	return "id:" + ses.UserID
}

// 落盘目录选择器依赖的目录浏览/新建接口:列出根与子目录、拒绝越界路径。
func TestSpaceDropDirListAndMkdir(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")

	// 新建两级目录。
	for _, dir := range []string{"Chat", "Chat/工作", "Photos"} {
		rec := convDo(t, alice, http.MethodPost, "/api/space/drop-dir/mkdir",
			map[string]any{"dir": dir}, "dev-a", s.handleSpaceDropDirMkdir)
		if rec.Code != http.StatusOK {
			t.Fatalf("mkdir %q status=%d body=%s", dir, rec.Code, rec.Body.String())
		}
	}
	// 越界路径拒绝。
	rec := convDo(t, alice, http.MethodPost, "/api/space/drop-dir/mkdir",
		map[string]any{"dir": "../escape"}, "dev-a", s.handleSpaceDropDirMkdir)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("mkdir 越界应 400, got %d", rec.Code)
	}

	type listResp struct {
		Path    string `json:"path"`
		Parent  string `json:"parent"`
		Root    bool   `json:"root"`
		Current string `json:"current"`
		Dirs    []struct {
			Name string `json:"name"`
			Path string `json:"path"`
		} `json:"dirs"`
	}
	// 根目录只列出直接子目录(不递归),按名称排序。
	rec = convDo(t, alice, http.MethodGet, "/api/space/drop-dir/list", nil, "dev-a", s.handleSpaceDropDirList)
	if rec.Code != http.StatusOK {
		t.Fatalf("list status=%d body=%s", rec.Code, rec.Body.String())
	}
	var root listResp
	decodeJSON(t, rec, &root)
	if !root.Root || root.Path != "" || root.Parent != "" {
		t.Fatalf("根列表元信息不对: %+v", root)
	}
	if root.Current != spaceDropDefault {
		t.Fatalf("current 应为默认目录, got %q", root.Current)
	}
	if len(root.Dirs) != 2 || root.Dirs[0].Path != "Chat" || root.Dirs[1].Path != "Photos" {
		t.Fatalf("根列表应只有 Chat/Photos, got %+v", root.Dirs)
	}

	// 进入子目录:列出 Chat/工作,parent 指回根。
	rec = convDo(t, alice, http.MethodGet, "/api/space/drop-dir/list?path="+url.QueryEscape("Chat"), nil, "dev-a", s.handleSpaceDropDirList)
	if rec.Code != http.StatusOK {
		t.Fatalf("list Chat status=%d body=%s", rec.Code, rec.Body.String())
	}
	var sub listResp
	decodeJSON(t, rec, &sub)
	if sub.Root || sub.Path != "Chat" || sub.Parent != "" {
		t.Fatalf("Chat 列表元信息不对: %+v", sub)
	}
	if len(sub.Dirs) != 1 || sub.Dirs[0].Name != "工作" || sub.Dirs[0].Path != "Chat/工作" {
		t.Fatalf("Chat 下应只有 工作, got %+v", sub.Dirs)
	}
	rec = convDo(t, alice, http.MethodGet, "/api/space/drop-dir/list?path="+url.QueryEscape("Chat/工作"), nil, "dev-a", s.handleSpaceDropDirList)
	decodeJSON(t, rec, &sub)
	if sub.Parent != "Chat" {
		t.Fatalf("Chat/工作 的 parent 应为 Chat, got %q", sub.Parent)
	}
	// 越界 path 拒绝。
	rec = convDo(t, alice, http.MethodGet, "/api/space/drop-dir/list?path="+url.QueryEscape("../x"), nil, "dev-a", s.handleSpaceDropDirList)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("list 越界应 400, got %d", rec.Code)
	}
}

func TestSpaceDropMirrorsAttachment(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	owner := spaceOwnerFromSession(alice)

	// 设置落盘目录
	rec := convDo(t, alice, http.MethodPost, "/api/space/drop-dir",
		map[string]any{"dir": "Chat/镜像"}, "dev-a", s.handleSpaceDropDirSet)
	if rec.Code != http.StatusOK {
		t.Fatalf("set dir status=%d", rec.Code)
	}

	// 直接构造一个已上传的真实附件(非 vpath 链接),写入私有 filesDir。
	sp := s.spaceStore()
	attID := randHex(16)
	if err := os.WriteFile(sp.filePath(attID), []byte("hello-drop"), 0o644); err != nil {
		t.Fatal(err)
	}
	att := spaceAttachment{ID: attID, Name: "照片.png", Size: 10, Mime: "image/png", Created: time.Now().Unix()}

	s.mirrorSpaceAttachments(sp, owner, []spaceAttachment{att})

	abs := s.spaceDropAbsDir(owner, "Chat/镜像")
	got, err := os.ReadFile(filepath.Join(abs, "照片.png"))
	if err != nil || string(got) != "hello-drop" {
		t.Fatalf("落盘副本缺失或内容错误: %q err=%v", got, err)
	}

	// 同名再落一次应生成 -2,不覆盖。
	s.mirrorSpaceAttachments(sp, owner, []spaceAttachment{att})
	if _, err := os.Stat(filepath.Join(abs, "照片-2.png")); err != nil {
		t.Fatalf("同名副本应生成 -2: %v", err)
	}
	orig, _ := os.ReadFile(filepath.Join(abs, "照片.png"))
	if string(orig) != "hello-drop" {
		t.Fatalf("原副本被覆盖: %q", orig)
	}
}
