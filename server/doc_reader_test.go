package main

import (
	"archive/zip"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// 文档媒体库:kind=doc 走扩展名口径(索引里 kind 仍是 other),并可叠加 ext 精确筛选。
func TestQueryMediaDocAndExtFilter(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer ix.Close()
	seedIndexFile(t, ix, "lib1", "/lib1/books/alice.epub", "alice.epub")
	seedIndexFile(t, ix, "lib1", "/lib1/books/manual.pdf", "manual.pdf")
	seedIndexFile(t, ix, "lib1", "/lib1/books/notes.md", "notes.md")
	seedIndexFile(t, ix, "lib1", "/lib1/books/clip.mp4", "clip.mp4")

	docs, err := ix.QueryMedia(MediaQuery{Kind: "doc", Limit: 50})
	if err != nil {
		t.Fatal(err)
	}
	if len(docs) != 3 {
		t.Fatalf("want 3 doc hits, got %d: %#v", len(docs), docs)
	}
	for _, h := range docs {
		if h.Name == "clip.mp4" {
			t.Fatalf("video leaked into doc results: %#v", docs)
		}
	}
	pdf, err := ix.QueryMedia(MediaQuery{Kind: "doc", Ext: "pdf", Limit: 50})
	if err != nil {
		t.Fatal(err)
	}
	if len(pdf) != 1 || pdf[0].Name != "manual.pdf" {
		t.Fatalf("ext filter mismatch: %#v", pdf)
	}
}

// EPUB:按 OPF spine 顺序拆章、去标签保留段落并取标题。
func TestExtractEPUBChapters(t *testing.T) {
	p := filepath.Join(t.TempDir(), "book.epub")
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
	add("mimetype", "application/epub+zip")
	add("META-INF/container.xml", `<?xml version="1.0"?><container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>`)
	add("OEBPS/content.opf", `<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf"><metadata><dc:title>测试书</dc:title></metadata><manifest><item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>`)
	add("OEBPS/c1.xhtml", `<html><head><title>序章</title></head><body><h1>序章</h1><p>第一段</p><p>第二段</p></body></html>`)
	add("OEBPS/c2.xhtml", `<html><head><title>第一章</title></head><body><h2>第一章 启程</h2><p>故事开始了。</p></body></html>`)
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}
	chs, err := extractEPUBChapters(p)
	if err != nil {
		t.Fatal(err)
	}
	if len(chs) != 2 {
		t.Fatalf("want 2 chapters, got %d: %#v", len(chs), chs)
	}
	if chs[0].Title != "序章" || !strings.Contains(chs[0].Text, "第一段\n第二段") {
		t.Fatalf("chapter 1 mismatch: %#v", chs[0])
	}
	if chs[1].Title != "第一章 启程" || !strings.Contains(chs[1].Text, "故事开始了。") {
		t.Fatalf("chapter 2 mismatch: %#v", chs[1])
	}
}

func TestSplitDocChaptersAndWordCount(t *testing.T) {
	ch := splitDocChapters("# 第一章\n正文一\n\n## 第二节\n正文二\n", "a.md")
	if len(ch) != 2 || ch[0].Title != "第一章" || ch[1].Title != "第二节" {
		t.Fatalf("markdown heading split mismatch: %#v", ch)
	}
	if n := docWordCount("你好 world 123"); n != 4 {
		t.Fatalf("word count want 4, got %d", n)
	}
	if got := clipDocText("abc"); got != "abc" {
		t.Fatalf("clip small text mismatch: %q", got)
	}
}

func TestPlainTextNovelChaptersAndLargeFile(t *testing.T) {
	txt := "序章\n开局一段。\n第1章 启程\n正文一。\n第二章 抵达\n正文二。\nChapter 3 Dawn\n正文三。\n"
	ch := splitDocChapters(txt, "novel.txt")
	if len(ch) != 4 {
		t.Fatalf("want 4 chapters, got %d: %#v", len(ch), ch)
	}
	if ch[0].Title != "序章" || ch[1].Title != "第1章 启程" || ch[2].Title != "第二章 抵达" || ch[3].Title != "Chapter 3 Dawn" {
		t.Fatalf("chapter titles mismatch: %#v", ch)
	}
	if !strings.Contains(ch[2].Text, "正文二。") {
		t.Fatalf("chapter 2 body missing: %#v", ch[2])
	}

	// 超过内容索引 2MB 上限的长篇小说仍可完整读取,不报 too-large。
	p := filepath.Join(t.TempDir(), "big.txt")
	chunk := "第一章 起\n这是一段很长的正文内容。\n"
	raw := strings.Repeat(chunk, 120000) // ≈ 4.5MB
	if err := os.WriteFile(p, []byte(raw), 0o644); err != nil {
		t.Fatal(err)
	}
	got, reason := readDocPlainText(p)
	if reason != "" {
		t.Fatalf("large txt should be readable, got reason %q", reason)
	}
	if len(got) < 2<<20 || len(got) != len(raw) {
		t.Fatalf("large txt truncated: got %d want %d", len(got), len(raw))
	}
}

