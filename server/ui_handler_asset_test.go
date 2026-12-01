package main

import (
	"bytes"
	"compress/gzip"
	"crypto/sha256"
	"encoding/hex"
	"io/fs"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"sync"
	"testing"
	"testing/fstest"
)

// countingFS 统计底层文件系统被读取的次数,用来验证内嵌产物的响应素材只构建一次。
type countingFS struct {
	fsys fs.FS
	mu   sync.Mutex
	n    int
}

func (c *countingFS) Open(name string) (fs.File, error) {
	c.bump()
	return c.fsys.Open(name)
}

func (c *countingFS) ReadFile(name string) ([]byte, error) {
	c.bump()
	return fs.ReadFile(c.fsys, name)
}

func (c *countingFS) bump() {
	c.mu.Lock()
	c.n++
	c.mu.Unlock()
}

func (c *countingFS) count() int {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.n
}

// uiAssetTestFS 是一个最小的 UI 文件系统:index.html + 一个可压缩的 assets 产物。
func uiAssetTestFS() fstest.MapFS {
	return fstest.MapFS{
		"index.html":           {Data: []byte("<!doctype html><title>v1</title>")},
		"assets/app-abc123.js": {Data: []byte("console.log('asset');\n" + strings.Repeat("// pad\n", 32))},
		"favicon.svg":          {Data: []byte(`<svg xmlns="http://www.w3.org/2000/svg"/>`)},
	}
}

func serveUIAsset(t *testing.T, h http.Handler, target string, acceptGzip bool) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(http.MethodGet, target, nil)
	if acceptGzip {
		req.Header.Set("Accept-Encoding", "gzip")
	}
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

// 内嵌产物不可变:重复请求同一文件时底层只读取一次,响应内容与头部保持稳定。
func TestUIHandlerImmutableBuildsAssetOnce(t *testing.T) {
	cfs := &countingFS{fsys: uiAssetTestFS()}
	h := newUIHandler(cfs, true)

	var first *httptest.ResponseRecorder
	for i := 0; i < 5; i++ {
		rec := serveUIAsset(t, h, "/ui/assets/app-abc123.js", true)
		if rec.Code != http.StatusOK {
			t.Fatalf("第 %d 次请求 status = %d, want 200", i+1, rec.Code)
		}
		if first == nil {
			first = rec
			continue
		}
		if rec.Body.String() != first.Body.String() {
			t.Fatalf("第 %d 次响应体与首次不一致", i+1)
		}
		if got, want := rec.Header().Get("ETag"), first.Header().Get("ETag"); got != want {
			t.Fatalf("第 %d 次 ETag = %q, want %q", i+1, got, want)
		}
	}
	if got := cfs.count(); got != 1 {
		t.Fatalf("内嵌产物应只读取 1 次,实际读取 %d 次", got)
	}
}

// 开发期的 -ui-dir 目录可能被编辑器改动,必须每次重新读取。
func TestUIHandlerMutableReloadsAssets(t *testing.T) {
	mfs := uiAssetTestFS()
	h := newUIHandler(mfs, false)

	body := func() string {
		rec := serveUIAsset(t, h, "/ui/", false)
		if rec.Code != http.StatusOK {
			t.Fatalf("status = %d, want 200", rec.Code)
		}
		return rec.Body.String()
	}
	if got := body(); !strings.Contains(got, "v1") {
		t.Fatalf("首次响应应包含 v1,实际 %q", got)
	}
	mfs["index.html"] = &fstest.MapFile{Data: []byte("<!doctype html><title>v2</title>")}
	if got := body(); !strings.Contains(got, "v2") {
		t.Fatalf("磁盘目录模式必须看到新内容 v2,实际 %q", got)
	}
}

// 缓存命中与未缓存路径必须产出完全一致的响应(头部 + 内容)。
func TestUIHandlerCachedMatchesUncached(t *testing.T) {
	for _, target := range []string{"/ui/", "/ui/assets/app-abc123.js", "/ui/favicon.svg", "/ui/missing"} {
		for _, gz := range []bool{false, true} {
			mfs := uiAssetTestFS()
			cached := newUIHandler(mfs, true)
			fresh := newUIHandler(uiAssetTestFS(), false)
			// 先打两次,让第二份走缓存分支。
			serveUIAsset(t, cached, target, gz)
			got := serveUIAsset(t, cached, target, gz)
			want := serveUIAsset(t, fresh, target, gz)

			if got.Code != want.Code {
				t.Fatalf("%s(gzip=%v) status = %d, want %d", target, gz, got.Code, want.Code)
			}
			if got.Body.String() != want.Body.String() {
				t.Fatalf("%s(gzip=%v) 响应体不一致", target, gz)
			}
			for _, key := range []string{
				"Content-Type", "Content-Length", "Cache-Control", "ETag",
				"Content-Encoding", "Vary", "X-Content-Type-Options",
				"Content-Security-Policy",
			} {
				if a, b := got.Header().Get(key), want.Header().Get(key); a != b {
					t.Fatalf("%s(gzip=%v) 头部 %s = %q, want %q", target, gz, key, a, b)
				}
			}
		}
	}
}

