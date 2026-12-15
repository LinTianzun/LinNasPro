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
}
