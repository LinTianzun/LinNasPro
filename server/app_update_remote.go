package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  更新检测（v2.0.73）：
//    优先读取本机 release 目录里的更新包（局域网直下，不耗外网）；
//    本机没有可用更新时，再由服务端查询 GitHub 最新 Release 作为兜底：
//      - Android：GET /api/app/version  → 本机 release APK 优先，缺失时回退 GitHub Release 资产
//      - Web/服务端：GET /api/app/server-version → 本机 exe 优先，其次 GitHub Release 最新 exe
//      - 下载代理：GET /api/app/apk?source=github&name=...
//                  GET /api/app/server?source=github&name=...
//  GitHub Token 只留在服务端：复用反馈通道的 Token（环境变量 > config > 发布包内置），
//  不向前端回传；私有仓库需要给该 Token 增加 Contents: Read 权限，或把仓库设为公开。
// ============================================================

const (
	updateRepoEnv      = "LINNAS_UPDATE_REPO"
	updateTokenEnv     = "LINNAS_UPDATE_TOKEN"
	updateAPIBaseEnv   = "LINNAS_UPDATE_API_BASE"
	defaultUpdateRepo  = "LinTianzun/LinNasPro"
	defaultUpdateBase  = "https://api.github.com"
	updateCacheTTL     = 10 * time.Minute
	updateErrCacheTTL  = 45 * time.Second
	updateMetaTimeout  = 12 * time.Second
	updateAssetTimeout = 15 * time.Minute
	updateMaxMetaBytes = 2 << 20
	updateMaxNotesLen  = 6000
)

var (
	serverExeNamePattern = regexp.MustCompile(`(?i)^linNasPro-server-([0-9]+(?:\.[0-9]+)*)-windows-amd64\.exe$`)
	tagVersionPattern    = regexp.MustCompile(`^[vV]?([0-9]+(?:\.[0-9]+)*)$`)
	sha256LinePattern    = regexp.MustCompile(`(?i)\b([0-9a-f]{64})\b`)
)

// ghRelease 只保留更新检测需要的字段，避免把 GitHub 返回的无关信息带进内存/响应。
type ghRelease struct {
	TagName     string    `json:"tag_name"`
	Name        string    `json:"name"`
	Body        string    `json:"body"`
	HTMLURL     string    `json:"html_url"`
	PublishedAt string    `json:"published_at"`
	Draft       bool      `json:"draft"`
	Prerelease  bool      `json:"prerelease"`
	Assets      []ghAsset `json:"assets"`
}

type ghAsset struct {
	ID                 int64  `json:"id"`
	Name               string `json:"name"`
	Size               int64  `json:"size"`
	URL                string `json:"url"`
	BrowserDownloadURL string `json:"browser_download_url"`
}

type ghCacheEntry struct {
	rel *ghRelease
	err error
	at  time.Time
}

var ghReleaseCache = struct {
	sync.Mutex
	entries map[string]ghCacheEntry
}{entries: map[string]ghCacheEntry{}}

var (
	updateMetaClient = &http.Client{Timeout: updateMetaTimeout}
	updateAssetHTTP  = &http.Client{Timeout: updateAssetTimeout}
)

// resetUpdateCacheForTest 清空 GitHub Release 缓存，仅测试使用。
func resetUpdateCacheForTest() {
	ghReleaseCache.Lock()
	ghReleaseCache.entries = map[string]ghCacheEntry{}
	ghReleaseCache.Unlock()
}

func updateRepo() string {
	if s := strings.TrimSpace(os.Getenv(updateRepoEnv)); s != "" {
		if n, ok := normalizeFeedbackRepo(s); ok {
			return n
		}
	}
	return defaultUpdateRepo
}

func updateAPIBase() string {
	if s := strings.TrimSpace(os.Getenv(updateAPIBaseEnv)); s != "" {
		return strings.TrimRight(s, "/")
	}
	return defaultUpdateBase
}

