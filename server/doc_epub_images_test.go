package main

import (
	"archive/zip"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// buildEPUBWithImages 生成一本带内嵌图片(1 张 jpg + 1 张 svg + 1 个外链图)的最小 EPUB。
func buildEPUBWithImages(t *testing.T, dir string) (string, string) {
	t.Helper()
	p := filepath.Join(dir, "pic.epub")
	f, err := os.Create(p)
	if err != nil {
		t.Fatal(err)
	}
	zw := zip.NewWriter(f)
	add := func(name, body string) {
		w, err := zw.Create(name)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := w.Write([]byte(body)); err != nil {
			t.Fatal(err)
		}
	}
	jpg := string([]byte{0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, 0x01})
	add("mimetype", "application/epub+zip")
	add("META-INF/container.xml", `<?xml version="1.0"?><container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>`)
	add("OEBPS/content.opf", `<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf"><metadata><dc:title>图册</dc:title></metadata><manifest>`+
		`<item id="c1" href="text/c1.xhtml" media-type="application/xhtml+xml"/>`+
		`<item id="pic1" href="images/pic.jpg" media-type="image/jpeg"/>`+
		`<item id="vec1" href="images/vec.svg" media-type="image/svg+xml"/>`+
		`<item id="bad id!" href="images/other.png" media-type="image/png"/>`+
		`</manifest><spine><itemref idref="c1"/></spine></package>`)
	add("OEBPS/text/c1.xhtml", `<html><head><title>第一章</title></head><body><h1>第一章</h1>`+
		`<p>开头</p><p><img src="../images/pic.jpg" alt="插图"/></p>`+
		`<p><img src="../images/vec.svg"/></p><p><img src="https://example.com/x.jpg"/></p>`+
		`<p>结尾</p></body></html>`)
	add("OEBPS/images/pic.jpg", jpg)
	add("OEBPS/images/vec.svg", `<svg xmlns="http://www.w3.org/2000/svg"></svg>`)
	add("OEBPS/images/other.png", "PNG")
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}
	return p, jpg
}

// EPUB 内嵌图片:不带 assets 参数时输出与旧版一致(不含占位标记);带 assets 时只替换 manifest 中受支持的位图。
func TestExtractEPUBChaptersWithImages(t *testing.T) {
	p, _ := buildEPUBWithImages(t, t.TempDir())

	plain, err := extractEPUBChapters(p)
	if err != nil {
		t.Fatal(err)
	}
	if len(plain) != 1 || strings.Contains(plain[0].Text, docImgMarkerPre) {
		t.Fatalf("默认不应输出图片占位: %#v", plain)
	}
	if !strings.Contains(plain[0].Text, "开头") || !strings.Contains(plain[0].Text, "结尾") {
		t.Fatalf("正文丢失: %#v", plain[0])
	}

	withImg, err := extractEPUBChapters(p, true)
	if err != nil {
		t.Fatal(err)
	}
	if len(withImg) != 1 {
		t.Fatalf("want 1 chapter, got %d", len(withImg))
	}
	text := withImg[0].Text
	want := "[[img:pic1-" + assetHashSuffix("OEBPS/images/pic.jpg") + "]]"
	if !strings.Contains(text, want) {
		t.Fatalf("缺少 jpg 占位 %s: %q", want, text)
	}
	if strings.Contains(text, "vec1") || strings.Contains(text, "example.com") {
		t.Fatalf("SVG / 外链图片不应生成占位: %q", text)
	}
	// 占位必须独立成段(前后换行),客户端按段落识别。
	lines := strings.Split(text, "\n")
	found := false
	for _, ln := range lines {
		if id, ok := docImgMarkerID(ln); ok {
			found = true
			if !strings.HasPrefix(id, "pic1-") {
				t.Fatalf("unexpected asset id: %q", id)
			}
		}
	}
	if !found {
		t.Fatalf("占位未独立成段: %q", text)
	}
	if !strings.Contains(text, "开头") || !strings.Contains(text, "结尾") {
		t.Fatalf("文本段落丢失: %q", text)
	}
}

