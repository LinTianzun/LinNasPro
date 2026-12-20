package main

import (
	"encoding/json"
	"net/http"
	"testing"
)

func TestSpaceArchivesSyncAndIsolation(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	bob := convSession(t, s, "bob")

	// 新建:一个我的设备归档、一个会话归档。
	body := map[string]any{"archives": []map[string]any{
		{"id": "arc-1", "conv": "", "title": "我的归档", "targetName": "我的设备", "type": "archive", "created": 1700000000,
			"items": []map[string]any{{"seq": 1, "sender": "alice", "text": "你好"}}},
		{"id": "arc-2", "conv": "g:demo", "title": "群归档", "targetName": "测试群", "type": "forward", "created": 1700000001,
			"items": []map[string]any{{"seq": 2, "text": "x"}}},
	}}
	rec := convDo(t, alice, http.MethodPost, "/api/space/archives", body, "dev-a", s.handleSpaceArchivesSave)
	if rec.Code != http.StatusOK {
		t.Fatalf("save status=%d body=%s", rec.Code, rec.Body.String())
	}

	// Web/Android 另一端能读到,字段与条目保留。
	rec = convDo(t, alice, http.MethodGet, "/api/space/archives", nil, "dev-b", s.handleSpaceArchivesGet)
	if rec.Code != http.StatusOK {
		t.Fatalf("get status=%d body=%s", rec.Code, rec.Body.String())
	}
	var out struct {
		Archives []spaceArchive `json:"archives"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatal(err)
	}
	if len(out.Archives) != 2 {
		t.Fatalf("want 2 archives, got %d", len(out.Archives))
	}
	if out.Archives[1].ID != "arc-1" || out.Archives[1].Conv != "" || len(out.Archives[1].Items) != 1 {
		t.Fatalf("unexpected self archive: %+v", out.Archives[1])
	}
	if out.Archives[0].ID != "arc-2" || out.Archives[0].Conv != "g:demo" || out.Archives[0].Type != "forward" {
		t.Fatalf("unexpected group archive: %+v", out.Archives[0])
	}

	// 按会话过滤。
	rec = convDo(t, alice, http.MethodGet, "/api/space/archives?conv=g:demo", nil, "dev-b", s.handleSpaceArchivesGet)
	if rec.Code != http.StatusOK {
		t.Fatalf("get conv status=%d body=%s", rec.Code, rec.Body.String())
	}
	out.Archives = nil
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatal(err)
	}
	if len(out.Archives) != 1 || out.Archives[0].ID != "arc-2" {
		t.Fatalf("conv filter mismatch: %+v", out.Archives)
	}

	// 账号隔离。
	rec = convDo(t, bob, http.MethodGet, "/api/space/archives", nil, "dev-b", s.handleSpaceArchivesGet)
	if rec.Code != http.StatusOK {
		t.Fatalf("bob get status=%d body=%s", rec.Code, rec.Body.String())
	}
	out.Archives = nil
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatal(err)
	}
	if len(out.Archives) != 0 {
		t.Fatalf("bob should see 0 archives, got %d", len(out.Archives))
	}
	// bob 删不动 alice 的归档。
	rec = convDo(t, bob, http.MethodPost, "/api/space/archives/delete", map[string]any{"id": "arc-1"}, "dev-b", s.handleSpaceArchivesDelete)
	if rec.Code != http.StatusOK {
		t.Fatalf("bob delete status=%d", rec.Code)
	}
	rec = convDo(t, alice, http.MethodGet, "/api/space/archives?conv=", nil, "dev-a", s.handleSpaceArchivesGet)
	out.Archives = nil
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatal(err)
	}
	if len(out.Archives) != 1 || out.Archives[0].ID != "arc-1" {
		t.Fatalf("bob 不应删除 alice 归档: %+v", out.Archives)
	}

	// 重命名走 upsert。
	rec = convDo(t, alice, http.MethodPost, "/api/space/archives", map[string]any{"archives": []map[string]any{
		{"id": "arc-1", "conv": "", "title": "改名后", "targetName": "我的设备", "created": 1700000000,
			"items": []map[string]any{{"seq": 1, "sender": "alice", "text": "你好"}}},
	}}, "dev-a", s.handleSpaceArchivesSave)
	if rec.Code != http.StatusOK {
		t.Fatalf("rename status=%d body=%s", rec.Code, rec.Body.String())
	}
	rec = convDo(t, alice, http.MethodGet, "/api/space/archives?conv=", nil, "dev-a", s.handleSpaceArchivesGet)
	out.Archives = nil
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatal(err)
	}
	if len(out.Archives) != 1 || out.Archives[0].Title != "改名后" {
		t.Fatalf("rename not applied: %+v", out.Archives)
	}

	// 删除。
	rec = convDo(t, alice, http.MethodPost, "/api/space/archives/delete", map[string]any{"id": "arc-1"}, "dev-a", s.handleSpaceArchivesDelete)
	if rec.Code != http.StatusOK {
		t.Fatalf("delete status=%d body=%s", rec.Code, rec.Body.String())
	}
	rec = convDo(t, alice, http.MethodGet, "/api/space/archives?conv=", nil, "dev-a", s.handleSpaceArchivesGet)
	out.Archives = nil
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatal(err)
	}
	if len(out.Archives) != 0 {
		t.Fatalf("self archive should be deleted, got %+v", out.Archives)
	}
}

func TestSpaceArchivesValidation(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	cases := []struct {
		name   string
		body   map[string]any
		status int
	}{
		{"空列表", map[string]any{"archives": []any{}}, http.StatusBadRequest},
		{"缺 id", map[string]any{"archives": []map[string]any{{"title": "x", "items": []any{}}}}, http.StatusBadRequest},
		{"条目非对象", map[string]any{"archives": []map[string]any{{"id": "a", "items": []any{"str"}}}}, http.StatusBadRequest},
		{"id 过长", map[string]any{"archives": []map[string]any{{"id": string(make([]byte, 90)), "items": []any{}}}}, http.StatusBadRequest},
	}
	for _, c := range cases {
		rec := convDo(t, alice, http.MethodPost, "/api/space/archives", c.body, "dev-a", s.handleSpaceArchivesSave)
		if rec.Code != c.status {
			t.Errorf("%s: status=%d want %d body=%s", c.name, rec.Code, c.status, rec.Body.String())
		}
	}
	rec := convDo(t, alice, http.MethodPost, "/api/space/archives/delete", map[string]any{"id": ""}, "dev-a", s.handleSpaceArchivesDelete)
	if rec.Code != http.StatusBadRequest {
		t.Errorf("empty delete id status=%d", rec.Code)
	}
}