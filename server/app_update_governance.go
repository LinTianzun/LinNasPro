package main

import (
	"context"
	"crypto/ed25519"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"hash/fnv"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
)

// ============================================================
// 更新治理（v2.0.74）：
//   - 抢先通道 channel=beta：GitHub 检测包含 prerelease，正式通道仍走 releases/latest
//   - 更新包签名：配置 LINNAS_UPDATE_PUBKEY（Ed25519 公钥，base64/hex）后，
//     exe 旁需有 <exe>.sig（64 字节签名的 base64/hex），应用更新前强制验签
//   - 自更新辅助：服务端校验 SHA-256/签名后写入 PowerShell 助手，等本进程退出后
//     替换 exe 并重启；保留上一版本 .bak 供回滚
//   - 本地多版本包清理：只保留最新 2 个服务端 exe，删除更旧的 exe/.sha256/.sig
// ============================================================

const (
	updateChannelEnv  = "LINNAS_UPDATE_CHANNEL"
	updatePubKeyEnv   = "LINNAS_UPDATE_PUBKEY"
	updateSignerEnv   = "LINNAS_UPDATE_SIGNING_KEY" // 仅 scripts/release.ps1 使用
	updateMaxExeBytes = 300 << 20
	updateMaxSigBytes = 4096
)

var requestAppExitFunc = func() {}

// updateBuiltinPubkey 由发布脚本通过 -ldflags "-X main.updateBuiltinPubkey=<base64>" 注入，
// 让官方发布包默认就能校验更新包签名，不依赖用户手工配置环境变量；LINNAS_UPDATE_PUBKEY 仍可覆盖。
var updateBuiltinPubkey = ""

// 测试可替换：目标 exe 解析 / 启动更新助手。
var (
	updateApplyTargetFunc = resolveCurrentExeTarget
	spawnUpdateHelperFn   = spawnUpdateHelper
)

// requestServerExitForUpdate 由更新助手接口调用：响应写完后触发主进程优雅退出。
func requestServerExitForUpdate() {
	requestAppExitFunc()
}

// ---- 灰度 / 分批发布 ----
//
// Release 正文里写 <!-- rollout: 30 --> 表示本轮只向 30% 的设备推送该版本（正式通道生效，
// 抢先通道始终全量，故意加入 beta 的用户优先尝鲜）。未写标记时默认 100% 全量。
// 设备分桶由主机名 + 更新仓库哈希得到：同一设备在同一版本上结果稳定，刷新不会来回跳。
const updateBetaRolloutFully = true

var updateRolloutMarkerRe = regexp.MustCompile(`(?i)<!--\s*rollout\s*:\s*(\d{1,3})\s*-->`)

func updateRolloutPercent(rel *ghRelease) int {
	if rel == nil {
		return 100
	}
	m := updateRolloutMarkerRe.FindStringSubmatch(rel.Body)
	if len(m) < 2 {
		return 100
	}
	n, err := strconv.Atoi(m[1])
	if err != nil {
		return 100
	}
	if n < 0 {
		return 0
	}
	if n > 100 {
		return 100
	}
	return n
}

func updateInstanceBucket() int {
	host, err := os.Hostname()
	if err != nil || strings.TrimSpace(host) == "" {
		host = "unknown-host"
	}
	h := fnv.New32a()
	_, _ = h.Write([]byte(strings.ToLower(strings.TrimSpace(host)) + "|" + updateRepo()))
	return int(h.Sum32() % 100)
}

// updateRolloutState 返回本轮灰度比例、当前设备分桶以及是否命中。
func updateRolloutState(rel *ghRelease, channel string) (percent, bucket int, eligible bool) {
	percent = updateRolloutPercent(rel)
	bucket = updateInstanceBucket()
	if channel == "beta" && updateBetaRolloutFully {
		return percent, bucket, true
	}
	if strings.TrimSpace(os.Getenv("LINNAS_UPDATE_ROLLOUT_FORCE")) == "1" {
		return percent, bucket, true
	}
	return percent, bucket, bucket < percent
}

func requestedUpdateChannel(r *http.Request) string {
	if ch := strings.ToLower(strings.TrimSpace(r.URL.Query().Get("channel"))); ch == "beta" {
		return "beta"
	}
	if strings.EqualFold(strings.TrimSpace(os.Getenv(updateChannelEnv)), "beta") {
		return "beta"
	}
	return "stable"
}

func updateCacheKey(repo, base, channel string) string {
	if channel == "beta" {
		return repo + "|" + base + "|beta"
	}
	return repo + "|" + base
}

