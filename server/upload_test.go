package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"sync"
	"testing"
)

func newUploadTestServer(t *testing.T) *Server {
	t.Helper()
	root := t.TempDir()
	libDir := filepath.Join(root, "library")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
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
	registerUploadTaskHooks(s)
	// 常驻 .part 句柄要在 TempDir 清理前关闭,否则 Windows 会因文件占用删除失败。
	t.Cleanup(s.uploads.closeAll)
	return s
}

func startTestUpload(s *Server, name string, size int64) (*uploadSession, int, error) {
	body, err := json.Marshal(map[string]any{
		"vpath": "/lib1",
		"name":  name,
		"size":  size,
	})
	if err != nil {
		return nil, 0, err
	}
	req := httptest.NewRequest(http.MethodPost, "/api/upload/init", bytes.NewReader(body))
	rec := httptest.NewRecorder()
	s.handleUploadInit(rec, req)
	if rec.Code != http.StatusOK {
		return nil, rec.Code, fmt.Errorf("init failed: %s", rec.Body.String())
	}
	var response struct {
		UploadID string `json:"uploadId"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &response); err != nil {
		return nil, rec.Code, err
	}
	sess, ok := s.uploads.get(response.UploadID)
	if !ok {
		return nil, rec.Code, fmt.Errorf("upload session not found")
	}
	return sess, rec.Code, nil
}

func TestUploadInitReservesDistinctPathsConcurrently(t *testing.T) {
	s := newUploadTestServer(t)
	const count = 24
	results := make(chan *uploadSession, count)
	errs := make(chan error, count)
	var wg sync.WaitGroup

	for i := 0; i < count; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			sess, _, err := startTestUpload(s, "same.bin", 1)
			if err != nil {
				errs <- err
				return
			}
			results <- sess
		}()
	}
	wg.Wait()
	close(results)
	close(errs)

	for err := range errs {
		t.Error(err)
	}
	paths := make(map[string]bool, count)
	for sess := range results {
		if paths[filepath.Clean(sess.DestAbs)] {
			t.Errorf("duplicate destination reserved: %q", sess.DestAbs)
		}
		paths[filepath.Clean(sess.DestAbs)] = true
	}
	if len(paths) != count {
		t.Fatalf("got %d distinct destinations, want %d", len(paths), count)
	}
}

func TestConcurrentChunksForSessionSerializeOffsets(t *testing.T) {
	s := newUploadTestServer(t)
	sess, _, err := startTestUpload(s, "movie.bin", 5)
	if err != nil {
		t.Fatal(err)
	}

	start := make(chan struct{})
	statuses := make(chan int, 2)
	bodies := [][]byte{[]byte("first"), []byte("other")}
	var wg sync.WaitGroup
	for _, body := range bodies {
		wg.Add(1)
		go func(body []byte) {
			defer wg.Done()
			<-start
			url := fmt.Sprintf("/api/upload/chunk?id=%s&offset=0", sess.ID)
			req := httptest.NewRequest(http.MethodPost, url, bytes.NewReader(body))
			rec := httptest.NewRecorder()
			s.handleUploadChunk(rec, req)
			statuses <- rec.Code
		}(body)
	}
	close(start)
	wg.Wait()
	close(statuses)

	got := map[int]int{}
	for status := range statuses {
		got[status]++
	}
	if got[http.StatusOK] != 1 || got[http.StatusConflict] != 1 {
		t.Fatalf("chunk responses = %v, want one 200 and one 409", got)
	}

	sess.mu.Lock()
	received := sess.Received
	sess.mu.Unlock()
	if received != 5 {
		t.Fatalf("received = %d, want 5", received)
	}
	data, err := os.ReadFile(sess.DestAbs + ".part")
	if err != nil {
		t.Fatal(err)
	}
	if len(data) != 5 {
		t.Fatalf("partial file length = %d, want 5", len(data))
	}
}

// TestUploadInitConcurrentWithChunkRace 回归 P1-5:续传 init 与在飞 chunk 并发时
// 访问的是同一个 uploadSession(Received / TaskID),必须持 sess.mu,不能裸读。
// 配合 `go test -race ./...` 使用。
func TestUploadInitConcurrentWithChunkRace(t *testing.T) {
	s := newUploadTestServer(t)
	const size = 256
	const chunk = 32
	sess, _, err := startTestUpload(s, "race.bin", size)
	if err != nil {
		t.Fatal(err)
	}
	// 先推一块,让 .part 存在(之后 reserve 的「同账号同目录同名同大小」复用路径才成立)。
	first := httptest.NewRequest(http.MethodPost, fmt.Sprintf("/api/upload/chunk?id=%s&offset=0", sess.ID), bytes.NewReader(bytes.Repeat([]byte("x"), chunk)))
	firstRec := httptest.NewRecorder()
	s.handleUploadChunk(firstRec, first)
	if firstRec.Code != http.StatusOK {
		t.Fatalf("first chunk status = %d; %s", firstRec.Code, firstRec.Body.String())
	}

	stop := make(chan struct{})
	var initWg sync.WaitGroup
	for i := 0; i < 4; i++ {
		initWg.Add(1)
		go func() {
			defer initWg.Done()
			body, _ := json.Marshal(map[string]any{"vpath": "/lib1", "name": "race.bin", "size": size})
			for {
				select {
				case <-stop:
					return
				default:
				}
				req := httptest.NewRequest(http.MethodPost, "/api/upload/init", bytes.NewReader(body))
				rec := httptest.NewRecorder()
				s.handleUploadInit(rec, req)
				if rec.Code != http.StatusOK {
					t.Errorf("re-init status = %d: %s", rec.Code, rec.Body.String())
					return
				}
			}
		}()
	}

	for {
		sess.mu.Lock()
		off := sess.Received
		sess.mu.Unlock()
		if off >= size {
			break
		}
		n := int64(chunk)
		if size-off < n {
			n = size - off
		}
		req := httptest.NewRequest(http.MethodPost, fmt.Sprintf("/api/upload/chunk?id=%s&offset=%d", sess.ID, off), bytes.NewReader(bytes.Repeat([]byte("y"), int(n))))
		rec := httptest.NewRecorder()
		s.handleUploadChunk(rec, req)
		if rec.Code != http.StatusOK && rec.Code != http.StatusConflict {
			close(stop)
			initWg.Wait()
			t.Fatalf("chunk at %d status = %d: %s", off, rec.Code, rec.Body.String())
		}
	}
	close(stop)
	initWg.Wait()

	sess.mu.Lock()
	got := sess.Received
	sess.mu.Unlock()
	if got != size {
		t.Fatalf("received = %d, want %d", got, size)
	}
}

func TestUploadChunkOverLimitRollsBackPartialData(t *testing.T) {
	s := newUploadTestServer(t)
	sess, _, err := startTestUpload(s, "small.bin", 4)
	if err != nil {
		t.Fatal(err)
	}

	req := httptest.NewRequest(http.MethodPost,
		fmt.Sprintf("/api/upload/chunk?id=%s&offset=0", sess.ID),
		bytes.NewReader([]byte("12345")))
	req.ContentLength = -1
	rec := httptest.NewRecorder()
	s.handleUploadChunk(rec, req)
	if rec.Code != http.StatusRequestEntityTooLarge {
		t.Fatalf("status = %d, want 413; body: %s", rec.Code, rec.Body.String())
	}

	sess.mu.Lock()
	received := sess.Received
	sess.mu.Unlock()
	if received != 0 {
		t.Fatalf("received = %d, want 0", received)
	}
	info, err := os.Stat(sess.DestAbs + ".part")
	if err != nil {
		t.Fatal(err)
	}
	if info.Size() != 0 {
		t.Fatalf("partial file size = %d, want 0", info.Size())
	}
}

func TestUploadResumesPartialFileAndCompletes(t *testing.T) {
	s := newUploadTestServer(t)
	libDir := s.cfg.Libraries[0].Path
	partPath := filepath.Join(libDir, "resume.bin.part")
	if err := os.WriteFile(partPath, []byte("ab"), 0o644); err != nil {
		t.Fatal(err)
	}

	sess, _, err := startTestUpload(s, "resume.bin", 5)
	if err != nil {
		t.Fatal(err)
	}
	if sess.Received != 2 {
		t.Fatalf("initial received = %d, want 2", sess.Received)
	}

	chunkURL := fmt.Sprintf("/api/upload/chunk?id=%s&offset=2", sess.ID)
	chunkReq := httptest.NewRequest(http.MethodPost, chunkURL, bytes.NewReader([]byte("cde")))
	chunkRec := httptest.NewRecorder()
	s.handleUploadChunk(chunkRec, chunkReq)
	if chunkRec.Code != http.StatusOK {
		t.Fatalf("chunk status = %d, want 200; body: %s", chunkRec.Code, chunkRec.Body.String())
	}

	completeBody, _ := json.Marshal(map[string]string{"uploadId": sess.ID})
	completeReq := httptest.NewRequest(http.MethodPost, "/api/upload/complete", bytes.NewReader(completeBody))
	completeRec := httptest.NewRecorder()
	s.handleUploadComplete(completeRec, completeReq)
	if completeRec.Code != http.StatusOK {
		t.Fatalf("complete status = %d, want 200; body: %s", completeRec.Code, completeRec.Body.String())
	}
	data, err := os.ReadFile(filepath.Join(libDir, "resume.bin"))
	if err != nil {
		t.Fatal(err)
	}
	if string(data) != "abcde" {
		t.Fatalf("completed data = %q, want %q", data, "abcde")
	}
}

func TestUploadCompleteRequiresDeclaredSize(t *testing.T) {
	s := newUploadTestServer(t)
	sess, _, err := startTestUpload(s, "incomplete.bin", 3)
	if err != nil {
		t.Fatal(err)
	}
	body, _ := json.Marshal(map[string]string{"uploadId": sess.ID})
	req := httptest.NewRequest(http.MethodPost, "/api/upload/complete", bytes.NewReader(body))
	rec := httptest.NewRecorder()
	s.handleUploadComplete(rec, req)
	if rec.Code != http.StatusConflict {
		t.Fatalf("status = %d, want 409; body: %s", rec.Code, rec.Body.String())
	}
}

func withTestUser(req *http.Request, sess *Session) *http.Request {
	return req.WithContext(withUser(req.Context(), sess))
}

// TestUploadSessionBoundToOwner 校验 uploadId 只是创建者本人的续传凭据:
// 其他账号即使拿到 ID,status/chunk/complete/abort 也一律按不存在处理。
func TestUploadSessionBoundToOwner(t *testing.T) {
	s := newUploadTestServer(t)
	alice := &Session{UserID: "u-alice", Username: "alice", Role: "user"}
	bob := &Session{UserID: "u-bob", Username: "bob", Role: "user"}

	body, _ := json.Marshal(map[string]any{"vpath": "/lib1", "name": "own.bin", "size": 3})
	initReq := withTestUser(httptest.NewRequest(http.MethodPost, "/api/upload/init", bytes.NewReader(body)), alice)
	initRec := httptest.NewRecorder()
	s.handleUploadInit(initRec, initReq)
	if initRec.Code != http.StatusOK {
		t.Fatalf("init: %d %s", initRec.Code, initRec.Body.String())
	}
	var initResp struct {
		UploadID string `json:"uploadId"`
	}
	if err := json.Unmarshal(initRec.Body.Bytes(), &initResp); err != nil {
		t.Fatal(err)
	}

	statusURL := "/api/upload/status?id=" + initResp.UploadID
	chunkURL := "/api/upload/chunk?id=" + initResp.UploadID + "&offset=0"
	completeBody, _ := json.Marshal(map[string]string{"uploadId": initResp.UploadID})

	denied := []struct {
		name string
		req  *http.Request
		run  func(http.ResponseWriter, *http.Request)
	}{
		{"status", withTestUser(httptest.NewRequest(http.MethodGet, statusURL, nil), bob), s.handleUploadStatus},
		{"chunk", withTestUser(httptest.NewRequest(http.MethodPost, chunkURL, bytes.NewReader([]byte("abc"))), bob), s.handleUploadChunk},
		{"complete", withTestUser(httptest.NewRequest(http.MethodPost, "/api/upload/complete", bytes.NewReader(completeBody)), bob), s.handleUploadComplete},
		{"abort", withTestUser(httptest.NewRequest(http.MethodPost, "/api/upload/abort", bytes.NewReader(completeBody)), bob), s.handleUploadAbort},
	}
	for _, tc := range denied {
		rec := httptest.NewRecorder()
		tc.run(rec, tc.req)
		if rec.Code != http.StatusNotFound {
			t.Fatalf("%s: status = %d, want 404; body=%s", tc.name, rec.Code, rec.Body.String())
		}
	}

	// 创建者本人不受影响,仍可续传并完成
	chunkRec := httptest.NewRecorder()
	s.handleUploadChunk(chunkRec, withTestUser(
		httptest.NewRequest(http.MethodPost, chunkURL, bytes.NewReader([]byte("abc"))), alice))
	if chunkRec.Code != http.StatusOK {
		t.Fatalf("owner chunk: %d %s", chunkRec.Code, chunkRec.Body.String())
	}
	doneRec := httptest.NewRecorder()
	s.handleUploadComplete(doneRec, withTestUser(
		httptest.NewRequest(http.MethodPost, "/api/upload/complete", bytes.NewReader(completeBody)), alice))
	if doneRec.Code != http.StatusOK {
		t.Fatalf("owner complete: %d %s", doneRec.Code, doneRec.Body.String())
	}
}

// TestSpaceUploadSessionOwnerKey 确认对话空间上传会话同样记录归属键。
func TestSpaceUploadSessionOwnerKey(t *testing.T) {
	s := newSpaceTestServer(t)
	sp := s.spaceStore()
	if sp == nil {
		t.Fatal("对话空间数据库未打开")
	}
	sess, err := s.uploads.reserveSpace("id:alice", sp.filesDir, "a.txt", 1, "text/plain")
	if err != nil {
		t.Fatal(err)
	}
	if sess.OwnerKey != "id:alice" {
		t.Fatalf("OwnerKey = %q, want %q", sess.OwnerKey, "id:alice")
	}
}

// ---- Phase 2:上传纳入统一任务中心 ----

// doChunk 向会话追加一个分片(裸字节),返回 recorder 便于断言状态码 / code。
func doChunk(s *Server, sess *uploadSession, offset int64, data []byte, user *Session) *httptest.ResponseRecorder {
	url := fmt.Sprintf("/api/upload/chunk?id=%s&offset=%d", sess.ID, offset)
	req := httptest.NewRequest(http.MethodPost, url, bytes.NewReader(data))
	if user != nil {
		req = req.WithContext(withUser(req.Context(), user))
	}
	rec := httptest.NewRecorder()
	s.handleUploadChunk(rec, req)
	return rec
}

// uploadTaskID 从 init 响应里取 taskId。
func uploadTaskID(t *testing.T, s *Server, sessID string) string {
	t.Helper()
	sess, ok := s.uploads.get(sessID)
	if !ok {
		t.Fatalf("会话 %s 不存在", sessID)
	}
	return sess.TaskID
}

func TestUploadInitRegistersTask(t *testing.T) {
	s := newUploadTestServer(t)
	alice := &Session{UserID: "alice", Username: "alice", Role: "user"}
	sess, _, err := startTestUploadAs(s, "movie.mp4", 1000, alice)
	if err != nil {
		t.Fatal(err)
	}
	taskID := uploadTaskID(t, s, sess.ID)
	if taskID == "" {
		t.Fatal("库上传应创建任务并回填 TaskID")
	}
	tk := s.tasks.get("id:alice", taskID)
	if tk == nil {
		t.Fatal("任务应存在且属于 alice")
	}
	if tk.Kind != TaskKindUpload || tk.State != TaskRunning {
		t.Fatalf("kind/state = %s/%s, want upload/running", tk.Kind, tk.State)
	}
	if tk.TotalBytes != 1000 || tk.Title != "movie.mp4" {
		t.Fatalf("total/title = %d/%q", tk.TotalBytes, tk.Title)
	}
}

func TestUploadInitSpaceNoTask(t *testing.T) {
	s := newUploadTestServer(t)
	// Space 附件上传不建任务(TaskID 留空)。
	filesDir := filepath.Join(s.cfg.DataDir, "space", "files")
	sess, err := s.uploads.reserveSpace("id:alice", filesDir, "att.bin", 100, "application/octet-stream")
	if err != nil {
		t.Fatal(err)
	}
	if sess.TaskID != "" {
		t.Fatalf("Space 上传不应建任务,TaskID = %q", sess.TaskID)
	}
}

func TestUploadChunkUpdatesTaskProgress(t *testing.T) {
	s := newUploadTestServer(t)
	alice := &Session{UserID: "alice", Username: "alice", Role: "user"}
	sess, _, err := startTestUploadAs(s, "f.bin", 100, alice)
	if err != nil {
		t.Fatal(err)
	}
	taskID := sess.TaskID
	rec := doChunk(s, sess, 0, []byte("hello"), alice)
	if rec.Code != http.StatusOK {
		t.Fatalf("chunk failed: %s", rec.Body.String())
	}
	tk := s.tasks.get("id:alice", taskID)
	if tk.DoneBytes != 5 {
		t.Fatalf("任务进度 = %d, want 5", tk.DoneBytes)
	}
}

func TestUploadPauseGatesChunk(t *testing.T) {
	s := newUploadTestServer(t)
	alice := &Session{UserID: "alice", Username: "alice", Role: "user"}
	sess, _, err := startTestUploadAs(s, "f.bin", 100, alice)
	if err != nil {
		t.Fatal(err)
	}
	taskID := sess.TaskID
	// 先写一部分
	if rec := doChunk(s, sess, 0, []byte("hello"), alice); rec.Code != http.StatusOK {
		t.Fatalf("首块 failed: %s", rec.Body.String())
	}
	// 任务中心请求暂停:置位 session.Paused
	if !s.uploadTaskAction(s.tasks.get("id:alice", taskID), "pause") {
		t.Fatal("pause 钩子应成功")
	}
	// 后续 chunk 返回 409 + code=upload_paused,且 .part 与进度保留
	rec := doChunk(s, sess, 5, []byte("world"), alice)
	if rec.Code != http.StatusConflict {
		t.Fatalf("暂停后 chunk 应 409,实际 %d", rec.Code)
	}
	var body map[string]string
	if json.Unmarshal(rec.Body.Bytes(), &body) != nil || body["code"] != "upload_paused" {
		t.Fatalf("应返回 code=upload_paused,实际 %s", rec.Body.String())
	}
	// 进度保留、任务仍 running(pause 只置门控,不改任务状态,由 tasks.pause 改)
	if got := s.tasks.get("id:alice", taskID).DoneBytes; got != 5 {
		t.Fatalf("暂停后进度应保留 5,实际 %d", got)
	}
	// resume 后可续传
	s.uploadTaskAction(s.tasks.get("id:alice", taskID), "resume")
	if rec := doChunk(s, sess, 5, []byte("world"), alice); rec.Code != http.StatusOK {
		t.Fatalf("resume 后 chunk 应成功: %s", rec.Body.String())
	}
}

func TestUploadCancelRemovesPartAndTask(t *testing.T) {
	s := newUploadTestServer(t)
	alice := &Session{UserID: "alice", Username: "alice", Role: "user"}
	sess, _, err := startTestUploadAs(s, "f.bin", 100, alice)
	if err != nil {
		t.Fatal(err)
	}
	taskID := sess.TaskID
	if rec := doChunk(s, sess, 0, []byte("hello"), alice); rec.Code != http.StatusOK {
		t.Fatalf("chunk failed: %s", rec.Body.String())
	}
	// 任务中心取消:走真实 cancel handler(钩子删 .part/会话 + 置 canceled)。
	aliceSess := &Session{UserID: "alice", Username: "alice", Role: "user"}
	cReq := httptest.NewRequest(http.MethodPost, "/api/tasks/cancel?id="+taskID, nil)
	cReq = withTestUser(cReq, aliceSess)
	cRec := httptest.NewRecorder()
	s.handleTaskCancel(cRec, cReq)
	if cRec.Code != http.StatusOK {
		t.Fatalf("task cancel failed: %s", cRec.Body.String())
	}
	if _, ok := s.uploads.get(sess.ID); ok {
		t.Fatal("取消后应移除上传会话")
	}
	if _, err := os.Stat(sess.DestAbs + ".part"); !os.IsNotExist(err) {
		t.Fatal("取消后应删除 .part 临时文件")
	}
	// 任务置 canceled
	if got := s.tasks.get("id:alice", taskID).State; got != TaskCanceled {
		t.Fatalf("任务应 canceled,实际 %s", got)
	}
}

func TestUploadCompleteMarksTaskDone(t *testing.T) {
	s := newUploadTestServer(t)
	alice := &Session{UserID: "alice", Username: "alice", Role: "user"}
	sess, _, err := startTestUploadAs(s, "f.bin", 5, alice)
	if err != nil {
		t.Fatal(err)
	}
	taskID := sess.TaskID
	if rec := doChunk(s, sess, 0, []byte("hello"), alice); rec.Code != http.StatusOK {
		t.Fatalf("chunk failed: %s", rec.Body.String())
	}
	body, _ := json.Marshal(map[string]string{"uploadId": sess.ID})
	req := httptest.NewRequest(http.MethodPost, "/api/upload/complete", bytes.NewReader(body))
	req = withTestUser(req, alice)
	rec := httptest.NewRecorder()
	s.handleUploadComplete(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("complete failed: %s", rec.Body.String())
	}
	if got := s.tasks.get("id:alice", taskID).State; got != TaskDone {
		t.Fatalf("任务应 done,实际 %s", got)
	}
}

// startTestUploadAs 带账号发起上传(区分于无账号的 startTestUpload)。
func startTestUploadAs(s *Server, name string, size int64, user *Session) (*uploadSession, int, error) {
	body, err := json.Marshal(map[string]any{"vpath": "/lib1", "name": name, "size": size})
	if err != nil {
		return nil, 0, err
	}
	req := httptest.NewRequest(http.MethodPost, "/api/upload/init", bytes.NewReader(body))
	if user != nil {
		req = withTestUser(req, user)
	}
	rec := httptest.NewRecorder()
	s.handleUploadInit(rec, req)
	if rec.Code != http.StatusOK {
		return nil, rec.Code, fmt.Errorf("init failed: %s", rec.Body.String())
	}
	var response struct {
		UploadID string `json:"uploadId"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &response); err != nil {
		return nil, rec.Code, err
	}
	sess, ok := s.uploads.get(response.UploadID)
	if !ok {
		return nil, rec.Code, fmt.Errorf("upload session not found")
	}
	return sess, rec.Code, nil
}

