package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
	"unicode/utf8"
)

func parseChaptersTitles(chs []docChapter) []string {
	out := make([]string, 0, len(chs))
	for _, ch := range chs {
		out = append(out, ch.Title)
	}
	return out
}

func assertChapter(t *testing.T, ch docChapter, title string, level int, volume string) {
	t.Helper()
	if ch.Title != title {
		t.Fatalf("title want %q got %q", title, ch.Title)
	}
	if ch.Level != level {
		t.Fatalf("level want %d got %d (title=%q)", level, ch.Level, ch.Title)
	}
	if volume != "" && ch.Volume != volume {
		t.Fatalf("volume want %q got %q (title=%q)", volume, ch.Volume, ch.Title)
	}
}

func TestTxtParseFormatsAtoF(t *testing.T) {
	// A: 卷名 + 章节名同一行。
	chs, _ := parseDocChapters("☆、第一卷 家有妖狐 第一章 家有狐妖\n\n建武国，齐王府。\n☆、第二章 绝色佳人\n正文二。\n", "帝尊.txt")
	if len(chs) != 3 {
		t.Fatalf("format A want 3 entries (vol+2 chapters), got %d: %#v", len(chs), parseChaptersTitles(chs))
	}
	assertChapter(t, chs[0], "第一卷 家有妖狐", 1, "第一卷 家有妖狐")
	if chs[0].Kind != "volume" || chs[0].Number != 1 {
		t.Fatalf("format A volume metadata mismatch: %#v", chs[0])
	}
	assertChapter(t, chs[1], "第一章 家有狐妖", 2, "第一卷 家有妖狐")
	if chs[1].Number != 1 || !strings.Contains(chs[1].Text, "建武国，齐王府。") {
		t.Fatalf("format A chapter 1 mismatch: %#v", chs[1])
	}
	assertChapter(t, chs[2], "第二章 绝色佳人", 2, "第一卷 家有妖狐")
	if strings.TrimSpace(chs[2].Text) != "正文二。" {
		t.Fatalf("format A chapter 2 text mismatch: %q", chs[2].Text)
	}

	// B: 卷名独立成行(尾带反斜杠) + 装饰章节行。
	chs, _ = parseDocChapters("第二卷 吾师吾道\\\n☆、第六十章 前往中土\n正文。\n", "帝尊.txt")
	if len(chs) != 2 {
		t.Fatalf("format B want 2 entries, got %d: %#v", len(chs), parseChaptersTitles(chs))
	}
	assertChapter(t, chs[0], "第二卷 吾师吾道", 1, "第二卷 吾师吾道")
	assertChapter(t, chs[1], "第六十章 前往中土", 2, "第二卷 吾师吾道")
	if chs[1].Number != 60 {
		t.Fatalf("format B chapter number want 60 got %d", chs[1].Number)
	}

	// C: 卷名 + 章节名组合。
	chs, _ = parseDocChapters("☆、第三卷 圣宗喋血 第二百五十六章 逼出神血\n正文。\n", "帝尊.txt")
	if len(chs) != 2 {
		t.Fatalf("format C want 2 entries, got %d: %#v", len(chs), parseChaptersTitles(chs))
	}
	assertChapter(t, chs[0], "第三卷 圣宗喋血", 1, "第三卷 圣宗喋血")
	assertChapter(t, chs[1], "第二百五十六章 逼出神血", 2, "第三卷 圣宗喋血")
	if chs[1].Number != 256 {
		t.Fatalf("format C chapter number want 256 got %d", chs[1].Number)
	}

	// D: 普通章节 + ☆、 前缀。
	chs, _ = parseDocChapters("☆、第二章 绝色佳人\n正文。\n", "帝尊.txt")
	if len(chs) != 1 {
		t.Fatalf("format D want 1 chapter, got %d: %#v", len(chs), parseChaptersTitles(chs))
	}
	assertChapter(t, chs[0], "第二章 绝色佳人", 2, "")
	if chs[0].Kind != "chapter" || chs[0].Number != 2 {
		t.Fatalf("format D metadata mismatch: %#v", chs[0])
	}

	// F: 卷结束标记不得识别成新卷(含无句号的「第一卷 完」)。
	chs, warnings := parseDocChapters("☆、第一卷 始 第一章 起\n正文。\n第一卷终。\n（第二卷完。）\n第一卷 完\n", "book.txt")
	if len(chs) != 2 {
		t.Fatalf("format F want 2 entries, got %d: %#v", len(chs), parseChaptersTitles(chs))
	}
	assertChapter(t, chs[0], "第一卷 始", 1, "第一卷 始")
	assertChapter(t, chs[1], "第一章 起", 2, "第一卷 始")
	if !strings.Contains(chs[1].Text, "第一卷终。") {
		t.Fatalf("volume end marker should stay in previous chapter body: %q", chs[1].Text)
	}
	endWarnings := 0
	for _, w := range warnings {
		if w.Code == "volume_end_detected" {
			endWarnings++
		}
	}
	if endWarnings < 3 {
		t.Fatalf("want >=3 volume_end_detected warnings, got %d: %#v", endWarnings, warnings)
	}
}

