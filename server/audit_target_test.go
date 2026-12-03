package main

import (
	"net/http/httptest"
	"net/url"
	"testing"
)

// 操作日志「目标」列:query 优先生效(旧行为不变)。
func TestAuditTargetFromQuery(t *testing.T) {
	r := httptest.NewRequest("POST", "/api/delete?vpath=%2Flib1%2Fa.mp4", nil)
	if got := auditTarget(r); got != "/lib1/a.mp4" {
		t.Fatalf("query vpath target = %q", got)
	}
	r = httptest.NewRequest("POST", "/api/tasks/pause?id=tk1", nil)
	if got := auditTarget(r); got != "tk1" {
		t.Fatalf("query id target = %q", got)
	}
}

// 参数在 body 里的写操作:客户端把目标放在 X-Audit-Target 头(百分号编码),
// 服务端要能解出中文路径,否则「目标」列永远是空的。
func TestAuditTargetFromHeader(t *testing.T) {
	r := httptest.NewRequest("POST", "/api/delete", nil)
	r.Header.Set("X-Audit-Target", url.QueryEscape("/lib1/家庭影音/2024年春节.mp4"))
	if got := auditTarget(r); got != "/lib1/家庭影音/2024年春节.mp4" {
		t.Fatalf("header target = %q", got)
	}
	// 未编码也能读
	r = httptest.NewRequest("POST", "/api/rename", nil)
	r.Header.Set("X-Audit-Target", "/lib1/a.txt → /lib1/b.txt")
	if got := auditTarget(r); got != "/lib1/a.txt → /lib1/b.txt" {
		t.Fatalf("plain header target = %q", got)
	}
	// 超长截断
	r = httptest.NewRequest("POST", "/api/delete", nil)
	long := make([]byte, auditTargetMax+32)
	for i := range long {
		long[i] = 'a'
	}
	r.Header.Set("X-Audit-Target", string(long))
	if got := auditTarget(r); len(got) != auditTargetMax {
		t.Fatalf("truncated target len = %d", len(got))
	}
}

// 既没有 query 目标也没有头时,退回整条 query,并抹掉 token 等凭据。
func TestAuditTargetFallsBackToQuery(t *testing.T) {
	r := httptest.NewRequest("DELETE", "/api/favorites?vpath=%2Flib1%2Fb.mp4&token=secret-token", nil)
	// vpath 优先,不会把 token 带出来
	if got := auditTarget(r); got != "/lib1/b.mp4" {
		t.Fatalf("vpath target = %q", got)
	}
	r = httptest.NewRequest("POST", "/api/x?a=1&token=secret-token", nil)
	if got := auditTarget(r); got != "a=1" {
		t.Fatalf("raw query fallback = %q", got)
	}
}