// githubUpdateToken 复用反馈通道的 Token 优先级（环境变量 > config.json > 发布包内置）；
// LINNAS_UPDATE_TOKEN 可单独覆盖更新查询用的 Token（例如只读 Contents 权限的 Token）。
func (s *Server) githubUpdateToken() string {
	if t := strings.TrimSpace(os.Getenv(updateTokenEnv)); t != "" {
		return t
	}
	_, token, _ := s.feedbackEndpointConfig()
	return token
}

// githubLatestRelease 查询最新 Release；成功缓存 10 分钟，失败缓存 45 秒避免反复打 GitHub。
// refresh=true 时跳过缓存（手动点「检查更新」）。
func (s *Server) githubLatestRelease(ctx context.Context, refresh bool) (*ghRelease, error) {
	repo := updateRepo()
	base := updateAPIBase()
	key := repo + "|" + base
	now := time.Now()

	if !refresh {
		ghReleaseCache.Lock()
		e, ok := ghReleaseCache.entries[key]
		ghReleaseCache.Unlock()
		if ok {
			ttl := updateErrCacheTTL
			if e.err == nil {
				ttl = updateCacheTTL
			}
			if now.Sub(e.at) < ttl {
				return e.rel, e.err
			}
		}
	}

	rel, err := fetchGitHubLatestRelease(ctx, base, repo, s.githubUpdateToken())
	if err != nil {
		ghReleaseCache.Lock()
		ghReleaseCache.entries[key] = ghCacheEntry{err: err, at: now}
		ghReleaseCache.Unlock()
		return nil, err
	}
	ghReleaseCache.Lock()
	ghReleaseCache.entries[key] = ghCacheEntry{rel: rel, at: now}
	ghReleaseCache.Unlock()
	return rel, nil
}

func fetchGitHubLatestRelease(ctx context.Context, base, repo, token string) (*ghRelease, error) {
	endpoint := base + "/repos/" + repo + "/releases/latest"
	do := func(tok string) (*http.Response, error) {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
		if err != nil {
			return nil, err
		}
		req.Header.Set("Accept", "application/vnd.github+json")
		req.Header.Set("X-GitHub-Api-Version", "2022-11-28")
		req.Header.Set("User-Agent", "LinNasPro-UpdateChecker")
		if tok != "" {
			req.Header.Set("Authorization", "Bearer "+tok)
		}
		return updateMetaClient.Do(req)
	}
	resp, err := do(token)
	if err != nil {
		return nil, errors.New("无法连接 GitHub（请检查服务器外网连接）")
	}
	// 发布包内置的 Token 可能只有 Issues 权限：带 Token 被拒时再试一次匿名请求，
	// 仓库公开时依然能读取 Release；私有仓库则返回下面的权限提示。
	if token != "" && (resp.StatusCode == http.StatusUnauthorized || resp.StatusCode == http.StatusForbidden || resp.StatusCode == http.StatusNotFound) {
		resp.Body.Close()
		resp, err = do("")
		if err != nil {
			return nil, errors.New("无法连接 GitHub（请检查服务器外网连接）")
		}
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		// 不回显 GitHub 响应正文，避免把私有仓库/Token 细节带到前端。
		switch resp.StatusCode {
		case http.StatusUnauthorized:
			return nil, errors.New("GitHub Token 无效或已过期")
		case http.StatusForbidden:
			return nil, errors.New("GitHub 拒绝访问（私有仓库需为 Token 增加 Contents 读取权限，或把仓库设为公开）")
		case http.StatusNotFound:
			return nil, errors.New("GitHub 仓库或 Release 不存在（私有仓库需要可读取 Releases 的 Token，或将仓库设为公开）")
		case http.StatusTooManyRequests:
			return nil, errors.New("GitHub API 请求过于频繁，请稍后再试")
		default:
			return nil, fmt.Errorf("GitHub API 返回 HTTP %d", resp.StatusCode)
		}
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, updateMaxMetaBytes+1))
	if err != nil {
		return nil, errors.New("读取 GitHub Release 失败")
	}
	if len(raw) > updateMaxMetaBytes {
		return nil, errors.New("GitHub Release 响应过大")
	}
	var rel ghRelease
	if err := json.Unmarshal(raw, &rel); err != nil {
		return nil, errors.New("解析 GitHub Release 失败")
	}
	if strings.TrimSpace(rel.TagName) == "" {
		return nil, errors.New("GitHub Release 缺少版本标签")
	}
	return &rel, nil
}