func TestTxtParseNumbers(t *testing.T) {
	cases := []struct {
		in   string
		want int
	}{
		{"一百", 100},
		{"一百零一", 101},
		{"一千零一", 1001},
		{"一千零三十二", 1032},
		{"一千零三拾八", 1038},
		{"一千零三二", 1032},
		{"一仟零三二", 1032},
		{"两百", 200},
		{"001", 1},
		{"１００", 100},
		{"四百六十九", 469},
		{"四把六十九", 469},
		{"一千一百二十八", 1128},
		{"一千一千二八", 1128},
		{"一百二十三", 123},
	}
	for _, tc := range cases {
		got, ok := parseTxtNumber(tc.in)
		if !ok || got != tc.want {
			t.Fatalf("parseTxtNumber(%q) = %d,%v want %d,true", tc.in, got, ok, tc.want)
		}
	}
	for _, in := range []string{"", "abc", "第一章"} {
		if n, ok := parseTxtNumber(in); ok {
			t.Fatalf("parseTxtNumber(%q) should fail, got %d", in, n)
		}
	}

	// 格式 E 的每一条都要能单独识别为章节。
	for _, line := range []string{"第一百章 百章", "第一千零一章 千一章", "第001章 一", "第100章 一百章"} {
		chs, _ := parseDocChapters("☆、"+line+"\n正文。\n", "novel.txt")
		if len(chs) != 1 || chs[0].Kind != "chapter" || chs[0].Number == 0 {
			t.Fatalf("format E line %q not parsed as chapter: %#v", line, chs)
		}
		if chs[0].Title != line {
			t.Fatalf("format E title want %q got %q", line, chs[0].Title)
		}
	}
}

func TestTxtParseSourcePrefixVariants(t *testing.T) {
	txt := "【帝尊】第一千零一十一章 仙眼怪口\n正文一。\n正文 第九百五十章 无人能逃\n正文二。\n一千一百四十七章 妾身要叫了\n正文三。\n"
	chs, _ := parseDocChapters(txt, "帝尊.txt")
	if len(chs) != 3 {
		t.Fatalf("prefix/no-di variants want 3 chapters, got %d: %#v", len(chs), parseChaptersTitles(chs))
	}
	assertChapter(t, chs[0], "第一千零一十一章 仙眼怪口", 2, "")
	if chs[0].Number != 1011 || !strings.Contains(chs[0].Text, "正文一。") {
		t.Fatalf("【书名】 prefix mismatch: %#v", chs[0])
	}
	assertChapter(t, chs[1], "第九百五十章 无人能逃", 2, "")
	if chs[1].Number != 950 {
		t.Fatalf("正文 prefix number mismatch: %#v", chs[1])
	}
	assertChapter(t, chs[2], "一千一百四十七章 妾身要叫了", 2, "")
	if chs[2].Number != 1147 || !strings.Contains(chs[2].Text, "正文三。") {
		t.Fatalf("no-di chapter mismatch: %#v", chs[2])
	}
}