// githubReleaseForChannel 正式通道复用 githubLatestRelease（/releases/latest）；
// 抢先通道读取 /releases 列表并挑选版本号最高的非草稿 Release（包含 prerelease）。
func (s *Server) githubReleaseForChannel(ctx context.Context, refresh bool, channel string) (*ghRelease, error) {
	if channel != "beta" {
		return s.githubLatestRelease(ctx, refresh)
	}
	repo := updateRepo()
	base := updateAPIBase()
	key := updateCacheKey(repo, base, "beta")
	now := time.Now()
	if !refresh {
		ghReleaseCache.Lock()
		e, ok := ghReleaseCache.entries[key]
		ghReleaseCache.Unlock()
		if ok {
			ttl := updateCacheTTL
			if e.err != nil {
				ttl = updateErrCacheTTL
			}
			if now.Sub(e.at) < ttl {
				return e.rel, e.err
			}
		}
	}
	rel, err := fetchGitHubReleaseList(ctx, base, repo, s.githubUpdateToken())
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

func fetchGitHubReleaseList(ctx context.Context, base, repo, token string) (*ghRelease, error) {
	endpoint := base + "/repos/" + repo + "/releases?per_page=20"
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
	if token != "" && (resp.StatusCode == http.StatusUnauthorized || resp.StatusCode == http.StatusForbidden || resp.StatusCode == http.StatusNotFound) {
		resp.Body.Close()
		resp, err = do("")
		if err != nil {
			return nil, errors.New("无法连接 GitHub（请检查服务器外网连接）")
		}
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		switch resp.StatusCode {
		case http.StatusUnauthorized:
			return nil, errors.New("GitHub Token 无效或已过期")
		case http.StatusForbidden:
			return nil, errors.New("GitHub 拒绝访问（私有仓库需为 Token 增加 Contents 读取权限，或把仓库设为公开）")
		case http.StatusNotFound:
			return nil, errors.New("GitHub 仓库不存在（私有仓库需要可读取 Releases 的 Token，或将仓库设为公开）")
		case http.StatusTooManyRequests:
			return nil, errors.New("GitHub API 请求过于频繁，请稍后再试")
		default:
			return nil, fmt.Errorf("GitHub API 返回 HTTP %d", resp.StatusCode)
		}
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, updateMaxMetaBytes+1))
	if err != nil {
		return nil, errors.New("读取 GitHub Release 列表失败")
	}
	if len(raw) > updateMaxMetaBytes {
		return nil, errors.New("GitHub Release 响应过大")
	}
	var list []ghRelease
	if err := json.Unmarshal(raw, &list); err != nil {
		return nil, errors.New("解析 GitHub Release 列表失败")
	}
	var cands []*ghRelease
	for i := range list {
		r := &list[i]
		if r.Draft || strings.TrimSpace(r.TagName) == "" {
			continue
		}
		if releaseTagVersion(r) == "" {
			// 标签不是纯数字版本（如 beta 后缀）时，尝试从 exe 资产名里取版本号。
			for j := range r.Assets {
				if v := serverAssetVersion(r.Assets[j].Name); v != "" {
					r.TagName = "v" + v
					break
				}
			}
		}
		if releaseTagVersion(r) != "" {
			cands = append(cands, r)
		}
	}
	if len(cands) == 0 {
		return nil, errors.New("GitHub 仓库没有可用的 Release")
	}
	sort.SliceStable(cands, func(i, j int) bool {
		ci := compareVersion(releaseTagVersion(cands[i]), releaseTagVersion(cands[j]))
		if ci != 0 {
			return ci > 0
		}
		return releasePublishedUnix(cands[i]) > releasePublishedUnix(cands[j])
	})
	return cands[0], nil
}

// ---- 更新包签名（Ed25519，可选） ----

func updatePublicKey() ed25519.PublicKey {
	raw := strings.TrimSpace(os.Getenv(updatePubKeyEnv))
	if raw == "" {
		raw = strings.TrimSpace(updateBuiltinPubkey)
	}
	if raw == "" {
		return nil
	}
	raw = strings.TrimPrefix(raw, "ed25519:")
	if b, err := hex.DecodeString(raw); err == nil && len(b) == ed25519.PublicKeySize {
		return ed25519.PublicKey(b)
	}
	for _, enc := range []*base64.Encoding{base64.StdEncoding, base64.RawStdEncoding, base64.URLEncoding, base64.RawURLEncoding} {
		if b, err := enc.DecodeString(raw); err == nil && len(b) == ed25519.PublicKeySize {
			return ed25519.PublicKey(b)
		}
	}
	return nil
}

