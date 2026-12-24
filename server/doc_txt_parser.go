package main

// TXT 小说目录智能解析:在原有 splitDocChapters 入口内复用同一套纯文本拆分管线,
// 支持卷名/章节名同行、卷名独立成行、章节前缀装饰、中文数字/阿拉伯数字、
// 卷结束标记,并输出结构化异常供日志与人工确认使用。

import (
	"log"
	"path"
	"regexp"
	"strconv"
	"strings"
	"unicode"
	"unicode/utf8"
)

const (
	txtHeadingMaxRunes = 96
	txtMaxWarnings     = 200
)

const txtNumPattern = `[0-9０-９零〇一二两三四五六七八九十百千万亿拾佰仟把廿卅]+`

var (
	mdHeadingRe = regexp.MustCompile(`^(#{1,6})\s+(.+?)\s*#*$`)

	// 第X卷/部/篇:允许常见形近字前缀(笫/苐),数字字体后由 parseTxtNumber 校验。
	txtVolumeRe = regexp.MustCompile(`^[第笫苐]\s*(` + txtNumPattern + `)\s*([卷部篇])(.*)$`)
	// 第X章/节/回/集/话/節,以及个别 TXT 里的「章节」连写。
	txtChapterRe       = regexp.MustCompile(`^[第笫苐]\s*(` + txtNumPattern + `)\s*(章节|章|节|回|集|话|節)(.*)$`)
	txtChapterNoDiRe   = regexp.MustCompile(`^(` + txtNumPattern + `)\s*(章节|章|节|回|集|话|節)(.*)$`)
	txtChapterInlineRe = regexp.MustCompile(`[第笫苐]\s*(` + txtNumPattern + `)\s*(章节|章|节|回|集|话|節)`)
	// 卷一 / 上卷 这种没有「第」字的卷标题。
	txtVolumeOtherRe    = regexp.MustCompile(`^([上中下]卷|卷\s*(` + txtNumPattern + `))(.*)$`)
	txtEnglishVolumeRe  = regexp.MustCompile(`(?i)^(volume|vol\.?)\s*([0-9ivxlcdm]+)(.*)$`)
	txtEnglishChapterRe = regexp.MustCompile(`(?i)^(chapter|part)\s*([0-9ivxlcdm]+)(.*)$`)
	txtEnglishSpecialRe = regexp.MustCompile(`(?i)^(prologue|epilogue|interlude)(.*)$`)

	txtVolumeEndRe  = regexp.MustCompile(`^` + `[第笫苐]` + `(` + txtNumPattern + `)\s*[卷部篇]\s*(终|終|完|结束|完结)$`)
	txtVolumeEnd2Re = regexp.MustCompile(`^(本卷|全卷|本书|全书)\s*(终|終|完|结束|完结)$`)
)

type txtHeading struct {
	kind        string // volume / chapter / special
	title       string
	number      int
	volumeTitle string
	titleEmpty  bool
	confidence  float64
	anomalies   []string
}

type txtParseState struct {
	warnings           []docParseWarning
	lastVolumeNo       int
	lastChapterNo      int
	currentVolume      string
	currentVolumeIndex int
	newVolume          bool
	tocTruncated       bool
}

func (st *txtParseState) warn(code string, line int, message string) {
	if len(st.warnings) >= txtMaxWarnings {
		return
	}
	st.warnings = append(st.warnings, docParseWarning{Code: code, Line: line, Message: message})
}

func addChapterAnomaly(ch *docChapter, code string) {
	for _, a := range ch.Anomalies {
		if a == code {
			return
		}
	}
	ch.Anomalies = append(ch.Anomalies, code)
}

