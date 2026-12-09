package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
)

func TestParsePageSpec(t *testing.T) {
	cases := []struct {
		name          string
		query         string
		paged         bool
		offset, limit int
	}{
		{"不传 limit 保持全量", "", false, 0, 0},
		{"正常分页", "limit=5&offset=7", true, 7, 5},
		{"负偏移归零", "limit=5&offset=-3", true, 0, 5},
		{"上限夹取", "limit=9999", true, 0, pageMaxSize},
		{"零视为不分页", "limit=0&offset=2", false, 0, 0},
		{"非法值视为不分页", "limit=abc", false, 0, 0},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			values := url.Values{}
			for _, kv := range strings.Split(tc.query, "&") {
				if kv == "" {
					continue
				}
				parts := strings.SplitN(kv, "=", 2)
				values.Set(parts[0], parts[1])
			}
			p := parsePageSpec(values)
			if p.paged != tc.paged || p.offset != tc.offset || p.limit != tc.limit {
				t.Fatalf("got %+v, want paged=%v offset=%d limit=%d", p, tc.paged, tc.offset, tc.limit)
			}
		})
	}

	p := pageSpec{offset: 8, limit: 3, paged: true}
	from, to := p.bounds(10)
	if from != 8 || to != 10 {
		t.Fatalf("bounds(10) = %d,%d, want 8,10", from, to)
	}
	from, to = p.bounds(5)
	if from != 0 || to != 5 {
		t.Fatalf("offset 越界时应返回空页, got %d,%d", from, to)
	}
}

type aggPage[T any] struct {
	Items  []T `json:"items"`
	Total  int `json:"total"`
	Offset int `json:"offset"`
	Limit  int `json:"limit"`
}

func decodeAggPage[T any](t *testing.T, rec *httptest.ResponseRecorder) aggPage[T] {
	t.Helper()
	if rec.Code != http.StatusOK {
		t.Fatalf("status=%d body=%s", rec.Code, rec.Body.String())
	}
	var out aggPage[T]
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatalf("bad json %v: %s", err, rec.Body.String())
	}
	return out
}

func TestFavoritesListPaging(t *testing.T) {
	dataDir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dataDir}, favorites: newFavoriteStore(dataDir)}
	for i := 0; i < 12; i++ {
		vpath := fmt.Sprintf("/lib1/f%02d.mp4", i)
		if _, err := s.favorites.add("id:u1", favoriteItem{VPath: vpath, Name: vpath}); err != nil {
			t.Fatal(err)
		}
	}
	call := func(query string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodGet, "/api/favorites"+query, nil)
		req = req.WithContext(withUser(req.Context(), &Session{UserID: "u1", Username: "alice", Role: "user"}))
		rec := httptest.NewRecorder()
		s.handleFavoritesList(rec, req)
		return rec
	}
	p1 := decodeAggPage[favoriteItemView](t, call("?limit=5&offset=0"))
	p2 := decodeAggPage[favoriteItemView](t, call("?limit=5&offset=5"))
	if p1.Total != 12 || len(p1.Items) != 5 || p2.Total != 12 || len(p2.Items) != 5 {
		t.Fatalf("分页结果不对: p1=%d/%d p2=%d/%d", len(p1.Items), p1.Total, len(p2.Items), p2.Total)
	}
	seen := map[string]bool{}
	for _, it := range append(p1.Items, p2.Items...) {
		if seen[it.VPath] {
			t.Fatalf("两页出现重复条目 %s", it.VPath)
		}
		seen[it.VPath] = true
	}
	var raw map[string]json.RawMessage
	if err := json.Unmarshal(call("").Body.Bytes(), &raw); err != nil {
		t.Fatal(err)
	}
	if _, ok := raw["total"]; ok {
		t.Fatal("不传 limit 时必须保持旧响应形状(不带 total)")
	}
}

