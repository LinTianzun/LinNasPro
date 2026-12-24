package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"regexp"
	"strings"
	"time"
)

// 用户反馈 → GitHub Issues 通道。
//
// 安全取向:
//  1. GitHub Token 只保存在服务端(config.json 或环境变量),任何接口都只回传
//     「是否已配置」与仓库名,绝不回传 Token 明文;
//  2. 提交必须登录(任意角色),由服务端代建 Issue,客户端拿不到 Token;
//  3. 服务端只向 api.github.com 发请求(测试可替换 base),错误文本不回显 GitHub
//     响应正文,避免把内部信息透给提交者;
//  4. 每个账号有短窗口 + 每小时次数限制,防止刷爆仓库。

const (
	feedbackRepoEnv  = "LINNAS_FEEDBACK_REPO"
	feedbackTokenEnv = "LINNAS_FEEDBACK_TOKEN"

	feedbackTitleMin   = 2
	feedbackTitleMax   = 100
	feedbackContentMin = 10
	feedbackContentMax = 4000
	feedbackContactMax = 100
	feedbackDiagMax    = 2000

	feedbackMinInterval = 15 * time.Second
	feedbackMaxPerHour  = 10
	feedbackHourWindow  = time.Hour
	feedbackHTTPTimeout = 15 * time.Second
	feedbackMaxRespBody = 8 << 10
)

var feedbackRepoPattern = regexp.MustCompile(`^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$`)

type feedbackCategory struct {
	Label string
	Tag   string
}

var feedbackCategories = map[string]feedbackCategory{
	"bug":        {Label: "缺陷反馈", Tag: "Bug"},
	"feature":    {Label: "功能建议", Tag: "Feature"},
	"experience": {Label: "体验优化", Tag: "UX"},
	"other":      {Label: "其他反馈", Tag: "Feedback"},
}

type feedbackSubmitRequest struct {
	Category      string `json:"category"`
	Title         string `json:"title"`
	Content       string `json:"content"`
	Contact       string `json:"contact"`
	Platform      string `json:"platform"`
	ClientVersion string `json:"clientVersion"`
	Diagnostics   string `json:"diagnostics"`
}

type feedbackIssueMeta struct {
	Number  int
	HTMLURL string
}

// normalizeFeedbackRepo 接受 "owner/repo"、github.com 链接或 git@github.com 形式,
// 统一成 "owner/repo";不合法返回 false。
func normalizeFeedbackRepo(raw string) (string, bool) {
	s := strings.TrimSpace(raw)
	if s == "" {
		return "", false
	}
	lower := strings.ToLower(s)
	for _, prefix := range []string{"https://github.com/", "http://github.com/", "https://www.github.com/", "github.com/"} {
		if strings.HasPrefix(lower, prefix) {
			s = s[len(prefix):]
			break
		}
	}
	if strings.HasPrefix(lower, "git@github.com:") {
		s = s[len("git@github.com:"):]
	}
	s = strings.TrimSuffix(strings.TrimSuffix(strings.TrimSpace(s), "/"), ".git")
	s = strings.Trim(s, "/")
	if !feedbackRepoPattern.MatchString(s) {
		return "", false
	}
	// GitHub 仓库名不区分大小写,但保留用户输入的展示样式即可。
	return s, true
}

func runeLen(s string) int { return len([]rune(s)) }

func singleLine(s string) string {
	s = strings.ReplaceAll(s, "\r\n", " ")
	s = strings.ReplaceAll(s, "\r", " ")
	s = strings.ReplaceAll(s, "\n", " ")
	return strings.Join(strings.Fields(s), " ")
}

func markdownSafe(s string) string {
	return strings.ReplaceAll(s, "```", "'''")
}

func feedbackEnv() (repo, token string) {
	return strings.TrimSpace(os.Getenv(feedbackRepoEnv)), strings.TrimSpace(os.Getenv(feedbackTokenEnv))
}

// feedbackEndpointConfigLocked 与 feedbackEndpointConfig 同义,但要求调用方已持有 cfgMu。
// 优先级:环境变量 > 运行期配置(config.json) > 发布包内置(feedback_builtin.go)。
// Token 来源返回 "env" / "config" / "builtin" / ""。
func (s *Server) feedbackEndpointConfigLocked() (repo, token, tokenSource string) {
	envRepo, envToken := feedbackEnv()
	cfgRepo := strings.TrimSpace(s.cfg.FeedbackRepo)
	cfgToken := strings.TrimSpace(s.cfg.FeedbackToken)
	builtinRepo, builtinToken := builtinFeedbackConfig()

	repo = builtinRepo
	if cfgRepo != "" {
		repo = cfgRepo
	}
	if envRepo != "" {
		repo = envRepo
	}
	if n, ok := normalizeFeedbackRepo(repo); ok {
		repo = n
	}
	switch {
	case envToken != "":
		return repo, envToken, "env"
	case cfgToken != "":
		return repo, cfgToken, "config"
	case builtinToken != "":
		return repo, builtinToken, "builtin"
	default:
		return repo, "", ""
	}
}

