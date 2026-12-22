package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func writeTinyPNG(t *testing.T, p string) {
	t.Helper()
	// 1x1 透明 PNG
	raw := []byte{0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4, 0x89, 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41, 0x54, 0x78, 0x9C, 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4, 0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE, 0x42, 0x60, 0x82}
	if err := os.WriteFile(p, raw, 0o644); err != nil {
		t.Fatal(err)
	}
}

func shareManageReq(t *testing.T, s *Server, handler func(http.ResponseWriter, *http.Request), method, target string, body any) *httptest.ResponseRecorder {
	t.Helper()
	var rdr *bytes.Reader
	if body != nil {
		raw, _ := json.Marshal(body)
		rdr = bytes.NewReader(raw)
	} else {
		rdr = bytes.NewReader(nil)
	}
	req := httptest.NewRequest(method, target, rdr)
	req.RemoteAddr = "10.9.8.1:1111"
	rec := httptest.NewRecorder()
	handler(rec, req)
	return rec
}

// 品牌字段校验:非图片 / 不存在路径应 400;正常图片与长度限制。
func TestNormalizeShareBrandValidation(t *testing.T) {
	s, _, root := newShareTestServer(t)
	writeTinyPNG(t, filepath.Join(root, "cover.png"))
	if err := os.WriteFile(filepath.Join(root, "note.txt"), []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, _, _, err := s.normalizeShareBrand("品牌", "副标题", "/lib1/note.txt"); err == nil {
		t.Fatal("非图片文件不应被接受为封面")
	}
	if _, _, _, err := s.normalizeShareBrand("品牌", "副标题", "/lib1/missing.png"); err == nil {
		t.Fatal("不存在的封面应被拒绝")
	}
	if _, _, _, err := s.normalizeShareBrand(strings.Repeat("长", 41), "", ""); err == nil {
		t.Fatal("超长品牌标题应被拒绝")
	}
	if _, _, _, err := s.normalizeShareBrand("品牌", strings.Repeat("长", 61), ""); err == nil {
		t.Fatal("超长品牌副标题应被拒绝")
	}
	ti, tg, cv, err := s.normalizeShareBrand(" 我的分享 ", " 副标题 ", "/lib1/cover.png")
	if err != nil || ti != "我的分享" || tg != "副标题" || cv != "/lib1/cover.png" {
		t.Fatalf("合法品牌字段应通过并 trim: %q %q %q err=%v", ti, tg, cv, err)
	}
}

// 新建分享可带品牌与封面;更新接口可单独改品牌/封面而不动分享码。
func TestShareCreateAndUpdateBrand(t *testing.T) {
	s, _, root := newShareTestServer(t)
	admin := &Session{UserID: "u1", Username: "admin", Role: "admin"}
	create := func(body any) *httptest.ResponseRecorder {
		raw, _ := json.Marshal(body)
		req := httptest.NewRequest(http.MethodPost, "/api/shares", bytes.NewReader(raw))
		req = req.WithContext(withUser(req.Context(), admin))
		rec := httptest.NewRecorder()
		s.handleSharesCreate(rec, req)
		return rec
	}
	update := func(body any) *httptest.ResponseRecorder {
		raw, _ := json.Marshal(body)
		req := httptest.NewRequest(http.MethodPost, "/api/shares/update", bytes.NewReader(raw))
		req = req.WithContext(withUser(req.Context(), admin))
		rec := httptest.NewRecorder()
		s.handleSharesUpdate(rec, req)
		return rec
	}
	writeTinyPNG(t, filepath.Join(root, "cover.png"))
	if err := os.WriteFile(filepath.Join(root, "a.txt"), []byte("a"), 0o644); err != nil {
		t.Fatal(err)
	}
	rec := create(map[string]any{
		"vpath": "/lib1/a.txt", "allowDownload": true,
		"brandTitle": "我的品牌", "brandTagline": "专属分享页", "coverVPath": "/lib1/cover.png",
	})
	if rec.Code != http.StatusOK {
		t.Fatalf("创建应 200, got %d %s", rec.Code, rec.Body.String())
	}
	var created map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &created)
	id, _ := created["id"].(string)
	sh := s.shares.raw(id)
	if sh == nil || sh.BrandTitle != "我的品牌" || sh.CoverVPath != "/lib1/cover.png" {
		t.Fatalf("创建后应保存品牌与封面: %+v", sh)
	}
	// 只改品牌标题,不传 code → 分享码不变
	rec2 := update(map[string]any{
		"id": id, "brandTitle": "新品牌",
	})
	if rec2.Code != http.StatusOK {
		t.Fatalf("更新应 200, got %d %s", rec2.Code, rec2.Body.String())
	}
	sh2 := s.shares.raw(id)
	if sh2.BrandTitle != "新品牌" || sh2.BrandTagline != "专属分享页" || sh2.CoverVPath != "/lib1/cover.png" {
		t.Fatalf("只改品牌标题不应清空其它字段: %+v", sh2)
	}
	// 清空品牌与封面
	rec3 := update(map[string]any{
		"id": id, "brandTitle": "", "brandTagline": "", "coverVPath": "",
	})
	if rec3.Code != http.StatusOK {
		t.Fatalf("清空应 200, got %d %s", rec3.Code, rec3.Body.String())
	}
	sh3 := s.shares.raw(id)
	if sh3.BrandTitle != "" || sh3.CoverVPath != "" {
		t.Fatalf("应已清空品牌与封面: %+v", sh3)
	}
}