func TestTxtParseMultiSourceSamples(t *testing.T) {
	// 不同站点/来源的常见写法,防止解析规则只适配《帝尊》。
	samples := []struct {
		name       string
		text       string
		wantTitles []string
	}{
		{
			name:       "arabic-crlf",
			text:       "第1章 开端\r\n正文一。\r\n第2章 继续\r\n正文二。\r\n",
			wantTitles: []string{"第1章 开端", "第2章 继续"},
		},
		{
			name:       "volume-per-chapter",
			text:       "卷一 初入江湖\n第001回 客栈\n正文一。\n卷二 风起云涌\n第1回 重逢\n正文二。\n",
			wantTitles: []string{"卷一 初入江湖", "第001回 客栈", "卷二 风起云涌", "第1回 重逢"},
		},
		{
			name:       "english",
			text:       "Volume 1: Start\nChapter 1: Awake\nSome body.\nChapter 2: Next\nMore body.\n",
			wantTitles: []string{"Volume 1: Start", "Chapter 1: Awake", "Chapter 2: Next"},
		},
	}
	for _, tc := range samples {
		chs, _ := parseDocChapters(tc.text, tc.name+".txt")
		if len(chs) != len(tc.wantTitles) {
			t.Fatalf("%s want %d entries got %d: %#v", tc.name, len(tc.wantTitles), len(chs), parseChaptersTitles(chs))
		}
		for i, want := range tc.wantTitles {
			if chs[i].Title != want {
				t.Fatalf("%s entry %d want %q got %q", tc.name, i, want, chs[i].Title)
			}
		}
	}
	// 分卷重新从第 1 回开始应归属各自卷,不串卷。
	chs, _ := parseDocChapters("卷一 初入江湖\n第001回 客栈\n正文一。\n卷二 风起云涌\n第1回 重逢\n正文二。\n", "book.txt")
	if chs[1].Volume != "卷一 初入江湖" || chs[3].Volume != "卷二 风起云涌" || chs[3].Number != 1 {
		t.Fatalf("volume membership mismatch: %#v", chs)
	}
}

func TestTxtParseBodyReferenceAndDuplicate(t *testing.T) {
	// 正文中的章节引用不能被当成标题;连续重复标题行要跳过且不进正文。
	txt := "☆、第十章 前情\n正文一。\n第一章写得很精彩。\n第一章 启程\n☆、第十一章 后续\n正文二。\n"
	chs, warnings := parseDocChapters(txt, "novel.txt")
	if len(chs) != 2 {
		t.Fatalf("body refs should not create chapters, got %d: %#v", len(chs), parseChaptersTitles(chs))
	}
	if !strings.Contains(chs[0].Text, "第一章 启程") || !strings.Contains(chs[0].Text, "第一章写得很精彩。") {
		t.Fatalf("body reference lines should stay in body: %q", chs[0].Text)
	}
	gotBodyRef := false
	for _, w := range warnings {
		if w.Code == "suspected_body_heading" {
			gotBodyRef = true
		}
	}
	if !gotBodyRef {
		t.Fatalf("want suspected_body_heading warning, got %#v", warnings)
	}

	dup := "☆、第一百五十六章 参悟仙鼎（第二更求月票！）\n第一百五十六章参悟仙鼎（第二更求月票！）\n正文。\n"
	chs, warnings = parseDocChapters(dup, "novel.txt")
	if len(chs) != 1 {
		t.Fatalf("duplicate heading should be merged, got %d: %#v", len(chs), parseChaptersTitles(chs))
	}
	if chs[0].Title != "第一百五十六章 参悟仙鼎（第二更求月票！）" {
		t.Fatalf("duplicate heading title mismatch: %q", chs[0].Title)
	}
	if strings.TrimSpace(chs[0].Text) != "正文。" {
		t.Fatalf("duplicate heading should not enter body: %q", chs[0].Text)
	}
	dupPromo := "☆、第二百七十二章 席应情\n第二百七十二章席应情（第四章爆发，恳求订阅！）\n正文。\n"
	chs, warnings = parseDocChapters(dupPromo, "novel.txt")
	if len(chs) != 1 || strings.TrimSpace(chs[0].Text) != "正文。" {
		t.Fatalf("duplicate heading with promo suffix should be skipped: %#v", chs)
	}

	hasDupWarn := false
	for _, w := range warnings {
		if w.Code == "duplicate_heading" {
			hasDupWarn = true
		}
	}
	if !hasDupWarn {
		t.Fatalf("want duplicate_heading warning, got %#v", warnings)
	}
}