// feedbackEndpointConfig 返回当前生效的仓库与 Token 及 Token 来源(env/config/builtin/"")。
func (s *Server) feedbackEndpointConfig() (repo, token, tokenSource string) {
	s.cfgMu.RLock()
	defer s.cfgMu.RUnlock()
	return s.feedbackEndpointConfigLocked()
}

func (s *Server) feedbackConfigured() bool {
	repo, token, _ := s.feedbackEndpointConfig()
	if repo == "" || token == "" {
		return false
	}
	_, ok := normalizeFeedbackRepo(repo)
	return ok
}

func (s *Server) feedbackNowTime() time.Time {
	if s.feedbackNow != nil {
		return s.feedbackNow()
	}
	return time.Now()
}

// checkFeedbackRate 执行「15 秒一条 + 每小时 10 条」的账号级限流。
// 返回 false 时 retryAfter 为建议等待秒数。
func (s *Server) checkFeedbackRate(actor string) (allow bool, retryAfter int) {
	now := s.feedbackNowTime()
	s.feedbackMu.Lock()
	defer s.feedbackMu.Unlock()
	if s.feedbackHits == nil {
		s.feedbackHits = map[string][]time.Time{}
	}
	hits := s.feedbackHits[actor]
	// 清理窗口外的记录。
	cutoff := now.Add(-feedbackHourWindow)
	kept := hits[:0]
	for _, t := range hits {
		if t.After(cutoff) {
			kept = append(kept, t)
		}
	}
	hits = kept
	if len(hits) > 0 {
		if wait := feedbackMinInterval - now.Sub(hits[len(hits)-1]); wait > 0 {
			sec := int((wait + time.Second - 1) / time.Second)
			if sec < 1 {
				sec = 1
			}
			s.feedbackHits[actor] = hits
			return false, sec
		}
	}
	if len(hits) >= feedbackMaxPerHour {
		wait := hits[0].Add(feedbackHourWindow).Sub(now)
		sec := int((wait + time.Second - 1) / time.Second)
		if sec < 1 {
			sec = 1
		}
		s.feedbackHits[actor] = hits
		return false, sec
	}
	s.feedbackHits[actor] = append(hits, now)
	return true, 0
}

func feedbackActorKey(r *http.Request) string {
	if u := userFrom(r); u != nil {
		if u.UserID != "" {
			return "u:" + u.UserID
		}
		return "u:" + u.Username
	}
	return "ip:" + clientIP(r)
}

// handleFeedbackStatus GET /api/feedback/status — 任意登录角色可读。
// 只暴露仓库地址与是否可用,不暴露 Token。
func (s *Server) handleFeedbackStatus(w http.ResponseWriter, _ *http.Request) {
	repo, token, source := s.feedbackEndpointConfig()
	configured := false
	if repo != "" && token != "" {
		if n, ok := normalizeFeedbackRepo(repo); ok {
			repo = n
			configured = true
		}
	}
	resp := map[string]any{
		"configured":  configured,
		"repo":        repo,
		"repoUrl":     "",
		"issuesUrl":   "",
		"tokenSource": source,
	}
	if repo != "" {
		resp["repoUrl"] = "https://github.com/" + repo
		resp["issuesUrl"] = "https://github.com/" + repo + "/issues"
	}
	writeJSON(w, http.StatusOK, resp)
}