// parseDocChapters 解析 TXT/Markdown 目录:返回章节列表和结构化异常。
func parseDocChapters(text, name string) ([]docChapter, []docParseWarning) {
	text = strings.TrimPrefix(text, "\uFEFF")
	text = strings.ReplaceAll(text, "\r\n", "\n")
	text = strings.ReplaceAll(text, "\r", "\n")
	lines := strings.Split(text, "\n")

	state := &txtParseState{currentVolumeIndex: -1}
	var out []docChapter
	baseTitle := strings.TrimSuffix(name, path.Ext(name))
	cur := docChapter{Title: baseTitle, Kind: "text", StartLine: 1, Confidence: 1}
	curHeading := false
	curStartLine := 1
	lastBodyLine := 0
	hasContentSinceHeading := false
	lastHeadingCanonical := ""

	var b strings.Builder

	appendChapter := func(ch docChapter) {
		appendBoundedChapter(&out, ch)
		if ch.Kind == "volume" {
			state.currentVolumeIndex = len(out) - 1
		}
	}

	flush := func() {
		t := strings.TrimSpace(b.String())
		b.Reset()
		if t == "" && !curHeading {
			return
		}
		ch := cur
		ch.Text = t
		if ch.StartLine == 0 {
			ch.StartLine = curStartLine
		}
		if lastBodyLine >= ch.StartLine {
			ch.EndLine = lastBodyLine
		} else {
			ch.EndLine = ch.StartLine
		}
		if ch.Kind == "" {
			ch.Kind = "text"
		}
		if ch.Kind == "chapter" && t == "" {
			addChapterAnomaly(&ch, "chapter_body_empty")
			state.warn("chapter_body_empty", ch.StartLine, "章节正文为空")
		}
		if ch.Level == 0 && ch.Kind == "text" {
			ch.Level = 0
		}
		appendChapter(ch)
	}

	updateConfidence := func(h *txtHeading) {
		if h.confidence <= 0 {
			h.confidence = 0.9
		}
		h.confidence -= float64(len(h.anomalies)) * 0.08
		if h.confidence < 0.4 {
			h.confidence = 0.4
		}
		if h.confidence > 0.99 {
			h.confidence = 0.99
		}
	}

	// applyHeading 在标题被接受后维护卷上下文与序号校验。
	applyHeading := func(h *txtHeading, lineNo int) {
		switch h.kind {
		case "volume":
			if h.number > 0 && state.lastVolumeNo > 0 {
				switch {
				case h.number == state.lastVolumeNo:
					h.anomalies = appendUnique(h.anomalies, "volume_number_duplicate")
					state.warn("volume_number_duplicate", lineNo, "卷序号重复")
				case h.number > state.lastVolumeNo+1:
					h.anomalies = appendUnique(h.anomalies, "volume_number_gap")
					state.warn("volume_number_gap", lineNo, "卷序号跳跃")
				case h.number < state.lastVolumeNo:
					h.anomalies = appendUnique(h.anomalies, "volume_number_gap")
					state.warn("volume_number_gap", lineNo, "卷序号回退")
				}
			}
			if h.number > 0 {
				state.lastVolumeNo = h.number
			}
			state.currentVolume = h.title
			state.newVolume = true
		case "chapter":
			if h.number > 0 {
				if h.number == 1 && state.newVolume {
					// 新卷重新从第一章开始是合法写法,不报跳跃。
				} else if state.lastChapterNo > 0 {
					switch {
					case h.number == state.lastChapterNo:
						h.anomalies = appendUnique(h.anomalies, "chapter_number_duplicate")
						state.warn("chapter_number_duplicate", lineNo, "章节序号重复")
					case h.number > state.lastChapterNo+1:
						h.anomalies = appendUnique(h.anomalies, "chapter_number_gap")
						state.warn("chapter_number_gap", lineNo, "章节序号跳跃")
					case h.number < state.lastChapterNo:
						h.anomalies = appendUnique(h.anomalies, "chapter_number_gap")
						state.warn("chapter_number_gap", lineNo, "章节序号回退")
					}
				}
				state.lastChapterNo = h.number
			}
			state.newVolume = false
		case "special":
			// 新卷开头的 prologue/序章 不消耗「新卷第一章重新编号」的宽限,
			// 由紧随其后的第一章来结束 newVolume 状态。
		}
		updateConfidence(h)
	}

	startHeading := func(h txtHeading, lineNo int) {
		kind := h.kind
		level := 2
		if kind == "volume" {
			level = 1
		}
		volume := h.volumeTitle
		if kind == "volume" {
			volume = h.title
		}
		cur = docChapter{
			Title:      h.title,
			Level:      level,
			Kind:       kind,
			Volume:     volume,
			Number:     h.number,
			StartLine:  lineNo,
			Confidence: h.confidence,
			Anomalies:  h.anomalies,
		}
		curHeading = true
		curStartLine = lineNo
		lastBodyLine = 0
		hasContentSinceHeading = false
		lastHeadingCanonical = canonicalNoPromo(h.title)
	}

	for idx, raw := range lines {
		lineNo := idx + 1
		trimmed := strings.TrimSpace(strings.TrimPrefix(raw, "\uFEFF"))
		if trimmed == "" {
			if b.Len() > 0 {
				b.WriteString(raw)
				b.WriteByte('\n')
			}
			continue
		}

		// Markdown 标题保持原有优先逻辑。
		if m := mdHeadingRe.FindStringSubmatch(trimmed); m != nil {
			if curHeading || strings.TrimSpace(b.String()) != "" {
				flush()
			}
			title := normalizeHeadingTitle(m[2])
			lv := 0
			if txtVolumeRe.MatchString(title) || txtVolumeOtherRe.MatchString(title) || txtEnglishVolumeRe.MatchString(title) {
				lv = 1
			}
			cur = docChapter{Title: title, Level: lv, Kind: "text", StartLine: lineNo, Confidence: 1}
			curHeading = true
			curStartLine = lineNo
			lastBodyLine = 0
			hasContentSinceHeading = false
			lastHeadingCanonical = canonicalNoPromo(title)
			continue
		}

		cleaned, decorated := cleanTxtLine(trimmed)
		if cleaned == "" {
			b.WriteString(raw)
			b.WriteByte('\n')
			continue
		}

		if len(out) >= docMaxChapters {
			if !state.tocTruncated {
				state.tocTruncated = true
				state.warn("toc_truncated", lineNo, "目录达到上限，后续标题不再拆分")
			}
			b.WriteString(raw)
			b.WriteByte('\n')
			lastBodyLine = lineNo
			hasContentSinceHeading = true
			continue
		}

		if isVolumeEndLine(cleaned) {
			state.warn("volume_end_detected", lineNo, "卷结束标记，不创建新卷")
			b.WriteString(raw)
			b.WriteByte('\n')
			lastBodyLine = lineNo
			hasContentSinceHeading = true
			continue
		}

		// 连续重复标题(例如抓取源里 ☆、第X章 后紧跟一行无装饰的同名标题)直接忽略,
		// 既避免生成空章节,也避免把标题重复写进正文。
		if canon, ok := quickHeadingCanonical(cleaned); ok && canon == lastHeadingCanonical && !hasContentSinceHeading {
			state.warn("duplicate_heading", lineNo, "连续重复的标题已忽略")
			continue
		}

		headings := parseTxtHeadingLine(cleaned, decorated, state, lineNo, blankNeighbor(lines, idx, -1), blankNeighbor(lines, idx, 1))
		if len(headings) == 0 {
			b.WriteString(raw)
			b.WriteByte('\n')
			lastBodyLine = lineNo
			hasContentSinceHeading = true
			continue
		}

		if curHeading || strings.TrimSpace(b.String()) != "" {
			flush()
		}

		for hi, h := range headings {
			if hi > 0 && (curHeading || strings.TrimSpace(b.String()) != "") {
				flush()
			}
			// 卷名缺失时仍不编造卷名;卷条目本身记录在目录里。
			if h.kind == "volume" && h.title == "" {
				h.anomalies = appendUnique(h.anomalies, "volume_title_empty")
				state.warn("volume_title_empty", lineNo, "卷名为空")
			}
			if h.kind == "chapter" && h.titleEmpty {
				h.anomalies = appendUnique(h.anomalies, "chapter_title_empty")
				state.warn("chapter_title_empty", lineNo, "章节标题为空")
			}
			applyHeading(&h, lineNo)
			if h.kind == "volume" {
				startHeading(h, lineNo)
				// 同行带章节时本循环先开始卷上下文,紧接着由下一个 h 开始章节。
				continue
			}
			if h.kind == "chapter" && h.volumeTitle == "" {
				h.volumeTitle = state.currentVolume
			}
			startHeading(h, lineNo)
			if state.currentVolumeIndex >= 0 {
				cur.VolumeIndex = state.currentVolumeIndex
			}
		}
	}

	if strings.TrimSpace(b.String()) != "" || curHeading {
		flush()
	}

	// 没有任何卷标题但存在多个章节时给出低置信度提示,不虚构卷名。
	hasVolume := false
	chapterCount := 0
	for _, ch := range out {
		if ch.Kind == "volume" || ch.Level == 1 {
			hasVolume = true
		}
		if ch.Kind == "chapter" || (ch.Level == 2 && ch.Kind != "special") {
			chapterCount++
		}
	}
	if !hasVolume && chapterCount >= 2 {
		state.warn("volume_missing", 0, "未识别到卷标题，按未分卷处理")
	}
	if state.tocTruncated {
		// 已记录 warning;保留占位避免后续误删。
	}
	return out, state.warnings
}