func TestTxtParseEncodingAndBOM(t *testing.T) {
	// UTF-8 BOM
	raw := append([]byte{0xEF, 0xBB, 0xBF}, []byte("☆、第一章 起\n正文。\n")...)
	text, enc, ok := decodeTextBytesInfo(raw)
	if !ok || enc != "utf-8" {
		t.Fatalf("utf8 bom decode want utf-8 true, got %q %v", enc, ok)
	}
	chs, _ := parseDocChapters(text, "book.txt")
	if len(chs) != 1 || chs[0].Title != "第一章 起" {
		t.Fatalf("utf8 bom chapters mismatch: %#v", chs)
	}

	// GBK「第一章 测试」
	gbk := []byte{0xB5, 0xDA, 0xD2, 0xBB, 0xD5, 0xC2, 0x20, 0xB2, 0xE2, 0xCA, 0xD4}
	text, enc, ok = decodeTextBytesInfo(gbk)
	if !ok || enc != "gb18030" || !strings.Contains(text, "第一章 测试") {
		t.Fatalf("gbk decode mismatch: enc=%q ok=%v text=%q", enc, ok, text)
	}

	// 单独 \r 换行也要能拆行。
	chs, _ = parseDocChapters("☆、第一章 起\r正文一。\r☆、第二章 承\r正文二。", "book.txt")
	if len(chs) != 2 || !strings.Contains(chs[0].Text, "正文一。") || !strings.Contains(chs[1].Text, "正文二。") {
		t.Fatalf("CR newline parse mismatch: %#v", chs)
	}

	// 临时文件读取编码诊断。
	p := filepath.Join(t.TempDir(), "gbk.txt")
	if err := os.WriteFile(p, gbk, 0o644); err != nil {
		t.Fatal(err)
	}
	if _, reason, gotEnc := readDocPlainTextInfo(p); reason != "" || gotEnc != "gb18030" {
		t.Fatalf("readDocPlainTextInfo gbk mismatch: reason=%q enc=%q", reason, gotEnc)
	}
}

func TestTxtParseStructuralFieldsAndConfidence(t *testing.T) {
	txt := "书名：测试\n作者：某人\n\n☆、第一卷 卷一 第一章 开始\n正文一。\n☆、第二章 继续\n正文二。\n\n☆、第四卷 跳卷 第六章 跳章\n正文三。\n"
	chs, warnings := parseDocChapters(txt, "book.txt")
	if len(chs) == 0 {
		t.Fatal("no chapters")
	}
	// 前置书名信息保留为首个正文块。
	if chs[0].Kind != "text" || chs[0].Title != "book" || chs[0].StartLine != 1 {
		t.Fatalf("preamble chapter mismatch: %#v", chs[0])
	}
	var vol, ch1, ch2 docChapter
	for _, c := range chs {
		if c.Kind == "volume" && c.Number == 1 {
			vol = c
		}
		if c.Kind == "chapter" && c.Number == 1 {
			ch1 = c
		}
		if c.Kind == "chapter" && c.Number == 2 {
			ch2 = c
		}
	}
	if vol.Title != "第一卷 卷一" || vol.StartLine != 4 || vol.EndLine != 4 {
		t.Fatalf("volume structural fields mismatch: %#v", vol)
	}
	if ch1.VolumeIndex != 1 || ch1.Volume != "第一卷 卷一" || ch1.StartLine != 4 || ch1.EndLine != 5 {
		t.Fatalf("chapter 1 structural fields mismatch: %#v", ch1)
	}
	if ch1.Confidence <= 0 || ch2.Confidence <= 0 {
		t.Fatalf("confidence missing: %#v %#v", ch1, ch2)
	}
	if utf8.RuneCountInString(ch1.Text) == 0 || ch1.Title != "第一章 开始" {
		t.Fatalf("chapter 1 title/body mismatch: %#v", ch1)
	}
	warnCodes := map[string]int{}
	for _, w := range warnings {
		warnCodes[w.Code]++
	}
	if warnCodes["volume_number_gap"] == 0 || warnCodes["volume_number_gap"] > 2 {
		t.Fatalf("volume gap warning mismatch: %#v", warnCodes)
	}
	if warnCodes["chapter_number_gap"] == 0 {
		t.Fatalf("chapter gap warning missing: %#v", warnCodes)
	}
}