// 封面公开接口:有密码的分享必须带正确 pw 才返回图片;请求不累加访问次数。
func TestShareCoverEndpoint(t *testing.T) {
	s, _, root := newShareTestServer(t)
	writeTinyPNG(t, filepath.Join(root, "cover.png"))
	if err := os.WriteFile(filepath.Join(root, "a.txt"), []byte("a"), 0o644); err != nil {
		t.Fatal(err)
	}
	salt, hash := hashPassword("secret")
	sh := Share{ID: "sc1", VPath: "/lib1/a.txt", Name: "a.txt", PasswordSalt: salt, PasswordHash: hash,
		BrandTitle: "品牌", CoverVPath: "/lib1/cover.png"}
	if err := s.shares.Add(sh); err != nil {
		t.Fatal(err)
	}
	call := func(query string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodGet, "/api/share/sc1/cover"+query, nil)
		req.SetPathValue("id", "sc1")
		req.RemoteAddr = "10.9.8.1:1111"
		rec := httptest.NewRecorder()
		s.handleShareCover(rec, req)
		return rec
	}
	if rec := call(""); rec.Code != http.StatusForbidden {
		t.Fatalf("无密码应 403, got %d", rec.Code)
	}
	if rec := call("?pw=wrong"); rec.Code != http.StatusForbidden {
		t.Fatalf("错误密码应 403, got %d", rec.Code)
	}
	rec := call("?pw=secret")
	if rec.Code != http.StatusOK {
		t.Fatalf("正确密码应 200, got %d %s", rec.Code, rec.Body.String())
	}
	if ct := rec.Header().Get("Content-Type"); !strings.HasPrefix(ct, "image/") {
		t.Fatalf("封面应返回图片类型, got %q", ct)
	}
	if rec.Header().Get("X-Content-Type-Options") != "nosniff" {
		t.Fatal("封面应带 nosniff")
	}
	cur := s.shares.raw("sc1")
	if cur.Visits != 0 {
		t.Fatalf("封面请求不应累加访问次数, got %d", cur.Visits)
	}
}

