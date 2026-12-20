package main

// P2-6 / P2-7 回归：
//  - 批量接口（删除 / 转发 / 打包）单次 seqs 超过 500 直接 400，避免超大 IN 查询放大开销；
//  - /api/backup/exists 走统一写路径守卫，回收站 / 排除目录 / 保险箱路径不被当作探针。

import (
	"net/http"
	"testing"
)

func TestSpaceBatchSeqsLimit(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")

	tooMany := make([]int64, spaceMaxSeqsPerRequest+1)
	for i := range tooMany {
		tooMany[i] = int64(i + 1)
	}

	cases := []struct {
		name string
		fn   http.HandlerFunc
		url  string
		body map[string]any
	}{
		{"delete", s.handleSpaceDelete, "/api/space/messages/delete", map[string]any{"conv": "", "seqs": tooMany}},
		{"forward", s.handleSpaceForward, "/api/space/messages/forward", map[string]any{"fromConv": "", "toConv": "", "seqs": tooMany}},
		{"zip", s.handleSpaceAttachmentsZip, "/api/space/attachments/zip", map[string]any{"conv": "", "seqs": tooMany}},
	}
	for _, tc := range cases {
		rec := convDo(t, alice, http.MethodPost, tc.url, tc.body, "dev-a", tc.fn)
		if rec.Code != http.StatusBadRequest {
			t.Errorf("%s: 超过 %d 条应 400, got %d (%s)", tc.name, spaceMaxSeqsPerRequest, rec.Code, rec.Body.String())
		}
	}
}

func TestBackupExistsUsesWriteGuard(t *testing.T) {
	s, _ := newWritableGuardServer(t)

	body := map[string]any{
		"dir":   "/lib1/.linNasTrash",
		"items": []map[string]any{{"name": "a.txt", "size": 1}},
	}
	rec := writablePost(t, s.handleBackupExists, "/api/backup/exists", body)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("回收站目录应 403, got %d (%s)", rec.Code, rec.Body.String())
	}

	body["dir"] = "/lib1/secret"
	rec = writablePost(t, s.handleBackupExists, "/api/backup/exists", body)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("排除目录应 403, got %d (%s)", rec.Code, rec.Body.String())
	}

	body["dir"] = "/lib1/normal"
	rec = writablePost(t, s.handleBackupExists, "/api/backup/exists", body)
	if rec.Code != http.StatusOK {
		t.Fatalf("正常目录应 200, got %d (%s)", rec.Code, rec.Body.String())
	}
}