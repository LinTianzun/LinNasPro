package main

// 「隐藏 = 完全隐藏」的单测:被 MediaHide 标记的文件/目录,除了「我的文件」浏览,
// 在搜索、最近播放、任务中心、操作日志、存储分析里都不得出现。
import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func newHiddenTestServer(t *testing.T) *Server {
	t.Helper()
	dir := t.TempDir()
	ix, err := OpenIndex(dir)
	if err != nil {
		t.Fatalf("OpenIndex: %v", err)
	}
	t.Cleanup(func() { _ = ix.Close() })
	rows := [][6]any{
		{"/lib1/视频/旅行.mp4", "/lib1/视频", "旅行.mp4", 4096, "video"},
		{"/lib2/私有/秘密.mp4", "/lib2/私有", "秘密.mp4", 8192, "video"},
		{"/lib2/私有/秘密.pdf", "/lib2/私有", "秘密.pdf", 512, "other"},
	}
	for _, r := range rows {
		if _, err := ix.db.Exec(
			`INSERT INTO files(lib_id,path,parent,name,is_dir,size,mod_time,kind)
			 VALUES(?,?,?,?,0,?,?,?)`,
			libIDOf(r[0].(string)), r[0], r[1], r[2], r[3], int64(1700000000), r[4],
		); err != nil {
			t.Fatalf("insert: %v", err)
		}
	}
	lib1Dir := t.TempDir()
	lib2Dir := t.TempDir()
	// 搜索会在命中后回源校验真实文件,所以盘上要有对应文件。
	writeHiddenTestFile(t, lib1Dir, "视频/旅行.mp4", 4096)
	writeHiddenTestFile(t, lib2Dir, "私有/秘密.mp4", 8192)
	writeHiddenTestFile(t, lib2Dir, "私有/秘密.pdf", 512)
	cfg := &Config{
		DataDir: dir,
		Libraries: []Library{
			{ID: "lib1", Name: "媒体库", Path: lib1Dir, Enabled: true},
			{ID: "lib2", Name: "归档", Path: lib2Dir, Enabled: true, MediaHide: []string{"私有"}},
		},
	}
	return &Server{
		cfg:      cfg,
		index:    ix,
		playback: newPlaybackStore(dir),
		tasks:    newTaskManager(dir),
		audit:    newAuditLog(dir),
	}
}

func writeHiddenTestFile(t *testing.T, root, rel string, size int64) {
	t.Helper()
	abs := filepath.Join(root, filepath.FromSlash(rel))
	if err := os.MkdirAll(filepath.Dir(abs), 0o755); err != nil {
		t.Fatalf("mkdir: %v", err)
	}
	if err := os.WriteFile(abs, bytes.Repeat([]byte("x"), int(size)), 0o644); err != nil {
		t.Fatalf("write: %v", err)
	}
}

func TestHiddenExcludedFromSearch(t *testing.T) {
	s := newHiddenTestServer(t)
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/search?q="+url.QueryEscape("秘密")+"&type=file", nil)
	s.handleSearch(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d", rec.Code)
	}
	var hits []IndexHit
	if err := json.Unmarshal(rec.Body.Bytes(), &hits); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(hits) != 0 {
		t.Fatalf("隐藏目录下的文件不应出现在搜索结果里,得到 %+v", hits)
	}

	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/search?q="+url.QueryEscape("旅行")+"&type=file", nil)
	s.handleSearch(rec, req)
	hits = nil
	_ = json.Unmarshal(rec.Body.Bytes(), &hits)
	if len(hits) != 1 || hits[0].Name != "旅行.mp4" {
		t.Fatalf("可见文件应能搜到,得到 %+v", hits)
	}
}

