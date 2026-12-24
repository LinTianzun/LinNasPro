package main

// 媒体库文档阅读接口:GET /api/media/doc?vpath=/lib1/books/demo.epub
//
// 复用内容索引的正文抽取器(txt/md/pdf/docx/xlsx/pptx),并额外支持 EPUB
// (按 spine 顺序读取 xhtml 并拆成章节)。返回结构化的章节数组,供 Web 与
// Android 文档阅读器直接渲染;无法抽取的旧版二进制格式(doc/xls/ppt)返回
// supported=false 与可读原因,前端降级为下载/原文件打开,而不是假装有正文。

import (
	"archive/zip"
	"bytes"
	"encoding/xml"
	"html"
	"io"
	"net/http"
	"os"
	"path"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"unicode"
	"unicode/utf8"
)

const (
	// docReaderTextMaxSize 纯文本阅读上限:内容索引只保留前 1MB,但阅读器需要能打开完整的长篇 TXT/MD。
	docReaderTextMaxSize = 64 << 20
	// docReaderInlineTextLimit 小于该体积仍回填 text(兼容旧客户端);更大的文本只回 chapters,避免响应重复一倍。
	docReaderInlineTextLimit = 1 << 20
)

type docChapter struct {
	Title string `json:"title"`
	Text  string `json:"text"`
	// Level: 1 表示卷 / 部标题,2 表示章节标题,0 表示未分类(整体正文 / EPUB 普通章)。
	Level int `json:"level,omitempty"`
	// 以下为 TXT 目录解析的增强元数据,均为可选字段,旧客户端可忽略。
	Kind        string   `json:"kind,omitempty"` // volume / chapter / special / text
	Volume      string   `json:"volume,omitempty"`
	VolumeIndex int      `json:"volumeIndex,omitempty"`
	Number      int      `json:"number,omitempty"`
	Part        int      `json:"part,omitempty"`
	StartLine   int      `json:"startLine,omitempty"`
	EndLine     int      `json:"endLine,omitempty"`
	Confidence  float64  `json:"confidence,omitempty"`
	Anomalies   []string `json:"anomalies,omitempty"`
}

// docParseWarning 目录解析的结构化异常(不包含小说正文,可安全写入日志)。
type docParseWarning struct {
	Code    string `json:"code"`
	Line    int    `json:"line,omitempty"`
	Message string `json:"message,omitempty"`
}

type docReadResp struct {
	Name      string            `json:"name"`
	Format    string            `json:"format"`
	Size      int64             `json:"size"`
	ModTime   int64             `json:"modTime"`
	Supported bool              `json:"supported"`
	Reason    string            `json:"reason,omitempty"`
	Truncated bool              `json:"truncated,omitempty"`
	Text      string            `json:"text"`
	Chapters  []docChapter      `json:"chapters,omitempty"`
	Words     int               `json:"words"`
	Warnings  []docParseWarning `json:"warnings,omitempty"`
}

