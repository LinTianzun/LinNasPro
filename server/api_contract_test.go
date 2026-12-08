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
func TestStripSourceComments(t *testing.T) {
	src := "fun f() {\n // POST /api/pair/ticket 一次性 60s\n call(\"/api/ls\")\n /* /api/foo */ x := \"http://h/api/x\"\n s := \"\"\"/api/raw\"\"\"\n // /api/gone\n}"
	got := stripSourceComments(src)
	for _, gone := range []string{"/api/pair/ticket", "/api/foo", "/api/gone"} {
		if strings.Contains(got, gone) {
			t.Errorf("注释里的路径 %s 应被去掉,仍出现在 %q", gone, got)
		}
	}
	for _, keep := range []string{"/api/ls", "http://h/api/x", "/api/raw"} {
		if !strings.Contains(got, keep) {
			t.Errorf("字符串里的真实路径 %s 应保留,丢失于 %q", keep, got)
		}
	}
}

func TestClientAPIPathsExist(t *testing.T) {
	allowed := map[string]bool{}
	for _, rt := range apiRoutes {
		allowed[rt.Path] = true
	}
	// api.go 中为免 token / 路径参数而直接注册的接口,不在 apiRoutes 表里。
	for _, p := range []string{"/api/pair", "/api/pair/qr", "/api/pair/claim", "/api/share/{id}", "/api/share/{id}/raw"} {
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

// stripSourceComments 去掉源码注释再提取路径:注释里提到的「将来要加的接口」
// (如 Android Discovery.kt 注释里的 POST /api/pair/ticket)不该让契约测试红掉,
// 但字符串字面量必须原样保留——真实调用点就写在字符串里。支持 Kotlin/TS 的行注释、
// 块注释、双引号串(带转义)、三引号串与模板串。
func stripSourceComments(src string) string {
	var b strings.Builder
	i, n := 0, len(src)
	for i < n {
		if i+1 < n && src[i] == '/' && (src[i+1] == '/' || src[i+1] == '*') {
			i += 2
			if src[i-1] == '/' {
				for i < n && src[i] != '\n' {
					i++
				}
			} else {
				for i+1 < n && !(src[i] == '*' && src[i+1] == '/') {
					i++
				}
				if i+1 < n {
					i += 2
				} else {
					i = n
				}
			}
			b.WriteByte(' ')
			continue
		}
		if i+2 < n && src[i] == '"' && src[i+1] == '"' && src[i+2] == '"' {
			b.WriteString(src[i : i+3])
			i += 3
			for i+2 < n && !(src[i] == '"' && src[i+1] == '"' && src[i+2] == '"') {
				b.WriteByte(src[i])
				i++
			}
			if i+2 < n {
				b.WriteString(src[i : i+3])
				i += 3
			} else {
				b.WriteString(src[i:])
				i = n
			}
			continue
		}
		if src[i] == '"' || src[i] == '`' {
			quote := src[i]
			b.WriteByte(quote)
			i++
			for i < n {
				if src[i] == '\\' && i+1 < n {
					b.WriteByte(src[i])
					b.WriteByte(src[i+1])
					i += 2
					continue
				}
				b.WriteByte(src[i])
				if src[i] == quote {
					i++
					break
				}
				i++
			}
			continue
		}
		b.WriteByte(src[i])
		i++
	}
	return b.String()
}

func clientAPIPaths(src string) []string {
	src = stripSourceComments(src)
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
