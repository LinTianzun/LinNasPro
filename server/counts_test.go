package main

// /api/counts 聚合计数的单测:一次 SQL 算出的各类文件数要与 /api/files/by-kind 一致,
// 并保持 MediaHide 排除口径;非管理员只能看到自己的分享数。
import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
)

func callCounts(t *testing.T, s *Server) (int, countsResponse) {
	t.Helper()
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/counts", nil)
	s.handleCounts(rec, req)
	var body countsResponse
	_ = json.Unmarshal(rec.Body.Bytes(), &body)
	return rec.Code, body
}

func TestHandleCountsKindsMatchByKind(t *testing.T) {
	s := newFilesKindTestServer(t)
	code, body := callCounts(t, s)
	if code != http.StatusOK {
		t.Fatalf("status = %d", code)
	}

	// 夹具:lib1 两个文档 + 一个压缩包 + 一个视频;lib2 一个音频;
	// lib2/私有 下的 pdf 被 MediaHide 排除。
	want := map[string]int{"video": 1, "image": 0, "audio": 1, "doc": 2, "archive": 1, "other": 0}
	for k, n := range want {
		if body.Kinds[k] != n {
			t.Fatalf("kinds[%s] = %d, want %d(全部:%v)", k, body.Kinds[k], n, body.Kinds)
		}
	}
	if body.Files != 5 {
		t.Fatalf("files = %d, want 5(MediaHide 后的可见文件数)", body.Files)
	}

	// 与 by-kind 的 total 逐项对账,避免两套口径漂移。
	for _, k := range []string{"video", "image", "audio", "doc", "archive", "other"} {
		_, byKind, _ := callFilesByKind(t, s, "kind="+k)
		total, _ := byKind["total"].(float64)
		if int(total) != body.Kinds[k] {
			t.Fatalf("kind=%s counts=%d by-kind total=%v,应一致", k, body.Kinds[k], byKind["total"])
		}
	}
}

func TestHandleCountsUserListsNilSafe(t *testing.T) {
	s := newFilesKindTestServer(t)
	// 夹具没有 favorites/collections/shares 存储(与服务首次启动前的空态等价)
	code, body := callCounts(t, s)
	if code != http.StatusOK {
		t.Fatalf("status = %d", code)
	}
	if body.Favorites != 0 || body.Collections != 0 || body.Shares != 0 || body.Trash != 0 {
		t.Fatalf("空存储应全为 0,得到 %+v", body)
	}
}

func TestCountVisibleSharesByRole(t *testing.T) {
	s := &Server{}
	if got := s.countVisibleShares(httptest.NewRequest(http.MethodGet, "/api/counts", nil)); got != 0 {
		t.Fatalf("无 store 时应为 0,得到 %d", got)
	}
}

func TestCountsRouteVisibleToNonAdmin(t *testing.T) {
	if !nonAdminAllowed("/api/counts", http.MethodGet) {
		t.Fatal("viewer/user 也应能读左栏计数")
	}
}

// 回收站保留策略必须随 /api/counts 下发:前端曾把 30 天写死,
// 管理员改成 7 天后倒计时仍按 30 天算,填 0(不自动清理)时还会显示永远不会到的倒计时。
func TestHandleCountsCarriesTrashPolicy(t *testing.T) {
	s := newFilesKindTestServer(t)
	s.cfg.TrashRetentionDays = 7
	s.cfg.TrashMaxMB = 512
	code, body := callCounts(t, s)
	if code != http.StatusOK {
		t.Fatalf("status = %d", code)
	}
	if body.TrashRetentionDays != 7 {
		t.Fatalf("trashRetentionDays = %d, want 7", body.TrashRetentionDays)
	}
	if body.TrashMaxMB != 512 {
		t.Fatalf("trashMaxMB = %d, want 512", body.TrashMaxMB)
	}

	// 0 = 不自动清理,必须原样透传(不能被当成「缺省」替换回默认 30)。
	s.cfg.TrashRetentionDays = 0
	_, body = callCounts(t, s)
	if body.TrashRetentionDays != 0 {
		t.Fatalf("0 表示不自动清理,应透传 0,得到 %d", body.TrashRetentionDays)
	}
}
