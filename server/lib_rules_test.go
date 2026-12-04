package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

// newLibRulesServer 造一个只有 lib1 的最小服务端(根目录为临时目录)。
func newLibRulesServer(t *testing.T, lib *Library) (*Server, string) {
	t.Helper()
	dir := t.TempDir()
	root := filepath.Join(dir, "libroot")
	if err := os.MkdirAll(root, 0o755); err != nil {
		t.Fatalf("MkdirAll: %v", err)
	}
	lib.Path = root
	cfg := &Config{DataDir: dir, Libraries: []Library{*lib}}
	s := &Server{cfg: cfg}
	return s, dir
}

func postLibUpdate(t *testing.T, s *Server, body map[string]any) (*httptest.ResponseRecorder, map[string]any) {
	t.Helper()
	raw, err := json.Marshal(body)
	if err != nil {
		t.Fatalf("marshal: %v", err)
	}
	req := httptest.NewRequest(http.MethodPost, "/api/libs/update", bytes.NewReader(raw))
	rec := httptest.NewRecorder()
	s.handleLibUpdate(rec, req)
	var out map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &out)
	return rec, out
}

// 排除规则:归一化、拒绝越界,且不影响其它字段(关闭开关不应被误重置)。
func TestLibUpdateExcludeRules(t *testing.T) {
	s, _ := newLibRulesServer(t, &Library{ID: "lib1", Name: "磁盘", Enabled: true, ReadOnly: true})
	rec, _ := postLibUpdate(t, s, map[string]any{
		"id":       "lib1",
		"name":     "磁盘",
		"path":     s.cfg.Libraries[0].Path,
		"readOnly": true,
		"enabled":  true,
		"exclude":  []string{"U盘备份", "/临时/", "..\\etc", "a/../b", "", "  "},
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d body=%s", rec.Code, rec.Body.String())
	}
	lib := s.cfg.LibraryByID("lib1")
	if lib == nil {
		t.Fatal("lib1 disappeared")
	}
	got := lib.Exclude
	want := []string{"U盘备份", "临时"}
	if len(got) != len(want) {
		t.Fatalf("Exclude = %#v, want %#v", got, want)
	}
	for i := range want {
		if got[i] != want[i] {
			t.Fatalf("Exclude = %#v, want %#v", got, want)
		}
	}
	if !lib.ReadOnly || !lib.Enabled {
		t.Fatalf("readOnly/enabled 被重置: readOnly=%v enabled=%v", lib.ReadOnly, lib.Enabled)
	}
}

// 媒体库隐藏:祖先覆盖后代、去重、拒绝越界,并落盘到 config.json。
func TestLibUpdateMediaHideRules(t *testing.T) {
	s, dir := newLibRulesServer(t, &Library{ID: "lib1", Name: "磁盘", Enabled: true})
	rec, _ := postLibUpdate(t, s, map[string]any{
		"id":        "lib1",
		"path":      s.cfg.Libraries[0].Path,
		"mediaHide": []string{"照片/私密", "照片", "音乐/旧/", "../escape", "音频\\老歌"},
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d body=%s", rec.Code, rec.Body.String())
	}
	lib := s.cfg.LibraryByID("lib1")
	got := lib.MediaHide
	want := []string{"照片", "音乐/旧", "音频/老歌"}
	if len(got) != len(want) {
		t.Fatalf("MediaHide = %#v, want %#v", got, want)
	}
	for i := range want {
		if got[i] != want[i] {
			t.Fatalf("MediaHide = %#v, want %#v", got, want)
		}
	}

	// 未传 mediaHide 时保持原值。
	postLibUpdate(t, s, map[string]any{
		"id":      "lib1",
		"path":    s.cfg.Libraries[0].Path,
		"exclude": []string{"临时"},
	})
	if len(lib.MediaHide) != 3 {
		t.Fatalf("MediaHide 被意外清空: %#v", lib.MediaHide)
	}

	// 落盘:重新读取配置应还原两份规则。
	cfg, err := LoadConfig(dir)
	if err != nil {
		t.Fatalf("LoadConfig: %v", err)
	}
	reloaded := cfg.LibraryByID("lib1")
	if reloaded == nil {
		t.Fatal("lib1 未落盘")
	}
	if len(reloaded.MediaHide) != 3 || reloaded.MediaHide[0] != "照片" {
		t.Fatalf("落盘 MediaHide = %#v", reloaded.MediaHide)
	}
	if len(reloaded.Exclude) != 1 || reloaded.Exclude[0] != "临时" {
		t.Fatalf("落盘 Exclude = %#v", reloaded.Exclude)
	}
}

// 清空两类规则:传空数组应得到空列表(而不是"没传就不改")。
func TestLibUpdateClearsRules(t *testing.T) {
	s, _ := newLibRulesServer(t, &Library{
		ID: "lib1", Name: "磁盘", Enabled: true,
		Exclude:   []string{"U盘备份"},
		MediaHide: []string{"照片"},
	})
	rec, _ := postLibUpdate(t, s, map[string]any{
		"id":        "lib1",
		"path":      s.cfg.Libraries[0].Path,
		"exclude":   []string{},
		"mediaHide": []string{},
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d body=%s", rec.Code, rec.Body.String())
	}
	lib := s.cfg.LibraryByID("lib1")
	if len(lib.Exclude) != 0 {
		t.Fatalf("Exclude = %#v, want empty", lib.Exclude)
	}
	// MediaHide 目前以 nil 表示空,长度同样为 0。
	if len(lib.MediaHide) != 0 {
		t.Fatalf("MediaHide = %#v, want empty", lib.MediaHide)
	}
}