func TestUploadInitRejectsHiddenDirectories(t *testing.T) {
	s := newUploadTestServer(t)
	lib := &s.cfg.Libraries[0]
	excluded := filepath.Join(lib.Path, "hidden")
	if err := os.MkdirAll(excluded, 0o755); err != nil {
		t.Fatal(err)
	}
	trash := filepath.Join(lib.Path, ".linNasTrash")
	if err := os.MkdirAll(trash, 0o755); err != nil {
		t.Fatal(err)
	}
	lib.Exclude = []string{"hidden"}

	cases := []struct {
		name   string
		vpath  string
		status int
	}{
		{"excluded", "/lib1/hidden", http.StatusForbidden},
		{"trash", "/lib1/.linNasTrash", http.StatusForbidden},
		{"normal", "/lib1", http.StatusOK},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			body, err := json.Marshal(map[string]any{"vpath": tc.vpath, "name": "x.txt", "size": 1})
			if err != nil {
				t.Fatal(err)
			}
			req := httptest.NewRequest(http.MethodPost, "/api/upload/init", bytes.NewReader(body))
			rec := httptest.NewRecorder()
			s.handleUploadInit(rec, req)
			if rec.Code != tc.status {
				t.Fatalf("status=%d want=%d body=%s", rec.Code, tc.status, rec.Body.String())
			}
		})
	}
}