func findReleaseAsset(rel *ghRelease, name string) *ghAsset {
	if rel == nil || name == "" {
		return nil
	}
	for i := range rel.Assets {
		if strings.EqualFold(rel.Assets[i].Name, name) {
			return &rel.Assets[i]
		}
	}
	return nil
}

func releaseAssetURL(base, repo string, a *ghAsset) string {
	if a == nil {
		return ""
	}
	if strings.TrimSpace(a.URL) != "" {
		return a.URL
	}
	if a.ID > 0 {
		return base + "/repos/" + repo + "/releases/assets/" + strconv.FormatInt(a.ID, 10)
	}
	return a.BrowserDownloadURL
}

// openGitHubAsset 以 octet-stream 打开 GitHub 资产流；私有仓库由服务端附带 Token，
// 重定向到 objects.githubusercontent.com 时 Go 会自动剥离 Authorization。
func (s *Server) openGitHubAsset(ctx context.Context, a *ghAsset) (*http.Response, error) {
	return s.openGitHubAssetRange(ctx, a, "")
}

// openGitHubAssetRange 以 octet-stream 打开 GitHub 资产流；rangeHeader 非空时透传 Range（断点续传）。
// 私有仓库由服务端附带 Token，重定向到 objects.githubusercontent.com 时 Go 会自动剥离 Authorization。
func (s *Server) openGitHubAssetRange(ctx context.Context, a *ghAsset, rangeHeader string) (*http.Response, error) {
	if a == nil {
		return nil, errors.New("缺少资产信息")
	}
	u := releaseAssetURL(updateAPIBase(), updateRepo(), a)
	if u == "" {
		return nil, errors.New("资产缺少下载地址")
	}
	do := func(tok string) (*http.Response, error) {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
		if err != nil {
			return nil, err
		}
		req.Header.Set("Accept", "application/octet-stream")
		req.Header.Set("User-Agent", "LinNasPro-UpdateChecker")
		if rangeHeader != "" {
			req.Header.Set("Range", rangeHeader)
		}
		if tok != "" {
			req.Header.Set("Authorization", "Bearer "+tok)
		}
		return updateAssetHTTP.Do(req)
	}
	token := s.githubUpdateToken()
	resp, err := do(token)
	if err != nil {
		return nil, err
	}
	// 与元数据查询一致：Token 无权读取资产时再匿名试一次（公开仓库可正常下载）。
	if token != "" && (resp.StatusCode == http.StatusUnauthorized || resp.StatusCode == http.StatusForbidden || resp.StatusCode == http.StatusNotFound) {
		resp.Body.Close()
		return do("")
	}
	return resp, nil
}

func downloadReleaseAsset(ctx context.Context, s *Server, a *ghAsset, maxBytes int64) ([]byte, error) {
	resp, err := s.openGitHubAsset(ctx, a)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, maxBytes+1))
	if err != nil {
		return nil, err
	}
	if int64(len(raw)) > maxBytes {
		return nil, errors.New("asset too large")
	}
	return raw, nil
}

func firstSHA256(raw []byte) string {
	m := sha256LinePattern.FindSubmatch(raw)
	if len(m) < 2 {
		return ""
	}
	return strings.ToLower(string(m[1]))
}

func trimNotes(body string) string {
	s := strings.TrimSpace(body)
	if s == "" {
		return ""
	}
	r := []rune(s)
	if len(r) > updateMaxNotesLen {
		s = string(r[:updateMaxNotesLen]) + "…"
	}
	return s
}

func releaseNotes(rel *ghRelease) string {
	if rel == nil {
		return ""
	}
	if strings.TrimSpace(rel.Body) != "" {
		return trimNotes(rel.Body)
	}
	return trimNotes(rel.Name)
}