func TestHiddenExcludedFromPlaybackRecent(t *testing.T) {
	s := newHiddenTestServer(t)
	s.playback.set("guest", "/lib1/视频/旅行.mp4", 10, 100)
	s.playback.set("guest", "/lib2/私有/秘密.mp4", 20, 100)

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/playback/recent?limit=10", nil)
	s.handlePlaybackRecent(rec, req)
	var body struct {
		Items []playbackEntry `json:"items"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(body.Items) != 1 || body.Items[0].VPath != "/lib1/视频/旅行.mp4" {
		t.Fatalf("最近播放应只剩可见文件,得到 %+v", body.Items)
	}
}

// 隐藏条目不得占用 limit 配额:最新 3 条全在隐藏目录、只有最旧一条可见时,
// limit=2 仍应返回那条可见的(否则 Web 端只请求 4 条会「只剩 1 个」)。
func TestHiddenDoesNotConsumePlaybackLimit(t *testing.T) {
	s := newHiddenTestServer(t)
	s.playback.set("guest", "/lib1/视频/旅行.mp4", 10, 100)
	for i, vp := range []string{
		"/lib2/私有/秘密A.mp4", "/lib2/私有/秘密B.mp4", "/lib2/私有/秘密C.mp4",
	} {
		s.playback.set("guest", vp, float64(20+i), 100)
	}
	// 同秒写入的 Updated 相同,排序不稳定;这里显式把可见那条调旧、隐藏三条调新。
	s.playback.mu.Lock()
	for i := range s.playback.users["guest"] {
		e := &s.playback.users["guest"][i]
		if strings.Contains(e.VPath, "旅行") {
			e.Updated = 1000
		} else {
			e.Updated = int64(2000 + i)
		}
	}
	s.playback.mu.Unlock()

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/playback/recent?limit=2", nil)
	s.handlePlaybackRecent(rec, req)
	var body struct {
		Items []playbackEntry `json:"items"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(body.Items) != 1 || body.Items[0].VPath != "/lib1/视频/旅行.mp4" {
		t.Fatalf("隐藏条目不应挤掉可见条目,得到 %+v", body.Items)
	}
}

func TestHiddenExcludedFromTaskList(t *testing.T) {
	s := newHiddenTestServer(t)
	metaHidden, _ := json.Marshal(map[string]string{"vpath": "/lib2/私有", "name": "秘密.mp4"})
	metaVisible, _ := json.Marshal(map[string]string{"vpath": "/lib1/视频", "name": "旅行.mp4"})
	s.tasks.add("guest", &Task{Kind: TaskKindUpload, State: TaskRunning, Title: "秘密.mp4", Meta: metaHidden})
	s.tasks.add("guest", &Task{Kind: TaskKindUpload, State: TaskRunning, Title: "旅行.mp4", Meta: metaVisible})

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/tasks", nil)
	s.handleTaskList(rec, req)
	var body struct {
		Tasks []*Task `json:"tasks"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(body.Tasks) != 1 || body.Tasks[0].Title != "旅行.mp4" {
		t.Fatalf("任务中心只应保留可见目录的任务,得到 %+v", body.Tasks)
	}
}

func TestHiddenExcludedFromAuditList(t *testing.T) {
	s := newHiddenTestServer(t)
	s.audit.Add(AuditEntry{Time: 1, User: "admin", Action: "删除", Target: "/lib2/私有/秘密.mp4", Status: 200})
	s.audit.Add(AuditEntry{Time: 2, User: "admin", Action: "删除", Target: "/lib1/视频/旅行.mp4", Status: 200})

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/audit?limit=10", nil)
	s.handleAuditList(rec, req)
	var entries []AuditEntry
	if err := json.Unmarshal(rec.Body.Bytes(), &entries); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(entries) != 1 || entries[0].Target != "/lib1/视频/旅行.mp4" {
		t.Fatalf("操作日志不应包含隐藏目标的记录,得到 %+v", entries)
	}
}

func TestHiddenExcludedFromStorageAnalysis(t *testing.T) {
	s := newHiddenTestServer(t)

	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/storage/summary", nil)
	s.handleStorageSummary(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("summary status = %d", rec.Code)
	}
	var sum struct {
		Files int64 `json:"totalFiles"`
		Bytes int64 `json:"totalBytes"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &sum); err != nil {
		t.Fatalf("summary decode: %v", err)
	}
	if sum.Files != 1 || sum.Bytes != 4096 {
		t.Fatalf("存储摘要应排除隐藏文件,files=%d bytes=%d", sum.Files, sum.Bytes)
	}

	rec = httptest.NewRecorder()
	req = httptest.NewRequest(http.MethodGet, "/api/storage/large?limit=50", nil)
	s.handleStorageLarge(rec, req)
	var large struct {
		Items []IndexHit `json:"items"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &large); err != nil {
		t.Fatalf("large decode: %v", err)
	}
	for _, it := range large.Items {
		if it.Name == "秘密.mp4" || it.Name == "秘密.pdf" {
			t.Fatalf("大文件列表不应包含隐藏文件: %+v", large.Items)
		}
	}
}
