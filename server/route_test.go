package main

import (
	"net/http"
	"strings"
	"testing"
)

// 路由表的 Method+Path 不得重复,且每条都必须绑定 handler。
func TestAPIRoutesUnique(t *testing.T) {
	seen := map[string]bool{}
	for _, rt := range apiRoutes {
		key := rt.Method + " " + rt.Path
		if seen[key] {
			t.Fatalf("路由重复: %s", key)
		}
		seen[key] = true
		if rt.Handler == nil {
			t.Fatalf("路由 %s 未绑定 handler", key)
		}
	}
}

// 路由声明的访问级别必须与 authorize 使用的非管理员白名单一致,
// 防止「路由表里写成 user,实际鉴权却只允许 admin」这类漂移。
func TestAPIRoutesAccessMatchesAuthorizeLists(t *testing.T) {
	for _, rt := range apiRoutes {
		key := rt.Method + " " + rt.Path
		listed := nonAdminListed(rt.Method, rt.Path)
		switch rt.Access {
		case accessUser:
			if !listed {
				t.Errorf("accessUser 路由 %s 未登记到 nonAdminRead*/nonAdminWrite*", key)
			}
		case accessAdmin:
			if listed {
				t.Errorf("accessAdmin 路由 %s 不应出现在非管理员白名单", key)
			}
		case accessPublic:
			if !publicPaths[rt.Path] {
				t.Errorf("accessPublic 路由 %s 未登记到 publicPaths", key)
			}
		}
	}
}

// accessPublic 白名单里的路径必须都是真实存在的路由(避免白名单残留)。
func TestPublicPathsAllRegistered(t *testing.T) {
	for p := range publicPaths {
		found := false
		for _, rt := range apiRoutes {
			if rt.Path == p && rt.Access == accessPublic {
				found = true
				break
			}
		}
		if !found {
			t.Errorf("publicPaths 中的 %s 没有对应的 accessPublic 路由", p)
		}
	}
}

// 路由总数下限,防止路由表被意外清空。
func TestAPIRouteCountSane(t *testing.T) {
	if len(apiRoutes) <= 30 {
		t.Fatalf("apiRoutes 只有 %d 条,疑似被意外清空", len(apiRoutes))
	}
}

// nonAdminListed 复刻 authorize 中 nonAdminAllowed 的名单匹配方式。
func nonAdminListed(method, p string) bool {
	switch method {
	case http.MethodGet, http.MethodHead:
		if nonAdminReadPaths[p] {
			return true
		}
		for _, prefix := range nonAdminReadPrefixes {
			if strings.HasPrefix(p, prefix) {
				return true
			}
		}
	case http.MethodPost, http.MethodPut, http.MethodPatch, http.MethodDelete:
		if nonAdminWritePaths[p] {
			return true
		}
		for _, prefix := range nonAdminWritePrefixes {
			if strings.HasPrefix(p, prefix) {
				return true
			}
		}
	}
	return false
}
