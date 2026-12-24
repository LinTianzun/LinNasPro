package main

import (
	"encoding/json"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

// 文档 / 小说阅读进度跨设备同步(DataDir/doc_progress.json)。
// 按账号隔离,结构兼容 Android 的 NovelBookMeta 与 Web 的 DocProgressEntry:
// vpath 为唯一键,at 为客户端最后阅读时间(毫秒),用于 last-write-wins 合并。
const (
	docProgressMaxPerUser   = 1000
	docProgressMaxVPath     = 4096
	docProgressMaxTitle     = 160 // 字符数(非字节),防止异常长标题撑大 JSON
	docProgressSaveInterval = 2 * time.Second
)

type docProgressEntry struct {
	VPath        string `json:"vpath"`
	Chapter      int    `json:"chapter"`
	Para         int    `json:"para"`
	Page         int    `json:"page,omitempty"`
	Pct          int    `json:"pct"`
	ChapterTitle string `json:"chapterTitle,omitempty"`
	Mode         string `json:"mode,omitempty"`
	// Platform 标记最后写入端(web | android):同端可直接用 page / para 精确恢复,
	// 跨端则用 pct 换算,避免把 Web 的全文页码当成 Android 的章内页号。
	Platform     string `json:"platform,omitempty"`
	Words        int    `json:"words,omitempty"`
	ChapterCount int    `json:"chapterCount,omitempty"`
	// At 为客户端最后阅读时间(毫秒);Updated 为服务端写入时间(毫秒)。
	At      int64 `json:"at"`
	Updated int64 `json:"updated"`
}

type docProgressDoc struct {
	Users map[string][]docProgressEntry `json:"users"`
}

type docProgressStore struct {
	mu           sync.Mutex
	users        map[string][]docProgressEntry
	path         string
	lastSave     time.Time
	dirty        bool
	saveInterval time.Duration
	saveTimer    *time.Timer
}

func newDocProgressStore(dataDir string) *docProgressStore {
	st := &docProgressStore{
		users:        map[string][]docProgressEntry{},
		path:         filepath.Join(dataDir, "doc_progress.json"),
		saveInterval: docProgressSaveInterval,
	}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc docProgressDoc
		if json.Unmarshal(raw, &doc) == nil && doc.Users != nil {
			st.users = doc.Users
		}
	}
	return st
}

func (p *docProgressStore) saveLocked(force bool) error {
	interval := p.saveInterval
	if interval <= 0 {
		interval = docProgressSaveInterval
	}
	if !force && time.Since(p.lastSave) < interval {
		p.dirty = true
		// 不能只标脏等下一次请求:用户读完直接退出时,最后一次进度可能永远不落盘。
		// 到窗口后由定时器补写一次(与 doc_saved / playback 的合并写盘策略一致)。
		if p.saveTimer == nil {
			wait := interval - time.Since(p.lastSave)
			if wait < 0 {
				wait = 0
			}
			p.saveTimer = time.AfterFunc(wait, func() {
				p.mu.Lock()
				defer p.mu.Unlock()
				p.saveTimer = nil
				if !p.dirty {
					return
				}
				if err := p.saveLocked(true); err != nil {
					log.Printf("阅读进度延后落盘失败: %v", err)
				}
			})
		}
		return nil
	}
	if p.saveTimer != nil {
		p.saveTimer.Stop()
		p.saveTimer = nil
	}
	p.lastSave = time.Now()
	raw, err := json.MarshalIndent(docProgressDoc{Users: p.users}, "", "  ")
	if err != nil {
		p.dirty = true
		return err
	}
	tmp := p.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		p.dirty = true
		return err
	}
	if err := os.Rename(tmp, p.path); err != nil {
		p.dirty = true
		return err
	}
	p.dirty = false
	return nil
}

// flush 把尚未落盘的进度强制写盘,供进程退出前兜底。
func (p *docProgressStore) flush() error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.saveTimer != nil {
		p.saveTimer.Stop()
		p.saveTimer = nil
	}
	if !p.dirty {
		return nil
	}
	return p.saveLocked(true)
}

func validDocProgressPath(vpath string) bool {
	return vpath != "" && len(vpath) <= docProgressMaxVPath &&
		strings.HasPrefix(vpath, "/") && !strings.Contains(vpath, "..") &&
		!strings.ContainsAny(vpath, "\x00\r\n")
}

