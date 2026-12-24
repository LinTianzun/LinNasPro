package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// 自定义分享码:按 code 解析、重复占用拒绝、改回 ID 时清空 code。
func TestShareCodeResolveAndUpdate(t *testing.T) {
	st := newShareStore(t.TempDir())
	sh := Share{ID: "abc123", VPath: "/lib1/a.mp4", Name: "a.mp4", CreatedBy: "alice"}
	if err := st.Add(sh); err != nil {
		t.Fatalf("Add: %v", err)
	}
	if err := st.SetCode("abc123", "summer-2024"); err != nil {
		t.Fatalf("SetCode: %v", err)
	}
	got, state := st.Resolve("summer-2024")
	if got == nil || state != "ok" || got.ID != "abc123" {
		t.Fatalf("按 code 解析失败: %#v %s", got, state)
	}
	// 原 ID 仍然可用(老链接不断)。
	if got, _ := st.Resolve("abc123"); got == nil {
		t.Fatal("按 ID 解析失败")
	}
	// 第二个分享占用同一个 code 要被拒绝。
	if err := st.Add(Share{ID: "def456", VPath: "/lib1/b.mp4", Name: "b.mp4"}); err != nil {
		t.Fatalf("Add2: %v", err)
	}
	if err := st.SetCode("def456", "summer-2024"); err == nil {
		t.Fatal("重复 code 未被拒绝")
	}
	// 改回 ID:code 清空,ID 解析照旧。
	if err := st.SetCode("abc123", "abc123"); err != nil {
		t.Fatalf("回退 SetCode: %v", err)
	}
	items := st.List()
	for _, it := range items {
		if it["id"] == "abc123" && it["code"] != "" {
			t.Fatalf("回退后 code 应为空,得到 %v", it["code"])
		}
	}
}

