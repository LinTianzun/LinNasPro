package main

import (
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"sync"
)

// 用户反馈提交记录（按账号隔离，DataDir/feedback_history.json）。
// 用于「我的反馈」：提交成功后记录 Issue 编号与链接，客户端可回看自己提过什么。
// 只保存元数据（分类、标题、平台、版本、Issue 编号/链接），不落盘联系方式与诊断信息。
const feedbackHistoryMaxPerUser = 100

type feedbackHistoryEntry struct {
	ID            string `json:"id"`
	Number        int    `json:"number"`
	URL           string `json:"url"`
	Repo          string `json:"repo"`
	Category      string `json:"category"`
	CategoryLabel string `json:"categoryLabel,omitempty"`
	Title         string `json:"title"`
	Platform      string `json:"platform"`
	ClientVersion string `json:"clientVersion,omitempty"`
	CreatedAt     int64  `json:"createdAt"`
}

type feedbackHistoryDoc struct {
	Users map[string][]feedbackHistoryEntry `json:"users"`
}

type feedbackHistoryStore struct {
	mu    sync.Mutex
	path  string
	users map[string][]feedbackHistoryEntry
}

func newFeedbackHistoryStore(dataDir string) *feedbackHistoryStore {
	st := &feedbackHistoryStore{
		path:  filepath.Join(dataDir, "feedback_history.json"),
		users: map[string][]feedbackHistoryEntry{},
	}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc feedbackHistoryDoc
		if json.Unmarshal(raw, &doc) == nil && doc.Users != nil {
			st.users = doc.Users
		}
	}
	return st
}

func (p *feedbackHistoryStore) saveLocked() error {
	raw, err := json.MarshalIndent(feedbackHistoryDoc{Users: p.users}, "", "  ")
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(p.path), 0o755); err != nil {
		return err
	}
	tmp := p.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, p.path)
}

// add 把新反馈放到最前，并按账号裁剪到上限。
func (p *feedbackHistoryStore) add(actor string, e feedbackHistoryEntry) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if actor == "" {
		return nil
	}
	if p.users == nil {
		p.users = map[string][]feedbackHistoryEntry{}
	}
	list := append([]feedbackHistoryEntry{e}, p.users[actor]...)
	if len(list) > feedbackHistoryMaxPerUser {
		list = list[:feedbackHistoryMaxPerUser]
	}
	p.users[actor] = list
	return p.saveLocked()
}

func (p *feedbackHistoryStore) list(actor string) []feedbackHistoryEntry {
	p.mu.Lock()
	defer p.mu.Unlock()
	src := p.users[actor]
	out := make([]feedbackHistoryEntry, len(src))
	copy(out, src)
	if out == nil {
		out = []feedbackHistoryEntry{}
	}
	return out
}

// handleFeedbackHistory GET /api/feedback/history — 返回当前账号提交过的反馈（最新在前）。
func (s *Server) handleFeedbackHistory(w http.ResponseWriter, r *http.Request) {
	entries := []feedbackHistoryEntry{}
	if s.feedbackHistory != nil {
		entries = s.feedbackHistory.list(feedbackActorKey(r))
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": entries})
}

func (s *Server) recordFeedbackHistory(r *http.Request, e feedbackHistoryEntry) {
	if s.feedbackHistory == nil {
		return
	}
	e.ID = fmt.Sprintf("%d-%d", e.CreatedAt, e.Number)
	if err := s.feedbackHistory.add(feedbackActorKey(r), e); err != nil {
		log.Printf("feedback: 写入反馈历史失败: %v", err)
	}
}
