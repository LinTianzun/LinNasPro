package main

import (
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"testing"
)

// TestClientAPIPathsExist 是三端契约的轻量护栏:扫描 Web 与 Android 源码中出现的
// /api/... 路径字面量,逐一核对是否存在于服务端路由(或 api.go 中直接注册的路径)。
// 它不校验字段结构(字段级契约仍需 OpenAPI 之类的方案),但能在客户端调用到
// 不存在 / 已改名接口时让 `go test ./...` 直接失败,避免三端各自漂移。
func TestClientAPIPathsExist(t *testing.T) {
	allowed := map[string]bool{}
	for _, rt := range apiRoutes {
		allowed[rt.Path] = true
	}
	// api.go 中为免 token / 路径参数而直接注册的接口,不在 apiRoutes 表里。
	for _, p := range []string{"/api/pair", "/api/pair/qr", "/api/share/{id}", "/api/share/{id}/raw"} {
		allowed[p] = true
	}

	roots := []struct {
		dir  string
		exts map[string]bool
	}{
		{filepath.Join("..", "web", "src"), map[string]bool{".ts": true, ".vue": true}},
		{filepath.Join("..", "android", "app", "src", "main", "java"), map[string]bool{".kt": true, ".java": true}},
	}

	missing := map[string]bool{}
	for _, root := range roots {
		if _, err := os.Stat(root.dir); err != nil {
			t.Logf("跳过不存在的源码目录 %s: %v", root.dir, err)
			continue
		}
		err := filepath.WalkDir(root.dir, func(path string, d os.DirEntry, err error) error {
			if err != nil {
				return err
			}
			if d.IsDir() {
				switch d.Name() {
				case "node_modules", "dist", "build":
					return filepath.SkipDir
				}
				return nil
			}
			if !root.exts[strings.ToLower(filepath.Ext(path))] || strings.HasSuffix(path, ".test.ts") {
				return nil
			}
			data, err := os.ReadFile(path)
			if err != nil {
				return err
			}
			for _, hit := range clientAPIPaths(string(data)) {
				if !allowed[hit] {
					missing[filepath.ToSlash(path)+" -> "+hit] = true
				}
			}
			return nil
		})
		if err != nil {
			t.Fatalf("扫描 %s 失败: %v", root.dir, err)
		}
	}

	for key := range missing {
		t.Errorf("客户端调用了服务端不存在的接口: %s", key)
	}
}

var (
	// 先把相邻字符串字面量的拼接还原(如 Android 的 "/api/" + "sett" + "ings"),
	// 再提取 /api/... 路径;字符集外(如 ?、引号、模板表达式)即视为路径结束。
	concatLiterals = regexp.MustCompile(`"\s*\+\s*"`)
	apiPathToken   = regexp.MustCompile(`/api/[A-Za-z0-9_\-/.]*`)
)

func clientAPIPaths(src string) []string {
	src = concatLiterals.ReplaceAllString(src, "")
	seen := map[string]bool{}
	var out []string
	for _, loc := range apiPathToken.FindAllStringIndex(src, -1) {
		start, end := loc[0], loc[1]
		// 跳过前端模块导入路径(如 "@/api/modules/admin" / "./api/x"),
		// 它们不是 HTTP 请求路径。
		if start > 0 {
			switch src[start-1] {
			case '@', '.', '/':
				continue
			}
		}
		tok := strings.TrimRight(src[start:end], ".,;:")
		if tok == "" || tok == "/api/" || seen[tok] {
			continue
		}
		seen[tok] = true
		out = append(out, tok)
	}
	return out
}
