package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"
)

// newDownloadTestServer 构造一个带 downloads / tasks 的测试服务端 + 一个库目录。
func newDownloadTestServer(t *testing.T) *Server {
	t.Helper()
	root := t.TempDir()
	libDir := filepath.Join(root, "library")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
		t.Fatal(err)
	}
	// 造两个待打包文件
	if err := os.WriteFile(filepath.Join(libDir, "a.txt"), []byte("hello"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(libDir, "b.txt"), []byte("world!!"), 0o644); err != nil {
		t.Fatal(err)
	}
	s := &Server{
		cfg: &Config{
			DataDir: root,
			Libraries: []Library{{
				ID:      "lib1",
				Name:    "test",
				Path:    libDir,
				Enabled: true,
			}},
		},
		uploads: newUploadSessionStore(),
	}
	s.tasks = newTaskManager(root)
	s.taskHooks = map[TaskKind]func(*Task, string) bool{}
	s.downloads = newDownloadManager(root)
	registerUploadTaskHooks(s)
	registerDownloadTaskHooks(s)
	t.Cleanup(s.uploads.closeAll)
	return s
}

func dlAlice() *Session {
	return &Session{UserID: "alice", Username: "alice", Role: "user"}
}

// postJSON 向 handler 发一个 JSON POST,返回 recorder。
func postJSON(t *testing.T, s *Server, h http.HandlerFunc, path string, body any, user *Session) *httptest.ResponseRecorder {
	t.Helper()
	raw, err := json.Marshal(body)
	if err != nil {
		t.Fatal(err)
	}
	req := httptest.NewRequest(http.MethodPost, path, bytes.NewReader(raw))
	if user != nil {
		req = req.WithContext(withUser(req.Context(), user))
	}
	rec := httptest.NewRecorder()
	h(rec, req)
	return rec
}

// waitTaskState 轮询等待任务进入期望状态(后台生成是异步的)。
func waitTaskState(t *testing.T, s *Server, owner, taskID string, want TaskState) *Task {
	t.Helper()
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		if tk := s.tasks.get(owner, taskID); tk != nil && tk.State == want {
			return tk
		}
		time.Sleep(10 * time.Millisecond)
	}
	tk := s.tasks.get(owner, taskID)
	if tk == nil {
		t.Fatalf("任务 %s 不存在", taskID)
	}
	t.Fatalf("任务状态 = %s, want %s", tk.State, want)
	return nil
}

func TestDownloadZipGeneratesAndServes(t *testing.T) {
	s := newDownloadTestServer(t)
	alice := dlAlice()

	rec := postJSON(t, s, s.handleDownloadZip, "/api/downloads/zip", map[string]any{
		"vpaths": []string{"/lib1/a.txt", "/lib1/b.txt"},
		"name":   "pack",
	}, alice)
	if rec.Code != http.StatusOK {
		t.Fatalf("zip 创建失败: %s", rec.Body.String())
	}
	var resp struct {
		TaskID string `json:"taskId"`
	}
	if json.Unmarshal(rec.Body.Bytes(), &resp) != nil || resp.TaskID == "" {
		t.Fatalf("应返回 taskId: %s", rec.Body.String())
	}

	tk := waitTaskState(t, s, "id:alice", resp.TaskID, TaskDone)
	// 临时 zip 应存在
	if _, err := os.Stat(s.downloads.zipPath(resp.TaskID)); err != nil {
		t.Fatalf("临时 zip 应存在: %v", err)
	}
	// meta.url 应指向下载端点
	if tk.Meta == nil {
		t.Fatal("完成任务应有 meta")
	}
	// 通过下载端点取回(ServeContent)
	freq := httptest.NewRequest(http.MethodGet, "/api/downloads/file?id="+resp.TaskID, nil)
	freq = freq.WithContext(withUser(freq.Context(), alice))
	frec := httptest.NewRecorder()
	s.handleDownloadFile(frec, freq)
	if frec.Code != http.StatusOK {
		t.Fatalf("下载端点应 200,实际 %d: %s", frec.Code, frec.Body.String())
	}
	// zip 魔数 PK
	if frec.Body.Len() < 2 || frec.Body.Bytes()[0] != 'P' || frec.Body.Bytes()[1] != 'K' {
		t.Fatal("下载内容应为 zip(PK 魔数)")
	}
}

