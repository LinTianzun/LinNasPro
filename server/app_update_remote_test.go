package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"
)

const testAPKHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
const testExeHash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

type updateTestEnv struct {
	dir       string
	mock      *httptest.Server
	meta      atomic.Int32
	assets    atomic.Int32
	forbidden atomic.Bool
	// rejectAuthed 模拟「Token 只有 Issues 权限、公开仓库可匿名读取」的场景。
	rejectAuthed atomic.Bool
}

func setupUpdateTestEnv(t *testing.T) *updateTestEnv {
	t.Helper()
	env := &updateTestEnv{dir: t.TempDir()}
	mux := http.NewServeMux()
	mux.HandleFunc("/repos/test/repo/releases/latest", func(w http.ResponseWriter, r *http.Request) {
		env.meta.Add(1)
		if env.forbidden.Load() || (env.rejectAuthed.Load() && r.Header.Get("Authorization") != "") {
			w.WriteHeader(http.StatusForbidden)
			return
		}
		writeJSON(w, 200, env.releasePayload())
	})
	mux.HandleFunc("/repos/test/repo/releases", func(w http.ResponseWriter, r *http.Request) {
		env.meta.Add(1)
		stable := env.releasePayload()
		beta := env.releasePayload()
		beta["tag_name"] = "v9.9.10"
		beta["prerelease"] = true
		beta["name"] = "LinNasPro v9.9.10 beta"
		beta["assets"] = []map[string]any{
			{"id": 14, "name": "linNasPro-server-9.9.10-windows-amd64.exe", "size": 18, "url": env.mock.URL + "/assets/linNasPro-server-9.9.10-windows-amd64.exe"},
		}
		writeJSON(w, 200, []map[string]any{
			beta,
			stable,
			{"tag_name": "v9.9.11", "draft": true, "assets": []any{}},
		})
	})
	mux.HandleFunc("/assets/", func(w http.ResponseWriter, r *http.Request) {
		env.assets.Add(1)
		if env.rejectAuthed.Load() && r.Header.Get("Authorization") != "" {
			w.WriteHeader(http.StatusForbidden)
			return
		}
		name := strings.TrimPrefix(r.URL.Path, "/assets/")
		switch name {
		case "android-version.json":
			_, _ = w.Write([]byte(`{"versionName":"9.9.9","versionCode":999,"file":"linNasPro-9.9.9-release.apk","sha256":"` + testAPKHash + `","notes":"GitHub APK 更新说明","history":[{"version":"9.9.9","notes":["要点一","要点二"]}]}`))
		case "linNasPro-9.9.9-release.apk":
			_, _ = w.Write([]byte("PK-fake-apk-bytes"))
		case "linNasPro-9.9.9-release.apk.sha256":
			_, _ = w.Write([]byte(testAPKHash + "  linNasPro-9.9.9-release.apk\n"))
		case "linNasPro-server-9.9.9-windows-amd64.exe":
			body := "MZ-fake-exe-bytes"
			if rng := strings.TrimSpace(r.Header.Get("Range")); strings.HasPrefix(rng, "bytes=") {
				start := 0
				for _, c := range strings.TrimSuffix(strings.TrimPrefix(rng, "bytes="), "-") {
					if c < '0' || c > '9' {
						break
					}
					start = start*10 + int(c-'0')
				}
				if start >= 0 && start < len(body) {
					w.Header().Set("Content-Range", "bytes "+strconv.Itoa(start)+"-"+strconv.Itoa(len(body)-1)+"/"+strconv.Itoa(len(body)))
					w.WriteHeader(http.StatusPartialContent)
					_, _ = w.Write([]byte(body[start:]))
					return
				}
			}
			_, _ = w.Write([]byte(body))
		case "linNasPro-server-9.9.10-windows-amd64.exe":
			_, _ = w.Write([]byte("MZ-beta-exe-bytes"))
		case "linNasPro-server-9.9.9-windows-amd64.exe.sha256":
			_, _ = w.Write([]byte(testExeHash + "  linNasPro-server-9.9.9-windows-amd64.exe\n"))
		default:
			http.NotFound(w, r)
		}
	})
	env.mock = httptest.NewServer(mux)
	t.Cleanup(env.mock.Close)
	t.Setenv("LINNAS_RELEASE_DIR", env.dir)
	t.Setenv("LINNAS_UPDATE_API_BASE", env.mock.URL)
	t.Setenv("LINNAS_UPDATE_REPO", "test/repo")
	t.Setenv("LINNAS_UPDATE_TOKEN", "test-update-token")
	resetUpdateCacheForTest()
	t.Cleanup(resetUpdateCacheForTest)
	return env
}

