package main

// space.go 纯函数单测:回复摘要、MB→字节、内联 MIME、平台推断、MIME 清洗。
// HTTP / DB 流程由 space_test.go 的端到端用例覆盖,这里只测无依赖的纯逻辑。

import (
	"strings"
	"testing"
)

func TestSpaceReplySnippet(t *testing.T) {
	if got := spaceReplySnippet(""); got != "[附件]" {
		t.Errorf("空正文应显示附件占位,实际 %q", got)
	}
	if got := spaceReplySnippet("   \t\n  "); got != "[附件]" {
		t.Errorf("纯空白正文应显示附件占位,实际 %q", got)
	}
	if got := spaceReplySnippet("你好 世界"); got != "你好 世界" {
		t.Errorf("普通正文应原样(折叠空白),实际 %q", got)
	}
	long := ""
	for i := 0; i < 200; i++ {
		long += "字"
	}
	got := spaceReplySnippet(long)
	if got == long {
		t.Fatal("超长正文应截断")
	}
	if len([]rune(got)) != 121 { // 120 字 + 省略号
		t.Fatalf("截断后长度 = %d, want 121", len([]rune(got)))
	}
	if !strings.HasSuffix(got, "…") {
		t.Fatalf("截断应以省略号结尾,实际 %q", got)
	}
}

func TestSpaceMBToBytes(t *testing.T) {
	if got := spaceMBToBytes(1); got != 1<<20 {
		t.Errorf("1MB = %d, want %d", got, 1<<20)
	}
	if got := spaceMBToBytes(0); got != 0 {
		t.Errorf("0MB = %d, want 0", got)
	}
	if got := spaceMBToBytes(-5); got != -5<<20 {
		t.Errorf("负值应原样换算,实际 %d", got)
	}
	// 超过 1TB 上限时夹紧到 1TB。
	if got := spaceMBToBytes(2 * 1024 * 1024); got != 1<<40 {
		t.Errorf("超上限应夹紧到 1TB,实际 %d", got)
	}
}

func TestIsInlineMime(t *testing.T) {
	inline := []string{"image/png", "VIDEO/mp4", " audio/ogg ", "text/plain", "application/pdf"}
	for _, m := range inline {
		if !isInlineMime(m) {
			t.Errorf("%q 应为内联预览", m)
		}
	}
	attach := []string{"application/zip", "application/octet-stream", "application/pdfx", ""}
	for _, m := range attach {
		if isInlineMime(m) {
			t.Errorf("%q 不应为内联预览", m)
		}
	}
}

func TestSpacePlatform(t *testing.T) {
	cases := []struct {
		ua   string
		want string
	}{
		{"LinNasPro/1.9 Android WebView", "Android"},
		{"Dalvik/2.1.0 (Linux; U; Android 14)", "Android"},
		{"Mozilla/5.0 (iPhone; CPU iPhone OS 17_0)", "iOS"},
		{"Mozilla/5.0 (iPad; CPU OS 17_0)", "iOS"},
		{"Mozilla/5.0 (Windows NT 10.0)", "PC"},
		{"", "PC"},
	}
	for _, tc := range cases {
		if got := spacePlatform(tc.ua); got != tc.want {
			t.Errorf("UA %q → %q, want %q", tc.ua, got, tc.want)
		}
	}
}

func TestSanitizeMime(t *testing.T) {
	if got := sanitizeMime(" image/png ", "x.bin"); got != "image/png" {
		t.Errorf("应去空白,实际 %q", got)
	}
	// CRLF 注入直接丢弃,改按扩展名推断。
	if got := sanitizeMime("image/png\r\nX-Evil: 1", "a.unknownext"); got != "application/octet-stream" {
		t.Errorf("含 CRLF 的 MIME 应丢弃,按扩展名推断,实际 %q", got)
	}
	// 超长 MIME 同样丢弃。
	long := ""
	for i := 0; i < 200; i++ {
		long += "a"
	}
	if got := sanitizeMime(long, "a.unknownext"); got != "application/octet-stream" {
		t.Errorf("超长 MIME 应丢弃,实际 %q", got)
	}
	// 没有 MIME 时按扩展名推断。
	if got := sanitizeMime("", "photo.jpg"); got != "image/jpeg" {
		t.Errorf("空 MIME 应按扩展名推断,实际 %q", got)
	}
	// 扩展名也推断不出时回落 octet-stream。
	if got := sanitizeMime("", "file.unknownext"); got != "application/octet-stream" {
		t.Errorf("未知扩展名应回落 octet-stream,实际 %q", got)
	}
}
