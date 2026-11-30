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
)

// uiHandler 直接服务内嵌(或 -ui-dir 指定目录)的 Web UI 产物。
// 相比 http.FileServer,它按文件内容生成强 ETag、支持 If-None-Match 协商与
// gzip 压缩,并显式设置 Content-Type / 缓存策略,不依赖操作系统的 MIME 注册表。
type uiHandler struct {
	fsys fs.FS
}

func newUIHandler(fsys fs.FS) *uiHandler { return &uiHandler{fsys: fsys} }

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
	data, ok := h.read(name)
	if !ok {
		// SPA 回退:无扩展名的导航路径(如 /ui/browse)交给 index.html,
		// 带扩展名的缺失文件(通常是过期 assets)仍然 404。
		if name != "index.html" && path.Ext(name) == "" {
			if idx, iok := h.read("index.html"); iok {
				name, data, ok = "index.html", idx, true
			}
		}
	}
	if !ok {
		http.NotFound(w, r)
		return
	}
	h.serveFile(w, r, name, data)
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

func (h *uiHandler) read(name string) ([]byte, bool) {
	data, err := fs.ReadFile(h.fsys, name)
	if err != nil {
		return nil, false
	}
	return data, true
}

// serveFile 写出一份 UI 文件:先算内容 ETag 并处理 304,再按需 gzip。
func (h *uiHandler) serveFile(w http.ResponseWriter, r *http.Request, name string, data []byte) {
	ext := strings.ToLower(strings.TrimPrefix(path.Ext(name), "."))
	ctype := uiContentTypes[ext]
	if ctype == "" {
		ctype = "application/octet-stream"
	}
	hdr := w.Header()
	hdr.Set("X-Content-Type-Options", "nosniff")
	hdr.Set("Content-Type", ctype)
	// 只给 HTML 文档加 CSP:限制脚本只能加载同源构建产物,降低 XSS 注入执行面。
	if ext == "html" || ext == "htm" {
		hdr.Set("Content-Security-Policy", uiContentSecurityPolicy)
	}
	// Vite 构建产物(assets/ 下带内容哈希)可长缓存,index.html 必须每次协商。
	if isUIAsset(name) {
		hdr.Set("Cache-Control", "public, max-age=31536000, immutable")
	} else {
		hdr.Set("Cache-Control", "no-cache")
	}

	sum := sha256.Sum256(data)
	hashHex := hex.EncodeToString(sum[:16])
	compressible := uiCompressibleExts[ext]
	if compressible {
		// 同一 URL 的响应形态取决于 Accept-Encoding,必须声明 Vary。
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