func (e *updateTestEnv) releasePayload() map[string]any {
	base := e.mock.URL + "/assets/"
	assets := []map[string]any{
		{"id": 1, "name": "android-version.json", "size": 200, "url": base + "android-version.json"},
		{"id": 2, "name": "linNasPro-9.9.9-release.apk", "size": 17, "url": base + "linNasPro-9.9.9-release.apk"},
		{"id": 3, "name": "linNasPro-9.9.9-release.apk.sha256", "size": 80, "url": base + "linNasPro-9.9.9-release.apk.sha256"},
		{"id": 4, "name": "linNasPro-server-9.9.9-windows-amd64.exe", "size": 18, "url": base + "linNasPro-server-9.9.9-windows-amd64.exe"},
		{"id": 5, "name": "linNasPro-server-9.9.9-windows-amd64.exe.sha256", "size": 80, "url": base + "linNasPro-server-9.9.9-windows-amd64.exe.sha256"},
	}
	return map[string]any{
		"tag_name":     "v9.9.9",
		"name":         "LinNasPro v9.9.9",
		"body":         "### 更新内容\n- GitHub Release 要点",
		"html_url":     "https://github.com/test/repo/releases/tag/v9.9.9",
		"published_at": "2026-12-24T08:00:00Z",
		"assets":       assets,
	}
}

func getJSON(t *testing.T, handler http.HandlerFunc, target string) (int, map[string]any) {
	t.Helper()
	req := httptest.NewRequest(http.MethodGet, target, nil)
	rec := httptest.NewRecorder()
	handler(rec, req)
	var body map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &body)
	return rec.Code, body
}

