package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"sort"
	"strings"
)

// ============================================================
//  Android 客户端在线更新(v1.8.0):
//    GET /api/app/version?token=...  → {versionName,versionCode,url,notes}
//    GET /api/app/apk?file=xxx.apk   → 下载 APK 文件
//  版本信息来源:release/android-version.json;缺失时回退为扫描
//  release 目录下的 linNasPro-*.apk 文件名(versionCode 记为 0,由客户端按名称比较)。
// ============================================================

// releaseDir 依次尝试 LINNAS_RELEASE_DIR、可执行文件同级 release、可执行文件所在目录、
// 当前目录 release 与上级目录 release,返回第一个含版本清单/APK 的目录;都不存在返回空串。
//
// 注意:发布时 exe 常常就放在 release/ 里,此时「exe 同级 release」会指向
// release/release 而不存在,必须把 exe 所在目录本身也当作候选,否则
// /api/app/version 返回 404,App 内检查更新永远失败。
func releaseDir() string {
	if d := strings.TrimSpace(os.Getenv("LINNAS_RELEASE_DIR")); d != "" {
		if st, err := os.Stat(d); err == nil && st.IsDir() {
			return d
		}
	}
	var candidates []string
	if exe, err := os.Executable(); err == nil {
		dir := filepath.Dir(exe)
		candidates = append(candidates, filepath.Join(dir, "release"), dir)
	}
	if wd, err := os.Getwd(); err == nil {
		candidates = append(candidates,
			filepath.Join(wd, "release"),
			filepath.Join(wd, "..", "release"),
		)
	}
	return pickReleaseDir(candidates)
}

// pickReleaseDir 返回候选里第一个确实含更新产物的目录。
func pickReleaseDir(candidates []string) string {
	for _, c := range candidates {
		if st, err := os.Stat(c); err == nil && st.IsDir() && hasAppArtifacts(c) {
			return c
		}
	}
	return ""
}

func hasAppArtifacts(dir string) bool {
	if _, err := os.Stat(filepath.Join(dir, "android-version.json")); err == nil {
		return true
	}
	return findAPK(dir) != ""
}

type appVersionInfo struct {
	VersionName string `json:"versionName"`
	VersionCode int64  `json:"versionCode"`
	File        string `json:"file"`
	// Sha256 是 APK 的 SHA-256(小写十六进制),由 release.ps1 写入;客户端下载后逐字节比对,
	// 缺失时客户端按「无法校验」处理以兼容旧清单。
	Sha256      string `json:"sha256,omitempty"`
	Notes       string `json:"notes"`
	// 历史版本更新日志(可选):[{version,notes:[...]}],由 release.ps1 从 CHANGELOG.md 生成。
	History     []AppVersionHistory `json:"history,omitempty"`
}

// AppVersionHistory 是一个历史版本的更新要点。
// notes 由 release.ps1 从 CHANGELOG.md 生成;PowerShell 5.1 的 ConvertTo-Json 会把
// 单元素数组压平成字符串,所以这里两种形态都要能解析(见 AppVersionHistory.UnmarshalJSON)。
type AppVersionHistory struct {
	Version string   `json:"version"`
	Notes   []string `json:"notes"`
}

// UnmarshalJSON 容忍 notes 为字符串或字符串数组两种形态。
func (h *AppVersionHistory) UnmarshalJSON(raw []byte) error {
	var shadow struct {
		Version string          `json:"version"`
		Notes   json.RawMessage `json:"notes"`
	}
	if err := json.Unmarshal(raw, &shadow); err != nil {
		return err
	}
	h.Version = shadow.Version
	h.Notes = nil
	var list []string
	if err := json.Unmarshal(shadow.Notes, &list); err == nil {
		h.Notes = list
		return nil
	}
	var one string
	if err := json.Unmarshal(shadow.Notes, &one); err == nil {
		if strings.TrimSpace(one) != "" {
			h.Notes = []string{one}
		}
		return nil
	}
	return fmt.Errorf("history notes: expect string or array")
}

// readAppVersion 读取 release/android-version.json,失败时回退为扫描 APK 文件名。
func readAppVersion(dir string) (appVersionInfo, bool) {
	if dir == "" {
		return appVersionInfo{}, false
	}
	if raw, err := os.ReadFile(filepath.Join(dir, "android-version.json")); err == nil {
		var v appVersionInfo
		if json.Unmarshal(raw, &v) == nil && strings.TrimSpace(v.VersionName) != "" {
			if v.File != "" {
				if _, serr := os.Stat(filepath.Join(dir, v.File)); serr != nil {
					v.File = ""
				}
			}
			if v.File == "" {
				v.File = findAPK(dir)
			}
			return v, true
		}
	}
	// 回退:扫描 linNasPro-<版本>-*.apk,取版本号最大者。
	name := findAPK(dir)
	if name == "" {
		return appVersionInfo{}, false
	}
	ver := versionFromAPKName(name)
	return appVersionInfo{VersionName: ver, VersionCode: 0, File: name}, true
}