// handleFeedbackSubmit POST /api/feedback — 任意登录角色可提交(含 viewer)。
func (s *Server) handleFeedbackSubmit(w http.ResponseWriter, r *http.Request) {
	var req feedbackSubmitRequest
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}

	category, ok := feedbackCategories[strings.TrimSpace(req.Category)]
	if !ok {
		writeErr(w, http.StatusBadRequest, "反馈分类无效")
		return
	}
	title := singleLine(req.Title)
	content := strings.TrimSpace(req.Content)
	contact := singleLine(req.Contact)
	platform := strings.ToLower(strings.TrimSpace(req.Platform))
	if platform != "web" && platform != "android" {
		writeErr(w, http.StatusBadRequest, "客户端平台无效")
		return
	}
	clientVersion := singleLine(req.ClientVersion)
	diagnostics := strings.TrimSpace(req.Diagnostics)

	switch {
	case runeLen(title) < feedbackTitleMin:
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("标题至少 %d 个字", feedbackTitleMin))
		return
	case runeLen(title) > feedbackTitleMax:
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("标题不能超过 %d 个字", feedbackTitleMax))
		return
	case runeLen(content) < feedbackContentMin:
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("描述至少 %d 个字，写清楚复现步骤或你的建议", feedbackContentMin))
		return
	case runeLen(content) > feedbackContentMax:
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("描述不能超过 %d 个字", feedbackContentMax))
		return
	case runeLen(contact) > feedbackContactMax:
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("联系方式不能超过 %d 个字", feedbackContactMax))
		return
	case runeLen(clientVersion) > 40:
		clientVersion = truncateRunes(clientVersion, 40)
	case runeLen(diagnostics) > feedbackDiagMax:
		diagnostics = truncateRunes(diagnostics, feedbackDiagMax)
	}

	repo, token, _ := s.feedbackEndpointConfig()
	if repo == "" || token == "" {
		writeErr(w, http.StatusServiceUnavailable, "反馈通道尚未配置，请联系管理员在「系统设置 → 反馈与建议」中配置 GitHub 仓库与 Token")
		return
	}
	if n, ok := normalizeFeedbackRepo(repo); ok {
		repo = n
	} else {
		writeErr(w, http.StatusServiceUnavailable, "反馈仓库配置无效，请联系管理员检查 GitHub 仓库格式")
		return
	}

	if allow, retry := s.checkFeedbackRate(feedbackActorKey(r)); !allow {
		w.Header().Set("Retry-After", fmt.Sprintf("%d", retry))
		writeErr(w, http.StatusTooManyRequests, fmt.Sprintf("提交太频繁，请 %d 秒后再试", retry))
		return
	}

	issueTitle := fmt.Sprintf("[用户反馈][%s] %s", category.Tag, title)
	issueBody := s.buildFeedbackIssueBody(r, category.Label, title, content, contact, platform, clientVersion, diagnostics)

	meta, err := s.createGitHubIssue(r.Context(), repo, token, issueTitle, issueBody)
	if err != nil {
		var ghErr *feedbackGitHubError
		if errors.As(err, &ghErr) {
			switch ghErr.Status {
			case http.StatusTooManyRequests:
				writeErr(w, http.StatusTooManyRequests, "GitHub 请求过于频繁，请稍后再试")
			case http.StatusBadGateway:
				writeErr(w, http.StatusBadGateway, "无法连接 GitHub，请检查服务端网络后重试")
			case http.StatusGatewayTimeout:
				writeErr(w, http.StatusGatewayTimeout, "连接 GitHub 超时，请稍后重试")
			default:
				writeErr(w, http.StatusBadGateway, ghErr.ClientMessage)
			}
			return
		}
		writeErr(w, http.StatusBadGateway, "反馈提交失败，请稍后重试")
		return
	}

	s.recordFeedbackHistory(r, feedbackHistoryEntry{
		Number:        meta.Number,
		URL:           meta.HTMLURL,
		Repo:          repo,
		Category:      strings.TrimSpace(req.Category),
		CategoryLabel: category.Label,
		Title:         title,
		Platform:      platform,
		ClientVersion: clientVersion,
		CreatedAt:     s.feedbackNowTime().UnixMilli(),
	})

	writeJSON(w, http.StatusCreated, map[string]any{
		"ok":     true,
		"number": meta.Number,
		"url":    meta.HTMLURL,
		"repo":   repo,
	})
}

// buildFeedbackIssueBody 拼装 GitHub Issue 正文(不含仓库 Token/访问令牌)。
func (s *Server) buildFeedbackIssueBody(
	r *http.Request,
	category, title, content, contact, platform, clientVersion, diagnostics string,
) string {
	platformLabel := "Web 管理端"
	if platform == "android" {
		platformLabel = "Android 客户端"
	}
	submitter := "单用户模式"
	if u := userFrom(r); u != nil {
		submitter = u.Username
		if u.Role != "" {
			submitter += "（" + u.Role + "）"
		}
	}
	if clientVersion == "" {
		clientVersion = "未知"
	}
	var b strings.Builder
	b.WriteString("### 用户反馈\n\n")
	fmt.Fprintf(&b, "- **分类**：%s\n", category)
	fmt.Fprintf(&b, "- **标题**：%s\n", title)
	fmt.Fprintf(&b, "- **提交者**：%s\n", submitter)
	fmt.Fprintf(&b, "- **来源**：%s %s\n", platformLabel, clientVersion)
	fmt.Fprintf(&b, "- **服务端版本**：%s\n", Version)
	fmt.Fprintf(&b, "- **提交时间**：%s\n", s.feedbackNowTime().Format("2006-01-02 15:04:05 MST"))
	if contact != "" {
		fmt.Fprintf(&b, "- **联系方式**：%s\n", contact)
	}
	b.WriteString("\n---\n\n### 详细描述\n\n")
	b.WriteString(markdownSafe(content))
	b.WriteString("\n")
	if diagnostics != "" {
		b.WriteString("\n### 诊断信息\n\n```\n")
		b.WriteString(markdownSafe(diagnostics))
		if !strings.HasSuffix(diagnostics, "\n") {
			b.WriteString("\n")
		}
		b.WriteString("```\n")
	}
	return b.String()
}