func TestServerServerUpdatePrefersLocalOverGitHub(t *testing.T) {
	env := setupUpdateTestEnv(t)
	exe := "linNasPro-server-9.9.9-windows-amd64.exe"
	if err := os.WriteFile(filepath.Join(env.dir, exe), []byte("MZ-local"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(env.dir, exe+".sha256"), []byte(testExeHash+"  "+exe+"\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	s := &Server{}
	code, body := getJSON(t, s.handleAppServerVersion, "/api/app/server-version")
	if code != 200 {
		t.Fatalf("status=%d body=%v", code, body)
	}
	if body["source"] != "local" || body["hasUpdate"] != true || body["latestVersion"] != "9.9.9" {
		t.Fatalf("应优先返回本地包: %v", body)
	}
	if body["sha256"] != testExeHash {
		t.Fatalf("本地 sha256 未读取: %v", body["sha256"])
	}
	if !strings.Contains(body["downloadUrl"].(string), "/api/app/server?file=") {
		t.Fatalf("下载地址应指向本地: %v", body["downloadUrl"])
	}
	if env.meta.Load() != 0 {
		t.Fatalf("本地有更新时不应访问 GitHub，meta hits=%d", env.meta.Load())
	}

	// 下载本地 exe
	req := httptest.NewRequest(http.MethodGet, "/api/app/server?file="+exe, nil)
	rec := httptest.NewRecorder()
	s.handleAppServer(rec, req)
	if rec.Code != 200 || rec.Body.String() != "MZ-local" {
		t.Fatalf("本地 exe 下载失败: code=%d body=%q", rec.Code, rec.Body.String())
	}
}

func TestServerServerUpdateFallsBackToGitHub(t *testing.T) {
	env := setupUpdateTestEnv(t)
	s := &Server{}
	code, body := getJSON(t, s.handleAppServerVersion, "/api/app/server-version")
	if code != 200 {
		t.Fatalf("status=%d body=%v", code, body)
	}
	if body["source"] != "github" || body["hasUpdate"] != true || body["latestVersion"] != "9.9.9" {
		t.Fatalf("应回退 GitHub Release: %v", body)
	}
	if body["sha256"] != testExeHash {
		t.Fatalf("GitHub sha256 资产未读取: %v", body["sha256"])
	}
	if !strings.Contains(body["downloadUrl"].(string), "source=github") {
		t.Fatalf("下载地址应走 GitHub 代理: %v", body["downloadUrl"])
	}
	if env.meta.Load() != 1 {
		t.Fatalf("应查询一次 GitHub Release，hits=%d", env.meta.Load())
	}

	req := httptest.NewRequest(http.MethodGet, "/api/app/server?source=github&name=linNasPro-server-9.9.9-windows-amd64.exe", nil)
	rec := httptest.NewRecorder()
	s.handleAppServer(rec, req)
	if rec.Code != 200 || rec.Body.String() != "MZ-fake-exe-bytes" {
		t.Fatalf("GitHub 代理下载失败: code=%d body=%q", rec.Code, rec.Body.String())
	}
	if env.assets.Load() == 0 {
		t.Fatal("应实际请求 GitHub 资产")
	}
}

func TestServerAndroidVersionLocalAndGitHubFallback(t *testing.T) {
	env := setupUpdateTestEnv(t)
	s := &Server{}

	// 无本地包 → GitHub 回退（读取 android-version.json，保留 versionCode/history/sha256）。
	code, body := getJSON(t, s.handleAppVersion, "/api/app/version")
	if code != 200 {
		t.Fatalf("status=%d body=%v", code, body)
	}
	if body["source"] != "github" || body["versionName"] != "9.9.9" || body["versionCode"].(float64) != 999 {
		t.Fatalf("GitHub Android 回退错误: %v", body)
	}
	if body["sha256"] != testAPKHash || !strings.Contains(body["url"].(string), "source=github") {
		t.Fatalf("GitHub APK 资产信息错误: %v", body)
	}
	req := httptest.NewRequest(http.MethodGet, "/api/app/apk?source=github&name=linNasPro-9.9.9-release.apk", nil)
	rec := httptest.NewRecorder()
	s.handleAppApk(rec, req)
	if rec.Code != 200 || rec.Body.String() != "PK-fake-apk-bytes" {
		t.Fatalf("GitHub APK 代理下载失败: code=%d body=%q", rec.Code, rec.Body.String())
	}

	// 放入本地 APK + 清单 → 本地优先，不再访问 GitHub。
	env.meta.Store(0)
	resetUpdateCacheForTest()
	if err := os.WriteFile(filepath.Join(env.dir, "linNasPro-8.8.8-release.apk"), []byte("local-apk"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(env.dir, "android-version.json"), []byte(`{"versionName":"8.8.8","versionCode":888,"file":"linNasPro-8.8.8-release.apk","notes":"本地 APK"}`), 0o644); err != nil {
		t.Fatal(err)
	}
	code, body = getJSON(t, s.handleAppVersion, "/api/app/version")
	if code != 200 || body["source"] != "local" || body["versionName"] != "8.8.8" {
		t.Fatalf("本地 Android 清单应优先: code=%d body=%v", code, body)
	}
	if env.meta.Load() != 0 {
		t.Fatalf("本地有 APK 时不应访问 GitHub，hits=%d", env.meta.Load())
	}
	if !strings.Contains(body["url"].(string), "file=linNasPro-8.8.8-release.apk") {
		t.Fatalf("本地下载地址错误: %v", body["url"])
	}
}

func TestServerUpdateRetriesAnonymousForPublicRepo(t *testing.T) {
	env := setupUpdateTestEnv(t)
	env.rejectAuthed.Store(true)
	s := &Server{}

	code, body := getJSON(t, s.handleAppServerVersion, "/api/app/server-version?refresh=1")
	if code != 200 || body["source"] != "github" || body["hasUpdate"] != true || body["sha256"] != testExeHash {
		t.Fatalf("带无权 Token 时应匿名重试并成功: code=%d body=%v", code, body)
	}
	req := httptest.NewRequest(http.MethodGet, "/api/app/server?source=github&name=linNasPro-server-9.9.9-windows-amd64.exe", nil)
	rec := httptest.NewRecorder()
	s.handleAppServer(rec, req)
	if rec.Code != 200 || rec.Body.String() != "MZ-fake-exe-bytes" {
		t.Fatalf("资产下载也应匿名重试成功: code=%d body=%q", rec.Code, rec.Body.String())
	}
	if env.meta.Load() < 2 {
		t.Fatalf("首次应带 Token 请求并被拒后匿名重试，meta hits=%d", env.meta.Load())
	}
}

func TestServerUpdateDegradesWhenGitHubUnavailable(t *testing.T) {
	env := setupUpdateTestEnv(t)
	env.forbidden.Store(true)
	s := &Server{}
	code, body := getJSON(t, s.handleAppServerVersion, "/api/app/server-version")
	if code != 200 || body["hasUpdate"] != false || body["source"] != "none" {
		t.Fatalf("GitHub 失败时应优雅降级: code=%d body=%v", code, body)
	}
	if msg, _ := body["message"].(string); !strings.Contains(msg, "GitHub 拒绝访问") {
		t.Fatalf("应给出可操作的 GitHub 权限提示: %v", body["message"])
	}
	code, _ = getJSON(t, s.handleAppVersion, "/api/app/version")
	if code != 404 {
		t.Fatalf("两侧都无包时应返回 404，got %d", code)
	}
}

func TestServerUpdateNameParsingAndValidation(t *testing.T) {
	if got := serverAssetVersion("linNasPro-server-2.0.73-windows-amd64.exe"); got != "2.0.73" {
		t.Fatalf("serverAssetVersion=%q", got)
	}
	if got := serverAssetVersion("linNasPro-server-2.0.73-windows-amd64.exe.sha256"); got != "" {
		t.Fatalf("sha 文件不应被当成 exe: %q", got)
	}
	if got := serverAssetVersion("other-2.0.73-windows-amd64.exe"); got != "" {
		t.Fatalf("其他前缀不应识别: %q", got)
	}
	for _, bad := range []string{"", "../a.exe", "sub/a.exe", "..\\a.exe", " a.exe", "a..exe"} {
		if safeReleaseFileName(bad) {
			t.Errorf("safeReleaseFileName(%q) 应为 false", bad)
		}
	}
	rel := &ghRelease{TagName: "v2.0.73", Assets: []ghAsset{{Name: "linNasPro-2.4.150-release.apk"}, {Name: "linNasPro-2.4.154-release.apk"}, {Name: "linNasPro-2.4.154-debug.apk"}}}
	apk := bestReleaseAPK(rel, "")
	if apk == nil || apk.Name != "linNasPro-2.4.154-release.apk" {
		t.Fatalf("应选版本最高且优先 release 的 APK: %#v", apk)
	}
	if got := releaseTagVersion(&ghRelease{TagName: "v2.0.73"}); got != "2.0.73" {
		t.Fatalf("releaseTagVersion=%q", got)
	}
}
