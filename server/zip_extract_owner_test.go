package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"testing"
)

// startZipExtractAs 以指定账号身份发起解压(不指定则为匿名)。
func startZipExtractAs(t *testing.T, s *Server, body map[string]any, sess *Session) *httptest.ResponseRecorder {
	t.Helper()
	raw, _ := json.Marshal(body)
	req := httptest.NewRequest(http.MethodPost, "/api/zip/extract", bytes.NewReader(raw))
	if sess != nil {
		req = withTestUser(req, sess)
	}
	rec := httptest.NewRecorder()
	s.handleZipExtract(rec, req)
	return rec
}

// zipStatusAs 以指定账号身份查询任务状态。
func zipStatusAs(t *testing.T, s *Server, id string, sess *Session) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(http.MethodGet, "/api/zip/extract/status?id="+url.QueryEscape(id), nil)
	if sess != nil {
		req = withTestUser(req, sess)
	}
	rec := httptest.NewRecorder()
	s.handleZipExtractStatus(rec, req)
	return rec
}

// zipCancelAs 以指定账号身份取消任务。
func zipCancelAs(t *testing.T, s *Server, id string, sess *Session) *httptest.ResponseRecorder {
	t.Helper()
	raw, _ := json.Marshal(map[string]string{"id": id})
	req := httptest.NewRequest(http.MethodPost, "/api/zip/extract/cancel", bytes.NewReader(raw))
	if sess != nil {
		req = withTestUser(req, sess)
	}
	rec := httptest.NewRecorder()
	s.handleZipExtractCancel(rec, req)
	return rec
}

// TestZipExtractJobBoundToOwner 校验解压任务 ID 只是创建者本人的凭据:
// 别的账号拿到 ID,status / cancel / retry 一律按「不存在」处理(404),
// 免得跨账号窥探任务进度、取消别人的解压,或借重试入口越权写入。
func TestZipExtractJobBoundToOwner(t *testing.T) {
	s, libDir := newZipTestServer(t)
	writeSeedZip(t, filepath.Join(libDir, "arc.zip"), []zipSeed{{name: "a.txt", body: "owner"}})

	alice := &Session{UserID: "u-alice", Username: "alice", Role: "user"}
	bob := &Session{UserID: "u-bob", Username: "bob", Role: "user"}

	rec := startZipExtractAs(t, s, map[string]any{
		"vpath": "/lib1/arc.zip", "dest": "/lib1",
	}, alice)
	if rec.Code != http.StatusOK {
		t.Fatalf("启动失败 %d: %s", rec.Code, rec.Body.String())
	}
	var start map[string]any
	if err := json.Unmarshal(rec.Body.Bytes(), &start); err != nil {
		t.Fatal(err)
	}
	id, _ := start["id"].(string)
	if id == "" {
		t.Fatal("响应里缺少任务 ID")
	}
	if st := waitZipJob(t, s, id); st.State != "done" {
		t.Fatalf("任务状态 = %s (%s)", st.State, st.Error)
	}

	// 主人本人:status 正常。
	if r := zipStatusAs(t, s, id, alice); r.Code != http.StatusOK {
		t.Fatalf("主人查询状态应 200,实际 %d: %s", r.Code, r.Body.String())
	}
	// 别的账号:三个入口全部按「不存在」处理。
	if r := zipStatusAs(t, s, id, bob); r.Code != http.StatusNotFound {
		t.Errorf("他人查询状态应 404,实际 %d: %s", r.Code, r.Body.String())
	}
	if r := zipCancelAs(t, s, id, bob); r.Code != http.StatusNotFound {
		t.Errorf("他人取消应 404,实际 %d: %s", r.Code, r.Body.String())
	}
	rec = startZipExtractAs(t, s, map[string]any{"retryOf": id}, bob)
	if rec.Code != http.StatusNotFound {
		t.Errorf("他人重试应 404,实际 %d: %s", rec.Code, rec.Body.String())
	}

	// 别人的重试不得改动任务本身(重试计数 / 状态都不变)。
	if st := waitZipJob(t, s, id); st.State != "done" || st.Retries != 0 {
		t.Errorf("越权重试后任务不应变化: state=%s retries=%d", st.State, st.Retries)
	}
}

