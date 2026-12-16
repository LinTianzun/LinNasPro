package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// TestRecordAccessKeepsNewestFifty 验证访问明细是「新的在前、最多 50 条」的环形缓冲。
func TestRecordAccessKeepsNewestFifty(t *testing.T) {
	st := newShareStore(t.TempDir())
	if err := st.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt"}); err != nil {
		t.Fatalf("添加分享失败: %v", err)
	}
	for i := 0; i < shareAccessLogCap+10; i++ {
		st.RecordAccess("s1", "10.0.0.1", "UA", shareActionVisit, shareResultOK)
	}
	items, ok := st.AccessLog("s1")
	if !ok {
		t.Fatal("分享应存在")
	}
	if len(items) != shareAccessLogCap {
		t.Fatalf("明细条数 = %d,期望上限 %d", len(items), shareAccessLogCap)
	}
	// 最新的一条必须是最后写入的那条(时间戳不减,且 first 不早于 last)。
	if items[0].At < items[len(items)-1].At {
		t.Error("明细应按时间倒序(新的在前)")
	}
}

// TestRecordAccessTruncatesUA 防止超长 UA 撑爆 shares.json。
func TestRecordAccessTruncatesUA(t *testing.T) {
	st := newShareStore(t.TempDir())
	if err := st.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt"}); err != nil {
		t.Fatalf("添加分享失败: %v", err)
	}
	long := strings.Repeat("x", 5000)
	st.RecordAccess("s1", "1.2.3.4", long, shareActionDownload, shareResultOK)
	items, _ := st.AccessLog("s1")
	if len(items) != 1 {
		t.Fatalf("应记录 1 条,实际 %d", len(items))
	}
	if len(items[0].UA) != 120 {
		t.Errorf("UA 应截断到 120 字节,实际 %d", len(items[0].UA))
	}
	if items[0].Action != shareActionDownload || items[0].Result != shareResultOK {
		t.Errorf("动作/结果记录不符: %+v", items[0])
	}
}

// TestRecordAccessUnknownShareIgnored 分享已删时不应凭空建条目。
func TestRecordAccessUnknownShareIgnored(t *testing.T) {
	st := newShareStore(t.TempDir())
	st.RecordAccess("nope", "1.1.1.1", "ua", shareActionVisit, shareResultOK)
	if _, ok := st.AccessLog("nope"); ok {
		t.Error("不存在的分享不应产生明细")
	}
}

// TestAccessLogPersistsOnClose 明细与其它统计一样走合并落盘,Close 时落盘。
func TestAccessLogPersistsOnClose(t *testing.T) {
	dir := t.TempDir()
	st := newShareStore(dir)
	if err := st.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt"}); err != nil {
		t.Fatalf("添加分享失败: %v", err)
	}
	st.RecordAccess("s1", "10.0.0.9", "curl/8", shareActionVisit, shareResultOK)
	if err := st.Close(); err != nil {
		t.Fatalf("Close 失败: %v", err)
	}
	sh := readShareFromDisk(t, dir, "s1")
	if sh == nil || len(sh.Recent) != 1 {
		t.Fatalf("磁盘上应有 1 条明细,实际 %+v", sh)
	}
	if sh.Recent[0].IP != "10.0.0.9" || sh.Recent[0].Result != shareResultOK {
		t.Errorf("落盘明细不符: %+v", sh.Recent[0])
	}
}

// TestShareManageablePermissions 明细只对管理员/创建者/单机所有者开放。
func TestShareManageablePermissions(t *testing.T) {
	sh := &Share{ID: "s1", CreatedBy: "bob"}
	single := &Server{}
	if !single.shareManageable(httptest.NewRequest("GET", "/api/shares/access", nil), sh) {
		t.Error("单机(无 token、无多用户)应视为所有者")
	}
	// 多用户场景:匿名一律不行。
	multi := &Server{auth: &authStore{users: []User{{Username: "bob"}, {Username: "amy"}}}}
	req := httptest.NewRequest("GET", "/api/shares/access", nil)
	if multi.shareManageable(req, sh) {
		t.Error("匿名请求不应能看明细")
	}

}