func decodeUpdateSignature(raw []byte) []byte {
	s := strings.TrimSpace(string(raw))
	if s == "" {
		return nil
	}
	s = strings.TrimPrefix(s, "ed25519:")
	if b, err := hex.DecodeString(s); err == nil && len(b) == ed25519.SignatureSize {
		return b
	}
	for _, enc := range []*base64.Encoding{base64.StdEncoding, base64.RawStdEncoding, base64.URLEncoding, base64.RawURLEncoding} {
		if b, err := enc.DecodeString(s); err == nil && len(b) == ed25519.SignatureSize {
			return b
		}
	}
	return nil
}

func verifyUpdateFileSignature(filePath string, sigRaw []byte, pub ed25519.PublicKey) string {
	if len(pub) != ed25519.PublicKeySize {
		return "unsigned"
	}
	if len(sigRaw) == 0 {
		return "missing"
	}
	sig := decodeUpdateSignature(sigRaw)
	if len(sig) != ed25519.SignatureSize {
		return "invalid"
	}
	f, err := os.Open(filePath)
	if err != nil {
		return "invalid"
	}
	defer f.Close()
	data, err := io.ReadAll(io.LimitReader(f, updateMaxExeBytes+1))
	if err != nil || len(data) > updateMaxExeBytes {
		return "invalid"
	}
	if ed25519.Verify(pub, data, sig) {
		return "verified"
	}
	return "invalid"
}

func (s *Server) decorateLocalSignature(resp *serverUpdateCheck, filePath string) {
	resp.SignatureState = "unsigned"
	pub := updatePublicKey()
	if len(pub) == 0 {
		return
	}
	raw, err := os.ReadFile(filePath + ".sig")
	if err != nil {
		resp.SignatureState = "missing"
		return
	}
	resp.SignatureState = verifyUpdateFileSignature(filePath, raw, pub)
}

func (s *Server) decorateGithubSignature(resp *serverUpdateCheck, rel *ghRelease) {
	resp.SignatureState = "unsigned"
	if len(updatePublicKey()) == 0 {
		return
	}
	if resp.FileName == "" {
		resp.SignatureState = "missing"
		return
	}
	if findReleaseAsset(rel, resp.FileName+".sig") != nil {
		resp.SignatureState = "signed"
	} else {
		resp.SignatureState = "missing"
	}
}

// ---- 更新治理状态（回滚信息 / 自更新支持） ----

type updateApplyMeta struct {
	PreviousVersion string `json:"previousVersion"`
	NewVersion      string `json:"newVersion"`
	FileName        string `json:"fileName"`
	BackupPath      string `json:"backupPath"`
	TargetPath      string `json:"targetPath"`
	AppliedAt       int64  `json:"appliedAt"`
}

func (s *Server) updateWorkDir() string {
	base := ""
	if s != nil && s.cfg != nil {
		base = strings.TrimSpace(s.cfg.DataDir)
	}
	if base == "" {
		base = os.TempDir()
	}
	dir := filepath.Join(base, "update")
	_ = os.MkdirAll(dir, 0o755)
	return dir
}

func (s *Server) updateApplyMetaPath() string {
	return filepath.Join(s.updateWorkDir(), "last-apply.json")
}

func (s *Server) readApplyMeta() *updateApplyMeta {
	raw, err := os.ReadFile(s.updateApplyMetaPath())
	if err != nil {
		return nil
	}
	var m updateApplyMeta
	if json.Unmarshal(raw, &m) != nil {
		return nil
	}
	return &m
}

func (s *Server) rollbackStatus() (can bool, version, file string) {
	m := s.readApplyMeta()
	if m == nil || m.BackupPath == "" {
		return false, "", ""
	}
	// 自动回滚已经恢复到旧版：把标记清掉，避免下一次升级后仍误报「可回滚」。
	if st, err := os.Stat(s.autoRollbackMarkerPath()); err == nil && st.ModTime().Unix() >= m.AppliedAt {
		_ = os.Remove(s.autoRollbackMarkerPath())
		_ = os.Remove(s.updateApplyMetaPath())
		return false, "", ""
	}
	if st, err := os.Stat(m.BackupPath); err != nil || st.IsDir() || st.Size() <= 0 {
		return false, "", ""
	}
	return true, m.PreviousVersion, filepath.Base(m.BackupPath)
}