// TestUploadCompleteRejectsMissingTargetDir 创建会话到 complete 之间目标目录
// 被删掉(存储库路径被改 / 有人删了目录)时,complete 应明确报 409,
// 而不是让 rename 抛一个晦涩的失败。
func TestUploadCompleteRejectsMissingTargetDir(t *testing.T) {
	s := newUploadTestServer(t)
	sess, _, err := startTestUpload(s, "gone.bin", 3)
	if err != nil {
		t.Fatal(err)
	}
	if rec := doChunk(s, sess, 0, []byte("abc"), nil); rec.Code != http.StatusOK {
		t.Fatalf("chunk failed: %s", rec.Body.String())
	}
	// Windows 上常驻句柄会占着 .part 文件,先关掉再模拟目录被删。
	sess.closePart()
	if err := os.RemoveAll(filepath.Dir(sess.DestAbs)); err != nil {
		t.Fatal(err)
	}
	body, _ := json.Marshal(map[string]string{"uploadId": sess.ID})
	req := httptest.NewRequest(http.MethodPost, "/api/upload/complete", bytes.NewReader(body))
	rec := httptest.NewRecorder()
	s.handleUploadComplete(rec, req)
	if rec.Code != http.StatusConflict {
		t.Fatalf("目标目录消失后 complete 应 409,实际 %d;body: %s", rec.Code, rec.Body.String())
	}
}

