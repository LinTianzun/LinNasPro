package main

import (
	"bytes"
	"encoding/json"
	"image"
	"image/color"
	"image/png"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
)

func newProfileTestServer(t *testing.T, role string) (*Server, *User) {
	t.Helper()
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir}, auth: newAuthStore(dir, 30)}
	u, err := s.auth.CreateUser("alice", "pw-123456", role)
	if err != nil {
		t.Fatalf("CreateUser: %v", err)
	}
	return s, u
}

func profileReq(u *User, method, path string, body string) *http.Request {
	req := httptest.NewRequest(method, path, strings.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	return req.WithContext(withUser(req.Context(), &Session{UserID: u.ID, Username: u.Username, Role: u.Role}))
}

func profileCall(s *Server, req *http.Request, h func(*Server, http.ResponseWriter, *http.Request)) (int, map[string]any) {
	rec := httptest.NewRecorder()
	h(s, rec, req)
	var out map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &out)
	return rec.Code, out
}

func testPNG(t *testing.T) []byte {
	t.Helper()
	img := image.NewRGBA(image.Rect(0, 0, 400, 200))
	for y := 0; y < 200; y++ {
		for x := 0; x < 400; x++ {
			img.SetRGBA(x, y, color.RGBA{R: uint8(x / 2), G: uint8(y), B: 128, A: 255})
		}
	}
	var buf bytes.Buffer
	if err := png.Encode(&buf, img); err != nil {
		t.Fatalf("png.Encode: %v", err)
	}
	return buf.Bytes()
}

func avatarUploadReq(u *User, data []byte, name string) *http.Request {
	var buf bytes.Buffer
	w := multipart.NewWriter(&buf)
	fw, _ := w.CreateFormFile("file", name)
	fw.Write(data)
	w.Close()
	req := httptest.NewRequest(http.MethodPost, "/api/auth/avatar", &buf)
	req.Header.Set("Content-Type", w.FormDataContentType())
	return req.WithContext(withUser(req.Context(), &Session{UserID: u.ID, Username: u.Username, Role: u.Role}))
}

func TestProfileDisplayNameAndAvatarRoundTrip(t *testing.T) {
	s, u := newProfileTestServer(t, "user")

	if code, body := profileCall(s, profileReq(u, http.MethodPost, "/api/auth/profile", `{"displayName":"  小林  "}`), (*Server).handleAuthProfileUpdate); code != 200 {
		t.Fatalf("改显示名 = %d %v", code, body)
	}
	if got := s.auth.DisplayNameFor(u.ID); got != "小林" {
		t.Fatalf("显示名 = %q, want 小林", got)
	}

	code, body := profileCall(s, avatarUploadReq(u, testPNG(t), "pic.png"), (*Server).handleAuthAvatarPost)
	if code != 200 || body["avatarVersion"] != float64(1) {
		t.Fatalf("上传头像 = %d %v", code, body)
	}
	f, err := os.Open(s.avatarPath(u.ID))
	if err != nil {
		t.Fatalf("头像文件不存在: %v", err)
	}
	img, format, err := image.Decode(f)
	f.Close()
	if err != nil || format != "jpeg" {
		t.Fatalf("头像解码 = %s %v", format, err)
	}
	if b := img.Bounds(); b.Dx() != avatarSide || b.Dy() != avatarSide {
		t.Fatalf("头像尺寸 = %v, want %dx%d", b, avatarSide, avatarSide)
	}

	getReq := profileReq(u, http.MethodGet, "/api/auth/profile", "")
	code, body = profileCall(s, getReq, (*Server).handleAuthProfileGet)
	if code != 200 || body["displayName"] != "小林" || body["hasAvatar"] != true {
		t.Fatalf("个人资料 = %d %v", code, body)
	}

	rec := httptest.NewRecorder()
	s.handleAuthAvatarGet(rec, profileReq(u, http.MethodGet, "/api/auth/avatar?id="+u.ID, ""))
	if rec.Code != 200 || rec.Header().Get("Content-Type") != "image/jpeg" {
		t.Fatalf("取头像 = %d %s", rec.Code, rec.Header().Get("Content-Type"))
	}
	if _, _, err := image.Decode(bytes.NewReader(rec.Body.Bytes())); err != nil {
		t.Fatalf("头像响应不可解码: %v", err)
	}

	if code, body := profileCall(s, profileReq(u, http.MethodDelete, "/api/auth/avatar", ""), (*Server).handleAuthAvatarDelete); code != 200 {
		t.Fatalf("恢复默认头像 = %d %v", code, body)
	}
	rec = httptest.NewRecorder()
	s.handleAuthAvatarGet(rec, profileReq(u, http.MethodGet, "/api/auth/avatar?id="+u.ID, ""))
	if rec.Code != 404 {
		t.Fatalf("恢复后取头像 = %d, want 404", rec.Code)
	}
}

