package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"testing"
)

// /api/media/doc 与 /api/media/doc/asset 必须和 /api/raw 一样过
// 保险箱 / 排除目录 / 回收站三道只读守卫,否则可绕过隐藏目录直接读正文。
func TestDocEndpointsRespectHiddenGuards(t *testing.T) {
	s := newReadableGuardServer(t)
	root := s.cfg.Libraries[0].Path
	files := []string{
		"正常/a.txt", "正常/a.epub",
		"excluded/secret.txt", "excluded/secret.epub",
		".linNasVault/vault.txt", ".linNasVault/vault.epub",
		".linNasTrash/old.txt", ".linNasTrash/old.epub",
	}
	for _, rel := range files {
		writeReadableGuardFile(t, root, rel)
	}

	normal := guardGet(s, s.handleDocRead, "/api/media/doc?vpath="+url.QueryEscape("/lib1/正常/a.txt"))
	if normal.Code != http.StatusOK {
		t.Fatalf("正常文档应可读: %d %s", normal.Code, normal.Body.String())
	}
	denied := []string{
		"/lib1/excluded/secret.txt",
		"/lib1/.linNasVault/vault.txt",
		"/lib1/.linNasTrash/old.txt",
	}
	for _, vp := range denied {
		rec := guardGet(s, s.handleDocRead, "/api/media/doc?vpath="+url.QueryEscape(vp))
		if rec.Code != http.StatusForbidden {
			t.Errorf("handleDocRead %s => %d, want 403", vp, rec.Code)
		}
	}

	id := "0123456789abcdef"
	for _, vp := range []string{
		"/lib1/excluded/secret.epub",
		"/lib1/.linNasVault/vault.epub",
		"/lib1/.linNasTrash/old.epub",
	} {
		rec := guardGet(s, s.handleDocAsset,
			"/api/media/doc/asset?vpath="+url.QueryEscape(vp)+"&id="+id)
		if rec.Code != http.StatusForbidden {
			t.Errorf("handleDocAsset %s => %d, want 403", vp, rec.Code)
		}
	}
}

// 直接请求 /api/ls?vpath=/lib1/.linNasTrash 不能列出回收站物理目录与 .meta。
func TestListRejectsTrashDirectory(t *testing.T) {
	s := newReadableGuardServer(t)
	root := s.cfg.Libraries[0].Path
	writeReadableGuardFile(t, root, ".linNasTrash/.meta/x.json")

	if rec := guardGet(s, s.handleList, "/api/ls?vpath="+url.QueryEscape("/lib1")); rec.Code != http.StatusOK {
		t.Fatalf("存储库根目录应可列: %d %s", rec.Code, rec.Body.String())
	}
	for _, vp := range []string{"/lib1/.linNasTrash", "/lib1/.linNasTrash/.meta", "/lib1/.linNasTrash/old.mp4"} {
		rec := guardGet(s, s.handleList, "/api/ls?vpath="+url.QueryEscape(vp))
		if rec.Code != http.StatusForbidden {
			t.Errorf("handleList %s => %d, want 403", vp, rec.Code)
		}
	}
}

// 收藏入口不能接受保险箱 / 排除目录 / 回收站里的路径。
func TestFavoritesAddRejectsHiddenPaths(t *testing.T) {
	s := newReadableGuardServer(t)
	root := s.cfg.Libraries[0].Path
	writeReadableGuardFile(t, root, ".linNasVault/vault.mp4")
	s.favorites = newFavoriteStore(t.TempDir())

	post := func(vpath string) *httptest.ResponseRecorder {
		body, _ := json.Marshal(map[string]string{"vpath": vpath})
		rec := httptest.NewRecorder()
		req := httptest.NewRequest(http.MethodPost, "/api/favorites", strings.NewReader(string(body)))
		s.handleFavoritesAdd(rec, req)
		return rec
	}
	hidden := []string{
		"/lib1/excluded/secret.mp4",
		"/lib1/.linNasVault/vault.mp4",
		"/lib1/.linNasTrash/old.mp4",
	}
	for _, vp := range hidden {
		if rec := post(vp); rec.Code != http.StatusForbidden {
			t.Errorf("favorites add %s => %d, want 403", vp, rec.Code)
		}
	}
	if items := s.favorites.list("guest"); len(items) != 0 {
		t.Fatalf("隐藏路径不应写入收藏: %+v", items)
	}
	if rec := post("/lib1/正常/ok.mp4"); rec.Code != http.StatusOK {
		t.Fatalf("正常收藏应成功: %d %s", rec.Code, rec.Body.String())
	}
}