// 读图:按 assetID 返回原始字节与 MIME;SVG / 非法 ID / 不存在 ID 一律拒绝。
func TestReadEPUBImage(t *testing.T) {
	dir := t.TempDir()
	p, jpg := buildEPUBWithImages(t, dir)
	zr, manifest, base, err := openEPUBManifestForTest(p)
	if err != nil {
		t.Fatal(err)
	}
	_ = zr.Close()
	byPath := epubImageByPath(manifest, base)
	id := byPath["oebps/images/pic.jpg"]
	if id == "" {
		t.Fatalf("jpg 未进入资源表: %#v", byPath)
	}
	data, ct, err := readEPUBImage(p, id)
	if err != nil || ct != "image/jpeg" || string(data) != jpg {
		t.Fatalf("读图失败: ct=%q err=%v len=%d", ct, err, len(data))
	}
	for _, bad := range []string{"../x", "img 1", "vec1-xxx", "", "nope-123"} {
		if _, _, err := readEPUBImage(p, bad); err == nil {
			t.Fatalf("非法/不存在 ID 应拒绝: %q", bad)
		}
	}
}

// HTTP 入口:带有效 id 返回图片与缓存头;非法请求返回 4xx;If-None-Match 命中返回 304。
func TestHandleDocAssetHTTP(t *testing.T) {
	dir := t.TempDir()
	libDir := filepath.Join(dir, "books")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
		t.Fatal(err)
	}
	p, jpg := buildEPUBWithImages(t, libDir)
	zr, manifest, base, err := openEPUBManifestForTest(p)
	if err != nil {
		t.Fatal(err)
	}
	_ = zr.Close()
	id := epubImageByPath(manifest, base)["oebps/images/pic.jpg"]
	if id == "" {
		t.Fatal("jpg 未进入资源表")
	}
	s := &Server{cfg: &Config{Libraries: []Library{{ID: "lib1", Name: "t", Path: dir, Enabled: true}}}}
	h := http.HandlerFunc(s.handleDocAsset)

	req := httptest.NewRequest(http.MethodGet, "/api/media/doc/asset?vpath=/lib1/books/pic.epub&id="+id, nil)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK || rec.Body.String() != jpg {
		t.Fatalf("want 200+jpg, got %d len=%d", rec.Code, rec.Body.Len())
	}
	if ct := rec.Header().Get("Content-Type"); ct != "image/jpeg" {
		t.Fatalf("content-type=%q", ct)
	}
	if cc := rec.Header().Get("Cache-Control"); !strings.Contains(cc, "private") {
		t.Fatalf("cache-control=%q", cc)
	}
	etag := rec.Header().Get("ETag")
	if etag == "" {
		t.Fatal("缺少 ETag")
	}
	req2 := httptest.NewRequest(http.MethodGet, "/api/media/doc/asset?vpath=/lib1/books/pic.epub&id="+id, nil)
	req2.Header.Set("If-None-Match", etag)
	rec2 := httptest.NewRecorder()
	h.ServeHTTP(rec2, req2)
	if rec2.Code != http.StatusNotModified {
		t.Fatalf("etag 命中应 304, got %d", rec2.Code)
	}

	// 非 EPUB / 非法 id / 越权路径都应拒绝。
	for _, u := range []string{
		"/api/media/doc/asset?vpath=/lib1/books/a.txt&id=" + id,
		"/api/media/doc/asset?vpath=/lib1/books/pic.epub&id=../x",
		"/api/media/doc/asset?vpath=/lib1/../secret.epub&id=" + id,
	} {
		r := httptest.NewRequest(http.MethodGet, u, nil)
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code == http.StatusOK {
			t.Fatalf("非法请求不应成功: %s -> %d", u, w.Code)
		}
	}
}

func assetHashSuffix(full string) string {
	id := epubAssetID("x", full)
	if i := strings.LastIndexByte(id, '-'); i >= 0 {
		return id[i+1:]
	}
	return id
}

func openEPUBManifestForTest(abs string) (*zip.ReadCloser, map[string]epubItem, string, error) {
	zr, _, manifest, baseDir, err := openEPUBManifest(abs)
	return zr, manifest, baseDir, err
}