func appendUnique(list []string, s string) []string {
	for _, v := range list {
		if v == s {
			return list
		}
	}
	return append(list, s)
}

// logDocParseWarnings 输出不含正文的解析异常摘要,避免日志泄露小说内容。
func logDocParseWarnings(name string, size int64, chapters int, warnings []docParseWarning) {
	if len(warnings) == 0 {
		return
	}
	counts := map[string]int{}
	for _, w := range warnings {
		counts[w.Code]++
	}
	var parts []string
	for _, code := range []string{
		"encoding_fallback", "volume_end_detected", "duplicate_heading",
		"suspected_body_heading", "chapter_number_gap", "chapter_number_duplicate",
		"chapter_body_empty", "chapter_title_empty", "volume_number_gap",
		"volume_number_duplicate", "volume_missing", "toc_truncated",
	} {
		if counts[code] > 0 {
			parts = append(parts, code+"="+strconv.Itoa(counts[code]))
		}
	}
	if len(parts) == 0 {
		parts = append(parts, "count="+strconv.Itoa(len(warnings)))
	}
	log.Printf("文档解析告警: file=%s size=%d chapters=%d warnings=%s", name, size, chapters, strings.Join(parts, ","))
}

// normalizeHeadingTitle 统一空白、去掉行尾反斜杠;保留原始数字写法。
func normalizeHeadingTitle(s string) string {
	s = strings.TrimSpace(s)
	s = strings.TrimRight(s, "\\")
	s = strings.TrimSpace(s)
	return strings.Join(strings.Fields(s), " ")
}