// TestUploadChunkRejectsDataWhenSizeUndeclared 覆盖 T-10:size=0 的会话只允许空文件。
// 带 ContentLength 的分块在预检被拒;chunked 编码(ContentLength=-1)绕过预检,
// 由读完后的双保险回滚拒绝——两条路径都不能让未声明大小的数据落盘。
func TestUploadChunkRejectsDataWhenSizeUndeclared(t *testing.T) {
	s := newUploadTestServer(t)
	sess, _, err := startTestUpload(s, "undeclared.bin", 0)
	if err != nil {
		t.Fatal(err)
	}

	// 路径 1:ContentLength 已知(5 > 0)→ 预检直接 409
	req := httptest.NewRequest(http.MethodPost,
		fmt.Sprintf("/api/upload/chunk?id=%s&offset=0", sess.ID),
		bytes.NewReader([]byte("12345")))
	req.ContentLength = 5
	rec := httptest.NewRecorder()
	s.handleUploadChunk(rec, req)
	if rec.Code != http.StatusConflict {
		t.Fatalf("known-length chunk: status = %d, want 409; body: %s", rec.Code, rec.Body.String())
	}

	// 路径 2:chunked 编码(ContentLength = -1)→ 预检放行,读完数据后回滚拒绝
	req = httptest.NewRequest(http.MethodPost,
		fmt.Sprintf("/api/upload/chunk?id=%s&offset=0", sess.ID),
		bytes.NewReader([]byte("12345")))
	req.ContentLength = -1
	rec = httptest.NewRecorder()
	s.handleUploadChunk(rec, req)
	if rec.Code != http.StatusConflict {
		t.Fatalf("chunked chunk: status = %d, want 409; body: %s", rec.Code, rec.Body.String())
	}

	sess.mu.Lock()
	received := sess.Received
	sess.mu.Unlock()
	if received != 0 {
		t.Fatalf("received = %d, want 0(未声明大小的会话不得接收任何数据)", received)
	}
	if info, err := os.Stat(sess.DestAbs + ".part"); err == nil && info.Size() != 0 {
		t.Fatalf("partial file size = %d, want 0", info.Size())
	}
}

