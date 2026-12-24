package main

// EPUB 内嵌图片(Phase 1:仅 Web 阅读器按需开启)。
//
// 服务端在解析 EPUB 时,把 XHTML 里的 <img src="..."> / SVG <image href="..."> 替换成
// 独立成段的占位标记 [[img:<assetID>]],客户端再按 assetID 通过
// GET /api/media/doc/asset?vpath=...&id=... 拉取图片。只有显式带 assets=1 的请求
// 才会输出占位标记,旧客户端不受影响。
//
// 安全约束:
//   - 只读取 OPF manifest 里登记过的位图(jpeg / png / gif / webp),SVG 一律跳过;
//   - assetID 只能由 [A-Za-z0-9_-] 组成,由 manifest id + 路径哈希派生,不能用来拼路径;
//   - 单张 ≤ 5 MB、单本最多 200 张,超限直接忽略。

import (
	"archive/zip"
	"bytes"
	"encoding/xml"
	"fmt"
	"hash/fnv"
	"html"
	"io"
	"net/http"
	"os"
	"path"
	"regexp"
	"strconv"
	"strings"
)

const (
	epubImageMaxBytes = 5 << 20
	epubMaxImages     = 200
	docImgMarkerPre   = "[[img:"
	docImgMarkerSuf   = "]]"
)

var (
	docImgMarkerRe = regexp.MustCompile(`^\[\[img:([A-Za-z0-9_-]{1,80})\]\]$`)
	docAssetIDRe   = regexp.MustCompile(`^[A-Za-z0-9_-]{1,80}$`)
	epubImageRe    = regexp.MustCompile(`(?is)<(?:img|image)\b[^>]*>`)
	epubSrcAttrRe  = regexp.MustCompile(`(?i)\b(?:src|xlink:href|href)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))`)
)

// docImgMarker 返回一段图片占位标记(单独成段)。
func docImgMarker(id string) string {
	return "\n" + docImgMarkerPre + id + docImgMarkerSuf + "\n"
}

// docImgMarkerID 判断一个段落是否是图片占位标记,返回其中的 assetID。
func docImgMarkerID(para string) (string, bool) {
	m := docImgMarkerRe.FindStringSubmatch(strings.TrimSpace(para))
	if m == nil {
		return "", false
	}
	return m[1], true
}

// epubImageType 返回支持的位图 MIME;不支持的格式(SVG 等)返回空串。
func epubImageType(item epubItem) string {
	mt := strings.ToLower(strings.TrimSpace(strings.Split(item.mediaType, ";")[0]))
	switch mt {
	case "image/jpeg", "image/jpg":
		return "image/jpeg"
	case "image/png":
		return "image/png"
	case "image/gif":
		return "image/gif"
	case "image/webp":
		return "image/webp"
	}
	href := strings.ToLower(item.href)
	if i := strings.IndexAny(href, "?#"); i >= 0 {
		href = href[:i]
	}
	switch path.Ext(href) {
	case ".jpg", ".jpeg":
		return "image/jpeg"
	case ".png":
		return "image/png"
	case ".gif":
		return "image/gif"
	case ".webp":
		return "image/webp"
	}
	return ""
}

// epubAssetID 从 manifest id 与 zip 内完整路径派生稳定、只含安全字符的资源 ID。
func epubAssetID(id, full string) string {
	var b strings.Builder
	for _, r := range id {
		if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') || r == '_' || r == '-' {
			b.WriteRune(r)
			if b.Len() >= 32 {
				break
			}
		}
	}
	base := b.String()
	if base == "" {
		base = "img"
	}
	h := fnv.New64a()
	_, _ = h.Write([]byte(normEPUBPath(full)))
	return base + "-" + strconv.FormatUint(h.Sum64(), 16)
}

// epubImageByPath 收集 manifest 中可显示的图片:归一化 zip 路径 -> assetID。
func epubImageByPath(manifest map[string]epubItem, baseDir string) map[string]string {
	out := map[string]string{}
	for _, it := range manifest {
		if epubImageType(it) == "" {
			continue
		}
		href := it.href
		if decoded, ok := decodeURLPath(href); ok {
			href = decoded
		}
		if i := strings.IndexAny(href, "?#"); i >= 0 {
			href = href[:i]
		}
		full := normEPUBPath(path.Join(baseDir, href))
		if full == "" || full == "." || strings.HasPrefix(full, "../") {
			continue
		}
		out[full] = epubAssetID(it.id, full)
	}
	return out
}