func trimTrailingTitleDecor(s string) string {
	s = strings.TrimSpace(s)
	for {
		r, size := utf8.DecodeLastRuneInString(s)
		if size == 0 {
			break
		}
		if unicode.IsSpace(r) || strings.ContainsRune("☆★✦❖◆◇●○※、,，:：·-—|", r) {
			s = strings.TrimSpace(s[:len(s)-size])
			continue
		}
		break
	}
	return strings.TrimRight(s, "\\")
}

func canonicalHeading(s string) string {
	s = strings.ToLower(s)
	s = strings.NewReplacer(" ", "", "\u3000", "", "：", "", ":", "").Replace(s)
	return s
}

// canonicalNoPromo 去掉标题末尾的（求月票！）等附注,用于识别抓取源中的连续重复标题。
func canonicalNoPromo(s string) string {
	s = strings.TrimSpace(s)
	for {
		r, size := utf8.DecodeLastRuneInString(s)
		if size == 0 {
			break
		}
		if r == '）' || r == ')' || r == '】' {
			open := '（'
			if r == ')' {
				open = '('
			} else if r == '】' {
				open = '【'
			}
			depth := 1
			cut := -1
			for i := len(s) - size; i > 0; {
				pr, psize := utf8.DecodeLastRuneInString(s[:i])
				i -= psize
				if pr == r {
					depth++
				} else if pr == open {
					depth--
					if depth == 0 {
						cut = i
						break
					}
				}
			}
			if cut > 0 {
				s = strings.TrimSpace(s[:cut])
				continue
			}
		}
		break
	}
	return canonicalHeading(s)
}

// cleanTxtLine 去掉行首装饰(☆、★、●、【帝尊】、正文 等),返回清理后的行与是否带装饰。
func cleanTxtLine(raw string) (string, bool) {
	s := strings.TrimSpace(strings.TrimPrefix(raw, "\uFEFF"))
	decorated := false
	for {
		hit := false
		for _, d := range []string{"☆", "★", "✦", "❖", "◆", "◇", "●", "○", "※", "▣", "▶", "►"} {
			if strings.HasPrefix(s, d) {
				decorated = true
				s = strings.TrimSpace(strings.TrimPrefix(s, d))
				s = strings.TrimLeftFunc(s, func(r rune) bool {
					return unicode.IsSpace(r) || strings.ContainsRune("、,，.。:：-—|", r)
				})
				hit = true
				break
			}
		}
		if hit {
			continue
		}
		if strings.HasPrefix(s, "【") {
			if end := strings.Index(s, "】"); end > 0 && end <= 12 {
				if _, size := utf8.DecodeRuneInString("】"); end+size <= len(s) {
					if rest := strings.TrimSpace(s[end+size:]); looksLikeHeadingStart(rest) {
						decorated = true
						s = rest
						continue
					}
				}
			}
		}
		if strings.HasPrefix(s, "正文") {
			if rest := strings.TrimSpace(strings.TrimPrefix(s, "正文")); looksLikeHeadingStart(rest) {
				decorated = true
				s = rest
				continue
			}
		}
		break
	}
	return s, decorated
}