// TestHandleShareAccessShape 校验接口返回 items/cap,缺 id 与不存在给出 4xx。
func TestHandleShareAccessShape(t *testing.T) {
	s := &Server{shares: newShareStore(t.TempDir())}
	if err := s.shares.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt"}); err != nil {
		t.Fatalf("添加分享失败: %v", err)
	}
	s.shares.RecordAccess("s1", "10.0.0.2", "ua", shareActionVisit, shareResultOK)

	rec := httptest.NewRecorder()
	s.handleShareAccess(rec, httptest.NewRequest("GET", "/api/shares/access?id=s1", nil))
	if rec.Code != 200 {
		t.Fatalf("状态码 = %d,期望 200: %s", rec.Code, rec.Body.String())
	}
	var body struct {
		Items []ShareAccess `json:"items"`
		Cap   int           `json:"cap"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
		t.Fatalf("解析响应失败: %v", err)
	}
	if body.Cap != shareAccessLogCap || len(body.Items) != 1 {
		t.Errorf("响应不符: cap=%d items=%d", body.Cap, len(body.Items))
	}

	rec2 := httptest.NewRecorder()
	s.handleShareAccess(rec2, httptest.NewRequest("GET", "/api/shares/access", nil))
	if rec2.Code != 400 {
		t.Errorf("缺少 id 应 400,实际 %d", rec2.Code)
	}
	rec3 := httptest.NewRecorder()
	s.handleShareAccess(rec3, httptest.NewRequest("GET", "/api/shares/access?id=zzz", nil))
	if rec3.Code != http.StatusNotFound {
		t.Errorf("不存在的分享应 404,实际 %d", rec3.Code)
	}
}

// TestHideForeignShareDetail 别人的分享只抹逐条明细,汇总与自己的保留。
func TestHideForeignShareDetail(t *testing.T) {
	s := &Server{auth: &authStore{users: []User{{Username: "bob"}, {Username: "amy"}}}}
	items := []map[string]any{
		{"id": "s1", "createdBy": "bob", "visits": 3, "recent": []ShareAccess{{At: 1}}, "lastVisitAt": 11, "lastVisitIp": "10.0.0.1", "lastVisitUa": "UA-Bob"},
		{"id": "s2", "createdBy": "amy", "visits": 1, "recent": []ShareAccess{{At: 2}}, "lastVisitAt": 22, "lastVisitIp": "10.0.0.2", "lastVisitUa": "UA-Amy"},
	}
	req := httptest.NewRequest("GET", "/api/shares", nil)
	req = req.WithContext(context.WithValue(req.Context(), ctxKeyUser{}, &Session{Username: "amy", Role: "user"}))
	got := s.hideForeignShareDetail(items, req)
	if _, ok := got[0]["recent"]; ok {
		t.Error("别人的分享不应带 recent 明细")
	}
	for _, k := range []string{"lastVisitIp", "lastVisitUa"} {
		if _, ok := got[0][k]; ok {
			t.Errorf("别人的分享不应带 %s", k)
		}
		if _, ok := got[1][k]; !ok {
			t.Errorf("自己的分享应保留 %s", k)
		}
	}
	if _, ok := got[0]["lastVisitAt"]; !ok {
		t.Error("最近访问时间不属于 IP/UA 明细,应保留")
	}
	if _, ok := got[0]["visits"]; !ok {
		t.Error("汇总数字应保留")
	}
	if _, ok := got[1]["recent"]; !ok {
		t.Error("自己的分享应保留 recent 明细")
	}

	// 管理员看全部
	reqAdmin := httptest.NewRequest("GET", "/api/shares", nil)
	reqAdmin = reqAdmin.WithContext(context.WithValue(reqAdmin.Context(), ctxKeyUser{}, &Session{Username: "root", Role: "admin"}))
	items2 := []map[string]any{{"id": "s1", "createdBy": "bob", "recent": []ShareAccess{{At: 1}}, "lastVisitIp": "10.0.0.1", "lastVisitUa": "UA-Bob"}}
	if _, ok := s.hideForeignShareDetail(items2, reqAdmin)[0]["recent"]; !ok {
		t.Error("管理员应能看到明细")
	}
	if _, ok := s.hideForeignShareDetail(items2, reqAdmin)[0]["lastVisitIp"]; !ok {
		t.Error("管理员应能看到 lastVisitIp")
	}
}
