package main

import (
	"bytes"
	"image"
	"image/color"
	"image/png"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"
)

// seedThumbAttachment 写一个指定文件名/MIME 的附件(用于缩略图接口测试)。
func seedThumbAttachment(t *testing.T, s *Server, owner, id, name, mime string, content []byte) {
	t.Helper()
	sp := s.spaceStore()
	if err := os.WriteFile(sp.filePath(id), content, 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := sp.db.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, vpath, created)
		VALUES(?, ?, 0, ?, ?, ?, '', '', ?)`, id, owner, name, len(content), mime, time.Now().Unix()); err != nil {
		t.Fatal(err)
	}
}

// thumbURL 拼出签名缩略图地址。
func thumbTestTarget(t *testing.T, s *Server, id string, exp int64) string {
	t.Helper()
	sp := s.spaceStore()
	return "/api/space/attachment/thumb?id=" + id + "&exp=" + strconv.FormatInt(exp, 10) +
		"&sig=" + sp.signAttachment(id, exp) + "&w=320"
}

// TestSpaceAttachmentStampThumbURL 校验非图片附件带 thumbUrl、图片不带。
func TestSpaceAttachmentStampThumbURL(t *testing.T) {
	s := newSpaceTestServer(t)
	sp := s.spaceStore()

	vid := spaceAttachment{ID: "vid-1", Mime: "video/mp4"}
	sp.stamp(&vid)
	if vid.URL == "" {
		t.Fatal("附件应有下载直链 url")
	}
	if !strings.Contains(vid.ThumbURL, "/api/space/attachment/thumb") ||
		!strings.Contains(vid.ThumbURL, "id=vid-1") ||
		!strings.Contains(vid.ThumbURL, "w=320") ||
		!strings.Contains(vid.ThumbURL, "sig=") {
		t.Fatalf("非图片附件应带签名缩略图地址, got %q", vid.ThumbURL)
	}

	img := spaceAttachment{ID: "img-1", Mime: "image/png"}
	sp.stamp(&img)
	if img.ThumbURL != "" {
		t.Fatalf("图片不应带缩略图地址, got %q", img.ThumbURL)
	}
}

// TestSpaceThumbRejectsUnsignedOrTampered 校验未签名 / 篡改 / 过期一律 403。
func TestSpaceThumbRejectsUnsignedOrTampered(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	sp := s.spaceStore()
	id := "fa-thumb-forbid"
	seedThumbAttachment(t, s, convKey(t, s, "alice"), id, "v.mp4", "video/mp4", []byte("not-a-real-video"))

	// 未签名(无 sig/exp)。
	rec := convDo(t, alice, http.MethodGet, "/api/space/attachment/thumb?id="+id, nil, "", s.handleSpaceAttachmentThumb)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("未签名应 403, got %d %s", rec.Code, rec.Body.String())
	}

	// 篡改签名。
	exp := time.Now().Add(time.Hour).Unix()
	tampered := sp.signAttachment(id, exp)
	if tampered[0] == 'a' {
		tampered = "b" + tampered[1:]
	} else {
		tampered = "a" + tampered[1:]
	}
	rec = convDo(t, alice, http.MethodGet,
		"/api/space/attachment/thumb?id="+id+"&exp="+strconv.FormatInt(exp, 10)+"&sig="+tampered+"&w=320",
		nil, "", s.handleSpaceAttachmentThumb)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("篡改签名应 403, got %d %s", rec.Code, rec.Body.String())
	}

	// 过期。
	oldExp := time.Now().Add(-time.Minute).Unix()
	rec = convDo(t, alice, http.MethodGet, thumbTestTarget(t, s, id, oldExp), nil, "", s.handleSpaceAttachmentThumb)
	if rec.Code != http.StatusForbidden || !strings.Contains(rec.Body.String(), "过期") {
		t.Fatalf("过期签名应 403 且提示过期, got %d %s", rec.Code, rec.Body.String())
	}
}

// TestSpaceThumbDocNotSupported 校验 PDF / 文本等类型返回 404(前端回落类型图标)。
func TestSpaceThumbDocNotSupported(t *testing.T) {
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	id := "fa-thumb-pdf"
	seedThumbAttachment(t, s, convKey(t, s, "alice"), id, "doc.pdf", "application/pdf", []byte("%PDF-1.4"))

	exp := time.Now().Add(time.Hour).Unix()
	rec := convDo(t, alice, http.MethodGet, thumbTestTarget(t, s, id, exp), nil, "", s.handleSpaceAttachmentThumb)
	if rec.Code != http.StatusNotFound {
		t.Fatalf("PDF 缩略图应 404, got %d %s", rec.Code, rec.Body.String())
	}
}

// TestSpaceThumbImageCached 校验图片缩略图生成并缓存到 DataDir/space/thumbs/<id>-<w>.jpg;
// 未安装 ffmpeg 的环境跳过生成断言。
func TestSpaceThumbImageCached(t *testing.T) {
	if findFFmpeg() == "" {
		t.Skip("未安装 ffmpeg,跳过缩略图生成测试")
	}
	s := newConvTestServer(t)
	alice := convSession(t, s, "alice")
	id := "fa-thumb-img"

	var buf bytes.Buffer
	img := image.NewRGBA(image.Rect(0, 0, 64, 64))
	for y := 0; y < 64; y++ {
		for x := 0; x < 64; x++ {
			img.Set(x, y, color.RGBA{R: uint8(x * 4), G: uint8(y * 4), B: 120, A: 255})
		}
	}
	if err := png.Encode(&buf, img); err != nil {
		t.Fatal(err)
	}
	seedThumbAttachment(t, s, convKey(t, s, "alice"), id, "pic.png", "image/png", buf.Bytes())

	exp := time.Now().Add(time.Hour).Unix()
	rec := convDo(t, alice, http.MethodGet, thumbTestTarget(t, s, id, exp), nil, "", s.handleSpaceAttachmentThumb)
	if rec.Code != http.StatusOK {
		t.Fatalf("图片缩略图应 200, got %d %s", rec.Code, rec.Body.String())
	}
	if ct := rec.Header().Get("Content-Type"); ct != "image/jpeg" {
		t.Fatalf("缩略图 Content-Type 应为 image/jpeg, got %q", ct)
	}
	cache := filepath.Join(s.cfg.DataDir, "space", "thumbs", id+"-320.jpg")
	if info, err := os.Stat(cache); err != nil || info.Size() == 0 {
		t.Fatalf("应缓存缩略图到 %s: %v", cache, err)
	}

	// 再次请求命中缓存(仍 200)。
	rec = convDo(t, alice, http.MethodGet, thumbTestTarget(t, s, id, exp), nil, "", s.handleSpaceAttachmentThumb)
	if rec.Code != http.StatusOK {
		t.Fatalf("缓存后再次请求应 200, got %d %s", rec.Code, rec.Body.String())
	}
}
