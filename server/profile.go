package main

// 个人中心:展示名与头像。头像由端上从存储库选图并裁成 1:1 后上传,
// 服务端只接受最终字节:限定类型/尺寸、再编码一次、落到 DataDir/avatars。
// 不把库内 vpath 存进用户资料——文件被移动/删除后头像会挂。

import (
	"bytes"
	"fmt"
	"image"
	"image/color"
	_ "image/gif"
	"image/jpeg"
	_ "image/png"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"unicode/utf8"
)

const (
	avatarSide      = 256
	avatarMaxBytes  = 5 << 20
	avatarCacheSecs = 300
)

func avatarURL(id string, version int64) string {
	if id == "" || version <= 0 {
		return ""
	}
	return fmt.Sprintf("/api/auth/avatar?id=%s&v=%d", url.QueryEscape(id), version)
}

func (a *authStore) DisplayNameFor(id string) string {
	if id == "" {
		return ""
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	if u := a.findByID(id); u != nil {
		return u.DisplayName
	}
	return ""
}

func (a *authStore) AvatarVersionFor(id string) int64 {
	if id == "" {
		return 0
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	if u := a.findByID(id); u != nil {
		return u.AvatarVersion
	}
	return 0
}

func (a *authStore) SetDisplayName(id, name string) error {
	name = strings.TrimSpace(name)
	if name == "" || utf8.RuneCountInString(name) > 32 {
		return fmt.Errorf("显示名需为 1–32 个字符")
	}
	for _, r := range name {
		if r < 0x20 || r == 0x7f {
			return fmt.Errorf("显示名含非法字符")
		}
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	u := a.findByID(id)
	if u == nil {
		return fmt.Errorf("用户不存在")
	}
	u.DisplayName = name
	return a.saveLocked()
}

func (a *authStore) SetAvatarVersion(id string, version int64) error {
	a.mu.Lock()
	defer a.mu.Unlock()
	u := a.findByID(id)
	if u == nil {
		return fmt.Errorf("用户不存在")
	}
	u.AvatarVersion = version
	return a.saveLocked()
}

func (a *authStore) SetMustChangePassword(id string, v bool) error {
	a.mu.Lock()
	defer a.mu.Unlock()
	u := a.findByID(id)
	if u == nil {
		return fmt.Errorf("用户不存在")
	}
	u.MustChangePassword = v
	return a.saveLocked()
}

// sampleRGB 取像素并平铺到白底:透明 PNG 上传后不该变成黑块。
func sampleRGB(img image.Image, x, y int) (uint8, uint8, uint8) {
	r, g, b, a := img.At(x, y).RGBA()
	r += 0xffff - a
	g += 0xffff - a
	b += 0xffff - a
	return uint8(r >> 8), uint8(g >> 8), uint8(b >> 8)
}

func mix8(a, b uint8, t float64) uint8 {
	return uint8(float64(a)*(1-t) + float64(b)*t + 0.5)
}

// resizeAvatar 从源图正中取最大正方形,双线性缩到 avatarSide×avatarSide。
// 用 stdlib 实现,服务端不引入图片处理依赖。
func resizeAvatar(src image.Image) *image.RGBA {
	b := src.Bounds()
	side := b.Dx()
	if b.Dy() < side {
		side = b.Dy()
	}
	if side <= 0 {
		return nil
	}
	x0 := b.Min.X + (b.Dx()-side)/2
	y0 := b.Min.Y + (b.Dy()-side)/2
	dst := image.NewRGBA(image.Rect(0, 0, avatarSide, avatarSide))
	for y := 0; y < avatarSide; y++ {
		fy := float64(y) * float64(side) / float64(avatarSide)
		oy := int(fy)
		ey := fy - float64(oy)
		y1 := oy + 1
		if y1 >= side {
			y1 = side - 1
		}
		for x := 0; x < avatarSide; x++ {
			fx := float64(x) * float64(side) / float64(avatarSide)
			ox := int(fx)
			ex := fx - float64(ox)
			x1 := ox + 1
			if x1 >= side {
				x1 = side - 1
			}
			r00, g00, b00 := sampleRGB(src, x0+ox, y0+oy)
			r10, g10, b10 := sampleRGB(src, x0+x1, y0+oy)
			r01, g01, b01 := sampleRGB(src, x0+ox, y0+y1)
			r11, g11, b11 := sampleRGB(src, x0+x1, y0+y1)
			topR, topG, topB := mix8(r00, r10, ex), mix8(g00, g10, ex), mix8(b00, b10, ex)
			botR, botG, botB := mix8(r01, r11, ex), mix8(g01, g11, ex), mix8(b01, b11, ex)
			dst.SetRGBA(x, y, color.RGBA{
				R: mix8(topR, botR, ey), G: mix8(topG, botG, ey), B: mix8(topB, botB, ey), A: 255,
			})
		}
	}
	return dst
}

func (s *Server) avatarDir() string {
	return filepath.Join(s.cfg.DataDir, "avatars")
}

func (s *Server) avatarPath(id string) string {
	return filepath.Join(s.avatarDir(), id+".jpg")
}

func (s *Server) saveAvatarFile(id string, jpegBytes []byte) error {
	dir := s.avatarDir()
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return err
	}
	tmp, err := os.CreateTemp(dir, ".avatar-*")
	if err != nil {
		return err
	}
	name := tmp.Name()
	if _, err := tmp.Write(jpegBytes); err != nil {
		tmp.Close()
		os.Remove(name)
		return err
	}
	if err := tmp.Close(); err != nil {
		os.Remove(name)
		return err
	}
	if err := os.Rename(name, s.avatarPath(id)); err != nil {
		os.Remove(name)
		return err
	}
	return nil
}

func (s *Server) handleAuthProfileGet(w http.ResponseWriter, r *http.Request) {
	u := userFrom(r)
	if u == nil || u.UserID == "" {
		// 全局口令模式没有账号资料,返回空值让前端统一走首字母头像。
		writeJSON(w, 200, map[string]any{
			"id": "", "username": "", "displayName": "", "role": "admin",
			"avatarUrl": "", "avatarVersion": 0, "hasAvatar": false, "mustChangePassword": false,
		})
		return
	}
	version := s.auth.AvatarVersionFor(u.UserID)
	name := s.auth.DisplayNameFor(u.UserID)
	writeJSON(w, 200, map[string]any{
		"id": u.UserID, "username": u.Username,
		"displayName": name, "role": u.Role,
		"avatarUrl": avatarURL(u.UserID, version), "avatarVersion": version, "hasAvatar": version > 0,
		"mustChangePassword": s.auth.MustChangePasswordFor(u.UserID),
	})
}

func (s *Server) handleAuthProfileUpdate(w http.ResponseWriter, r *http.Request) {
	u := userFrom(r)
	if u == nil || u.UserID == "" {
		writeErr(w, 400, "当前为全局口令登录,没有可修改的用户账号")
		return
	}
	var req struct {
		DisplayName string `json:"displayName"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	if err := s.auth.SetDisplayName(u.UserID, req.DisplayName); err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "displayName": s.auth.DisplayNameFor(u.UserID)})
}

func (s *Server) handleAuthAvatarPost(w http.ResponseWriter, r *http.Request) {
	u := userFrom(r)
	if u == nil || u.UserID == "" {
		writeErr(w, 400, "当前为全局口令登录,没有可修改的用户账号")
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, avatarMaxBytes+(1<<20))
	if err := r.ParseMultipartForm(avatarMaxBytes); err != nil {
		writeErr(w, 400, "头像文件过大或格式错误")
		return
	}
	f, header, err := r.FormFile("file")
	if err != nil {
		writeErr(w, 400, "缺少头像文件")
		return
	}
	defer f.Close()
	if header.Size > avatarMaxBytes {
		writeErr(w, 400, "头像文件不能超过 5 MB")
		return
	}
	data, err := io.ReadAll(io.LimitReader(f, avatarMaxBytes+1))
	if err != nil || len(data) > avatarMaxBytes {
		writeErr(w, 400, "头像文件不能超过 5 MB")
		return
	}
	img, format, err := image.Decode(bytes.NewReader(data))
	if err != nil || (format != "jpeg" && format != "png" && format != "gif") {
		writeErr(w, 415, "仅支持 JPG / PNG / GIF 图片")
		return
	}
	square := resizeAvatar(img)
	if square == nil {
		writeErr(w, 415, "图片尺寸无效")
		return
	}
	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, square, &jpeg.Options{Quality: 88}); err != nil {
		writeErr(w, 500, "头像编码失败")
		return
	}
	if err := s.saveAvatarFile(u.UserID, buf.Bytes()); err != nil {
		writeErr(w, 500, "头像保存失败: "+err.Error())
		return
	}
	version := s.auth.AvatarVersionFor(u.UserID) + 1
	if err := s.auth.SetAvatarVersion(u.UserID, version); err != nil {
		writeErr(w, 500, err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "avatarUrl": avatarURL(u.UserID, version), "avatarVersion": version})
}

func (s *Server) handleAuthAvatarDelete(w http.ResponseWriter, r *http.Request) {
	u := userFrom(r)
	if u == nil || u.UserID == "" {
		writeErr(w, 400, "当前为全局口令登录,没有可修改的用户账号")
		return
	}
	if err := os.Remove(s.avatarPath(u.UserID)); err != nil && !os.IsNotExist(err) {
		writeErr(w, 500, "头像删除失败: "+err.Error())
		return
	}
	version := s.auth.AvatarVersionFor(u.UserID) + 1
	if err := s.auth.SetAvatarVersion(u.UserID, version); err != nil {
		writeErr(w, 500, err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "avatarUrl": "", "avatarVersion": version})
}

func (s *Server) handleAuthAvatarGet(w http.ResponseWriter, r *http.Request) {
	id := r.URL.Query().Get("id")
	if id == "" {
		writeErr(w, 400, "缺少用户 id")
		return
	}
	u := s.auth.findByID(id)
	if u == nil || u.AvatarVersion <= 0 {
		writeErr(w, 404, "该用户尚未设置头像")
		return
	}
	f, err := os.Open(s.avatarPath(id))
	if err != nil {
		writeErr(w, 404, "头像不存在")
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		writeErr(w, 500, "读取头像失败")
		return
	}
	w.Header().Set("Content-Type", "image/jpeg")
	w.Header().Set("Cache-Control", fmt.Sprintf("private, max-age=%d", avatarCacheSecs))
	http.ServeContent(w, r, "avatar.jpg", info.ModTime(), f)
}