func releaseTagVersion(rel *ghRelease) string {
	if rel == nil {
		return ""
	}
	m := tagVersionPattern.FindStringSubmatch(strings.TrimSpace(rel.TagName))
	if len(m) < 2 {
		return ""
	}
	return m[1]
}

func releasePublishedUnix(rel *ghRelease) int64 {
	if rel == nil {
		return 0
	}
	t, err := time.Parse(time.RFC3339, strings.TrimSpace(rel.PublishedAt))
	if err != nil {
		return 0
	}
	return t.Unix()
}

func isAPKAssetName(name string) bool {
	low := strings.ToLower(strings.TrimSpace(name))
	return strings.HasSuffix(low, ".apk") &&
		(strings.HasPrefix(low, "linnaspro-") || strings.HasPrefix(low, "linnas-"))
}

func serverAssetVersion(name string) string {
	m := serverExeNamePattern.FindStringSubmatch(strings.TrimSpace(name))
	if len(m) < 2 {
		return ""
	}
	return m[1]
}

func isServerAssetName(name string) bool {
	return serverAssetVersion(name) != ""
}

// bestReleaseAPK 优先用 release 清单里的 APK 文件名；找不到时在资产中挑版本最高且优先 release 的包。
func bestReleaseAPK(rel *ghRelease, preferred string) *ghAsset {
	if rel == nil {
		return nil
	}
	if a := findReleaseAsset(rel, preferred); a != nil && isAPKAssetName(a.Name) {
		return a
	}
	var cands []*ghAsset
	for i := range rel.Assets {
		if isAPKAssetName(rel.Assets[i].Name) {
			cands = append(cands, &rel.Assets[i])
		}
	}
	if len(cands) == 0 {
		return nil
	}
	sort.SliceStable(cands, func(i, j int) bool {
		vi, vj := versionFromAPKName(cands[i].Name), versionFromAPKName(cands[j].Name)
		if c := compareVersion(vi, vj); c != 0 {
			return c > 0
		}
		// 同版本优先 release 包，其次 debug。
		ri := strings.Contains(strings.ToLower(cands[i].Name), "-release")
		rj := strings.Contains(strings.ToLower(cands[j].Name), "-release")
		return ri && !rj
	})
	return cands[0]
}

// githubAndroidVersion 从 GitHub Release 组装 Android 更新清单：
// 优先下载资产里的 android-version.json（保留 versionCode/history/sha256），缺失时按 APK 名回退。
func (s *Server) githubAndroidVersion(ctx context.Context, refresh bool) (appVersionInfo, *ghRelease, error) {
	rel, err := s.githubLatestRelease(ctx, refresh)
	if err != nil {
		return appVersionInfo{}, nil, err
	}
	var info appVersionInfo
	if a := findReleaseAsset(rel, "android-version.json"); a != nil {
		if raw, derr := downloadReleaseAsset(ctx, s, a, 512<<10); derr == nil {
			_ = json.Unmarshal(raw, &info)
		}
	}
	apk := bestReleaseAPK(rel, strings.TrimSpace(info.File))
	if apk == nil {
		return appVersionInfo{}, rel, errors.New("GitHub Release 中未找到 APK 安装包")
	}
	info.File = apk.Name
	if strings.TrimSpace(info.VersionName) == "" {
		info.VersionName = versionFromAPKName(apk.Name)
		if info.VersionName == "" {
			info.VersionName = releaseTagVersion(rel)
		}
	}
	if strings.TrimSpace(info.Sha256) == "" {
		if a := findReleaseAsset(rel, apk.Name+".sha256"); a != nil {
			if raw, derr := downloadReleaseAsset(ctx, s, a, 4096); derr == nil {
				info.Sha256 = firstSHA256(raw)
			}
		}
	}
	if strings.TrimSpace(info.Notes) == "" {
		info.Notes = releaseNotes(rel)
	}
	return info, rel, nil
}

// ---- 服务端（Windows exe / Web 管理端）更新检测 ----

