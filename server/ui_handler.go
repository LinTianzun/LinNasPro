package main

import (
	"bytes"
	"compress/gzip"
	"crypto/sha256"
	"encoding/hex"
	"io/fs"
	"net/http"
	"path"
	"strconv"
	"strings"
	"sync"
)

// uiHandler 直接服务内嵌(或 -ui-dir 指定目录)的 Web UI 产物。
// 相比 http.FileServer,它按文件内容生成强 ETag、支持 If-None-Match 协商与
// gzip 压缩,并显式设置 Content-Type / 缓存策略,不依赖操作系统的 MIME 注册表。
type uiHandler struct {
	fsys fs.FS
	// immutable 表示 fsys 在进程生命周期内不会变化(内嵌产物)。
	// 此时响应素材(字节、ETag、gzip 结果)只构建一次并常驻内存,
	// 后续请求不再读文件、不再算 SHA-256、不再压缩。
	// 开发期的 -ui-dir 目录随时可能被编辑器改动,必须为 false,保持每次重新读取。
	immutable bool

	mu    sync.RWMutex
	cache map[string]*uiAsset
}

// uiAsset 是一份 UI 文件响应所需的全部素材,构建一次即可反复写出。
// 不可压缩的类型把 gzipBody 留空,按需回退到原始字节。
type uiAsset struct {
	body     []byte // 原始字节
	gzipBody []byte // 非 nil 表示该类型可 gzip(已预先压缩)
	etag     string // 原始内容的强 ETag(带引号)
	gzipETag string // gzip 形态的强 ETag(带引号)
	ctype    string
	cacheCtl string
	html     bool
}

func newUIHandler(fsys fs.FS, immutable bool) *uiHandler {
	h := &uiHandler{fsys: fsys, immutable: immutable}
	if immutable {
		h.cache = make(map[string]*uiAsset, 64)
	}
	return h
}

// uiContentSecurityPolicy 只作用于内嵌 Web UI 的 HTML 文档。
// 构建产物(Vite)的脚本 / 样式都来自同源 assets,不需要 inline script 与 eval;
// style-src 保留 'unsafe-inline' 以兼容组件运行时写入的行内样式。
// 分享页 / 配对页由 security.go、pair.go 直接输出且仍使用内联脚本,不经过这里。
const uiContentSecurityPolicy = "default-src 'self'; script-src 'self'; " +
	"style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' blob:; " +
	"font-src 'self' data:; connect-src 'self'; worker-src 'self' blob:; " +
	"object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'self'"

// uiContentTypes 按扩展名给出明确的 Content-Type(含字符集)。
var uiContentTypes = map[string]string{
	"html":        "text/html; charset=utf-8",
	"htm":         "text/html; charset=utf-8",
	"js":          "text/javascript; charset=utf-8",
	"mjs":         "text/javascript; charset=utf-8",
	"css":         "text/css; charset=utf-8",
	"json":        "application/json; charset=utf-8",
	"map":         "application/json; charset=utf-8",
	"webmanifest": "application/manifest+json",
	"svg":         "image/svg+xml",
	"woff2":       "font/woff2",
	"woff":        "font/woff",
	"ttf":         "font/ttf",
	"png":         "image/png",
	"jpg":         "image/jpeg",
	"jpeg":        "image/jpeg",
	"gif":         "image/gif",
	"webp":        "image/webp",
	"ico":         "image/x-icon",
	"wasm":        "application/wasm",
	"txt":         "text/plain; charset=utf-8",
}

// uiCompressibleExts 是可以安全 gzip 的文本类产物。
var uiCompressibleExts = map[string]bool{
	"html": true, "htm": true, "js": true, "mjs": true, "css": true,
	"json": true, "map": true, "svg": true, "webmanifest": true, "txt": true,
}

func (h *uiHandler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		w.Header().Set("Allow", "GET, HEAD")
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	name := uiRequestName(r.URL.Path)
	asset, ok := h.asset(name)
	if !ok {
		// SPA 回退:无扩展名的导航路径(如 /ui/browse)交给 index.html,
		// 带扩展名的缺失文件(通常是过期 assets)仍然 404。
		if name != "index.html" && path.Ext(name) == "" {
			asset, ok = h.asset("index.html")
		}
	}
	if !ok {
		http.NotFound(w, r)
		return
	}
	h.writeAsset(w, r, asset)
}

// uiRequestName 把 "/ui/xxx" 归一化为 UI 文件系统内的相对路径,
// 顺带消除 ".." 穿越(只接受 /ui/ 前缀下的路径)。
func uiRequestName(urlPath string) string {
	name := strings.TrimPrefix(urlPath, "/ui/")
	if name == urlPath { // 非 /ui/ 前缀的调用,按根路径处理
		name = strings.TrimPrefix(urlPath, "/")
	}
	if name == "" || strings.HasSuffix(name, "/") {
		name += "index.html"
	}
	name = strings.TrimPrefix(path.Clean("/"+name), "/")
	if name == "" || name == "." {
		name = "index.html"
	}
	return name
}