func looksLikeHeadingStart(s string) bool {
	if s == "" {
		return false
	}
	for _, p := range []string{"第", "笫", "苐", "卷", "序章", "楔子", "引子", "序幕", "尾声", "后记", "番外", "完结感言", "完本感言", "Chapter", "Volume", "Vol", "Prologue", "Epilogue"} {
		if strings.HasPrefix(s, p) || strings.HasPrefix(strings.ToLower(s), strings.ToLower(p)) {
			return true
		}
	}
	if txtChapterNoDiRe.MatchString(s) {
		return true
	}
	r, _ := utf8.DecodeRuneInString(s)
	if (r >= '0' && r <= '9') || (r >= '０' && r <= '９') {
		return strings.ContainsAny(s, "章回节集话節卷部篇")
	}
	return false
}

func isHeadingSeparatorRune(r rune) bool {
	if unicode.IsSpace(r) {
		return true
	}
	return strings.ContainsRune(":：、·-—（(【[", r)
}

func hasHeadingSeparator(rest string) bool {
	if rest == "" {
		return true
	}
	r, _ := utf8.DecodeRuneInString(rest)
	return isHeadingSeparatorRune(r)
}

func blankNeighbor(lines []string, idx, step int) bool {
	j := idx + step
	if j < 0 || j >= len(lines) {
		return true
	}
	return strings.TrimSpace(strings.TrimPrefix(lines[j], "\uFEFF")) == ""
}

func containsSentenceEndPunct(s string) bool {
	return strings.ContainsAny(s, "。！？!?")
}

// hasOutsideSentenceEnd 只看括号/书名号外的句末标点:允许标题里的（求月票！）、（上）等附注,
// 但拒绝「第一章写得很精彩。」「第一章写得很精彩！」这样的正文引用。
func hasOutsideSentenceEnd(s string) bool {
	depth := 0
	for _, r := range s {
		switch r {
		case '（', '(', '【', '[', '「', '『':
			depth++
		case '）', ')', '】', ']', '」', '』':
			if depth > 0 {
				depth--
			}
		case '。', '！', '？', '!', '?':
			if depth == 0 {
				return true
			}
		}
	}
	return false
}

// hasOutsidePeriod 只看括号/书名号外的句号:允许标题里的（求月票！）、（上）等附注,
// 但拒绝「第一章写得很精彩。」这样的正文引用。
func hasOutsidePeriod(s string) bool {
	depth := 0
	for _, r := range s {
		switch r {
		case '（', '(', '【', '[', '「', '『':
			depth++
		case '）', ')', '】', ']', '」', '』':
			if depth > 0 {
				depth--
			}
		case '。':
			if depth == 0 {
				return true
			}
		}
	}
	return false
}

func isVolumeEndLine(s string) bool {
	t := strings.TrimSpace(s)
	t = strings.TrimFunc(t, func(r rune) bool {
		switch r {
		case '（', '(', '【', '[', '）', ')', '】', ']', '。', '.', '!', '！', ';', '；':
			return true
		}
		return false
	})
	t = strings.Join(strings.Fields(t), "")
	if t == "" {
		return false
	}
	return txtVolumeEndRe.MatchString(t) || txtVolumeEnd2Re.MatchString(t)
}