// findAPK 返回目录内版本号最大的 linNasPro-*.apk(按文件名版本段排序)。
// 兼容接受品牌改名前的 linnas- 前缀旧产物,便于过渡期 release 目录共存新旧 APK。
func findAPK(dir string) string {
	ents, err := os.ReadDir(dir)
	if err != nil {
		return ""
	}
	var names []string
	for _, e := range ents {
		n := e.Name()
		low := strings.ToLower(n)
		if !e.IsDir() && strings.HasSuffix(low, ".apk") &&
			(strings.HasPrefix(low, "linnaspro-") || strings.HasPrefix(low, "linnas-")) {
			names = append(names, n)
		}
	}
	if len(names) == 0 {
		return ""
	}
	sort.Slice(names, func(i, j int) bool {
		return compareVersion(versionFromAPKName(names[i]), versionFromAPKName(names[j])) > 0
	})
	return names[0]
}

// versionFromAPKName 从 linNasPro-1.8.0-debug.apk 提取 "1.8.0"。
func versionFromAPKName(name string) string {
	base := strings.TrimSuffix(name, filepath.Ext(name))
	parts := strings.Split(base, "-")
	if len(parts) >= 2 {
		return parts[1]
	}
	return ""
}

// compareVersion 比较形如 1.2.3 的版本号,返回 -1/0/1。
func compareVersion(a, b string) int {
	as := strings.Split(a, ".")
	bs := strings.Split(b, ".")
	n := len(as)
	if len(bs) > n {
		n = len(bs)
	}
	for i := 0; i < n; i++ {
		var x, y int
		if i < len(as) {
			x = atoiSafe(as[i])
		}
		if i < len(bs) {
			y = atoiSafe(bs[i])
		}
		if x != y {
			if x < y {
				return -1
			}
			return 1
		}
	}
	return 0
}

// handleAppVersion 返回 Android 客户端最新版本信息。
func (s *Server) handleAppVersion(w http.ResponseWriter, r *http.Request) {
	dir := releaseDir()
	info, ok := readAppVersion(dir)
	if !ok {
		writeErr(w, 404, "服务端未配置 Android 版本信息(缺少 release/android-version.json 或 APK)")
		return
	}
	scheme := "http"
	if r.TLS != nil {
		scheme = "https"
	}
	link := scheme + "://" + r.Host + "/api/app/apk?file=" + url.QueryEscape(info.File)
	// 让浏览器/下载器也能通过鉴权:沿用请求里的 token(如有)。
	if tk := r.URL.Query().Get("token"); tk != "" {
		link += "&token=" + url.QueryEscape(tk)
	}
	resp := map[string]any{
		"versionName": info.VersionName,
		"versionCode": info.VersionCode,
		"url":         link,
		"notes":       info.Notes,
	}
	if strings.TrimSpace(info.Sha256) != "" {
		resp["sha256"] = strings.ToLower(strings.TrimSpace(info.Sha256))
	}
	if len(info.History) > 0 {
		resp["history"] = info.History
	}
	writeJSON(w, 200, resp)
}

// handleAppApk 下载 release 目录中的 APK,禁止路径穿越。
func (s *Server) handleAppApk(w http.ResponseWriter, r *http.Request) {
	dir := releaseDir()
	if dir == "" {
		writeErr(w, 404, "未找到 release 目录")
		return
	}
	name := strings.TrimSpace(r.URL.Query().Get("file"))
	if name == "" {
		name = findAPK(dir)
	}
	name = filepath.Base(name)
	if !strings.HasSuffix(strings.ToLower(name), ".apk") {
		writeErr(w, 400, "只允许下载 APK 文件")
		return
	}
	full := filepath.Join(dir, name)
	f, err := os.Open(full)
	if err != nil {
		writeErr(w, 404, "APK 不存在: "+name)
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		writeErr(w, 500, "读取 APK 失败")
		return
	}
	w.Header().Set("Content-Type", "application/vnd.android.package-archive")
	w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+urlPathEscape(name))
	w.Header().Set("Accept-Ranges", "bytes")
	http.ServeContent(w, r, name, st.ModTime(), f)
}