func (s *Server) decorateServerUpdate(r *http.Request, resp *serverUpdateCheck) {
	resp.Channel = requestedUpdateChannel(r)
	resp.ApplySupported = s.applySupported()
	if ok, ver, file := s.rollbackStatus(); ok {
		resp.CanRollback = true
		resp.RollbackVersion = ver
		resp.RollbackFile = file
	}
}

// ---- 应用更新（自替换 + 重启） ----

type applyUpdateRequest struct {
	Source   string `json:"source"`
	FileName string `json:"fileName"`
}

type applyUpdateResp struct {
	OK          bool   `json:"ok"`
	Restarting  bool   `json:"restarting"`
	Message     string `json:"message"`
	Signature   string `json:"signature,omitempty"`
	PreviousVer string `json:"previousVersion,omitempty"`
	NewVersion  string `json:"newVersion,omitempty"`
}

func resolveCurrentExeTarget() (string, error) {
	exe, err := os.Executable()
	if err != nil || exe == "" {
		return "", errors.New("无法确定当前服务端程序路径")
	}
	if resolved, rerr := filepath.EvalSymlinks(exe); rerr == nil {
		exe = resolved
	}
	exe = filepath.Clean(exe)
	if !strings.HasSuffix(strings.ToLower(exe), ".exe") {
		return "", errors.New("仅 Windows 服务端 exe 支持自动替换")
	}
	tempDir := strings.ToLower(filepath.Clean(os.TempDir()))
	if strings.Contains(strings.ToLower(exe), "go-build") || strings.HasPrefix(strings.ToLower(exe), tempDir+string(os.PathSeparator)) {
		return "", errors.New("当前服务端运行在临时目录，请手动替换")
	}
	return exe, nil
}

func validateApplyTarget() (string, error) {
	return updateApplyTargetFunc()
}

func (s *Server) applySupported() bool {
	if !platformSupportsApply() && !updateTestForceApplySupported {
		return false
	}
	_, err := validateApplyTarget()
	return err == nil
}

// updateTestForceApplySupported 仅测试置 true，让非 Windows 的 CI/Linux 也能覆盖应用流程。
var updateTestForceApplySupported = false

