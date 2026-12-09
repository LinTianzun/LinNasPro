package main

import (
	"net/http"
	"net/url"
	"strconv"
	"strings"
)

// 聚合列表的可选分页:limit 缺省时不分页,老客户端与旧 e2e mock 的响应形状完全不变。
// 上限与 /api/media、/api/files/by-kind 的 500 对齐,避免一次请求把列表撑爆。
const pageMaxSize = 500

type pageSpec struct {
	offset int
	limit  int
	paged  bool
}

func parsePageSpec(q url.Values) pageSpec {
	raw := strings.TrimSpace(q.Get("limit"))
	if raw == "" {
		return pageSpec{} // 不传 limit = 全量,兼容旧调用
	}
	n, err := strconv.Atoi(raw)
	if err != nil || n <= 0 {
		return pageSpec{}
	}
	if n > pageMaxSize {
		n = pageMaxSize
	}
	p := pageSpec{limit: n, paged: true}
	if off, err := strconv.Atoi(q.Get("offset")); err == nil && off > 0 {
		p.offset = off
	}
	return p
}

// bounds 返回 [from,to) 切片区间;n 是过滤/排序后的总数。
func (p pageSpec) bounds(n int) (int, int) {
	if !p.paged || p.offset >= n {
		return 0, n
	}
	end := p.offset + p.limit
	if end > n {
		end = n
	}
	return p.offset, end
}

// writePageJSON 只在显式分页或显式筛选时附带元信息,避免改变老响应的字段集合。
func writePageJSON(w http.ResponseWriter, items any, total int, p pageSpec, filtered ...bool) {
	resp := map[string]any{"items": items}
	meta := p.paged
	if len(filtered) > 0 && filtered[0] {
		meta = true
	}
	if meta {
		resp["total"] = total
		resp["offset"] = p.offset
		resp["limit"] = p.limit
	}
	writeJSON(w, http.StatusOK, resp)
}