// splitVolumeSpecial 判断卷标题剩余部分是否以 prologue/后记/过场 等小节结尾。
// 返回卷名剩余部分与识别到的小节名(已去除);未识别时 volSuffix 为去除首尾空白后的原文。
func splitVolumeSpecial(rest string) (volSuffix, specialTitle string) {
	trimmed := strings.TrimSpace(rest)
	if trimmed == "" {
		return "", ""
	}
	lower := strings.ToLower(trimmed)
	for _, en := range []string{"prologue", "epilogue", "interlude"} {
		if strings.HasSuffix(lower, en) {
			prefix := trimmed[:len(trimmed)-len(en)]
			if prefix == "" || strings.HasSuffix(prefix, " ") || strings.HasSuffix(prefix, "\u3000") || strings.ContainsAny(prefix[len(prefix)-1:], ":：-—·") {
				return strings.TrimSpace(prefix), trimmed[len(trimmed)-len(en):]
			}
		}
	}
	for _, zh := range []string{"完结感言", "完本感言", "小剧场", "序章", "楔子", "引子", "序幕", "尾声", "终章", "后记", "过场", "间章", "幕间", "特典", "附录", "番外"} {
		if strings.HasSuffix(trimmed, zh) {
			prefix := trimmed[:len(trimmed)-len(zh)]
			if prefix == "" || strings.HasSuffix(prefix, " ") || strings.HasSuffix(prefix, "\u3000") || strings.HasSuffix(prefix, "·") {
				return strings.TrimSpace(prefix), zh
			}
		}
	}
	return trimmed, ""
}

func matchChapterForm(s string) []string {
	if m := txtChapterRe.FindStringSubmatch(s); m != nil {
		return m
	}
	return txtChapterNoDiRe.FindStringSubmatch(s)
}

func quickHeadingCanonical(s string) (string, bool) {
	s = normalizeHeadingTitle(s)
	if matchChapterForm(s) != nil {
		return canonicalNoPromo(s), true
	}
	if txtVolumeRe.MatchString(s) {
		return canonicalNoPromo(s), true
	}
	return "", false
}

func restAfterChapterMarker(s string) string {
	m := txtChapterRe.FindStringSubmatch(normalizeHeadingTitle(s))
	if m == nil {
		return ""
	}
	return strings.TrimSpace(m[3])
}