func TestProfileDisplayNameValidationAndAvatarRejectsNonImage(t *testing.T) {
	s, u := newProfileTestServer(t, "user")
	for _, name := range []string{"", strings.Repeat("字", 33), "ab\x01cd"} {
		if code, _ := profileCall(s, profileReq(u, http.MethodPost, "/api/auth/profile", `{"displayName":"`+name+`"}`), (*Server).handleAuthProfileUpdate); code != 400 {
			t.Fatalf("非法显示名 %q = %d, want 400", name, code)
		}
	}
	code, _ := profileCall(s, avatarUploadReq(u, []byte("not an image"), "a.txt"), (*Server).handleAuthAvatarPost)
	if code != 415 {
		t.Fatalf("非图片上传 = %d, want 415", code)
	}
}

func TestUsersUpdateDisabledRevokesSessionsAndGuards(t *testing.T) {
	dir := t.TempDir()
	s := &Server{cfg: &Config{DataDir: dir}, auth: newAuthStore(dir, 30)}
	admin, _ := s.auth.CreateUser("admin", "pw-123456", "admin")
	alice, _ := s.auth.CreateUser("alice", "pw-123456", "user")
	sess, err := s.auth.Login("alice", "pw-123456", "127.0.0.1")
	if err != nil {
		t.Fatalf("Login: %v", err)
	}
	if len(s.auth.sessions) != 1 {
		t.Fatalf("登录会话数 = %d", len(s.auth.sessions))
	}

	asAdmin := func(body string) (int, map[string]any) {
		req := profileReq(admin, http.MethodPost, "/api/users/update", body)
		return profileCall(s, req, (*Server).handleUsersUpdate)
	}
	payload := `{"id":"` + alice.ID + `","disabled":true}`
	if code, got := asAdmin(payload); code != 200 {
		t.Fatalf("停用 = %d %v", code, got)
	}
	if !s.auth.findByID(alice.ID).Disabled {
		t.Fatal("用户未标记为停用")
	}
	if len(s.auth.sessions) != 0 {
		t.Fatalf("停用后会话未吊销,剩 %d", len(s.auth.sessions))
	}
	_ = sess

	// 不能停用自己
	self := `{"id":"` + admin.ID + `","disabled":true}`
	if code, _ := asAdmin(self); code != 400 {
		t.Fatalf("自停用 = %d, want 400", code)
	}
	// 最后一个 admin 不能降权
	demote := `{"id":"` + admin.ID + `","role":"user"}`
	if code, _ := asAdmin(demote); code != 400 {
		t.Fatalf("最后 admin 降权 = %d, want 400", code)
	}
	// 管理员重置密码要强制下次改密
	reset := `{"id":"` + alice.ID + `","password":"new-pw-123"}`
	if code, got := asAdmin(reset); code != 200 {
		t.Fatalf("重置密码 = %d %v", code, got)
	}
	if !s.auth.MustChangePasswordFor(alice.ID) {
		t.Fatal("重置密码后未标记必须改密")
	}
}

func TestAuthMeIncludesProfileFields(t *testing.T) {
	s, u := newProfileTestServer(t, "user")
	if err := s.auth.SetDisplayName(u.ID, "阿明"); err != nil {
		t.Fatal(err)
	}
	code, body := profileCall(s, profileReq(u, http.MethodGet, "/api/auth/me", ""), (*Server).handleAuthMe)
	if code != 200 || body["displayName"] != "阿明" {
		t.Fatalf("auth/me = %d %v", code, body)
	}
	if _, ok := body["avatarUrl"]; !ok {
		t.Fatal("auth/me 缺少 avatarUrl")
	}
}