// 合集封面不能引用排除目录里的图片(之前只挡了保险箱与回收站)。
func TestCollectionCoverRejectsExcluded(t *testing.T) {
	s := newReadableGuardServer(t)
	root := s.cfg.Libraries[0].Path
	writeReadableGuardFile(t, root, "excluded/cover.jpg")
	s.collections = newCollectionStore(t.TempDir())
	c, err := s.collections.create("guest", "测试合集")
	if err != nil {
		t.Fatal(err)
	}
	body, _ := json.Marshal(map[string]any{"id": c.ID, "cover": "/lib1/excluded/cover.jpg"})
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodPost, "/api/collections/update", strings.NewReader(string(body)))
	s.handleCollectionsUpdate(rec, req)
	if rec.Code != http.StatusBadRequest {
		t.Fatalf("排除目录封面应被拒绝: %d %s", rec.Code, rec.Body.String())
	}
	got, ok := s.collections.get("guest", c.ID)
	if !ok || got.Cover != "" {
		t.Fatalf("封面不应被写入: %+v", got)
	}
}

// 外置工具激活也不能对隐藏路径签发票据(否则会下发一个注定 403 的深链,
// 还会把隐藏路径是否存在暴露给非管理员)。
func TestToolTargetFileRejectsHiddenPaths(t *testing.T) {
	s := newReadableGuardServer(t)
	root := s.cfg.Libraries[0].Path
	writeReadableGuardFile(t, root, ".linNasVault/vault.mkv")
	for _, vp := range []string{
		"/lib1/excluded/secret.mp4",
		"/lib1/.linNasVault/vault.mkv",
		"/lib1/.linNasTrash/old.mp4",
	} {
		if err := s.requireToolTargetFile(vp); err == nil {
			t.Errorf("隐藏路径不应允许激活工具: %s", vp)
		}
	}
	if err := s.requireToolTargetFile("/lib1/正常/ok.mp4"); err != nil {
		t.Errorf("正常文件应允许激活: %v", err)
	}
}

// 原文件名接近系统组件上限时,入回收站 / 列表 / 恢复都应使用同一个截断后的物理名,
// 完整原名由 meta 保存,恢复回原位置仍是原文件名。
func TestTrashLongFilenameRoundTrip(t *testing.T) {
	dir := t.TempDir()
	libDir := filepath.Join(dir, "lib")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
		t.Fatal(err)
	}
	lib := &Library{ID: "lib1", Name: "lib", Path: libDir, Enabled: true}
	s := &Server{cfg: &Config{DataDir: dir, Libraries: []Library{*lib}}}

	base := strings.Repeat("a", 240)
	if runtime.GOOS == "windows" {
		base = strings.Repeat("长", 232)
	}
	name := base + ".txt"
	p := filepath.Join(libDir, name)
	mustWrite(t, p, "long-name-content")
	if trashNameUnits(name) > 250 {
		t.Fatalf("测试文件名本身已超过 250 单位: %d", trashNameUnits(name))
	}

	if _, err := s.moveToTrash(lib, p); err != nil {
		t.Fatalf("moveToTrash 长文件名失败: %v", err)
	}
	td := trashDirForLib(*lib)
	ents, err := os.ReadDir(td)
	if err != nil {
		t.Fatal(err)
	}
	var physical string
	for _, e := range ents {
		if e.Name() != ".meta" {
			physical = e.Name()
		}
	}
	if physical == "" {
		t.Fatal("回收站里没有文件")
	}
	if u := trashNameUnits(physical); u > 250 {
		t.Fatalf("回收站物理文件名仍超限: %d", u)
	}
	items := s.listTrash("lib1")
	if len(items) != 1 || items[0].Name != name {
		t.Fatalf("列表应显示完整原名: %+v", items)
	}

	body, _ := json.Marshal(map[string]string{"id": items[0].ID, "lib": "lib1"})
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodPost, "/api/trash/restore", strings.NewReader(string(body)))
	s.handleTrashRestore(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("恢复长文件名失败: %d %s", rec.Code, rec.Body.String())
	}
	raw, err := os.ReadFile(p)
	if err != nil || string(raw) != "long-name-content" {
		t.Fatalf("恢复后的文件内容不对: err=%v content=%q", err, raw)
	}
}

// beforeDownloadCancel 可能被并发调用(多个端同时点取消),不能重复 close 通道。
func TestBeforeDownloadCancelConcurrent(t *testing.T) {
	s := &Server{downloads: newDownloadManager(t.TempDir())}
	job := &zipGenJob{cancel: make(chan struct{})}
	s.downloads.jobs["task-1"] = job
	var wg sync.WaitGroup
	for i := 0; i < 16; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			s.beforeDownloadCancel("task-1")
		}()
	}
	wg.Wait()
	select {
	case <-job.cancel:
	default:
		t.Fatal("取消信号应已关闭")
	}
}