// resolveApplyCandidate 校验并定位待安装的新版 exe；GitHub 源会下载到 dataDir/update 并核对 SHA-256/签名。
func (s *Server) resolveApplyCandidate(ctx context.Context, r *http.Request, req applyUpdateRequest) (newPath, newVersion, sigState string, err error) {
	if !safeReleaseFileName(req.FileName) {
		return "", "", "", errors.New("非法的更新包文件名")
	}
	switch req.Source {
	case "local":
		art, ok := findLocalServerArtifact(localServerReleaseDirs())
		if !ok || !strings.EqualFold(art.File, req.FileName) {
			return "", "", "", errors.New("本机 release 目录中没有该更新包")
		}
		if compareVersion(art.Version, Version) <= 0 {
			return "", "", "", errors.New("该更新包版本不高于当前版本")
		}
		if strings.TrimSpace(art.Sha256) == "" {
			return "", "", "", errors.New("更新包缺少 .sha256 校验文件，已拒绝应用")
		}
		actual, herr := fileSHA256Hex(art.Path)
		if herr != nil {
			return "", "", "", errors.New("读取更新包失败")
		}
		if !strings.EqualFold(actual, art.Sha256) {
			return "", "", "", errors.New("更新包 SHA-256 校验失败，已拒绝应用")
		}
		pub := updatePublicKey()
		if len(pub) > 0 {
			raw, rerr := os.ReadFile(art.Path + ".sig")
			if rerr != nil {
				return "", "", "missing", errors.New("已配置发布公钥，但更新包缺少 .sig 签名文件")
			}
			sigState = verifyUpdateFileSignature(art.Path, raw, pub)
			if sigState != "verified" {
				return "", "", sigState, errors.New("更新包签名校验失败，已拒绝应用")
			}
		} else {
			sigState = "unsigned"
		}
		return art.Path, art.Version, sigState, nil

	case "github":
		if !isServerAssetName(req.FileName) {
			return "", "", "", errors.New("只允许应用服务端 exe 更新包")
		}
		channel := requestedUpdateChannel(r)
		rel, gerr := s.githubReleaseForChannel(ctx, false, channel)
		if gerr != nil {
			return "", "", "", errors.New("无法读取 GitHub Release：" + gerr.Error())
		}
		asset := findReleaseAsset(rel, req.FileName)
		if asset == nil {
			return "", "", "", errors.New("GitHub Release 中不存在该文件")
		}
		ver := serverAssetVersion(asset.Name)
		if compareVersion(ver, Version) <= 0 {
			return "", "", "", errors.New("该更新包版本不高于当前版本")
		}
		var expected string
		shaAsset := findReleaseAsset(rel, asset.Name+".sha256")
		if shaAsset == nil {
			return "", "", "", errors.New("GitHub Release 缺少 .sha256 校验文件，已拒绝应用")
		}
		raw, derr := downloadReleaseAsset(ctx, s, shaAsset, 4096)
		if derr != nil {
			return "", "", "", errors.New("读取 .sha256 校验文件失败")
		}
		expected = firstSHA256(raw)
		if expected == "" {
			return "", "", "", errors.New(".sha256 校验文件格式无效")
		}
		pub := updatePublicKey()
		var sigRaw []byte
		if len(pub) > 0 {
			sigAsset := findReleaseAsset(rel, asset.Name+".sig")
			if sigAsset == nil {
				return "", "", "missing", errors.New("已配置发布公钥，但 GitHub Release 缺少 .sig 签名文件")
			}
			sr, serr := downloadReleaseAsset(ctx, s, sigAsset, updateMaxSigBytes)
			if serr != nil {
				return "", "", "invalid", errors.New("下载 .sig 签名文件失败")
			}
			sigRaw = sr
		}
		dest := filepath.Join(s.updateWorkDir(), asset.Name)
		_ = os.Remove(dest)
		resp, oerr := s.openGitHubAsset(ctx, asset)
		if oerr != nil {
			return "", "", "", errors.New("下载 GitHub 更新包失败")
		}
		defer resp.Body.Close()
		if resp.StatusCode != http.StatusOK {
			return "", "", "", fmt.Errorf("下载 GitHub 更新包失败（HTTP %d）", resp.StatusCode)
		}
		f, cerr := os.Create(dest)
		if cerr != nil {
			return "", "", "", errors.New("无法写入更新暂存目录")
		}
		h := sha256.New()
		written, copyErr := io.Copy(io.MultiWriter(f, h), io.LimitReader(resp.Body, updateMaxExeBytes+1))
		closeErr := f.Close()
		if copyErr != nil || closeErr != nil || written <= 0 || written > updateMaxExeBytes {
			_ = os.Remove(dest)
			return "", "", "", errors.New("下载更新包失败或文件过大")
		}
		actual := hex.EncodeToString(h.Sum(nil))
		if !strings.EqualFold(actual, expected) {
			_ = os.Remove(dest)
			return "", "", "", errors.New("更新包 SHA-256 校验失败，已拒绝应用")
		}
		if len(pub) > 0 {
			sigState = verifyUpdateFileSignature(dest, sigRaw, pub)
			if sigState != "verified" {
				_ = os.Remove(dest)
				return "", "", sigState, errors.New("更新包签名校验失败，已拒绝应用")
			}
		} else {
			sigState = "unsigned"
		}
		return dest, ver, sigState, nil
	default:
		return "", "", "", errors.New("未知的更新来源")
	}
}