// TestUploadEmptyFileLifecycle 覆盖 T-10 的正向面:size=0 的空文件上传仍然可用——
// init → status(done=true)→ complete 落盘 0 字节文件。
func TestUploadEmptyFileLifecycle(t *testing.T) {
	s := newUploadTestServer(t)
	sess, _, err := startTestUpload(s, "empty.bin", 0)
	if err != nil {
		t.Fatal(err)
	}

	req := httptest.NewRequest(http.MethodGet, fmt.Sprintf("/api/upload/status?id=%s", sess.ID), nil)
	rec := httptest.NewRecorder()
	s.handleUploadStatus(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("status: %d %s", rec.Code, rec.Body.String())
	}
	var st struct {
		Done bool `json:"done"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &st); err != nil {
		t.Fatal(err)
	}
	if !st.Done {
		t.Fatalf("empty session should report done=true, got false")
	}

	body, _ := json.Marshal(map[string]string{"uploadId": sess.ID})
	req = httptest.NewRequest(http.MethodPost, "/api/upload/complete", bytes.NewReader(body))
	rec = httptest.NewRecorder()
	s.handleUploadComplete(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("complete: %d %s", rec.Code, rec.Body.String())
	}
	info, err := os.Stat(sess.DestAbs)
	if err != nil {
		t.Fatalf("final file missing: %v", err)
	}
	if info.Size() != 0 {
		t.Fatalf("final file size = %d, want 0", info.Size())
	}
}

// 重试必须接回原来的 .part:不带 uploadId 也要按「同账号 + 同目录同名 + 同大小」复用会话,
// 不能再分配「名字 (1)」从头传。
func TestUploadInitReusesSessionOnRetryWithoutID(t *testing.T) {
	s := newUploadTestServer(t)
	first, _, err := startTestUpload(s, "retry.bin", 10)
	if err != nil {
		t.Fatal(err)
	}
	chunkReq := httptest.NewRequest(http.MethodPost,
		fmt.Sprintf("/api/upload/chunk?id=%s&offset=0", first.ID), bytes.NewReader([]byte("abcd")))
	chunkRec := httptest.NewRecorder()
	s.handleUploadChunk(chunkRec, chunkReq)
	if chunkRec.Code != http.StatusOK {
		t.Fatalf("chunk status = %d, body %s", chunkRec.Code, chunkRec.Body.String())
	}

	again, code, err := startTestUpload(s, "retry.bin", 10)
	if err != nil {
		t.Fatalf("re-init failed: %v", err)
	}
	if code != http.StatusOK {
		t.Fatalf("re-init code = %d", code)
	}
	if again.ID != first.ID {
		t.Fatalf("re-init created a new session %s (want %s) — retry 会从头重传", again.ID, first.ID)
	}
	if again.Received != 4 {
		t.Fatalf("received = %d, want 4 (应续传)", again.Received)
	}
	if filepath.Base(again.DestAbs) != "retry.bin" {
		t.Fatalf("dest = %s, 不应出现「(1)」副本", again.DestAbs)
	}
}

// 客户端带上 uploadId 时,init 直接复用该会话(即使当时没传大小也一样)。
func TestUploadInitResumesWithExplicitUploadID(t *testing.T) {
	s := newUploadTestServer(t)
	sess, _, err := startTestUpload(s, "explicit.bin", 5)
	if err != nil {
		t.Fatal(err)
	}
	chunkReq := httptest.NewRequest(http.MethodPost,
		fmt.Sprintf("/api/upload/chunk?id=%s&offset=0", sess.ID), bytes.NewReader([]byte("ab")))
	chunkRec := httptest.NewRecorder()
	s.handleUploadChunk(chunkRec, chunkReq)

	body, _ := json.Marshal(map[string]any{
		"vpath": "/lib1", "name": "explicit.bin", "size": 5, "uploadId": sess.ID,
	})
	req := httptest.NewRequest(http.MethodPost, "/api/upload/init", bytes.NewReader(body))
	rec := httptest.NewRecorder()
	s.handleUploadInit(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("init status = %d body %s", rec.Code, rec.Body.String())
	}
	var resp struct {
		UploadID string `json:"uploadId"`
		Received int64  `json:"received"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatal(err)
	}
	if resp.UploadID != sess.ID || resp.Received != 2 {
		t.Fatalf("resume = id %s received %d, want id %s received 2", resp.UploadID, resp.Received, sess.ID)
	}

	rest := httptest.NewRequest(http.MethodPost,
		fmt.Sprintf("/api/upload/chunk?id=%s&offset=2", sess.ID), bytes.NewReader([]byte("cde")))
	restRec := httptest.NewRecorder()
	s.handleUploadChunk(restRec, rest)
	if restRec.Code != http.StatusOK {
		t.Fatalf("resume chunk status = %d body %s", restRec.Code, restRec.Body.String())
	}
	completeBody, _ := json.Marshal(map[string]string{"uploadId": sess.ID})
	completeRec := httptest.NewRecorder()
	s.handleUploadComplete(completeRec, httptest.NewRequest(http.MethodPost, "/api/upload/complete", bytes.NewReader(completeBody)))
	if completeRec.Code != http.StatusOK {
		t.Fatalf("complete status = %d body %s", completeRec.Code, completeRec.Body.String())
	}
	data, err := os.ReadFile(filepath.Join(s.cfg.Libraries[0].Path, "explicit.bin"))
	if err != nil {
		t.Fatal(err)
	}
	if string(data) != "abcde" {
		t.Fatalf("data = %q want abcde (续传后不应拼接错位)", data)
	}
}

// 同名但大小不同 = 另一个文件,必须新开会话(不能被「同名复用」误伤)。
func TestUploadInitDifferentSizeGetsNewSession(t *testing.T) {
	s := newUploadTestServer(t)
	first, _, err := startTestUpload(s, "dup.bin", 10)
	if err != nil {
		t.Fatal(err)
	}
	second, _, err := startTestUpload(s, "dup.bin", 20)
	if err != nil {
		t.Fatal(err)
	}
	if second.ID == first.ID {
		t.Fatal("不同大小复用了同一会话")
	}
	if filepath.Base(second.DestAbs) != "dup (1).bin" {
		t.Fatalf("dest = %s, want dup (1).bin", second.DestAbs)
	}
}