func parseTxtHeadingLine(s string, decorated bool, state *txtParseState, lineNo int, blankBefore, blankAfter bool) []txtHeading {
	if utf8.RuneCountInString(s) > txtHeadingMaxRunes {
		return nil
	}
	s = normalizeHeadingTitle(s)
	if s == "" {
		return nil
	}

	// 第X卷:可能是独立卷标题,也可能在同一行后面紧跟第Y章。
	if loc := txtVolumeRe.FindStringSubmatchIndex(s); loc != nil {
		volNoRaw := s[loc[2]:loc[3]]
		volNo, _ := parseTxtNumber(volNoRaw)
		restStart := loc[6]
		rest := s[restStart:]
		volPrefix := strings.TrimSpace(s[:restStart])
		repeatVolume := volNo > 0 && volNo == state.lastVolumeNo && state.currentVolume != ""

		// 在卷标题剩余部分里找同行章节。
		if inline := txtChapterInlineRe.FindStringIndex(rest); inline != nil {
			absStart := restStart + inline[0]
			volRaw := trimTrailingTitleDecor(s[:absStart])
			chRaw := strings.TrimSpace(s[absStart:])
			volTitle := normalizeHeadingTitle(volRaw)
			if repeatVolume {
				// 同一卷号在每个章节行重复出现(如「第二卷 黑暗战士 第一章 ...」),
				// 只生成章节,不重复生成卷条目。
				if ch, ok := parseChapterPart(chRaw, decorated, state, lineNo, state.currentVolume, false, true, true); ok {
					return []txtHeading{ch}
				}
				return nil
			}
			vol := txtHeading{
				kind:       "volume",
				title:      volTitle,
				number:     volNo,
				confidence: 0.97,
			}
			if volNo == 0 {
				vol.anomalies = append(vol.anomalies, "volume_number_unparsed")
			}
			var out []txtHeading
			out = append(out, vol)
			if ch, ok := parseChapterPart(chRaw, decorated, state, lineNo, volTitle, true, true, true); ok {
				out = append(out, ch)
			}
			return out
		}

		// 卷尾附带 prologue / 后记 / 过场 等小节时,卷标题只保留名称,小节作为特殊章节。
		volSuffix, specialTitle := splitVolumeSpecial(rest)
		volTitle := normalizeHeadingTitle(volPrefix)
		if volSuffix != "" {
			volTitle = normalizeHeadingTitle(volPrefix + " " + volSuffix)
		}
		if repeatVolume || (volNo > 0 && volNo < state.lastVolumeNo && state.currentVolume != "") {
			if specialTitle != "" {
				return []txtHeading{{
					kind:        "special",
					title:       normalizeHeadingTitle(specialTitle),
					volumeTitle: state.currentVolume,
					confidence:  0.88,
				}}
			}
			// 重复出现的裸卷标题行不再生成第二个卷。
			state.warn("duplicate_heading", lineNo, "同一卷标题重复出现，已忽略")
			return nil
		}
		h := txtHeading{kind: "volume", title: volTitle, number: volNo, confidence: 0.95}
		if volNo == 0 {
			h.anomalies = append(h.anomalies, "volume_number_unparsed")
		}
		if specialTitle == "" {
			if full := normalizeHeadingTitle(trimTrailingTitleDecor(s)); full != "" && volSuffix == "" && rest != "" {
				// 没有识别到卷尾小节时保留完整标题(如「第二卷 吾师吾道」)。
				h.title = full
			}
			return []txtHeading{h}
		}
		return []txtHeading{
			h,
			{kind: "special", title: normalizeHeadingTitle(specialTitle), volumeTitle: volTitle, confidence: 0.88},
		}
	}

	// 卷一 / 上卷 / 中卷 / 下卷。
	if m := txtVolumeOtherRe.FindStringSubmatch(s); m != nil {
		no, _ := parseTxtNumber(m[2])
		title := normalizeHeadingTitle(s)
		h := txtHeading{kind: "volume", title: title, number: no, confidence: 0.93}
		if no == 0 {
			// 上卷/中卷/下卷没有数字,不报异常。
			h.anomalies = nil
		}
		return []txtHeading{h}
	}

	// Volume 1 / Vol. 2
	if m := txtEnglishVolumeRe.FindStringSubmatch(s); m != nil {
		no := 0
		if n, err := strconv.Atoi(m[2]); err == nil {
			no = n
		}
		return []txtHeading{{kind: "volume", title: normalizeHeadingTitle(s), number: no, confidence: 0.93}}
	}

	// 第X章 / 节 / 回 / 集 / 话;兼容个别来源漏写「第」的「一千一百四十七章」。
	if matchChapterForm(s) != nil {
		if ch, ok := parseChapterPart(s, decorated, state, lineNo, state.currentVolume, state.newVolume, blankBefore, blankAfter); ok {
			return []txtHeading{ch}
		}
		return nil
	}

	// Chapter 4: Dawn / Part 1
	if m := txtEnglishChapterRe.FindStringSubmatch(s); m != nil {
		no, _ := strconv.Atoi(m[2])
		return []txtHeading{{kind: "chapter", title: normalizeHeadingTitle(s), number: no, volumeTitle: state.currentVolume, confidence: 0.9}}
	}

	// 序章 / 楔子 / 尾声 / 番外 / 完结感言等特殊章节。
	if isSpecialHeading(s) {
		return []txtHeading{{kind: "special", title: normalizeHeadingTitle(s), volumeTitle: state.currentVolume, confidence: 0.9}}
	}
	return nil
}

func parseChapterPart(s string, decorated bool, state *txtParseState, lineNo int, volumeTitle string, inNewVolume, blankBefore, blankAfter bool) (txtHeading, bool) {
	s = normalizeHeadingTitle(s)
	m := matchChapterForm(s)
	if m == nil {
		return txtHeading{}, false
	}
	rest := m[3]
	if hasOutsidePeriod(s) {
		state.warn("suspected_body_heading", lineNo, "疑似正文含句号的引用行，未作为标题")
		return txtHeading{}, false
	}
	noSep := rest != "" && !hasHeadingSeparator(rest)
	if noSep && hasOutsideSentenceEnd(rest) {
		state.warn("suspected_body_heading", lineNo, "疑似正文引用行，未作为标题")
		return txtHeading{}, false
	}

	no, _ := parseTxtNumber(m[1])
	anomalies := []string{}
	if no == 0 {
		anomalies = append(anomalies, "chapter_number_unparsed")
	}

	// 无装饰前缀的正文引用(例如正文中的「第一章 启程」)如果章节号回退/重复,
	// 且该行不是独立成段(前后没有空行),不自动归入目录。
	// 若行前后有空行且标题格式完整,则保留为低置信度章节并打上序号异常(真实 TXT 里常见章号笔误)。
	if !decorated && no > 0 && state.lastChapterNo > 0 && !state.newVolume && !inNewVolume {
		if no <= state.lastChapterNo && !(blankBefore && blankAfter) {
			state.warn("suspected_body_heading", lineNo, "章节号未递增且非独立段落，疑似正文引用行，未作为标题")
			return txtHeading{}, false
		}
	}

	confidence := 0.9
	if decorated {
		confidence = 0.96
	}
	if noSep {
		confidence -= 0.03
	}
	if !decorated && no > 0 && state.lastChapterNo > 0 && no <= state.lastChapterNo && !state.newVolume && !inNewVolume {
		confidence -= 0.2
	}
	return txtHeading{
		kind:        "chapter",
		title:       s,
		number:      no,
		volumeTitle: volumeTitle,
		titleEmpty:  strings.TrimSpace(rest) == "",
		confidence:  confidence,
		anomalies:   anomalies,
	}, true
}