// TestZipExtractJobIDNotSequential 校验任务 ID 不可预测:
// 旧实现是自增序号("zj1"、"zj2"…),拿到一个就能顺着猜出后面所有任务 ID。
func TestZipExtractJobIDNotSequential(t *testing.T) {
	s, libDir := newZipTestServer(t)
	writeSeedZip(t, filepath.Join(libDir, "arc.zip"), []zipSeed{{name: "a.txt", body: "seq"}})

	sequential := regexp.MustCompile(`^zj\d+$`)
	ids := map[string]bool{}
	for i := 0; i < 3; i++ {
		rec := startZipExtract(t, s, map[string]any{"vpath": "/lib1/arc.zip", "dest": "/lib1"})
		if rec.Code != http.StatusOK {
			t.Fatalf("启动失败 %d: %s", rec.Code, rec.Body.String())
		}
		var start map[string]any
		if err := json.Unmarshal(rec.Body.Bytes(), &start); err != nil {
			t.Fatal(err)
		}
		id, _ := start["id"].(string)
		if sequential.MatchString(id) {
			t.Errorf("任务 ID %q 仍是可猜的序号", id)
		}
		if len(id) < 10 {
			t.Errorf("任务 ID %q 熵不足,易被枚举", id)
		}
		if ids[id] {
			t.Errorf("任务 ID %q 重复", id)
		}
		ids[id] = true
		waitZipJob(t, s, id)
	}
}

// TestZipExtractRetryRefusesDestOutsideLibrary 校验重试前会复核目标目录:
// 存储库被停用后,重试必须被拒绝,且不得清理目标目录里的残留产物
// (否则一次「重试」就能删掉别的目录)。
func TestZipExtractRetryRefusesDestOutsideLibrary(t *testing.T) {
	s, libDir := newZipTestServer(t)
	srcAbs := filepath.Join(libDir, "arc.zip")
	writeSeedZip(t, srcAbs, []zipSeed{{name: "a.txt", body: "safe"}})

	outDir := filepath.Join(libDir, "out")
	if err := os.MkdirAll(outDir, 0o755); err != nil {
		t.Fatal(err)
	}
	// 预置残留产物:重试若继续执行,这个文件会被清掉。
	leftover := filepath.Join(outDir, "leftover.part")
	if err := os.WriteFile(leftover, []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}

	job := &zipExtractJob{
		ID: "zjdisabled", State: "error", Err: "boom",
		Dest: outDir, DestVPath: "/lib1/out",
		SrcAbs: srcAbs, Kind: archiveZip, Mode: "rename",
		OwnerKey: "guest",
	}
	s.zipJobsMgr().add(job)

	// 停用存储库:目标目录已不再可用。
	s.cfg.Libraries[0].Enabled = false
	rec := startZipExtract(t, s, map[string]any{"retryOf": "zjdisabled"})
	if rec.Code != http.StatusConflict {
		t.Fatalf("库停用后重试应 409,实际 %d: %s", rec.Code, rec.Body.String())
	}
	if !strings.Contains(rec.Body.String(), "不可用") {
		t.Errorf("错误信息应说明目标目录不可用,实际: %s", rec.Body.String())
	}
	if _, err := os.Stat(leftover); err != nil {
		t.Errorf("重试被拒时不应清理目标目录残留: %v", err)
	}
	if st := job.snapshot(); st.State != "error" || st.Retries != 0 {
		t.Errorf("重试被拒后任务应保持失败且未重试: state=%s retries=%d", st.State, st.Retries)
	}
}