func epubAttrValue(tag string, re *regexp.Regexp) string {
	m := re.FindStringSubmatch(tag)
	if m == nil {
		return ""
	}
	for _, g := range m[1:] {
		if g != "" {
			return g
		}
	}
	return ""
}

// epubImageMarkerFor 把 <img>/<image> 解析成占位标记;找不到对应 manifest 图片时返回空串。
func epubImageMarkerFor(tag, chapterFull string, byPath map[string]string, used map[string]bool) string {
	src := strings.TrimSpace(html.UnescapeString(epubAttrValue(tag, epubSrcAttrRe)))
	if src == "" {
		return ""
	}
	lower := strings.ToLower(src)
	if strings.HasPrefix(lower, "data:") || strings.HasPrefix(lower, "http:") ||
		strings.HasPrefix(lower, "https:") || strings.HasPrefix(lower, "//") {
		return ""
	}
	if decoded, ok := decodeURLPath(src); ok {
		src = decoded
	}
	if i := strings.IndexAny(src, "?#"); i >= 0 {
		src = src[:i]
	}
	if src == "" {
		return ""
	}
	full := normEPUBPath(path.Join(path.Dir(chapterFull), src))
	id := byPath[full]
	if id == "" {
		return ""
	}
	if !used[id] {
		if len(used) >= epubMaxImages {
			return ""
		}
		used[id] = true
	}
	return docImgMarker(id)
}


// htmlToChaptersTextWithImages 在去标签前把内嵌图片替换成占位段落;其余转换与 htmlToChaptersText 一致。
func htmlToChaptersTextWithImages(raw, chapterFull string, byPath map[string]string, used map[string]bool) (string, string) {
	raw = epubScriptRe.ReplaceAllString(raw, " ")
	title := ""
	if m := epubTitleRe.FindStringSubmatch(raw); m != nil {
		title = strings.TrimSpace(html.UnescapeString(epubTagRe.ReplaceAllString(m[1], "")))
	}
	if h := epubHeadingRe.FindStringSubmatch(raw); h != nil {
		t := strings.TrimSpace(html.UnescapeString(epubTagRe.ReplaceAllString(h[1], "")))
		if t != "" {
			title = t
		}
	}
	body := raw
	if i := strings.Index(strings.ToLower(body), "<body"); i >= 0 {
		body = body[i:]
	}
	body = epubImageRe.ReplaceAllStringFunc(body, func(tag string) string {
		if marker := epubImageMarkerFor(tag, chapterFull, byPath, used); marker != "" {
			return marker
		}
		return " "
	})
	body = epubBlockRe.ReplaceAllString(body, "\n")
	body = epubTagRe.ReplaceAllString(body, " ")
	body = html.UnescapeString(body)
	body = strings.ReplaceAll(body, "\u00a0", " ")
	lines := strings.Split(body, "\n")
	var out []string
	for _, ln := range lines {
		ln = strings.Join(strings.Fields(ln), " ")
		if ln != "" {
			out = append(out, ln)
		}
	}
	return strings.Join(out, "\n"), title
}

// openEPUBManifest 打开 EPUB 并解析 container -> OPF,返回 manifest / baseDir / zip 文件表。
func openEPUBManifest(abs string) (*zip.ReadCloser, map[string]*zip.File, map[string]epubItem, string, error) {
	zr, err := zip.OpenReader(abs)
	if err != nil {
		return nil, nil, nil, "", err
	}
	files := map[string]*zip.File{}
	for _, f := range zr.File {
		files[strings.TrimPrefix(strings.ToLower(f.Name), "/")] = f
	}
	readEntry := func(name string) ([]byte, error) {
		f := files[strings.TrimPrefix(strings.ToLower(name), "/")]
		if f == nil {
			return nil, errDocZipMissing
		}
		rc, err := f.Open()
		if err != nil {
			return nil, err
		}
		defer rc.Close()
		return io.ReadAll(io.LimitReader(rc, 8<<20))
	}
	container, err := readEntry("META-INF/container.xml")
	if err != nil {
		zr.Close()
		return nil, nil, nil, "", err
	}
	opfPath := ""
	{
		dec := xml.NewDecoder(bytes.NewReader(container))
		for {
			tok, derr := dec.Token()
			if derr != nil {
				break
			}
			if se, ok := tok.(xml.StartElement); ok && se.Name.Local == "rootfile" {
				for _, a := range se.Attr {
					if a.Name.Local == "full-path" {
						opfPath = a.Value
					}
				}
			}
		}
	}
	if opfPath == "" {
		opfPath = "content.opf"
	}
	rawOPF, err := readEntry(opfPath)
	if err != nil {
		zr.Close()
		return nil, nil, nil, "", err
	}
	baseDir := path.Dir(opfPath)
	if baseDir == "." {
		baseDir = ""
	}
	manifest := map[string]epubItem{}
	{
		dec := xml.NewDecoder(bytes.NewReader(rawOPF))
		for {
			tok, derr := dec.Token()
			if derr != nil {
				break
			}
			se, ok := tok.(xml.StartElement)
			if !ok || se.Name.Local != "item" {
				continue
			}
			it := epubItem{}
			for _, a := range se.Attr {
				switch a.Name.Local {
				case "id":
					it.id = a.Value
				case "href":
					it.href = a.Value
				case "media-type":
					it.mediaType = a.Value
				case "properties":
					it.props = a.Value
				}
			}
			manifest[it.id] = it
		}
	}
	return zr, files, manifest, baseDir, nil
}