func TestCollectionsListPaging(t *testing.T) {
	dataDir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dataDir}, collections: newCollectionStore(dataDir)}
	for i := 0; i < 12; i++ {
		if _, err := s.collections.create("id:u1", fmt.Sprintf("合集%02d", i)); err != nil {
			t.Fatal(err)
		}
	}
	call := func(query string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodGet, "/api/collections"+query, nil)
		req = req.WithContext(withUser(req.Context(), &Session{UserID: "u1", Username: "alice", Role: "user"}))
		rec := httptest.NewRecorder()
		s.handleCollectionsList(rec, req)
		return rec
	}
	p1 := decodeAggPage[collectionView](t, call("?limit=5&offset=0"))
	p2 := decodeAggPage[collectionView](t, call("?limit=5&offset=5"))
	if p1.Total != 12 || len(p1.Items) != 5 || p2.Total != 12 || len(p2.Items) != 5 {
		t.Fatalf("分页结果不对: p1=%d/%d p2=%d/%d", len(p1.Items), p1.Total, len(p2.Items), p2.Total)
	}
	if p1.Items[0].ID == p2.Items[0].ID {
		t.Fatal("第二页复制了第一页的合集")
	}
}

func TestSharesListPaging(t *testing.T) {
	s, _, _ := newShareTestServer(t)
	for i := 0; i < 12; i++ {
		id := fmt.Sprintf("s%02d", i)
		if err := s.shares.Add(Share{ID: id, Name: id, VPath: "/lib1/" + id, CreatedBy: "admin"}); err != nil {
			t.Fatal(err)
		}
	}
	call := func(query string) *httptest.ResponseRecorder {
		rec := httptest.NewRecorder()
		s.handleSharesList(rec, httptest.NewRequest(http.MethodGet, "/api/shares"+query, nil))
		return rec
	}
	p1 := decodeAggPage[map[string]any](t, call("?limit=5&offset=0"))
	p2 := decodeAggPage[map[string]any](t, call("?limit=5&offset=5"))
	if p1.Total != 12 || len(p1.Items) != 5 || p2.Total != 12 || len(p2.Items) != 5 {
		t.Fatalf("分页结果不对: p1=%d/%d p2=%d/%d", len(p1.Items), p1.Total, len(p2.Items), p2.Total)
	}
	if p1.Items[0]["id"] == p2.Items[0]["id"] {
		t.Fatal("第二页复制了第一页的分享")
	}
}

func TestTrashListPaging(t *testing.T) {
	s, _ := seedTrash(t, 12)
	call := func(query string) *httptest.ResponseRecorder {
		rec := httptest.NewRecorder()
		s.handleTrashList(rec, httptest.NewRequest(http.MethodGet, "/api/trash"+query, nil))
		return rec
	}
	p1 := decodeAggPage[trashItem](t, call("?limit=5&offset=0"))
	p2 := decodeAggPage[trashItem](t, call("?limit=5&offset=5"))
	p3 := decodeAggPage[trashItem](t, call("?limit=5&offset=10"))
	if p1.Total != 12 || len(p1.Items) != 5 || len(p2.Items) != 5 || len(p3.Items) != 2 {
		t.Fatalf("分页结果不对: %d/%d, %d/%d, %d/%d", len(p1.Items), p1.Total, len(p2.Items), p2.Total, len(p3.Items), p3.Total)
	}
	seen := map[string]bool{}
	for _, it := range append(append(p1.Items, p2.Items...), p3.Items...) {
		if seen[it.ID] {
			t.Fatalf("两页出现重复条目 %s", it.ID)
		}
		seen[it.ID] = true
	}
	if len(seen) != 12 {
		t.Fatalf("翻页后只覆盖 %d 条, want 12", len(seen))
	}
	// 不传 limit 仍必须是裸数组(老契约),不能变成 {items:...}。
	if body := call("").Body.String(); !strings.HasPrefix(strings.TrimSpace(body), "[") {
		t.Fatalf("无分页参数时应返回裸数组, got %s", body)
	}
}