// handleDocRead 读取并抽取一个文档文件的正文。
func (s *Server) handleDocRead(w http.ResponseWriter, r *http.Request) {
	vp := strings.TrimSpace(r.URL.Query().Get("vpath"))
	if vp == "" {
		writeErr(w, 400, "缺少 vpath")
		return
	}
	_, abs, status, msg := s.resolveReadable(vp)
	if status != 0 {
		if status == http.StatusForbidden {
			writeErr(w, status, msg)
		} else {
			writeErr(w, 404, "文件不存在或无权访问")
		}
		return
	}
	ext := strings.TrimPrefix(strings.ToLower(fileExt(vp)), ".")
	resp := docReadResp{Name: path.Base(vp), Format: strings.ToUpper(ext)}
	info, serr := os.Stat(abs)
	if serr != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	resp.Size = info.Size()
	resp.ModTime = info.ModTime().Unix()

	if ext == "epub" {
		// assets=1 时把内嵌图片替换成占位标记(Web 阅读器使用);老客户端不带该参数,行为不变。
		withImages := r.URL.Query().Get("assets") == "1"
		chapters, rerr := extractEPUBChapters(abs, withImages)
		if rerr != nil {
			resp.Reason = "read-error: " + rerr.Error()
			writeJSON(w, 200, resp)
			return
		}
		resp.Supported = true
		resp.Chapters = chapters
		var b strings.Builder
		for i, ch := range chapters {
			if i > 0 {
				b.WriteString("\n\n")
			}
			if ch.Title != "" {
				b.WriteString(ch.Title)
				b.WriteString("\n")
			}
			b.WriteString(ch.Text)
		}
		// 大 EPUB 的 text 会按内容上限截断,字数按完整章节统计,避免阅读器显示的字数被截掉。
		words := 0
		for _, ch := range chapters {
			words += docWordCount(ch.Title) + docWordCount(ch.Text)
		}
		resp.Text = clipDocText(b.String())
		resp.Truncated = len(resp.Text) < b.Len()
		resp.Words = words
		writeJSON(w, 200, resp)
		return
	}

	// 纯文本类文档走阅读器专用通道:不受内容索引 2MB 上限限制,也不截断到 1MB。
	if contentTextExts[ext] {
		text, reason, encoding := readDocPlainTextInfo(abs)
		if reason != "" {
			resp.Reason = reason
			writeJSON(w, 200, resp)
			return
		}
		resp.Supported = true
		resp.Truncated = false
		resp.Words = docWordCount(text)
		chapters, warnings := parseDocChapters(text, resp.Name)
		if encoding == "gb18030" {
			warnings = append(warnings, docParseWarning{Code: "encoding_fallback", Message: "文件不是合法 UTF-8，已按 GB18030 兜底解码"})
		}
		resp.Chapters = chapters
		resp.Warnings = warnings
		if len(warnings) > 0 {
			logDocParseWarnings(resp.Name, resp.Size, len(chapters), warnings)
		}
		if len(text) <= docReaderInlineTextLimit {
			resp.Text = text
		} else {
			// 超大文本只回 chapters,前端从章节拼接正文;避免 text + chapters 双份传输。
			resp.Text = ""
		}
		writeJSON(w, 200, resp)
		return
	}

	ex := extractContentFile(abs, ext)
	if ex.Reason != "" {
		resp.Reason = ex.Reason
		writeJSON(w, 200, resp)
		return
	}
	resp.Supported = true
	resp.Text = ex.Text
	resp.Truncated = ex.Truncated
	resp.Words = docWordCount(ex.Text)
	resp.Chapters = splitDocChapters(resp.Text, resp.Name)
	writeJSON(w, 200, resp)
}

// clipDocText 将正文截断到内容上限,避免超大文档把响应撑爆。
func clipDocText(s string) string {
	if len(s) <= contentMaxTextLen {
		return s
	}
	cut := s[:contentMaxTextLen]
	for len(cut) > 0 {
		r, size := utf8DecodeLastRune(cut)
		if r == unicode.ReplacementChar && size <= 1 {
			cut = cut[:len(cut)-1]
			continue
		}
		break
	}
	return cut
}

func utf8DecodeLastRune(s string) (rune, int) {
	for i := len(s) - 1; i >= 0 && i >= len(s)-4; i-- {
		if (s[i] & 0xC0) != 0x80 {
			r := []rune(s[i:])
			if len(r) == 1 {
				return r[0], len(s) - i
			}
			return unicode.ReplacementChar, 1
		}
	}
	return unicode.ReplacementChar, 1
}

func docWordCount(s string) int {
	n := 0
	inWord := false
	for _, r := range s {
		if unicode.Is(unicode.Han, r) || unicode.Is(unicode.Hiragana, r) || unicode.Is(unicode.Katakana, r) {
			n++
			inWord = false
			continue
		}
		if unicode.IsLetter(r) || unicode.IsDigit(r) {
			if !inWord {
				n++
				inWord = true
			}
			continue
		}
		inWord = false
	}
	return n
}

var (
	epubTagRe     = regexp.MustCompile(`<[^>]+>`)
	epubBlockRe   = regexp.MustCompile(`(?i)</?(p|div|br|li|h[1-6]|section|article|tr|blockquote)[^>]*>`)
	epubScriptRe  = regexp.MustCompile(`(?is)<(?:script|style)[^>]*>.*?</(?:script|style)>`)
	epubTitleRe   = regexp.MustCompile(`(?is)<title[^>]*>(.*?)</title>`)
	epubHeadingRe = regexp.MustCompile(`(?is)<h[1-3][^>]*>(.*?)</h[1-3]>`)
	epubNavLinkRe = regexp.MustCompile(`(?is)<a\b[^>]*\bhref\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>`)
)

