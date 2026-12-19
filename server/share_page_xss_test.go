package main

import (
	"net/http"
	"net/http/httptest"
	"regexp"
	"strings"
	"testing"
)

func sharePageRecorder(t *testing.T) *httptest.ResponseRecorder {
	t.Helper()
	req := httptest.NewRequest(http.MethodGet, "/s/abc123", nil)
	req.SetPathValue("id", "abc123")
	rec := httptest.NewRecorder()
	(&Server{}).handleSharePage(rec, req)
	return rec
}

// TestSharePageCSPNonce P1-1：分享页 HTML 下发 CSP（default-src 'none'），
// 内联脚本只能用当次响应的一次性 nonce 放行。
func TestSharePageCSPNonce(t *testing.T) {
	rec := sharePageRecorder(t)
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, want 200", rec.Code)
	}
	csp := rec.Header().Get("Content-Security-Policy")
	if !strings.Contains(csp, "default-src 'none'") {
		t.Errorf("CSP = %q, want default-src 'none'", csp)
	}
	re := regexp.MustCompile(`script-src 'nonce-([0-9a-f]+)'`)
	m := re.FindStringSubmatch(csp)
	if m == nil {
		t.Fatalf("CSP 缺 script-src 'nonce-…': %q", csp)
	}
	if !strings.Contains(rec.Body.String(), `<script nonce="`+m[1]+`">`) {
		t.Errorf("HTML 的 <script> 未带 CSP nonce %q", m[1])
	}
	if strings.Contains(rec.Body.String(), "__NONCE__") {
		t.Error("HTML 里还残留未替换的 __NONCE__ 占位符")
	}
	// 每次响应的 nonce 必须不同（不可预测、不可复用）。
	rec2 := sharePageRecorder(t)
	m2 := re.FindStringSubmatch(rec2.Header().Get("Content-Security-Policy"))
	if m2 == nil || m2[1] == m[1] {
		t.Errorf("两次响应的 nonce 相同：%q", m[1])
	}
}

// TestSharePageEscapesSingleQuote P1-1：esc() 必须转义单引号；目录链接不能再把
// 路径拼进 inline onclick 的 JS 字符串字面量（up 原样拼入即可注入），改走 data-open 事件委托。
func TestSharePageEscapesSingleQuote(t *testing.T) {
	if !strings.Contains(sharePageHTML, `/[&<>"']/g`) {
		t.Error("esc() 的正则字符类里没有单引号")
	}
	if !strings.Contains(sharePageHTML, `"&#39;"`) {
		t.Error(`esc() 的映射表里没有 "'" -> &#39;`)
	}
	if strings.Contains(sharePageHTML, `onclick="load(`) {
		t.Error("分享页仍在 onclick 属性里拼 load(…) 的 JS 字符串字面量")
	}
	if !strings.Contains(sharePageHTML, `data-open="`) {
		t.Error("目录项 / 上一级 未改走 data-open 事件委托")
	}
	if !strings.Contains(sharePageHTML, `esc(up)`) {
		t.Error("上一级路径 up 未过 esc()")
	}
	if !strings.Contains(sharePageHTML, `app.querySelectorAll("[data-open]")`) {
		t.Error("缺少 data-open 的点击事件委托绑定")
	}
	// data-p(文件项下载委托)必须与 data-open 同存,保证目录分享里点文件仍走 dl()。
	if !strings.Contains(sharePageHTML, `data-p="`) {
		t.Error("文件项未带 data-p 属性(目录分享下载委托缺失)")
	}
	if !strings.Contains(sharePageHTML, `app.querySelectorAll("[data-p]")`) {
		t.Error("缺少 data-p 的点击事件委托绑定")
	}
	if !strings.Contains(sharePageHTML, `__NONCE__`) {
		t.Error("内联脚本缺 __NONCE__ 占位符(nonce 注入机制被破坏)")
	}
	if !strings.Contains(sharePageHTML, `__ID__`) {
		t.Error("缺少 __ID__ 占位符")
	}
}

// TestSharePageMatchesNewUILanguage 校验分享落地页采用新 UI 设计语言(卡片式),
// 色板按 data-theme 与 web/ 端 tokens.css 同源(10 套主题 + 跟随系统兜底),
// 圆角/间距/字体系统与 web/ 端一致。
func TestSharePageMatchesNewUILanguage(t *testing.T) {
	// 必须声明 color-scheme:light(默认云白浅色主题)。
	if !strings.Contains(sharePageHTML, `color-scheme:light`) {
		t.Error("分享页未声明 color-scheme:light")
	}
	// 主题 5:云白(浅色,默认)底色 + 白色卡片 + 主题主色。
	if !strings.Contains(sharePageHTML, `--ink:#F4F6FA`) {
		t.Error("未采用云白主题页面底色 --ink:#F4F6FA")
	}
	if !strings.Contains(sharePageHTML, `--surface:#FFFFFF`) {
		t.Error("未采用白色卡片表面 --surface:#FFFFFF")
	}
	if !strings.Contains(sharePageHTML, `--primary:#285BC8`) {
		t.Error("未采用云白主题主色 --primary:#285BC8")
	}
	// 卡片式层次:圆角 + 轻阴影。
	if !strings.Contains(sharePageHTML, `--card-shadow:0 1px 3px rgba(0,0,0,.05)`) {
		t.Error("卡片缺少新 UI 的轻浮起阴影")
	}
	if !strings.Contains(sharePageHTML, `--radius-lg:16px`) {
		t.Error("缺少新 UI 的大圆角 token")
	}
	// 必须支持全部 10 套主题的 data-theme 块 + 跟随系统兜底(读 localStorage linnas_theme)。
	for _, theme := range []string{"blue", "green", "amber", "rose", "teal", "celadon", "cloud", "sand", "lilac", "blush"} {
		if !strings.Contains(sharePageHTML, `[data-theme='`+theme+`']`) {
			t.Errorf("分享页缺少 data-theme='%s' 的主题色板块", theme)
		}
	}
	if !strings.Contains(sharePageHTML, `localStorage.getItem('linnas_theme')`) {
		t.Error("分享页未读取 localStorage 的 linnas_theme(无法跟随当前主题)")
	}
	if !strings.Contains(sharePageHTML, `document.documentElement.dataset.theme`) {
		t.Error("分享页未写 data-theme 到 documentElement")
	}
}