func clampDocProgressEntry(e docProgressEntry, now time.Time) docProgressEntry {
	if e.Chapter < 0 {
		e.Chapter = 0
	}
	if e.Para < 0 {
		e.Para = 0
	}
	if e.Page < 0 {
		e.Page = 0
	}
	if e.Pct < 0 {
		e.Pct = 0
	} else if e.Pct > 100 {
		e.Pct = 100
	}
	if e.Words < 0 {
		e.Words = 0
	}
	if e.ChapterCount < 0 {
		e.ChapterCount = 0
	}
	if e.Mode != "Scroll" && e.Mode != "Horizontal" && e.Mode != "Vertical" &&
		e.Mode != "Novel" && e.Mode != "Paged" {
		e.Mode = ""
	}
	if e.Platform != "web" && e.Platform != "android" {
		e.Platform = ""
	}
	if utf8.RuneCountInString(e.ChapterTitle) > docProgressMaxTitle {
		r := []rune(e.ChapterTitle)
		e.ChapterTitle = string(r[:docProgressMaxTitle])
	}
	nowMs := now.UnixMilli()
	// 客户端时钟明显超前(>24h)时以服务端时间为准,避免一台设备把后续同步永久压住。
	if e.At <= 0 || e.At > nowMs+int64(24*time.Hour/time.Millisecond) {
		e.At = nowMs
	}
	return e
}

func (p *docProgressStore) get(user, vpath string) (docProgressEntry, bool) {
	p.mu.Lock()
	defer p.mu.Unlock()
	for _, e := range p.users[user] {
		if e.VPath == vpath {
			return e, true
		}
	}
	return docProgressEntry{}, false
}

// set 写入当前账号的阅读进度。按 at 做 last-write-wins:比现有记录旧的写入被拒绝,
// 返回现有记录与 accepted=false,让客户端把较新一份拉回去对齐。
func (p *docProgressStore) set(user string, in docProgressEntry) (docProgressEntry, bool) {
	in = clampDocProgressEntry(in, time.Now())
	p.mu.Lock()
	defer p.mu.Unlock()
	list := p.users[user]
	idx := -1
	for i := range list {
		if list[i].VPath == in.VPath {
			idx = i
			break
		}
	}
	if idx >= 0 && list[idx].At > in.At {
		return list[idx], false
	}
	e := in
	e.Updated = time.Now().UnixMilli()
	if idx >= 0 {
		list[idx] = e
	} else {
		list = append(list, e)
	}
	if len(list) > docProgressMaxPerUser {
		sort.SliceStable(list, func(i, j int) bool { return list[i].At > list[j].At })
		list = list[:docProgressMaxPerUser]
	}
	p.users[user] = list
	if err := p.saveLocked(false); err != nil {
		log.Printf("阅读进度落盘失败: %v", err)
	}
	return e, true
}

// list 返回当前账号的全部阅读进度副本(按 at 倒序)。
func (p *docProgressStore) list(user string) []docProgressEntry {
	p.mu.Lock()
	defer p.mu.Unlock()
	out := append([]docProgressEntry(nil), p.users[user]...)
	sort.SliceStable(out, func(i, j int) bool { return out[i].At > out[j].At })
	return out
}

// GET /api/doc/progress?vpath=... 返回单条进度;不带 vpath 时返回当前账号全部进度。
func (s *Server) handleDocProgressGet(w http.ResponseWriter, r *http.Request) {
	if s.docProgress == nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]string{"error": "阅读进度服务未就绪"})
		return
	}
	user := playbackUserKey(r)
	vpath := r.URL.Query().Get("vpath")
	if vpath != "" {
		if !validDocProgressPath(vpath) {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": "vpath 不合法"})
			return
		}
		if e, ok := s.docProgress.get(user, vpath); ok {
			writeJSON(w, http.StatusOK, map[string]any{"found": true, "progress": e})
		} else {
			writeJSON(w, http.StatusOK, map[string]any{"found": false})
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": s.docProgress.list(user)})
}

// POST /api/doc/progress 保存当前账号的阅读进度(last-write-wins by at)。
func (s *Server) handleDocProgressSet(w http.ResponseWriter, r *http.Request) {
	if s.docProgress == nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]string{"error": "阅读进度服务未就绪"})
		return
	}
	var req docProgressEntry
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 16<<10)).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "请求体不是合法 JSON"})
		return
	}
	if !validDocProgressPath(req.VPath) {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "vpath 不合法"})
		return
	}
	e, accepted := s.docProgress.set(playbackUserKey(r), req)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "accepted": accepted, "progress": e})
}