// asset 取出一份文件的响应素材。immutable 时只构建一次并常驻缓存。
func (h *uiHandler) asset(name string) (*uiAsset, bool) {
	if !h.immutable {
		return readUIAsset(h.fsys, name)
	}
	h.mu.RLock()
	cached, hit := h.cache[name]
	h.mu.RUnlock()
	if hit {
		return cached, true
	}
	built, ok := readUIAsset(h.fsys, name)
	if !ok {
		return nil, false
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	// 并发首请求可能同时构建,保留先写入的那份即可(内容一致)。
	if prev, dup := h.cache[name]; dup {
		return prev, true
	}
	h.cache[name] = built
	return built, true
}

func readUIAsset(fsys fs.FS, name string) (*uiAsset, bool) {
	data, err := fs.ReadFile(fsys, name)
	if err != nil {
		return nil, false
	}
	return newUIAsset(name, data), true
}

// newUIAsset 预先算好 Content-Type、缓存策略、强 ETag 与 gzip 内容。
func newUIAsset(name string, data []byte) *uiAsset {
	ext := strings.ToLower(strings.TrimPrefix(path.Ext(name), "."))
	ctype := uiContentTypes[ext]
	if ctype == "" {
		ctype = "application/octet-stream"
	}
	sum := sha256.Sum256(data)
	hashHex := hex.EncodeToString(sum[:16])
	a := &uiAsset{
		body:  data,
		etag:  `"` + hashHex + `"`,
		ctype: ctype,
		html:  ext == "html" || ext == "htm",
	}
	// Vite 构建产物(assets/ 下带内容哈希)可长缓存,index.html 必须每次协商。
	if isUIAsset(name) {
		a.cacheCtl = "public, max-age=31536000, immutable"
	} else {
		a.cacheCtl = "no-cache"
	}
	if uiCompressibleExts[ext] {
		var buf bytes.Buffer
		gz := gzip.NewWriter(&buf)
		_, _ = gz.Write(data)
		_ = gz.Close()
		a.gzipBody = buf.Bytes()
		a.gzipETag = `"` + hashHex + `-gzip"`
	}
	return a
}

// writeAsset 写出一份已构建好的素材:协商 ETag、按需回 gzip,不做压缩计算。
func (h *uiHandler) writeAsset(w http.ResponseWriter, r *http.Request, a *uiAsset) {
	hdr := w.Header()
	hdr.Set("X-Content-Type-Options", "nosniff")
	hdr.Set("Content-Type", a.ctype)
	// 只给 HTML 文档加 CSP:限制脚本只能加载同源构建产物,降低 XSS 注入执行面。
	if a.html {
		hdr.Set("Content-Security-Policy", uiContentSecurityPolicy)
	}
	hdr.Set("Cache-Control", a.cacheCtl)
	body, tag := a.body, a.etag
	if a.gzipBody != nil {
		// 同一 URL 的响应形态取决于 Accept-Encoding,必须声明 Vary。
		hdr.Set("Vary", "Accept-Encoding")
		if acceptsGzip(r.Header.Get("Accept-Encoding")) {
			body, tag = a.gzipBody, a.gzipETag
			hdr.Set("Content-Encoding", "gzip")
		}
	}
	hdr.Set("ETag", tag)
	if etagMatches(r.Header.Get("If-None-Match"), tag) {
		w.WriteHeader(http.StatusNotModified)
		return
	}
	hdr.Set("Content-Length", strconv.Itoa(len(body)))
	if r.Method == http.MethodHead {
		return
	}
	_, _ = w.Write(body)
}

// isUIAsset 判断是否为带内容哈希的构建产物(assets/ 目录下的文件)。
func isUIAsset(name string) bool {
	return strings.HasPrefix(name, "assets/") && path.Ext(name) != ""
}

// acceptsGzip 解析 Accept-Encoding,只要出现 q>0 的 gzip 即视为支持。
func acceptsGzip(header string) bool {
	for _, part := range strings.Split(header, ",") {
		fields := strings.Split(strings.TrimSpace(part), ";")
		if !strings.EqualFold(strings.TrimSpace(fields[0]), "gzip") {
			continue
		}
		q := 1.0
		for _, f := range fields[1:] {
			if v, ok := strings.CutPrefix(strings.TrimSpace(f), "q="); ok {
				if n, err := strconv.ParseFloat(strings.TrimSpace(v), 64); err == nil {
					q = n
				}
			}
		}
		return q > 0
	}
	return false
}

// etagMatches 判断 If-None-Match 是否命中当前 ETag(支持 * 与弱校验前缀)。
func etagMatches(header, tag string) bool {
	if header == "" {
		return false
	}
	for _, part := range strings.Split(header, ",") {
		part = strings.TrimSpace(part)
		if part == "*" || part == tag || strings.TrimPrefix(part, "W/") == tag {
			return true
		}
	}
	return false
}
