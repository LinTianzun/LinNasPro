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