const (
	// docMaxChapterRunes 单章正文上限:没有分卷 / 章节标题的超大 TXT 或超长 EPUB 单章会被拆成多段,
	// 避免前端 / 手机端一次渲染几万字甚至整本书导致滚动卡顿或 OOM。
	docMaxChapterRunes = 24000
	// docMaxChapters 目录条目上限:防止异常文本(每行都像标题)生成十万级目录拖垮响应。
	docMaxChapters = 5000
)

// splitDocChapters 保留原有签名：返回目录解析得到的章节列表。
// 纯文本解析细节见 doc_txt_parser.go（优先 Markdown 标题与中文卷 / 章标题）。
func splitDocChapters(text, name string) []docChapter {
	chapters, _ := parseDocChapters(text, name)
	return chapters
}

// appendBoundedChapter 追加章节;超过 docMaxChapterRunes 的章节按段落 / 硬切拆成「（续 N）」段。
func appendBoundedChapter(out *[]docChapter, ch docChapter) {
	if utf8.RuneCountInString(ch.Text) <= docMaxChapterRunes {
		*out = append(*out, ch)
		return
	}
	makeTitle := func(part int) string {
		if part <= 1 {
			return ch.Title
		}
		return ch.Title + "（续" + strconv.Itoa(part) + "）"
	}
	appendPart := func(part int, text string) {
		cp := ch
		cp.Title = makeTitle(part)
		cp.Text = text
		cp.Part = part
		*out = append(*out, cp)
	}
	var b strings.Builder
	bRunes := 0
	part := 0
	emit := func() {
		if b.Len() == 0 {
			return
		}
		part++
		appendPart(part, strings.TrimSpace(b.String()))
		b.Reset()
		bRunes = 0
	}
	for _, p := range strings.Split(ch.Text, "\n") {
		pr := utf8.RuneCountInString(p)
		if pr > docMaxChapterRunes {
			emit()
			for _, piece := range splitRuneChunks(p, docMaxChapterRunes) {
				part++
				appendPart(part, piece)
			}
			continue
		}
		if bRunes > 0 && bRunes+pr+1 > docMaxChapterRunes {
			emit()
		}
		if b.Len() > 0 {
			b.WriteByte('\n')
			bRunes++
		}
		b.WriteString(p)
		bRunes += pr
	}
	emit()
}

// splitRuneChunks 按 rune 数切分超长单段,不把整段转成 []rune,避免超大段落额外占几倍内存。
func splitRuneChunks(s string, maxRunes int) []string {
	if maxRunes <= 0 || utf8.RuneCountInString(s) <= maxRunes {
		return []string{s}
	}
	var out []string
	start, n := 0, 0
	for i := range s {
		if n == maxRunes {
			out = append(out, s[start:i])
			start, n = i, 0
		}
		n++
	}
	if start < len(s) {
		out = append(out, s[start:])
	}
	return out
}

// readDocPlainText 读取纯文本正文(UTF-8 优先,失败按 GB18030 兜底),上限 64MB。
func readDocPlainText(abs string) (string, string) {
	text, reason, _ := readDocPlainTextInfo(abs)
	return text, reason
}

// readDocPlainTextInfo 同 readDocPlainText,额外返回实际使用的编码(utf-8 / gb18030)。
func readDocPlainTextInfo(abs string) (string, string, string) {
	info, err := os.Stat(abs)
	if err != nil {
		return "", "read-error: " + err.Error(), ""
	}
	if info.IsDir() {
		return "", "is-dir", ""
	}
	if info.Size() > docReaderTextMaxSize {
		return "", "too-large", ""
	}
	raw, err := os.ReadFile(abs)
	if err != nil {
		return "", "read-error: " + err.Error(), ""
	}
	decoded, encoding, ok := decodeTextBytesInfo(raw)
	if !ok {
		return "", "encoding", ""
	}
	return strings.ToValidUTF8(decoded, "\uFFFD"), "", encoding
}

type epubItem struct {
	id, href, mediaType, title, props string
	order                             int
}