// 修改分享码的接口:格式校验、归属校验、成功时返回新链接。
func TestHandleSharesUpdate(t *testing.T) {
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir}, shares: newShareStore(dir)}
	if err := s.shares.Add(Share{ID: "abc123", VPath: "/lib1/a.mp4", Name: "a.mp4", CreatedBy: "alice"}); err != nil {
		t.Fatalf("Add: %v", err)
	}
	alice := &Session{UserID: "u1", Username: "alice", Role: "user"}
	bob := &Session{UserID: "u2", Username: "bob", Role: "user"}
	admin := &Session{UserID: "u3", Username: "root", Role: "admin"}

	call := func(u *Session, body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodPost, "/api/shares/update", strings.NewReader(body))
		req = req.WithContext(withUser(req.Context(), u))
		rec := httptest.NewRecorder()
		s.handleSharesUpdate(rec, req)
		return rec
	}

	if rec := call(alice, `{"id":"abc123","code":"ab"}`); rec.Code != 400 {
		t.Fatalf("短 code 应 400,得到 %d %s", rec.Code, rec.Body.String())
	}
	if rec := call(bob, `{"id":"abc123","code":"hello-world"}`); rec.Code != 403 {
		t.Fatalf("非创建者应 403,得到 %d %s", rec.Code, rec.Body.String())
	}
	rec := call(alice, `{"id":"abc123","code":"hello-world"}`)
	if rec.Code != 200 {
		t.Fatalf("更新失败 %d %s", rec.Code, rec.Body.String())
	}
	var resp struct {
		URL  string `json:"url"`
		Code string `json:"code"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("解析失败: %v", err)
	}
	if resp.Code != "hello-world" || resp.URL != "/s/hello-world" {
		t.Fatalf("响应不符: %#v", resp)
	}
	if got, _ := s.shares.Resolve("hello-world"); got == nil {
		t.Fatal("更新后按 code 解析失败")
	}
	// 管理员可以改别人的分享。
	if rec := call(admin, `{"id":"abc123","code":"admin-set"}`); rec.Code != 200 {
		t.Fatalf("管理员更新失败 %d %s", rec.Code, rec.Body.String())
	}
}

// 编辑分享:有效期 / 是否公开(密码) / 下载权限 / 次数上限 / 单次链接,以及编辑后重新判定停用。
func TestHandleSharesUpdatePolicy(t *testing.T) {
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir}, shares: newShareStore(dir)}
	salt, hash := hashPassword("oldpw")
	if err := s.shares.Add(Share{
		ID: "abc123", VPath: "/lib1/a.mp4", Name: "a.mp4", CreatedBy: "alice",
		ExpiresAt: 1, Disabled: true, DisabledReason: "单次链接已使用", OneTime: true, Downloads: 1,
		PasswordSalt: salt, PasswordHash: hash,
	}); err != nil {
		t.Fatalf("Add: %v", err)
	}
	alice := &Session{UserID: "u1", Username: "alice", Role: "user"}
	call := func(body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(http.MethodPost, "/api/shares/update", strings.NewReader(body))
		req = req.WithContext(withUser(req.Context(), alice))
		rec := httptest.NewRecorder()
		s.handleSharesUpdate(rec, req)
		return rec
	}
	rec := call(`{"id":"abc123","expiresHours":24,"password":"","allowDownload":true,"maxDownloads":5,"oneTime":false}`)
	if rec.Code != 200 {
		t.Fatalf("编辑分享失败 %d %s", rec.Code, rec.Body.String())
	}
	var resp struct {
		ExpiresAt     int64 `json:"expiresAt"`
		HasPassword   bool  `json:"hasPassword"`
		AllowDownload bool  `json:"allowDownload"`
		MaxDownloads  int64 `json:"maxDownloads"`
		OneTime       bool  `json:"oneTime"`
		Disabled      bool  `json:"disabled"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("解析失败: %v", err)
	}
	if resp.ExpiresAt <= 0 || resp.HasPassword || !resp.AllowDownload || resp.MaxDownloads != 5 || resp.OneTime || resp.Disabled {
		t.Fatalf("编辑后策略不符: %+v", resp)
	}
	got, state := s.shares.Resolve("abc123")
	if got == nil || state != "ok" || !got.checkPw("") {
		t.Fatalf("改公开并放宽策略后应恢复有效且无需密码: %#v %s", got, state)
	}
	// 重新设置密码与单次链接(此前已下载过 1 次,单次链接视为已用):单次会自动清掉次数上限。
	rec = call(`{"id":"abc123","expiresHours":0,"password":"newpw","allowDownload":true,"maxDownloads":9,"oneTime":true}`)
	if rec.Code != 200 {
		t.Fatalf("再次编辑失败 %d %s", rec.Code, rec.Body.String())
	}
	got, state = s.shares.Resolve("abc123")
	if got == nil || state != "disabled" || !got.Disabled || got.DisabledReason != "单次链接已使用" || !got.checkPw("newpw") || got.checkPw("") || !got.OneTime || got.MaxDownloads != 0 || got.ExpiresAt != 0 {
		t.Fatalf("密码 / 单次 / 永久策略未生效: %#v %s", got, state)
	}
	// 取消单次并把上限放宽到已下载次数之上 → 恢复有效。
	rec = call(`{"id":"abc123","allowDownload":true,"maxDownloads":5,"oneTime":false}`)
	if rec.Code != 200 {
		t.Fatalf("放宽上限失败 %d %s", rec.Code, rec.Body.String())
	}
	if got, state := s.shares.Resolve("abc123"); got == nil || state != "ok" || got.Disabled {
		t.Fatalf("放宽上限后应恢复有效: %#v %s", got, state)
	}
	// 次数上限低于等于已下载次数 → 重新停用。
	rec = call(`{"id":"abc123","maxDownloads":1}`)
	if rec.Code != 200 {
		t.Fatalf("设置上限失败 %d %s", rec.Code, rec.Body.String())
	}
	if got, state := s.shares.Resolve("abc123"); got == nil || state != "disabled" || !got.Disabled {
		t.Fatalf("上限低于已下载次数应停用: %#v %s", got, state)
	}
}

func TestValidShareCode(t *testing.T) {
	ok := []string{"abcd", "summer-2024", "A_b-9", strings.Repeat("x", 32)}
	bad := []string{"", "abc", strings.Repeat("x", 33), "有中文", "a b c", "a/bc"}
	for _, c := range ok {
		if !validShareCode(c) {
			t.Fatalf("%q 应合法", c)
		}
	}
	for _, c := range bad {
		if validShareCode(c) {
			t.Fatalf("%q 应非法", c)
		}
	}
}