type serverUpdateCheck struct {
	CurrentVersion string `json:"currentVersion"`
	LatestVersion  string `json:"latestVersion"`
	HasUpdate      bool   `json:"hasUpdate"`
	// Source: local（本机 release 目录） / github（GitHub Release） / none（未发现更新源）
	Source string `json:"source"`
	// Channel: stable（正式版，默认） / beta（抢先版，包含 GitHub prerelease）
	Channel     string `json:"channel,omitempty"`
	DownloadURL string `json:"downloadUrl,omitempty"`
	FileName    string `json:"fileName,omitempty"`
	Sha256      string `json:"sha256,omitempty"`
	Size        int64  `json:"size,omitempty"`
	Notes       string `json:"notes,omitempty"`
	PublishedAt string `json:"publishedAt,omitempty"`
	HTMLURL     string `json:"htmlUrl,omitempty"`
	Repo        string `json:"repo,omitempty"`
	Message     string `json:"message,omitempty"`
	CheckedAt   int64  `json:"checkedAt"`
	// SignatureState: verified（已验签）/ signed（GitHub 提供 .sig，应用时校验）/ unsigned（未配置发布公钥）/ missing（缺少 .sig）/ invalid（签名不通过）
	SignatureState  string `json:"signatureState,omitempty"`
	ApplySupported  bool   `json:"applySupported,omitempty"`
	CanRollback     bool   `json:"canRollback,omitempty"`
	RollbackVersion string `json:"rollbackVersion,omitempty"`
	RollbackFile    string `json:"rollbackFile,omitempty"`
	// RolloutPercent / RolloutBucket / RolloutEligible: Release 正文含 <!-- rollout: N --> 时的灰度状态
	RolloutPercent  int  `json:"rolloutPercent,omitempty"`
	RolloutBucket   int  `json:"rolloutBucket,omitempty"`
	RolloutEligible bool `json:"rolloutEligible,omitempty"`
}

type localServerArtifact struct {
	Version string
	File    string
	Path    string
	Sha256  string
	Size    int64
	ModTime time.Time
}

// localServerReleaseDirs 返回查找本机服务端更新包的候选目录。
// 显式设置 LINNAS_RELEASE_DIR 时只认该目录（测试与自定义部署都更可预期）。
func localServerReleaseDirs() []string {
	if d := strings.TrimSpace(os.Getenv("LINNAS_RELEASE_DIR")); d != "" {
		if st, err := os.Stat(d); err == nil && st.IsDir() {
			return []string{d}
		}
	}
	var out []string
	seen := map[string]bool{}
	add := func(d string) {
		if strings.TrimSpace(d) == "" {
			return
		}
		abs, err := filepath.Abs(d)
		if err != nil {
			abs = d
		}
		if seen[abs] {
			return
		}
		if st, err := os.Stat(abs); err == nil && st.IsDir() {
			seen[abs] = true
			out = append(out, abs)
		}
	}
	if rd := releaseDir(); rd != "" {
		add(rd)
	}
	if exe, err := os.Executable(); err == nil {
		dir := filepath.Dir(exe)
		add(dir)
		add(filepath.Join(dir, "release"))
	}
	if wd, err := os.Getwd(); err == nil {
		add(filepath.Join(wd, "release"))
		add(filepath.Join(wd, "..", "release"))
	}
	return out
}

func findLocalServerArtifact(dirs []string) (localServerArtifact, bool) {
	var best localServerArtifact
	found := false
	for _, dir := range dirs {
		ents, err := os.ReadDir(dir)
		if err != nil {
			continue
		}
		for _, e := range ents {
			if e.IsDir() {
				continue
			}
			ver := serverAssetVersion(e.Name())
			if ver == "" {
				continue
			}
			if found && compareVersion(ver, best.Version) <= 0 {
				continue
			}
			info, ierr := e.Info()
			if ierr != nil {
				continue
			}
			full := filepath.Join(dir, e.Name())
			art := localServerArtifact{
				Version: ver,
				File:    e.Name(),
				Path:    full,
				Size:    info.Size(),
				ModTime: info.ModTime(),
			}
			if raw, rerr := os.ReadFile(full + ".sha256"); rerr == nil {
				art.Sha256 = firstSHA256(raw)
			}
			best = art
			found = true
		}
	}
	return best, found
}