func fileSHA256Hex(path string) (string, error) {
	f, err := os.Open(path)
	if err != nil {
		return "", err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return "", err
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

func psQuote(s string) string {
	return "'" + strings.ReplaceAll(s, "'", "''") + "'"
}

func buildApplyArgs(args []string) string {
	parts := make([]string, 0, len(args))
	for _, a := range args {
		parts = append(parts, psQuote(a))
	}
	return strings.Join(parts, " ")
}

// applyHelperScript 生成自替换脚本：等旧进程退出 → 备份旧 exe → 写入新 exe → 以原参数重启。
// 应用更新后会轮询 /api/health 校验新版本是否真的起来；45 秒内未就绪（进程退出/端口不通/版本不符）
// 则自动恢复 .bak 并重启旧版，避免服务端升级失败后直接失联。手动回滚时不再做二次自动回滚。
const applyHelperScript = `param(
  [Parameter(Mandatory=$true)][int]$WaitPid,
  [Parameter(Mandatory=$true)][string]$NewFile,
  [Parameter(Mandatory=$true)][string]$Target,
  [Parameter(Mandatory=$true)][string]$Backup,
  [string]$RestartArgs = '',
  [string]$LogFile = '',
  [string]$HealthUrl = '',
  [string]$ExpectedVersion = '',
  [int]$AllowRollback = 0,
  [string]$RollbackMarker = ''
)
$ErrorActionPreference = 'Stop'
function Log([string]$m) {
  if ($LogFile) { try { Add-Content -LiteralPath $LogFile -Value ("[{0}] {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $m) -Encoding UTF8 } catch {} }
}
function Start-Target([string]$exe, [string]$argsText, [string]$wd) {
  if ($argsText) {
    return Start-Process -FilePath $exe -ArgumentList $argsText -WorkingDirectory $wd -PassThru
  }
  return Start-Process -FilePath $exe -WorkingDirectory $wd -PassThru
}
function Replace-File([string]$From, [string]$To) {
  $last = $null
  for ($t = 0; $t -lt 40; $t++) {
    try { Copy-Item -LiteralPath $From -Destination $To -Force -ErrorAction Stop; return }
    catch { $last = $_; Start-Sleep -Milliseconds 250 }
  }
  if ($last) { throw ("replace failed: " + $To + " : " + $last.Exception.Message) }
  throw ("replace failed: " + $To)
}
$started = $false
try {
  Log ("wait pid {0}" -f $WaitPid)
  for ($i = 0; $i -lt 240; $i++) {
    if (-not (Get-Process -Id $WaitPid -ErrorAction SilentlyContinue)) { break }
    Start-Sleep -Milliseconds 500
  }
  if (Get-Process -Id $WaitPid -ErrorAction SilentlyContinue) {
    Log 'wait timeout, stopping old process'
    Stop-Process -Id $WaitPid -Force -ErrorAction SilentlyContinue
    Start-Sleep -Milliseconds 800
  }
  # 进程刚退出时 Windows 可能短暂仍锁住 exe（杀毒/索引器），留出一点时间并由 Replace-File 重试。
  Start-Sleep -Milliseconds 300
  if (-not (Test-Path -LiteralPath $NewFile)) { throw "new file missing: $NewFile" }
  if (Test-Path -LiteralPath $Target) {
    Copy-Item -LiteralPath $Target -Destination $Backup -Force
    Log ("backup {0} -> {1}" -f $Target, $Backup)
  }
  Replace-File $NewFile $Target
  Log ("replaced {0}" -f $Target)
  $wd = Split-Path -Parent $Target
  $proc = Start-Target $Target $RestartArgs $wd
  $started = $true
  Log ("restarted pid {0}" -f $proc.Id)
  if ($AllowRollback -eq 1 -and $HealthUrl -and $ExpectedVersion) {
    $healthy = $false
    for ($h = 0; $h -lt 45; $h++) {
      Start-Sleep -Milliseconds 1000
      try {
        if ($proc -and $proc.HasExited) {
          Log ("new process exited with code {0}" -f $proc.ExitCode)
          break
        }
      } catch {}
      try {
        $resp = Invoke-WebRequest -Uri $HealthUrl -UseBasicParsing -TimeoutSec 2
        if ($resp.StatusCode -eq 200) {
          $info = $resp.Content | ConvertFrom-Json
          if ([string]$info.version -eq $ExpectedVersion) {
            $healthy = $true
            break
          }
        }
      } catch {}
    }
    if (-not $healthy) {
      Log ("health check failed for version {0}; rolling back" -f $ExpectedVersion)
      try { if ($proc) { $proc.Refresh(); if (-not $proc.HasExited) { Stop-Process -Id $proc.Id -Force } } } catch {}
      $started = $false
      Start-Sleep -Milliseconds 800
      if (-not (Test-Path -LiteralPath $Backup)) { throw 'backup missing for auto rollback' }
      Replace-File $Backup $Target
      $old = Start-Target $Target $RestartArgs $wd
      $started = $true
      Log ("auto rollback restarted pid {0}" -f $old.Id)
      if ($RollbackMarker) {
        try { Set-Content -LiteralPath $RollbackMarker -Value ("[{0}] auto rollback from {1} to previous version (pid {2})" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $ExpectedVersion, $old.Id) -Encoding UTF8 } catch {}
      }
    } else {
      Log ("health check ok for version {0}" -f $ExpectedVersion)
    }
  }
} catch {
  Log ("ERROR: " + $_.Exception.Message)
  try {
    if ((Test-Path -LiteralPath $Backup) -and -not (Test-Path -LiteralPath $Target)) {
      Replace-File $Backup $Target
    }
    # 任何一步失败都不能把服务留在「进程已退出、没人监听」的状态：能启动当前 target 就拉起。
    if (-not $started -and (Test-Path -LiteralPath $Target)) {
      $wd = Split-Path -Parent $Target
      $rp = Start-Target $Target $RestartArgs $wd
      $started = $true
      Log ("error recovery restarted pid {0}" -f $rp.Id)
    }
  } catch {}
}
`

func (s *Server) updateHealthURL() string {
	port := DefaultPort
	if s != nil && s.cfg != nil && s.cfg.Port > 0 {
		port = s.cfg.Port
	}
	return fmt.Sprintf("http://127.0.0.1:%d/api/health", port)
}

func (s *Server) autoRollbackMarkerPath() string {
	return filepath.Join(s.updateWorkDir(), "auto-rollback.txt")
}

// writeApplyHelperScript 以 UTF-8 with BOM 写入更新助手脚本。
// Windows PowerShell 5.1 会把无 BOM 的 .ps1 按系统 ANSI（中文环境为 GBK）解码，UTF-8 中文字节可能吞掉后续换行，
// 造成脚本语法错误、助手静默退出（服务端已退出但 exe 未替换），所以必须带 BOM。
func writeApplyHelperScript(path string) error {
	data := make([]byte, 0, len(applyHelperScript)+3)
	data = append(data, 0xEF, 0xBB, 0xBF)
	data = append(data, applyHelperScript...)
	return os.WriteFile(path, data, 0o644)
}

func (s *Server) spawnApplyHelper(target, newFile, backup, expectedVersion string, allowRollback bool) error {
	workDir := s.updateWorkDir()
	scriptPath := filepath.Join(workDir, "apply-update.ps1")
	if err := writeApplyHelperScript(scriptPath); err != nil {
		return errors.New("写入更新助手脚本失败")
	}
	logFile := filepath.Join(workDir, "apply.log")
	rb := 0
	if allowRollback {
		rb = 1
	}
	args := []string{
		"-WaitPid", fmt.Sprintf("%d", os.Getpid()),
		"-NewFile", newFile,
		"-Target", target,
		"-Backup", backup,
		"-RestartArgs", buildApplyArgs(restartArgsForUpdate()),
		"-LogFile", logFile,
		"-HealthUrl", s.updateHealthURL(),
		"-ExpectedVersion", expectedVersion,
		"-AllowRollback", strconv.Itoa(rb),
		"-RollbackMarker", s.autoRollbackMarkerPath(),
	}
	return spawnUpdateHelperFn(scriptPath, args)
}

// restartArgsForUpdate 沿用本次启动参数（如 -tray / -console）。
func restartArgsForUpdate() []string {
	var out []string
	for _, a := range os.Args[1:] {
		if a != "" {
			out = append(out, a)
		}
	}
	return out
}

func (s *Server) handleAppServerApply(w http.ResponseWriter, r *http.Request) {
	if !s.applySupported() {
		writeErrCode(w, 409, "unsupported", "当前运行环境不支持自动替换（仅 Windows 服务端 exe，且不能在临时目录中运行）")
		return
	}
	var req applyUpdateRequest
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式无效")
		return
	}
	target, err := validateApplyTarget()
	if err != nil {
		writeErr(w, 409, err.Error())
		return
	}
	if strings.TrimSpace(req.Source) == "" {
		if art, ok := findLocalServerArtifact(localServerReleaseDirs()); ok && strings.EqualFold(art.File, req.FileName) {
			req.Source = "local"
		} else {
			req.Source = "github"
		}
	}
	newPath, newVer, sig, err := s.resolveApplyCandidate(r.Context(), r, req)
	if err != nil {
		writeErr(w, 400, err.Error())
		return
	}
	backup := target + ".bak"
	meta := updateApplyMeta{
		PreviousVersion: Version,
		NewVersion:      newVer,
		FileName:        filepath.Base(newPath),
		BackupPath:      backup,
		TargetPath:      target,
		AppliedAt:       time.Now().Unix(),
	}
	if raw, jerr := json.Marshal(meta); jerr == nil {
		_ = os.WriteFile(s.updateApplyMetaPath(), raw, 0o644)
	}
	_ = os.Remove(s.autoRollbackMarkerPath())
	if serr := s.spawnApplyHelper(target, newPath, backup, newVer, true); serr != nil {
		_ = os.Remove(s.updateApplyMetaPath())
		writeErr(w, 500, "无法启动更新助手："+serr.Error())
		return
	}
	writeJSON(w, 200, applyUpdateResp{
		OK:          true,
		Restarting:  true,
		Message:     "更新助手已启动：服务端将在约 1 秒后重启并完成替换，请稍候刷新页面。",
		Signature:   sig,
		PreviousVer: Version,
		NewVersion:  newVer,
	})
	go func() {
		time.Sleep(900 * time.Millisecond)
		requestServerExitForUpdate()
	}()
}

func (s *Server) handleAppServerRollback(w http.ResponseWriter, r *http.Request) {
	if !s.applySupported() {
		writeErrCode(w, 409, "unsupported", "当前运行环境不支持自动回滚")
		return
	}
	meta := s.readApplyMeta()
	if meta == nil || meta.BackupPath == "" {
		writeErr(w, 404, "没有可回滚的上一版本备份")
		return
	}
	if st, err := os.Stat(meta.BackupPath); err != nil || st.IsDir() || st.Size() <= 0 {
		writeErr(w, 404, "上一版本备份文件不存在")
		return
	}
	target, err := validateApplyTarget()
	if err != nil {
		writeErr(w, 409, err.Error())
		return
	}
	// 回滚时先写「无备份」元数据，避免来回反复回滚到同一份旧备份；旧文件会作为新备份留下。
	_ = os.Remove(s.updateApplyMetaPath())
	_ = os.Remove(s.autoRollbackMarkerPath())
	if serr := s.spawnApplyHelper(target, meta.BackupPath, target+".rollback", meta.PreviousVersion, false); serr != nil {
		writeErr(w, 500, "无法启动回滚助手："+serr.Error())
		return
	}
	writeJSON(w, 200, map[string]any{
		"ok":         true,
		"restarting": true,
		"message":    "已启动回滚：" + meta.PreviousVersion + " 即将恢复，请稍候刷新页面。",
		"version":    meta.PreviousVersion,
	})
	go func() {
		time.Sleep(900 * time.Millisecond)
		requestServerExitForUpdate()
	}()
}

// handleAppServerCleanup 清理本机 release 目录里的旧版服务端更新包：每个目录保留最新 2 个版本。
func (s *Server) handleAppServerCleanup(w http.ResponseWriter, r *http.Request) {
	type keptItem struct {
		Name    string `json:"name"`
		Version string `json:"version"`
		Dir     string `json:"dir"`
	}
	removed := []string{}
	kept := []keptItem{}
	var freed int64
	exePath, _ := os.Executable()
	exePath = strings.TrimSpace(exePath)
	for _, dir := range localServerReleaseDirs() {
		ents, err := os.ReadDir(dir)
		if err != nil {
			continue
		}
		var exes []string
		for _, e := range ents {
			if e.IsDir() || serverAssetVersion(e.Name()) == "" {
				continue
			}
			exes = append(exes, e.Name())
		}
		sort.SliceStable(exes, func(i, j int) bool {
			return compareVersion(serverAssetVersion(exes[i]), serverAssetVersion(exes[j])) > 0
		})
		for idx, name := range exes {
			full := filepath.Join(dir, name)
			if idx < 2 {
				kept = append(kept, keptItem{Name: name, Version: serverAssetVersion(name), Dir: dir})
				continue
			}
			if exePath != "" && strings.EqualFold(filepath.Clean(full), filepath.Clean(exePath)) {
				kept = append(kept, keptItem{Name: name, Version: serverAssetVersion(name), Dir: dir})
				continue
			}
			for _, suffix := range []string{"", ".sha256", ".sig"} {
				p := full + suffix
				if st, serr := os.Stat(p); serr == nil && !st.IsDir() {
					if os.Remove(p) == nil {
						freed += st.Size()
						removed = append(removed, filepath.Base(p))
					}
				}
			}
		}
	}
	// 顺手清理暂存目录里遗留的半成品/已下载 exe。
	work := s.updateWorkDir()
	if ents, err := os.ReadDir(work); err == nil {
		for _, e := range ents {
			if e.IsDir() {
				continue
			}
			n := e.Name()
			if n == "apply-update.ps1" || n == "last-apply.json" || n == "apply.log" {
				continue
			}
			if strings.HasSuffix(strings.ToLower(n), ".part") || strings.HasSuffix(strings.ToLower(n), ".exe") {
				if info, ierr := e.Info(); ierr == nil {
					if os.Remove(filepath.Join(work, n)) == nil {
						freed += info.Size()
					}
				}
			}
		}
	}
	writeJSON(w, 200, map[string]any{
		"ok":      true,
		"removed": removed,
		"kept":    kept,
		"freed":   freed,
		"message": fmt.Sprintf("已清理 %d 个旧文件，释放 %d MB；每个目录保留最新 2 个服务端版本。", len(removed), freed/(1<<20)),
	})
}