func isSpecialHeading(s string) bool {
	s = strings.TrimSpace(s)
	if s == "" {
		return false
	}
	if strings.Contains(s, "完结感言") || strings.Contains(s, "完本感言") {
		return true
	}
	if m := txtEnglishSpecialRe.FindStringSubmatch(s); m != nil {
		rest := m[2]
		return rest == "" || hasHeadingSeparator(rest)
	}
	for _, kw := range []string{"序章", "楔子", "引子", "序幕", "终章", "尾声", "后记", "番外", "前言", "序言", "自序", "附录"} {
		if strings.HasPrefix(s, kw) {
			rest := strings.TrimPrefix(s, kw)
			if rest == "" || strings.HasPrefix(rest, "篇") || hasHeadingSeparator(rest) {
				return true
			}
		}
	}
	return false
}

// parseTxtNumber 解析中文数字/阿拉伯数字/全角数字,支持零〇两拾佰仟及常见形近字。
func parseTxtNumber(raw string) (int, bool) {
	s := strings.TrimSpace(raw)
	if s == "" {
		return 0, false
	}
	// 全角数字转半角。
	var b strings.Builder
	for _, r := range s {
		if r >= '０' && r <= '９' {
			b.WriteRune('0' + (r - '０'))
		} else {
			b.WriteRune(r)
		}
	}
	s = b.String()
	if isASCIIDigits(s) {
		n, err := strconv.Atoi(s)
		if err != nil {
			return 0, false
		}
		return n, true
	}

	s = strings.NewReplacer(
		"〇", "零", "两", "二", "拾", "十", "佰", "百", "仟", "千", "把", "百",
		"廿", "二十", "卅", "三十",
	).Replace(s)

	digits := map[rune]int{
		'零': 0, '一': 1, '二': 2, '三': 3, '四': 4, '五': 5, '六': 6, '七': 7, '八': 8, '九': 9,
	}
	units := map[rune]int{'十': 10, '百': 100, '千': 1000}

	total, section, number := 0, 0, 0
	hasNum := false
	for _, r := range s {
		if d, ok := digits[r]; ok {
			if number == 0 {
				number = d
			} else {
				number = number*10 + d
			}
			hasNum = true
			continue
		}
		if u, ok := units[r]; ok {
			if number == 0 {
				number = 1
			}
			// 个别抓取源把「一百」误写成重复的「千」(第一千一千二八章),
			// 同一段内已出现千位后再次出现千位视为百位笔误,避免章号跳到 2028。
			if u == 1000 && section >= 1000 {
				u = 100
			}
			section += number * u
			number = 0
			hasNum = true
			continue
		}
		switch r {
		case '万':
			section += number
			number = 0
			if section == 0 {
				section = 1
			}
			total += section * 10000
			section = 0
			hasNum = true
		case '亿':
			section += number
			number = 0
			if section == 0 {
				section = 1
			}
			total = (total + section) * 100000000
			section = 0
			hasNum = true
		default:
			return 0, false
		}
	}
	_ = units
	if !hasNum {
		return 0, false
	}
	return total + section + number, true
}

func isASCIIDigits(s string) bool {
	if s == "" {
		return false
	}
	for _, r := range s {
		if r < '0' || r > '9' {
			return false
		}
	}
	return true
}