func TestTxtParseRepeatedVolumeMarkers(t *testing.T) {
	// 部分轻小说 TXT 在每个章节行重复写卷名,且卷首/卷尾带 prologue/后记/过场。
	txt := "第一卷 prologue\n正文p。\n第一卷 第一章 开始与结束\n正文1。\n第一卷 过场\n正文2。\n第一卷 第二章 楼层守护者\n正文3。\n第二卷 黑暗战士 prologue\n正文4。\n第二卷 黑暗战士 第一章 两个冒险者\n正文5。\n"
	chs, warnings := parseDocChapters(txt, "overlord.txt")
	volumes, chapters, specials := 0, 0, 0
	for _, ch := range chs {
		switch ch.Kind {
		case "volume":
			volumes++
		case "chapter":
			chapters++
		case "special":
			specials++
		}
	}
	if volumes != 2 || chapters != 3 || specials != 3 {
		t.Fatalf("repeated volume markers mismatch volumes=%d chapters=%d specials=%d: %#v", volumes, chapters, specials, parseChaptersTitles(chs))
	}
	var ch1, ch2, ch3 docChapter
	for _, ch := range chs {
		if ch.Kind != "chapter" {
			continue
		}
		if ch.Volume == "第一卷" && ch.Number == 1 {
			ch1 = ch
		}
		if ch.Volume == "第一卷" && ch.Number == 2 {
			ch2 = ch
		}
		if ch.Volume == "第二卷 黑暗战士" && ch.Number == 1 {
			ch3 = ch
		}
	}
	if ch1.Title != "第一章 开始与结束" || !strings.Contains(ch1.Text, "正文1。") {
		t.Fatalf("volume1 chapter1 mismatch: %#v", ch1)
	}
	if ch2.Title != "第二章 楼层守护者" || !strings.Contains(ch2.Text, "正文3。") || ch2.VolumeIndex != ch1.VolumeIndex {
		t.Fatalf("volume1 chapter2 mismatch: %#v", ch2)
	}
	if ch3.Title != "第一章 两个冒险者" || !strings.Contains(ch3.Text, "正文5。") || ch3.VolumeIndex == ch1.VolumeIndex {
		t.Fatalf("volume2 chapter1 mismatch: %#v", ch3)
	}
	codes := map[string]int{}
	for _, w := range warnings {
		codes[w.Code]++
	}
	if codes["volume_number_duplicate"] != 0 {
		t.Fatalf("repeated volume markers should not be reported as duplicate volumes: %v", codes)
	}
}

func TestTxtParseNovelDirSamples(t *testing.T) {
	dir := os.Getenv("LINNAS_NOVEL_DIR")
	if dir == "" {
		t.Skip("设置 LINNAS_NOVEL_DIR 指向小说目录后运行多来源真实样本兼容性测试")
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		t.Fatalf("read novel dir: %v", err)
	}
	checked := 0
	for _, e := range entries {
		if e.IsDir() || !strings.EqualFold(filepath.Ext(e.Name()), ".txt") {
			continue
		}
		p := filepath.Join(dir, e.Name())
		text, reason, enc := readDocPlainTextInfo(p)
		if reason != "" {
			t.Fatalf("%s read failed: %s", e.Name(), reason)
		}
		chs, warnings := parseDocChapters(text, e.Name())
		chapters, volumes := 0, 0
		titleChars := 0
		for _, ch := range chs {
			if ch.Kind == "volume" {
				volumes++
			}
			if ch.Kind == "chapter" {
				chapters++
			}
			titleChars += utf8.RuneCountInString(ch.Title)
		}
		codes := map[string]int{}
		for _, w := range warnings {
			codes[w.Code]++
		}
		t.Logf("%s: encoding=%s chapters=%d volumes=%d entries=%d warnings=%v titleChars=%d", e.Name(), enc, chapters, volumes, len(chs), codes, titleChars)
		if len(chs) == 0 || titleChars == 0 {
			t.Fatalf("%s parsed no usable TOC", e.Name())
		}
		checked++
	}
	if checked == 0 {
		t.Fatalf("no txt files found in %s", dir)
	}
}