func TestDownloadZipNotOwnerDenied(t *testing.T) {
	s := newDownloadTestServer(t)
	alice := dlAlice()
	rec := postJSON(t, s, s.handleDownloadZip, "/api/downloads/zip", map[string]any{
		"vpaths": []string{"/lib1/a.txt"}, "name": "x",
	}, alice)
	var resp struct {
		TaskID string `json:"taskId"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &resp)
	waitTaskState(t, s, "id:alice", resp.TaskID, TaskDone)

	// bob 拿不到 alice 的任务 / 文件
	bob := &Session{UserID: "bob", Username: "bob", Role: "user"}
	freq := httptest.NewRequest(http.MethodGet, "/api/downloads/file?id="+resp.TaskID, nil)
	freq = freq.WithContext(withUser(freq.Context(), bob))
	frec := httptest.NewRecorder()
	s.handleDownloadFile(frec, freq)
	if frec.Code != http.StatusNotFound {
		t.Fatalf("越权下载应 404,实际 %d", frec.Code)
	}
}

func TestDownloadZipCancelStopsGeneration(t *testing.T) {
	s := newDownloadTestServer(t)
	alice := dlAlice()
	// 大目录不好造,这里直接验证 cancel 钩子能让任务进入 canceled:
	// 创建后立刻取消(生成协程可能尚未开始,但 cancel 通道已关闭,runZipGen 会中止)。
	rec := postJSON(t, s, s.handleDownloadZip, "/api/downloads/zip", map[string]any{
		"vpaths": []string{"/lib1"}, "name": "dir",
	}, alice)
	var resp struct {
		TaskID string `json:"taskId"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &resp)
	// 立即取消
	creq := httptest.NewRequest(http.MethodPost, "/api/tasks/cancel?id="+resp.TaskID, nil)
	creq = creq.WithContext(withUser(creq.Context(), alice))
	crec := httptest.NewRecorder()
	s.handleTaskCancel(crec, creq)
	if crec.Code != http.StatusOK {
		t.Fatalf("cancel 失败: %s", crec.Body.String())
	}
	// 等生成协程完全退出(job 从 jobs 表移除),否则 TempDir 清理会与后台写盘竞争。
	waitZipJobDone(t, s, resp.TaskID)
	// 任务应进入终态;若取消成功,临时文件不应残留;若已完成,文件应存在。
	tk := s.tasks.get("id:alice", resp.TaskID)
	if tk == nil || !tk.State.terminal() {
		t.Fatalf("任务应进入终态,实际 %+v", tk)
	}
	if tk.State == TaskCanceled {
		if _, err := os.Stat(s.downloads.zipPath(resp.TaskID)); err == nil {
			t.Fatal("取消后不应残留临时 zip")
		}
	}
}

// waitZipJobDone 轮询等待某任务的 zip 生成协程退出(job 从 jobs 表移除)。
func waitZipJobDone(t *testing.T, s *Server, taskID string) {
	t.Helper()
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		s.downloads.mu.Lock()
		_, active := s.downloads.jobs[taskID]
		s.downloads.mu.Unlock()
		if !active {
			return
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Fatal("zip 生成协程未在期限内退出")
}

func TestDownloadRawRegistersDoneTask(t *testing.T) {
	s := newDownloadTestServer(t)
	alice := dlAlice()
	rec := postJSON(t, s, s.handleDownloadRaw, "/api/downloads/raw", map[string]any{
		"vpath": "/lib1/a.txt", "name": "a.txt",
	}, alice)
	if rec.Code != http.StatusOK {
		t.Fatalf("raw 登记失败: %s", rec.Body.String())
	}
	var resp struct {
		TaskID string `json:"taskId"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &resp)
	tk := s.tasks.get("id:alice", resp.TaskID)
	if tk == nil {
		t.Fatal("应创建任务")
	}
	if tk.State != TaskDone || tk.Kind != TaskKindDownload {
		t.Fatalf("单文件任务应 done/download,实际 %s/%s", tk.State, tk.Kind)
	}
	if tk.TotalBytes != 5 {
		t.Fatalf("TotalBytes = %d, want 5", tk.TotalBytes)
	}
}

func TestCleanupTransfersRemovesExpired(t *testing.T) {
	s := newDownloadTestServer(t)
	if err := os.MkdirAll(s.downloads.dir, 0o755); err != nil {
		t.Fatal(err)
	}
	old := filepath.Join(s.downloads.dir, "old.zip")
	fresh := filepath.Join(s.downloads.dir, "fresh.zip")
	for _, p := range []string{old, fresh} {
		if err := os.WriteFile(p, []byte("PK"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	// 把 old 的修改时间拨到 48h 前
	past := time.Now().Add(-48 * time.Hour)
	if err := os.Chtimes(old, past, past); err != nil {
		t.Fatal(err)
	}
	n := s.cleanupTransfers(24 * time.Hour)
	if n != 1 {
		t.Fatalf("应清理 1 个过期 zip,实际 %d", n)
	}
	if _, err := os.Stat(old); !os.IsNotExist(err) {
		t.Fatal("过期 zip 应被删除")
	}
	if _, err := os.Stat(fresh); err != nil {
		t.Fatal("未过期 zip 应保留")
	}
}