// extractEPUBChapters 读取 EPUB:解析 container.xml -> OPF -> spine 顺序,
// 每个 spine 文档作为一章,去除 HTML 标签后保留段落换行。
// withImages 为 true 时把内嵌位图替换成 [[img:<assetID>]] 占位段落(见 doc_epub_images.go)。
func extractEPUBChapters(abs string, withImages ...bool) ([]docChapter, error) {
	wantImages := len(withImages) > 0 && withImages[0]
	zr, err := zip.OpenReader(abs)
	if err != nil {
		return nil, err
	}
	defer zr.Close()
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
		return nil, err
	}
	opfPath := ""
	{
		dec := xml.NewDecoder(bytes.NewReader(container))
		for {
			tok, err := dec.Token()
			if err != nil {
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
		return nil, err
	}
	baseDir := path.Dir(opfPath)
	if baseDir == "." {
		baseDir = ""
	}
	manifest := map[string]epubItem{}
	var spine []string
	var titleFallback string
	{
		dec := xml.NewDecoder(bytes.NewReader(rawOPF))
		for {
			tok, err := dec.Token()
			if err != nil {
				break
			}
			se, ok := tok.(xml.StartElement)
			if !ok {
				continue
			}
			switch se.Name.Local {
			case "title":
				var s string
				if dec.DecodeElement(&s, &se) == nil && titleFallback == "" {
					titleFallback = strings.TrimSpace(s)
				}
			case "item":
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
			case "itemref":
				for _, a := range se.Attr {
					if a.Name.Local == "idref" {
						spine = append(spine, a.Value)
					}
				}
			}
		}
	}
	pick := spine
	if len(pick) == 0 {
		// 没有 spine 时退化为按文件名排序的 xhtml/html 条目。
		var names []string
		for id, it := range manifest {
			if strings.Contains(it.mediaType, "html") || strings.HasSuffix(strings.ToLower(it.href), ".xhtml") || strings.HasSuffix(strings.ToLower(it.href), ".html") {
				pick = append(pick, id)
				names = append(names, id)
			}
		}
		sort.SliceStable(pick, func(i, j int) bool { return manifest[names[i]].href < manifest[names[j]].href })
	}
	// 优先读取 EPUB 自带目录(NCX / EPUB3 nav),很多书的 XHTML 里没有 h1-3 或 title 都是书名,
	// 只用 spine 文档头部会让整本目录变成重复书名 / 第 N 章。
	toc := map[string]string{}
	for _, it := range manifest {
		href := it.href
		if decoded, ok := decodeURLPath(href); ok {
			href = decoded
		}
		full := path.Join(baseDir, href)
		lowerHref, lowerType := strings.ToLower(it.href), strings.ToLower(it.mediaType)
		isNCX := strings.Contains(lowerType, "dtbncx") || strings.HasSuffix(lowerHref, ".ncx")
		isNav := strings.Contains(" "+strings.ToLower(it.props)+" ", " nav ") ||
			(strings.Contains(lowerType, "html") && strings.Contains(path.Base(lowerHref), "nav"))
		if !isNCX && !isNav {
			continue
		}
		raw, err := readEntry(full)
		if err != nil {
			continue
		}
		tocBase := path.Dir(full)
		if tocBase == "." {
			tocBase = ""
		}
		if isNCX {
			parseEPUBNCX(raw, tocBase, toc)
		} else {
			parseEPUBNav(raw, tocBase, toc)
		}
	}
	var imageByPath map[string]string
	var usedImages map[string]bool
	if wantImages {
		imageByPath = epubImageByPath(manifest, baseDir)
		usedImages = map[string]bool{}
	}
	var out []docChapter
	for i, id := range pick {
		it, ok := manifest[id]
		if !ok {
			continue
		}
		href := it.href
		if decoded, ok := decodeURLPath(href); ok {
			href = decoded
		}
		full := path.Join(baseDir, href)
		raw, err := readEntry(full)
		if err != nil {
			continue
		}
		var text, htmlTitle string
		if wantImages && len(imageByPath) > 0 {
			text, htmlTitle = htmlToChaptersTextWithImages(string(raw), normEPUBPath(full), imageByPath, usedImages)
		} else {
			text, htmlTitle = htmlToChaptersText(string(raw))
		}
		if strings.TrimSpace(text) == "" {
			continue
		}
		title := toc[normEPUBPath(full)]
		if title == "" && htmlTitle != "" && !(htmlTitle == titleFallback && len(pick) > 1) {
			title = htmlTitle
		}
		if title == "" {
			if len(pick) == 1 && titleFallback != "" {
				title = strings.TrimSpace(titleFallback)
			} else {
				title = "第 " + strconv.Itoa(i+1) + " 章"
			}
		}
		// 去掉 XHTML 正文开头与章节标题重复的那一行(例如 <h1>第一章</h1>)。
		if lines := strings.Split(text, "\n"); len(lines) > 0 && strings.TrimSpace(lines[0]) == strings.TrimSpace(title) {
			text = strings.Join(lines[1:], "\n")
		}
		appendBoundedChapter(&out, docChapter{Title: title, Text: text})
	}
	return out, nil
}

// normEPUBPath 统一 zip 内相对路径大小写与 ./.. 片段,用于目录 href 与 spine 条目匹配。
func normEPUBPath(p string) string {
	return strings.ToLower(path.Clean(strings.TrimPrefix(strings.ReplaceAll(p, "\\", "/"), "/")))
}

// addEPUBTOCEntry 把目录项(相对目录文件的 href)映射到 zip 内完整路径。
func addEPUBTOCEntry(toc map[string]string, base, src, label string) {
	src = strings.TrimSpace(src)
	if src == "" || strings.HasPrefix(strings.ToLower(src), "http:") || strings.HasPrefix(strings.ToLower(src), "https:") {
		return
	}
	if decoded, ok := decodeURLPath(src); ok {
		src = decoded
	}
	if i := strings.IndexAny(src, "#?"); i >= 0 {
		src = src[:i]
	}
	label = strings.Join(strings.Fields(html.UnescapeString(epubTagRe.ReplaceAllString(label, " "))), " ")
	if src == "" || label == "" {
		return
	}
	key := normEPUBPath(path.Join(base, src))
	if _, exists := toc[key]; !exists {
		toc[key] = label
	}
}

// parseEPUBNCX 按 navPoint 栈解析 EPUB2 toc.ncx:label 取 navLabel/text,src 取 content/@src。
func parseEPUBNCX(raw []byte, base string, toc map[string]string) {
	type navPoint struct{ label, src string }
	var stack []navPoint
	dec := xml.NewDecoder(bytes.NewReader(raw))
	for {
		tok, err := dec.Token()
		if err != nil {
			break
		}
		switch t := tok.(type) {
		case xml.StartElement:
			switch t.Name.Local {
			case "navPoint":
				stack = append(stack, navPoint{})
			case "text":
				if len(stack) > 0 {
					var s string
					if dec.DecodeElement(&s, &t) == nil {
						s = strings.TrimSpace(s)
						if stack[len(stack)-1].label == "" {
							stack[len(stack)-1].label = s
						}
					}
				}
			case "content":
				if len(stack) > 0 {
					for _, a := range t.Attr {
						if a.Name.Local == "src" {
							stack[len(stack)-1].src = a.Value
						}
					}
				}
			}
		case xml.EndElement:
			if t.Name.Local == "navPoint" && len(stack) > 0 {
				p := stack[len(stack)-1]
				stack = stack[:len(stack)-1]
				addEPUBTOCEntry(toc, base, p.src, p.label)
			}
		}
	}
}

// parseEPUBNav 解析 EPUB3 nav.xhtml 里的 <a href> 目录链接(含嵌套 ol 列表)。
func parseEPUBNav(raw []byte, base string, toc map[string]string) {
	for _, m := range epubNavLinkRe.FindAllStringSubmatch(string(raw), -1) {
		addEPUBTOCEntry(toc, base, m[1], m[2])
	}
}

var errDocZipMissing = errorString("epub 缺少条目")

type errorString string

func (e errorString) Error() string { return string(e) }

// htmlToChaptersText 将一章 XHTML 转成带段落的纯文本,并取标题。
func htmlToChaptersText(raw string) (string, string) {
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

func decodeURLPath(s string) (string, bool) {
	if !strings.Contains(s, "%") {
		return s, true
	}
	var b strings.Builder
	for i := 0; i < len(s); i++ {
		if s[i] == '%' && i+2 < len(s) {
			hi := hexVal(s[i+1])
			lo := hexVal(s[i+2])
			if hi >= 0 && lo >= 0 {
				b.WriteByte(byte(hi<<4 | lo))
				i += 2
				continue
			}
		}
		b.WriteByte(s[i])
	}
	return b.String(), true
}

func hexVal(c byte) int {
	switch {
	case c >= '0' && c <= '9':
		return int(c - '0')
	case c >= 'a' && c <= 'f':
		return int(c-'a') + 10
	case c >= 'A' && c <= 'F':
		return int(c-'A') + 10
	}
	return -1
}