func (s *Server) writeLocalServerUpdate(w http.ResponseWriter, r *http.Request, cur string, art localServerArtifact, message string) {
	resp := serverUpdateCheck{
		CurrentVersion: cur,
		LatestVersion:  art.Version,
		HasUpdate:      compareVersion(art.Version, cur) > 0,
		Source:         "local",
		FileName:       art.File,
		Sha256:         art.Sha256,
		Size:           art.Size,
		PublishedAt:    art.ModTime.UTC().Format(time.RFC3339),
		Message:        message,
		CheckedAt:      time.Now().Unix(),
	}
	if resp.HasUpdate {
		resp.DownloadURL = downloadLink(r, "/api/app/server", url.Values{"file": {art.File}})
	}
	s.decorateServerUpdate(r, &resp)
	s.decorateLocalSignature(&resp, art.Path+"")
	writeJSON(w, 200, resp)
}

func (s *Server) writeGitHubServerUpdate(w http.ResponseWriter, r *http.Request, cur string, rel *ghRelease, cand serverUpdateCheck, hasUpdate bool, message string) {
	cand.CurrentVersion = cur
	if hasUpdate && rel != nil {
		pct, bucket, eligible := updateRolloutState(rel, requestedUpdateChannel(r))
		cand.RolloutPercent = pct
		cand.RolloutBucket = bucket
		cand.RolloutEligible = eligible
		if !eligible {
			hasUpdate = false
			if message == "" {
				message = fmt.Sprintf("新版本 v%s 正在灰度发布（%d%%），当前设备暂未命中，请稍后再试", cand.LatestVersion, pct)
			}
		}
	}
	cand.HasUpdate = hasUpdate
	cand.Source = "github"
	cand.Repo = updateRepo()
	if rel != nil {
		cand.HTMLURL = rel.HTMLURL
		if cand.PublishedAt == "" {
			cand.PublishedAt = rel.PublishedAt
		}
	}
	cand.Message = message
	cand.CheckedAt = time.Now().Unix()
	if hasUpdate && cand.FileName != "" {
		cand.DownloadURL = downloadLink(r, "/api/app/server", url.Values{"source": {"github"}, "name": {cand.FileName}})
	}
	s.decorateServerUpdate(r, &cand)
	s.decorateGithubSignature(&cand, rel)
	writeJSON(w, 200, cand)
}

// githubServerCandidate 从 Release 提取 Windows 服务端安装包信息。
func (s *Server) githubServerCandidate(ctx context.Context, rel *ghRelease) serverUpdateCheck {
	var best *ghAsset
	bestVer := ""
	for i := range rel.Assets {
		a := &rel.Assets[i]
		ver := serverAssetVersion(a.Name)
		if ver == "" {
			continue
		}
		if best == nil || compareVersion(ver, bestVer) > 0 {
			best, bestVer = a, ver
		}
	}
	ver := bestVer
	if ver == "" {
		ver = releaseTagVersion(rel)
	}
	cand := serverUpdateCheck{
		LatestVersion: ver,
		Notes:         releaseNotes(rel),
		PublishedAt:   rel.PublishedAt,
		HTMLURL:       rel.HTMLURL,
	}
	if best == nil {
		return cand
	}
	cand.FileName = best.Name
	cand.Size = best.Size
	if sha := findReleaseAsset(rel, best.Name+".sha256"); sha != nil {
		if raw, err := downloadReleaseAsset(ctx, s, sha, 4096); err == nil {
			cand.Sha256 = firstSHA256(raw)
		}
	}
	return cand
}