// 卷名 / 章节名常见写法:全角空格、冒号、无空格、卷一卷二、英文、BOM 首行都要识别为标题,
// 并且标题行不再重复写进正文(阅读器已经单独渲染章节标题)。
func TestSplitDocChaptersVariants(t *testing.T) {
	txt := "\ufeff第一卷　风起\n第一章：初见\n正文一。\n第2章风起云涌\n正文二。\n" +
		"Chapter 4: Dawn\n正文三。\n卷二 归途\n第一章无空格标题\n正文四。\n上卷 终局\n尾声 后来\n正文五。\n"
	ch := splitDocChapters(txt, "book.txt")
	want := []struct {
		title string
		level int
		body  string
	}{
		{"第一卷 风起", 1, ""},
		{"第一章：初见", 2, "正文一。"},
		{"第2章风起云涌", 2, "正文二。"},
		{"Chapter 4: Dawn", 2, "正文三。"},
		{"卷二 归途", 1, ""},
		{"第一章无空格标题", 2, "正文四。"},
		{"上卷 终局", 1, ""},
		{"尾声 后来", 2, "正文五。"},
	}
	if len(ch) != len(want) {
		t.Fatalf("want %d chapters, got %d: %#v", len(want), len(ch), ch)
	}
	for i, w := range want {
		if ch[i].Title != w.title || ch[i].Level != w.level || strings.TrimSpace(ch[i].Text) != w.body {
			t.Fatalf("chapter %d mismatch: want %#v got %#v", i, w, ch[i])
		}
	}
	// 正文行以「第一章…」开头但带句号,不能被误判成标题。
	if n := len(splitDocChapters("前言一段。\n第一章写得很精彩。\n正文", "a.txt")); n != 1 {
		t.Fatalf("sentence line should not be heading: %#v", n)
	}
}

// 没有标题的超大章节自动按段切分,避免手机 / 浏览器一次渲染整本书。
func TestSplitDocChaptersBoundsOversized(t *testing.T) {
	para := strings.Repeat("这是一段很长的正文。", 200) // ≈ 2200 字
	text := "第一章 巨章\n" + strings.Repeat(para+"\n", 30)
	ch := splitDocChapters(text, "big.txt")
	if len(ch) < 2 {
		t.Fatalf("oversized chapter should be split, got %d", len(ch))
	}
	for i, c := range ch {
		body := strings.TrimSpace(c.Text)
		if n := len([]rune(body)); n > docMaxChapterRunes {
			t.Fatalf("chunk %d too big: %d runes", i, n)
		}
		if i > 0 && !strings.Contains(c.Title, "续") {
			t.Fatalf("continuation title missing marker: %q", c.Title)
		}
	}
}

// EPUB 自带 NCX 目录优先于 XHTML 的 <title>(很多书每章 title 都是书名)。
func TestExtractEPUBTOCLabels(t *testing.T) {
	p := filepath.Join(t.TempDir(), "book.epub")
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
	add("mimetype", "application/epub+zip")
	add("META-INF/container.xml", `<?xml version="1.0"?><container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>`)
	add("OEBPS/content.opf", `<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf"><metadata><dc:title>测试书</dc:title></metadata><manifest><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/><item id="c1" href="text/c1.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="text/c2.xhtml" media-type="application/xhtml+xml"/></manifest><spine toc="ncx"><itemref idref="c1"/><itemref idref="c2"/></spine></package>`)
	add("OEBPS/toc.ncx", `<?xml version="1.0"?><ncx><navMap><navPoint id="n1"><navLabel><text>第一回 启程</text></navLabel><content src="text/c1.xhtml"/></navPoint><navPoint id="n2"><navLabel><text>第二回 相逢</text></navLabel><content src="text/c2.xhtml"/></navPoint></navMap></ncx>`)
	add("OEBPS/text/c1.xhtml", `<html><head><title>测试书</title></head><body><p>第一段</p><p>第二段</p></body></html>`)
	add("OEBPS/text/c2.xhtml", `<html><head><title>测试书</title></head><body><h1>第二回 相逢</h1><p>第三段</p></body></html>`)
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}
	chs, err := extractEPUBChapters(p)
	if err != nil {
		t.Fatal(err)
	}
	if len(chs) != 2 || chs[0].Title != "第一回 启程" || chs[1].Title != "第二回 相逢" {
		t.Fatalf("epub toc labels mismatch: %#v", chs)
	}
	if strings.Contains(chs[1].Text, "第二回 相逢") {
		t.Fatalf("heading line should not be duplicated in body: %#v", chs[1].Text)
	}
}