func TestDizunTxtGolden(t *testing.T) {
	path := os.Getenv("LINNAS_DIZUN_TXT")
	if path == "" {
		t.Skip("设置 LINNAS_DIZUN_TXT 指向《帝尊.txt》后运行专项测试")
	}
	text, reason, enc := readDocPlainTextInfo(path)
	if reason != "" {
		t.Fatalf("read dizun failed: %s", reason)
	}
	chs, warnings := parseDocChapters(text, filepath.Base(path))

	wantVolumes := []string{
		"第一卷 家有妖狐",
		"第二卷 吾师吾道",
		"第三卷 圣宗喋血",
		"第四卷 奉天承运",
		"第五卷 万界浩劫",
		"第六卷 诸神黄昏",
	}
	var volumes []docChapter
	chapters := map[int]docChapter{}
	for _, ch := range chs {
		if ch.Kind == "volume" || ch.Level == 1 {
			volumes = append(volumes, ch)
		}
		if ch.Kind == "chapter" && ch.Number > 0 {
			if _, exists := chapters[ch.Number]; !exists {
				chapters[ch.Number] = ch
			}
		}
	}
	if len(volumes) != len(wantVolumes) {
		t.Fatalf("dizun volumes want %d got %d: %#v", len(wantVolumes), len(volumes), parseChaptersTitles(volumes))
	}
	for i, want := range wantVolumes {
		assertChapter(t, volumes[i], want, 1, want)
		if volumes[i].Number != i+1 || volumes[i].Kind != "volume" {
			t.Fatalf("dizun volume %d metadata mismatch: %#v", i+1, volumes[i])
		}
	}

	checks := []struct {
		no     int
		title  string // 为空表示只检查序号存在
		volume string
		body   string
	}{
		{1, "第一章 家有狐妖", "第一卷 家有妖狐", "建武国，齐王府。"},
		{60, "第六十章 前往中土", "第二卷 吾师吾道", "齐王城中"},
		{256, "第二百五十六章 逼出神血", "第三卷 圣宗喋血", ""},
		{431, "第四百三十一章 算计太皇老祖", "第四卷 奉天承运", ""},
		{742, "第七百四十二章 地狱天道至宝（呼唤订阅！）", "第五卷 万界浩劫", ""},
		{1038, "", "第六卷 诸神黄昏", ""},
		{1627, "", "第六卷 诸神黄昏", ""},
	}
	for _, want := range checks {
		ch, ok := chapters[want.no]
		if !ok {
			t.Fatalf("dizun chapter %d missing", want.no)
		}
		if want.title != "" && ch.Title != want.title {
			t.Fatalf("dizun chapter %d title want %q got %q", want.no, want.title, ch.Title)
		}
		if ch.Volume != want.volume {
			t.Fatalf("dizun chapter %d volume want %q got %q", want.no, want.volume, ch.Volume)
		}
		if want.body != "" && !strings.Contains(ch.Text, want.body) {
			t.Fatalf("dizun chapter %d body missing %q", want.no, want.body)
		}
	}
	for _, ch := range chs {
		if strings.Contains(ch.Title, "第一卷终") || strings.Contains(ch.Title, "第三卷完") {
			t.Fatalf("volume end marker must not be a chapter/volume title: %#v", ch)
		}
	}

	codes := map[string]int{}
	for _, w := range warnings {
		codes[w.Code]++
	}
	kinds := map[string]int{}
	for _, ch := range chs {
		kinds[ch.Kind]++
	}
	t.Logf("帝尊解析: encoding=%s entries=%d kinds=%v volumes=%d warnings=%v totalChaptersByNo=%d", enc, len(chs), kinds, len(volumes), codes, len(chapters))
}