// handleAppServerVersion 返回 Windows 服务端（Web 管理端内嵌其中）的更新检查结果。
// 本地优先：release 目录里已有比当前运行版本更新的 exe 时直接返回本地包；
// 本地没有可用更新时才查询 GitHub Release 最新版本；本机与 GitHub 都没有则返回当前版本 + 原因。
func (s *Server) handleAppServerVersion(w http.ResponseWriter, r *http.Request) {
	refresh := r.URL.Query().Get("refresh") == "1"
	channel := requestedUpdateChannel(r)
	cur := Version
	local, hasLocal := findLocalServerArtifact(localServerReleaseDirs())

	// 1) 本地明确有更新 → 直接本地优先，不访问 GitHub。
	if hasLocal && compareVersion(local.Version, cur) > 0 {
		s.writeLocalServerUpdate(w, r, cur, local, "")
		return
	}

	// 2) 本地没有更新 → 查询 GitHub Release（抢先通道包含 prerelease）。
	rel, ghErr := s.githubReleaseForChannel(r.Context(), refresh, channel)
	if ghErr == nil {
		cand := s.githubServerCandidate(r.Context(), rel)
		if cand.LatestVersion != "" {
			cmp := compareVersion(cand.LatestVersion, cur)
			if cmp > 0 && cand.FileName != "" {
				s.writeGitHubServerUpdate(w, r, cur, rel, cand, true, "")
				return
			}
			if cmp > 0 && cand.FileName == "" {
				s.writeGitHubServerUpdate(w, r, cur, rel, cand, false, "GitHub Release v"+cand.LatestVersion+" 未上传 Windows 服务端安装包")
				return
			}
			// GitHub 也没有更新：本机若有一个不低于当前版本的包，优先用本机信息（便于展示本地来源）。
			if hasLocal && compareVersion(local.Version, cur) >= 0 {
				s.writeLocalServerUpdate(w, r, cur, local, "")
				return
			}
			s.writeGitHubServerUpdate(w, r, cur, rel, cand, false, "")
			return
		}
	}

	// 3) GitHub 不可用/无版本信息：退回本机包（如果本机包已过期就明确提示原因）。
	if hasLocal {
		if compareVersion(local.Version, cur) >= 0 {
			s.writeLocalServerUpdate(w, r, cur, local, "")
			return
		}
		msg := "本机 release 目录没有比当前版本更新的服务端安装包"
		if ghErr != nil {
			msg += "；GitHub 检测失败：" + ghErr.Error()
		}
		resp := serverUpdateCheck{
			CurrentVersion: cur,
			LatestVersion:  cur,
			HasUpdate:      false,
			Source:         "none",
			Repo:           updateRepo(),
			Message:        msg,
			CheckedAt:      time.Now().Unix(),
		}
		s.decorateServerUpdate(r, &resp)
		writeJSON(w, 200, resp)
		return
	}

	// 4) 两边都没有可用信息。
	msg := "未发现可用的服务端更新包（本机 release 目录为空，GitHub Release 也没有可用版本）"
	if ghErr != nil {
		msg = "无法检测更新：" + ghErr.Error()
	}
	resp := serverUpdateCheck{
		CurrentVersion: cur,
		LatestVersion:  cur,
		HasUpdate:      false,
		Source:         "none",
		Repo:           updateRepo(),
		Message:        msg,
		CheckedAt:      time.Now().Unix(),
	}
	s.decorateServerUpdate(r, &resp)
	writeJSON(w, 200, resp)
}