// 每日统计:访问与下载分别计入当天桶,/api/shares/access 返回按天补齐的序列与总计。
func TestShareDailyStatsAndAccess(t *testing.T) {
	s, _, root := newShareTestServer(t)
	if err := os.WriteFile(filepath.Join(root, "a.txt"), []byte("a"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := s.shares.Add(Share{ID: "st1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true, MaxDownloads: 5}); err != nil {
		t.Fatal(err)
	}
	// 两次根访问(handleShareInfo 会同时记 RecordVisitUA + RecordAccess)
	for i := 0; i < 2; i++ {
		if rec := shareInfoGet(t, s, "st1", ""); rec.Code != http.StatusOK {
			t.Fatalf("info 应 200, got %d", rec.Code)
		}
	}
	if ok, _ := s.shares.ConsumeDownload("st1"); !ok {
		t.Fatal("下载应成功")
	}
	s.shares.RecordAccess("st1", "10.9.8.1", "ua", shareActionDownload, shareResultOK)
	rec := shareManageReq(t, s, s.handleShareAccess, http.MethodGet, "/api/shares/access?id=st1&days=7", nil)
	// handleShareAccess 读 URL query,不依赖 PathValue;这里直接调 handler 前要确保 URL 正确
	if rec.Code != http.StatusOK {
		t.Fatalf("access 应 200, got %d %s", rec.Code, rec.Body.String())
	}
	var out struct {
		Items  []ShareAccess    `json:"items"`
		Days   int              `json:"days"`
		Daily  []map[string]any `json:"daily"`
		Totals map[string]any   `json:"totals"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatal(err)
	}
	if out.Days != 7 || len(out.Daily) != 7 {
		t.Fatalf("应返回 7 天序列, got days=%d len=%d", out.Days, len(out.Daily))
	}
	today := out.Daily[len(out.Daily)-1]
	if today["visits"].(float64) != 2 || today["downloads"].(float64) != 1 {
		t.Fatalf("今天应访问 2 / 下载 1, got %v", today)
	}
	if out.Totals["visits"].(float64) != 2 || out.Totals["downloads"].(float64) != 1 {
		t.Fatalf("totals 应 2/1, got %v", out.Totals)
	}
	if len(out.Items) < 3 {
		t.Fatalf("访问明细应包含访问与下载记录, got %d", len(out.Items))
	}
}

// 列表状态筛选:active / expired / disabled / password / onetime / nodl + 总数。
func TestSharesListStateFilter(t *testing.T) {
	s, _, _ := newShareTestServer(t)
	now := time.Now().Unix()
	_ = s.shares.Add(Share{ID: "f1", Name: "active", AllowDownload: true})
	_ = s.shares.Add(Share{ID: "f2", Name: "expired", AllowDownload: true, ExpiresAt: now - 10})
	_ = s.shares.Add(Share{ID: "f3", Name: "disabled", Disabled: true, AllowDownload: true})
	_ = s.shares.Add(Share{ID: "f4", Name: "pw", AllowDownload: true, PasswordSalt: "s", PasswordHash: "h"})
	_ = s.shares.Add(Share{ID: "f5", Name: "once", AllowDownload: true, OneTime: true})
	_ = s.shares.Add(Share{ID: "f6", Name: "nodl", AllowDownload: false})
	cases := []struct {
		state string
		want  int
	}{
		{"", 6}, {"active", 4}, {"expired", 1}, {"disabled", 1}, {"password", 1}, {"onetime", 1}, {"nodl", 1},
	}
	for _, c := range cases {
		rec := shareManageReq(t, s, s.handleSharesList, http.MethodGet, "/api/shares?state="+c.state, nil)
		if rec.Code != http.StatusOK {
			t.Fatalf("state=%s 应 200, got %d %s", c.state, rec.Code, rec.Body.String())
		}
		var body struct {
			Items []map[string]any `json:"items"`
			Total int              `json:"total"`
		}
		raw := rec.Body.Bytes()
		if len(raw) > 0 && raw[0] == '[' {
			var arr []map[string]any
			if err := json.Unmarshal(raw, &arr); err != nil {
				t.Fatalf("state=%s 解析数组失败: %v", c.state, err)
			}
			body.Items = arr
			body.Total = len(arr)
		} else if err := json.Unmarshal(raw, &body); err != nil {
			t.Fatalf("state=%s 解析失败: %v %s", c.state, err, rec.Body.String())
		}
		if body.Total != c.want || len(body.Items) != c.want {
			t.Fatalf("state=%s 应返回 %d 条, got total=%d len=%d", c.state, c.want, body.Total, len(body.Items))
		}
	}
}