type feedbackGitHubError struct {
	Status        int
	ClientMessage string
	Upstream      int
}

func (e *feedbackGitHubError) Error() string {
	return fmt.Sprintf("github issue create failed: status=%d upstream=%d", e.Status, e.Upstream)
}

func feedbackGitHubMessage(status int, rateLimited bool) string {
	switch {
	case rateLimited:
		return "GitHub 请求过于频繁，请稍后再试"
	case status == http.StatusUnauthorized || status == http.StatusForbidden:
		return "反馈通道认证失败，请联系管理员检查 GitHub Token 是否有该仓库的 Issues 写权限"
	case status == http.StatusNotFound:
		return "反馈仓库不存在，或 GitHub Token 无权访问该仓库，请联系管理员检查配置"
	case status == http.StatusUnprocessableEntity:
		return "GitHub 拒绝了这条反馈（可能是内容或仓库设置限制），请稍后重试或联系管理员"
	default:
		return "GitHub 暂时无法处理这条反馈，请稍后重试"
	}
}

// createGitHubIssue 调用 GitHub REST API 创建 Issue。
// 测试可通过 s.feedbackAPIBase 指向 httptest 服务;s.feedbackHTTP 可替换客户端。
func (s *Server) createGitHubIssue(ctx context.Context, repo, token, title, body string) (feedbackIssueMeta, error) {
	var meta feedbackIssueMeta
	payload, err := json.Marshal(map[string]string{"title": title, "body": body})
	if err != nil {
		return meta, err
	}
	base := strings.TrimRight(s.feedbackAPIBase, "/")
	if base == "" {
		base = "https://api.github.com"
	}
	ctx, cancel := context.WithTimeout(ctx, feedbackHTTPTimeout)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, base+"/repos/"+repo+"/issues", bytes.NewReader(payload))
	if err != nil {
		return meta, err
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Accept", "application/vnd.github+json")
	req.Header.Set("X-GitHub-Api-Version", "2022-11-28")
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("User-Agent", "LinNasPro-Feedback")

	client := s.feedbackHTTP
	if client == nil {
		client = &http.Client{Timeout: feedbackHTTPTimeout}
	}
	resp, err := client.Do(req)
	if err != nil {
		msg := "无法连接 GitHub，请检查服务端网络后重试"
		if errors.Is(err, context.DeadlineExceeded) || errors.Is(ctx.Err(), context.DeadlineExceeded) {
			msg = "连接 GitHub 超时，请稍后重试"
			log.Printf("feedback: GitHub 请求超时")
			return meta, &feedbackGitHubError{Status: http.StatusGatewayTimeout, ClientMessage: msg}
		}
		log.Printf("feedback: GitHub 请求失败: %v", err)
		return meta, &feedbackGitHubError{Status: http.StatusBadGateway, ClientMessage: msg}
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, feedbackMaxRespBody))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		rateLimited := resp.StatusCode == http.StatusTooManyRequests ||
			(resp.StatusCode == http.StatusForbidden && resp.Header.Get("X-RateLimit-Remaining") == "0")
		// 日志只记状态码与是否限流,不打印响应正文(可能含仓库内部信息)。
		log.Printf("feedback: GitHub 创建 Issue 失败 status=%d rateLimited=%v", resp.StatusCode, rateLimited)
		return meta, &feedbackGitHubError{
			Status:        resp.StatusCode,
			Upstream:      resp.StatusCode,
			ClientMessage: feedbackGitHubMessage(resp.StatusCode, rateLimited),
		}
	}
	var parsed struct {
		Number  int    `json:"number"`
		HTMLURL string `json:"html_url"`
	}
	if err := json.Unmarshal(raw, &parsed); err != nil || parsed.HTMLURL == "" {
		log.Printf("feedback: GitHub 返回无法解析")
		return meta, &feedbackGitHubError{Status: http.StatusBadGateway, ClientMessage: "GitHub 返回异常，请稍后重试"}
	}
	meta.Number = parsed.Number
	meta.HTMLURL = parsed.HTMLURL
	return meta, nil
}