// 并发的首批请求可能同时构建,结果必须一致且不产生额外读取错误。
func TestUIHandlerImmutableConcurrentFirstLoad(t *testing.T) {
	cfs := &countingFS{fsys: uiAssetTestFS()}
	h := newUIHandler(cfs, true)

	const workers = 16
	var wg sync.WaitGroup
	bodies := make([]string, workers)
	codes := make([]int, workers)
	for i := 0; i < workers; i++ {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			rec := serveUIAsset(t, h, "/ui/assets/app-abc123.js", true)
			bodies[i] = rec.Body.String()
			codes[i] = rec.Code
		}(i)
	}
	wg.Wait()

	for i := 1; i < workers; i++ {
		if codes[i] != http.StatusOK {
			t.Fatalf("worker %d status = %d, want 200", i, codes[i])
		}
		if bodies[i] != bodies[0] {
			t.Fatalf("worker %d 响应体与其他并发请求不一致", i)
		}
	}
}

// uiLegacyServe 复刻优化前的 serveFile:每请求读文件 + SHA-256 + 现场 gzip。
// 仅用于基准对照,不参与生产路径。
func uiLegacyServe(w http.ResponseWriter, r *http.Request, name string, data []byte) {
	ext := strings.ToLower(strings.TrimPrefix(pathExt(name), "."))
	ctype := uiContentTypes[ext]
	if ctype == "" {
		ctype = "application/octet-stream"
	}
	hdr := w.Header()
	hdr.Set("X-Content-Type-Options", "nosniff")
	hdr.Set("Content-Type", ctype)
	if ext == "html" || ext == "htm" {
		hdr.Set("Content-Security-Policy", uiContentSecurityPolicy)
	}
	if isUIAsset(name) {
		hdr.Set("Cache-Control", "public, max-age=31536000, immutable")
	} else {
		hdr.Set("Cache-Control", "no-cache")
	}
	sum := sha256.Sum256(data)
	hashHex := hex.EncodeToString(sum[:16])
	compressible := uiCompressibleExts[ext]
	if compressible {
		hdr.Set("Vary", "Accept-Encoding")
	}
	useGzip := compressible && acceptsGzip(r.Header.Get("Accept-Encoding"))
	tag := `"` + hashHex + `"`
	if useGzip {
		tag = `"` + hashHex + `-gzip"`
	}
	hdr.Set("ETag", tag)
	if etagMatches(r.Header.Get("If-None-Match"), tag) {
		w.WriteHeader(http.StatusNotModified)
		return
	}
	body := data
	if useGzip {
		hdr.Set("Content-Encoding", "gzip")
		var buf bytes.Buffer
		gz := gzip.NewWriter(&buf)
		_, _ = gz.Write(data)
		_ = gz.Close()
		body = buf.Bytes()
	}
	hdr.Set("Content-Length", strconv.Itoa(len(body)))
	if r.Method == http.MethodHead {
		return
	}
	_, _ = w.Write(body)
}

func pathExt(name string) string {
	if i := strings.LastIndex(name, "."); i >= 0 {
		return name[i:]
	}
	return ""
}

// uiBenchPayload 生成接近真实 Vite 产物的 JS 载荷(约 300 KiB 未压缩)。
func uiBenchPayload() []byte {
	var b strings.Builder
	for b.Len() < 300<<10 {
		b.WriteString("export function chunkAlpha(a,b){return a.map(x=>x*b).filter(Boolean);}\n")
	}
	return []byte(b.String())
}

func uiBenchFile() fstest.MapFS {
	return fstest.MapFS{
		"assets/app-abc123.js": {Data: uiBenchPayload()},
	}
}

func benchUIRequest(b *testing.B, target string) *http.Request {
	b.Helper()
	r := httptest.NewRequest(http.MethodGet, target, nil)
	r.Header.Set("Accept-Encoding", "gzip")
	return r
}

// BenchmarkUILegacyPath 是优化前的每请求成本:读文件 + SHA-256 + gzip。
func BenchmarkUILegacyPath(b *testing.B) {
	mfs := uiBenchFile()
	data := uiBenchPayload()
	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		rec := httptest.NewRecorder()
		uiLegacyServe(rec, benchUIRequest(b, "/ui/assets/app-abc123.js"), "assets/app-abc123.js", data)
		_ = mfs
	}
}

// BenchmarkUIAssetServe 是优化后的每请求成本:素材已就绪,只做头部协商与写出。
func BenchmarkUIAssetServe(b *testing.B) {
	h := newUIHandler(uiBenchFile(), true)
	// 预热,让素材进入缓存(不计入耗时)。
	serveUIAssetBench(b, h)
	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, benchUIRequest(b, "/ui/assets/app-abc123.js"))
	}
}

// BenchmarkUIAssetBuild 是一次性构建成本(仅内嵌产物首请求/启动期支付)。
func BenchmarkUIAssetBuild(b *testing.B) {
	data := uiBenchPayload()
	b.SetBytes(int64(len(data)))
	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		_ = newUIAsset("assets/app-abc123.js", data)
	}
}

func serveUIAssetBench(b *testing.B, h http.Handler) {
	b.Helper()
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, benchUIRequest(b, "/ui/assets/app-abc123.js"))
	if rec.Code != http.StatusOK {
		b.Fatalf("预热请求失败: status = %d", rec.Code)
	}
}