func safeReleaseFileName(name string) bool {
	if name == "" || name != strings.TrimSpace(name) {
		return false
	}
	if strings.ContainsAny(name, `/\`) || strings.Contains(name, "..") {
		return false
	}
	return filepath.Base(name) == name
}

func (s *Server) proxyGitHubAsset(w http.ResponseWriter, r *http.Request, kind, name string) {
	wantAPK := kind == "apk"
	if !safeReleaseFileName(name) || (wantAPK && !isAPKAssetName(name)) || (!wantAPK && !isServerAssetName(name)) {
		writeErr(w, 400, "非法的更新包文件名")
		return
	}
	rel, err := s.githubLatestRelease(r.Context(), false)
	if err != nil {
		writeErr(w, 502, "无法读取 GitHub Release："+err.Error())
		return
	}
	asset := findReleaseAsset(rel, name)
	if asset == nil {
		writeErr(w, 404, "GitHub Release 中不存在该文件")
		return
	}
	rangeHdr := strings.TrimSpace(r.Header.Get("Range"))
	// 仅透传单段字节范围，避免把异常的多段 Range 原样带给 GitHub。
	if rangeHdr != "" && (!strings.HasPrefix(strings.ToLower(rangeHdr), "bytes=") || strings.Contains(rangeHdr, ",")) {
		writeErr(w, 416, "不支持的 Range 请求")
		return
	}
	resp, err := s.openGitHubAssetRange(r.Context(), asset, rangeHdr)
	if err != nil {
		writeErr(w, 502, "下载 GitHub 更新包失败")
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK && resp.StatusCode != http.StatusPartialContent {
		writeErr(w, 502, fmt.Sprintf("GitHub 更新包下载失败（HTTP %d）", resp.StatusCode))
		return
	}
	if wantAPK {
		w.Header().Set("Content-Type", "application/vnd.android.package-archive")
	} else {
		w.Header().Set("Content-Type", "application/vnd.microsoft.portable-executable")
	}
	w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+url.PathEscape(name))
	w.Header().Set("Accept-Ranges", "bytes")
	status := http.StatusOK
	if resp.StatusCode == http.StatusPartialContent {
		status = http.StatusPartialContent
		if cr := resp.Header.Get("Content-Range"); cr != "" {
			w.Header().Set("Content-Range", cr)
		}
	}
	if resp.ContentLength > 0 {
		w.Header().Set("Content-Length", strconv.FormatInt(resp.ContentLength, 10))
	} else if resp.StatusCode == http.StatusOK && asset.Size > 0 {
		w.Header().Set("Content-Length", strconv.FormatInt(asset.Size, 10))
	}
	w.WriteHeader(status)
	_, _ = io.Copy(w, resp.Body)
}

// handleAppServer 下载本机 release 目录中的服务端 exe（source=github 时由服务端代理 GitHub 资产）。
func (s *Server) handleAppServer(w http.ResponseWriter, r *http.Request) {
	if r.URL.Query().Get("source") == "github" {
		s.proxyGitHubAsset(w, r, "server", strings.TrimSpace(r.URL.Query().Get("name")))
		return
	}
	name := strings.TrimSpace(r.URL.Query().Get("file"))
	if name == "" {
		if art, ok := findLocalServerArtifact(localServerReleaseDirs()); ok {
			name = art.File
		}
	}
	if !safeReleaseFileName(name) || !isServerAssetName(name) {
		writeErr(w, 400, "只允许下载 LinNasPro 服务端 exe")
		return
	}
	var full string
	for _, dir := range localServerReleaseDirs() {
		p := filepath.Join(dir, name)
		if st, err := os.Stat(p); err == nil && !st.IsDir() {
			full = p
			break
		}
	}
	if full == "" {
		writeErr(w, 404, "服务端安装包不存在: "+name)
		return
	}
	f, err := os.Open(full)
	if err != nil {
		writeErr(w, 404, "服务端安装包不存在: "+name)
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		writeErr(w, 500, "读取服务端安装包失败")
		return
	}
	w.Header().Set("Content-Type", "application/vnd.microsoft.portable-executable")
	w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+url.PathEscape(name))
	w.Header().Set("Accept-Ranges", "bytes")
	http.ServeContent(w, r, name, st.ModTime(), f)
}

// downloadLink 拼出当前请求可达的下载地址；兼容老客户端把 token 放在查询串里的做法。
func downloadLink(r *http.Request, path string, q url.Values) string {
	if q == nil {
		q = url.Values{}
	}
	if tk := r.URL.Query().Get("token"); tk != "" {
		q.Set("token", tk)
	}
	scheme := "http"
	if r.TLS != nil {
		scheme = "https"
	}
	link := scheme + "://" + r.Host + path
	if enc := q.Encode(); enc != "" {
		link += "?" + enc
	}
	return link
}