// readEPUBImage 按 assetID 读取 EPUB 内嵌位图;找不到或超限返回错误。
func readEPUBImage(abs, assetID string) ([]byte, string, error) {
	if !docAssetIDRe.MatchString(assetID) {
		return nil, "", errorString("非法资源 ID")
	}
	zr, files, manifest, baseDir, err := openEPUBManifest(abs)
	if err != nil {
		return nil, "", err
	}
	defer zr.Close()
	for _, it := range manifest {
		ct := epubImageType(it)
		if ct == "" {
			continue
		}
		href := it.href
		if decoded, ok := decodeURLPath(href); ok {
			href = decoded
		}
		if i := strings.IndexAny(href, "?#"); i >= 0 {
			href = href[:i]
		}
		full := normEPUBPath(path.Join(baseDir, href))
		if epubAssetID(it.id, full) != assetID {
			continue
		}
		f := files[full]
		if f == nil {
			return nil, "", errDocZipMissing
		}
		if f.UncompressedSize64 > epubImageMaxBytes {
			return nil, "", errorString("图片过大")
		}
		rc, err := f.Open()
		if err != nil {
			return nil, "", err
		}
		defer rc.Close()
		data, err := io.ReadAll(io.LimitReader(rc, epubImageMaxBytes+1))
		if err != nil {
			return nil, "", err
		}
		if len(data) > epubImageMaxBytes {
			return nil, "", errorString("图片过大")
		}
		return data, ct, nil
	}
	return nil, "", errorString("图片不存在")
}

// handleDocAsset 读取 EPUB 内嵌图片:GET /api/media/doc/asset?vpath=...&id=...
func (s *Server) handleDocAsset(w http.ResponseWriter, r *http.Request) {
	vp := strings.TrimSpace(r.URL.Query().Get("vpath"))
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	if vp == "" || id == "" || !docAssetIDRe.MatchString(id) {
		writeErr(w, http.StatusBadRequest, "缺少或非法的资源参数")
		return
	}
	if strings.ToLower(fileExt(vp)) != "epub" {
		writeErr(w, http.StatusBadRequest, "仅 EPUB 支持内嵌图片")
		return
	}
	_, abs, err := s.cfg.Resolve(vp)
	if err != nil {
		writeErr(w, http.StatusNotFound, "文件不存在或无权访问")
		return
	}
	info, serr := os.Stat(abs)
	if serr != nil || info.IsDir() {
		writeErr(w, http.StatusNotFound, "文件不存在")
		return
	}
	etag := fmt.Sprintf(`"%s-%d"`, id, info.ModTime().Unix())
	if inm := strings.TrimSpace(r.Header.Get("If-None-Match")); inm != "" && inm == etag {
		w.WriteHeader(http.StatusNotModified)
		return
	}
	data, ct, rerr := readEPUBImage(abs, id)
	if rerr != nil {
		writeErr(w, http.StatusNotFound, "图片不存在或无法读取")
		return
	}
	h := w.Header()
	h.Set("Content-Type", ct)
	h.Set("Content-Length", strconv.Itoa(len(data)))
	h.Set("X-Content-Type-Options", "nosniff")
	h.Set("Cache-Control", "private, max-age=3600")
	h.Set("ETag", etag)
	if r.Method == http.MethodHead {
		return
	}
	_, _ = w.Write(data)
}