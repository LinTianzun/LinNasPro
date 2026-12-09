package main

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"testing"
	"time"
)

func TestAggKindOfMatchesWebFilter(t *testing.T) {
	cases := []struct {
		name  string
		isDir bool
		want  string
	}{
		{"文件夹", true, "folder"},
		{"clip.MP4", false, "video"},
		{"封面.jpg", false, "image"},
		{"song.mp3", false, "audio"},
		{"笔记.md", false, "doc"},
		{"bundle.zip", false, "archive"},
		{"unknown.bin", false, "other"},
	}
	for _, tc := range cases {
		if got := aggKindOf(tc.name, tc.isDir); got != tc.want {
			t.Fatalf("aggKindOf(%q,%v)=%q, want %q", tc.name, tc.isDir, got, tc.want)
		}
	}
}

func TestParseAggFilter(t *testing.T) {
	v := url.Values{"q": []string{"  REPORT  "}, "kind": []string{"DOC"}, "from": []string{"100"}, "to": []string{"200"}}
	f := parseAggFilter(v)
	if !f.active() || f.q != "report" || f.kind != "doc" || f.from != 100 || f.to != 200 {
		t.Fatalf("unexpected filter: %+v", f)
	}
	if parseAggFilter(url.Values{"kind": []string{"all"}}).active() {
		t.Fatal("kind=all 应当等价于不筛选")
	}
	if parseAggFilter(url.Values{"kind": []string{"bogus"}}).active() {
		t.Fatal("非法 kind 应当被忽略")
	}
}

func TestFavoritesListFilter(t *testing.T) {
	dataDir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dataDir}, favorites: newFavoriteStore(dataDir)}
	items := []favoriteItem{
		{VPath: "/lib1/周报.pdf", Name: "周报.pdf"},
		{VPath: "/lib1/旅行.jpg", Name: "旅行.jpg"},
		{VPath: "/lib1/演示.mp4", Name: "演示.mp4"},
		{VPath: "/lib1/归档", Name: "归档", IsDir: true},
	}
	for _, it := range items {
		if _, err := s.favorites.add("id:u1", it); err != nil {
			t.Fatal(err)
		}
	}
	call := func(query string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodGet, "/api/favorites"+query, nil)
		req = req.WithContext(withUser(req.Context(), &Session{UserID: "u1", Role: "user"}))
		rec := httptest.NewRecorder()
		s.handleFavoritesList(rec, req)
		return rec
	}
	p := decodeAggPage[favoriteItemView](t, call("?q=周报"))
	if p.Total != 1 || len(p.Items) != 1 || p.Items[0].Name != "周报.pdf" {
		t.Fatalf("关键词筛选失败: %+v", p)
	}
	p = decodeAggPage[favoriteItemView](t, call("?kind=doc&limit=10"))
	if p.Total != 1 || len(p.Items) != 1 || p.Items[0].Name != "周报.pdf" {
		t.Fatalf("类型筛选失败: %+v", p)
	}
	p = decodeAggPage[favoriteItemView](t, call("?kind=folder&limit=10"))
	if p.Total != 1 || !p.Items[0].IsDir {
		t.Fatalf("目录筛选失败: %+v", p)
	}
}

func TestCollectionsListFilter(t *testing.T) {
	dataDir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dataDir}, collections: newCollectionStore(dataDir)}
	c1, err := s.collections.create("id:u1", "家庭照片")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := s.collections.addEntries("id:u1", c1.ID, []collectionEntry{{VPath: "/lib1/secret-report.pdf", Name: "secret-report.pdf"}}); err != nil {
		t.Fatal(err)
	}
	if _, err := s.collections.create("id:u1", "工作资料"); err != nil {
		t.Fatal(err)
	}
	call := func(query string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodGet, "/api/collections"+query, nil)
		req = req.WithContext(withUser(req.Context(), &Session{UserID: "u1", Role: "user"}))
		rec := httptest.NewRecorder()
		s.handleCollectionsList(rec, req)
		return rec
	}
	p := decodeAggPage[collectionView](t, call("?q=secret"))
	if p.Total != 1 || p.Items[0].ID != c1.ID {
		t.Fatalf("合集内条目关键词应命中所属合集: %+v", p)
	}
	p = decodeAggPage[collectionView](t, call("?kind=image&limit=10"))
	if p.Total != 0 {
		t.Fatalf("合集是目录,按 image 筛选应为空, got %d", p.Total)
	}
}

func TestSharesListFilter(t *testing.T) {
	s, _, _ := newShareTestServer(t)
	for i, name := range []string{"合同.pdf", "样片.mp4", "封面.png", "资料.zip"} {
		id := fmt.Sprintf("s%d", i)
		if err := s.shares.Add(Share{ID: id, Name: name, VPath: "/lib1/" + name, CreatedBy: "admin"}); err != nil {
			t.Fatal(err)
		}
	}
	call := func(query string) *httptest.ResponseRecorder {
		rec := httptest.NewRecorder()
		s.handleSharesList(rec, httptest.NewRequest(http.MethodGet, "/api/shares"+query, nil))
		return rec
	}
	p := decodeAggPage[map[string]any](t, call("?q=合同&limit=10"))
	if p.Total != 1 || len(p.Items) != 1 || p.Items[0]["name"] != "合同.pdf" {
		t.Fatalf("分享关键词筛选失败: %+v", p)
	}
	p = decodeAggPage[map[string]any](t, call("?kind=image&limit=10"))
	if p.Total != 1 || p.Items[0]["name"] != "封面.png" {
		t.Fatalf("分享类型筛选失败: %+v", p)
	}
}

func TestTrashListFilter(t *testing.T) {
	s, _ := seedTrash(t, 12)
	call := func(query string) *httptest.ResponseRecorder {
		rec := httptest.NewRecorder()
		s.handleTrashList(rec, httptest.NewRequest(http.MethodGet, "/api/trash"+query, nil))
		return rec
	}
	p := decodeAggPage[trashItem](t, call("?q=f0003&limit=10"))
	if p.Total != 1 || len(p.Items) != 1 || p.Items[0].ID != "id0003" {
		t.Fatalf("回收站关键词筛选失败: %+v", p)
	}
	p = decodeAggPage[trashItem](t, call("?kind=folder&limit=10"))
	if p.Total != 2 { // seedTrash 每 10 个里有 1 个目录: 0000/0010
		t.Fatalf("回收站目录筛选总数异常: got %d", p.Total)
	}
	since := time.Now().Add(-time.Hour).Unix()
	p = decodeAggPage[trashItem](t, call(fmt.Sprintf("?from=%d&limit=5", since)))
	if p.Total != 12 || len(p.Items) != 5 {
		t.Fatalf("近 1 小时筛选应命中全部: total=%d items=%d", p.Total, len(p.Items))
	}
	future := time.Now().Add(time.Hour).Unix()
	p = decodeAggPage[trashItem](t, call(fmt.Sprintf("?from=%d&limit=5", future)))
	if p.Total != 0 {
		t.Fatalf("未来时间窗应为空, got %d", p.Total)
	}
}
