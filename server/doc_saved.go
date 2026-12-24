package main

import (
	"encoding/json"
	"errors"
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

// 文档 / 小说书签与书单跨设备同步(DataDir/doc_saved.json)。
// 按账号隔离;书签按 id 做条目级 last-write-wins(at,含删除墓碑),
// 书单按 id 做整单 last-write-wins(updatedAt,含删除墓碑);时间均为客户端毫秒时间戳。
const (
	docSavedMaxBookmarks   = 800 // 含墓碑
	docSavedMaxLists       = 60  // 含墓碑
	docSavedMaxItems       = 200 // 每个书单内条目
	docSavedMaxID          = 128
	docSavedMaxName        = 160
	docSavedMaxSnippet     = 240
	docSavedMaxListName    = 24
	docSavedSaveInterval   = 2 * time.Second
	docSavedMaxRequestBody = 2 << 20
)

type docSavedBookmark struct {
	ID           string `json:"id"`
	VPath        string `json:"vpath"`
	Name         string `json:"name,omitempty"`
	Page         int    `json:"page,omitempty"`
	Pct          int    `json:"pct,omitempty"`
	Chapter      int    `json:"chapter,omitempty"`
	Para         int    `json:"para,omitempty"`
	ChapterTitle string `json:"chapterTitle,omitempty"`
	Snippet      string `json:"snippet,omitempty"`
	Platform     string `json:"platform,omitempty"`
	At           int64  `json:"at"`
	Deleted      bool   `json:"deleted,omitempty"`
	Updated      int64  `json:"updated,omitempty"`
}

type docSavedListItem struct {
	Path    string `json:"path"`
	Name    string `json:"name,omitempty"`
	Size    int64  `json:"size,omitempty"`
	ModTime int64  `json:"modTime,omitempty"`
	Page    int    `json:"page,omitempty"`
	Pct     int    `json:"pct,omitempty"`
	At      int64  `json:"at"`
}

type docSavedList struct {
	ID        string             `json:"id"`
	Name      string             `json:"name,omitempty"`
	CreatedAt int64              `json:"createdAt,omitempty"`
	UpdatedAt int64              `json:"updatedAt"`
	Deleted   bool               `json:"deleted,omitempty"`
	Items     []docSavedListItem `json:"items,omitempty"`
}

type docSavedPayload struct {
	Bookmarks []docSavedBookmark `json:"bookmarks"`
	BookLists []docSavedList     `json:"booklists"`
}

type docSavedUser struct {
	Bookmarks map[string]docSavedBookmark `json:"bookmarks,omitempty"`
	BookLists map[string]docSavedList     `json:"booklists,omitempty"`
}

type docSavedDoc struct {
	Users map[string]*docSavedUser `json:"users"`
}

type docSavedStore struct {
	mu           sync.Mutex
	users        map[string]*docSavedUser
	path         string
	lastSave     time.Time
	dirty        bool
	saveInterval time.Duration
	saveTimer    *time.Timer
}

func newDocSavedStore(dataDir string) *docSavedStore {
	st := &docSavedStore{
		users:        map[string]*docSavedUser{},
		path:         filepath.Join(dataDir, "doc_saved.json"),
		saveInterval: docSavedSaveInterval,
	}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc docSavedDoc
		if json.Unmarshal(raw, &doc) == nil && doc.Users != nil {
			for k, u := range doc.Users {
				if u == nil {
					continue
				}
				if u.Bookmarks == nil {
					u.Bookmarks = map[string]docSavedBookmark{}
				}
				if u.BookLists == nil {
					u.BookLists = map[string]docSavedList{}
				}
				st.users[k] = u
			}
		}
	}
	return st
}

func (p *docSavedStore) saveLocked(force bool) error {
	interval := p.saveInterval
	if interval <= 0 {
		interval = docSavedSaveInterval
	}
	if !force && time.Since(p.lastSave) < interval {
		p.dirty = true
		// 合并写盘不能只靠下一次请求触发：同步结束后若长时间没有新请求，
		// 内存里的墓碑/书签会一直不落盘，异常退出就会丢。安排一次延迟落盘。
		if p.saveTimer == nil {
			wait := interval - time.Since(p.lastSave)
			if wait < 0 {
				wait = 0
			}
			p.saveTimer = time.AfterFunc(wait, func() {
				p.mu.Lock()
				defer p.mu.Unlock()
				p.saveTimer = nil
				if p.dirty {
					_ = p.saveLocked(true)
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
	raw, err := json.MarshalIndent(docSavedDoc{Users: p.users}, "", "  ")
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

func (p *docSavedStore) flush() error {
	if p == nil {
		return nil
	}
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

func truncRunes(s string, max int) string {
	s = strings.TrimSpace(s)
	if max <= 0 || utf8.RuneCountInString(s) <= max {
		return s
	}
	r := []rune(s)
	return string(r[:max])
}

func clampSavedAt(at int64, now time.Time) int64 {
	nowMs := now.UnixMilli()
	if at <= 0 || at > nowMs+24*3600*1000 {
		return nowMs
	}
	return at
}

func normalizeDocSavedPayload(in docSavedPayload, now time.Time) (docSavedPayload, error) {
	out := docSavedPayload{}
	seenBm := map[string]bool{}
	for _, b := range in.Bookmarks {
		b.ID = truncRunes(b.ID, docSavedMaxID)
		if b.ID == "" || seenBm[b.ID] {
			continue
		}
		seenBm[b.ID] = true
		if b.Deleted {
			if b.VPath != "" && !validDocProgressPath(b.VPath) {
				return docSavedPayload{}, errors.New("书签 vpath 不合法")
			}
		} else if !validDocProgressPath(b.VPath) {
			return docSavedPayload{}, errors.New("书签 vpath 不合法")
		}
		b.Name = truncRunes(b.Name, docSavedMaxName)
		b.ChapterTitle = truncRunes(b.ChapterTitle, docSavedMaxName)
		b.Snippet = truncRunes(b.Snippet, docSavedMaxSnippet)
		if b.Platform != "web" && b.Platform != "android" {
			b.Platform = ""
		}
		if b.Page < 0 {
			b.Page = 0
		}
		if b.Pct < 0 {
			b.Pct = 0
		} else if b.Pct > 100 {
			b.Pct = 100
		}
		if b.Chapter < 0 {
			b.Chapter = 0
		}
		if b.Para < 0 {
			b.Para = 0
		}
		b.At = clampSavedAt(b.At, now)
		out.Bookmarks = append(out.Bookmarks, b)
		if len(out.Bookmarks) >= docSavedMaxBookmarks {
			break
		}
	}
	seenList := map[string]bool{}
	for _, l := range in.BookLists {
		l.ID = truncRunes(l.ID, docSavedMaxID)
		if l.ID == "" || seenList[l.ID] {
			continue
		}
		seenList[l.ID] = true
		l.Name = truncRunes(l.Name, docSavedMaxListName)
		if !l.Deleted && l.Name == "" {
			return docSavedPayload{}, errors.New("书单名称不能为空")
		}
		l.UpdatedAt = clampSavedAt(l.UpdatedAt, now)
		if l.CreatedAt <= 0 || l.CreatedAt > now.UnixMilli()+24*3600*1000 {
			l.CreatedAt = l.UpdatedAt
		}
		if l.Deleted {
			l.Items = nil
		} else {
			items := make([]docSavedListItem, 0, len(l.Items))
			seenPath := map[string]bool{}
			for _, it := range l.Items {
				if !validDocProgressPath(it.Path) || seenPath[it.Path] {
					continue
				}
				seenPath[it.Path] = true
				it.Name = truncRunes(it.Name, docSavedMaxName)
				if it.Size < 0 {
					it.Size = 0
				}
				if it.ModTime < 0 {
					it.ModTime = 0
				}
				if it.Page < 0 {
					it.Page = 0
				}
				if it.Pct < 0 {
					it.Pct = 0
				} else if it.Pct > 100 {
					it.Pct = 100
				}
				it.At = clampSavedAt(it.At, now)
				items = append(items, it)
				if len(items) >= docSavedMaxItems {
					break
				}
			}
			l.Items = items
		}
		out.BookLists = append(out.BookLists, l)
		if len(out.BookLists) >= docSavedMaxLists {
			break
		}
	}
	return out, nil
}

func (p *docSavedStore) snapshotLocked(u *docSavedUser) docSavedPayload {
	out := docSavedPayload{Bookmarks: []docSavedBookmark{}, BookLists: []docSavedList{}}
	if u == nil {
		return out
	}
	for _, b := range u.Bookmarks {
		out.Bookmarks = append(out.Bookmarks, b)
	}
	sort.SliceStable(out.Bookmarks, func(i, j int) bool {
		if out.Bookmarks[i].At != out.Bookmarks[j].At {
			return out.Bookmarks[i].At > out.Bookmarks[j].At
		}
		return out.Bookmarks[i].ID < out.Bookmarks[j].ID
	})
	for _, l := range u.BookLists {
		if l.Items == nil {
			l.Items = []docSavedListItem{}
		}
		out.BookLists = append(out.BookLists, l)
	}
	sort.SliceStable(out.BookLists, func(i, j int) bool {
		if out.BookLists[i].UpdatedAt != out.BookLists[j].UpdatedAt {
			return out.BookLists[i].UpdatedAt > out.BookLists[j].UpdatedAt
		}
		return out.BookLists[i].ID < out.BookLists[j].ID
	})
	return out
}

func pruneBookmarkMap(m map[string]docSavedBookmark) {
	if len(m) <= docSavedMaxBookmarks {
		return
	}
	type pair struct {
		id string
		at int64
	}
	arr := make([]pair, 0, len(m))
	for id, b := range m {
		arr = append(arr, pair{id, b.At})
	}
	sort.SliceStable(arr, func(i, j int) bool {
		if arr[i].at != arr[j].at {
			return arr[i].at > arr[j].at
		}
		return arr[i].id < arr[j].id
	})
	for _, x := range arr[docSavedMaxBookmarks:] {
		delete(m, x.id)
	}
}

func pruneListMap(m map[string]docSavedList) {
	if len(m) <= docSavedMaxLists {
		return
	}
	type pair struct {
		id string
		at int64
	}
	arr := make([]pair, 0, len(m))
	for id, l := range m {
		arr = append(arr, pair{id, l.UpdatedAt})
	}
	sort.SliceStable(arr, func(i, j int) bool {
		if arr[i].at != arr[j].at {
			return arr[i].at > arr[j].at
		}
		return arr[i].id < arr[j].id
	})
	for _, x := range arr[docSavedMaxLists:] {
		delete(m, x.id)
	}
}

// merge 把客户端推送的增量按 LWW 合并进账号存储并返回合并后的全量(含墓碑)。
func (p *docSavedStore) merge(user string, in docSavedPayload, now time.Time) (docSavedPayload, error) {
	in, err := normalizeDocSavedPayload(in, now)
	if err != nil {
		return docSavedPayload{}, err
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	u := p.users[user]
	if u == nil {
		u = &docSavedUser{Bookmarks: map[string]docSavedBookmark{}, BookLists: map[string]docSavedList{}}
		p.users[user] = u
	}
	if u.Bookmarks == nil {
		u.Bookmarks = map[string]docSavedBookmark{}
	}
	if u.BookLists == nil {
		u.BookLists = map[string]docSavedList{}
	}
	nowMs := now.UnixMilli()
	for _, b := range in.Bookmarks {
		prev, ok := u.Bookmarks[b.ID]
		if ok && prev.At >= b.At {
			continue
		}
		if b.Deleted {
			if b.VPath == "" {
				if ok {
					b.VPath = prev.VPath
				}
				if b.Name == "" {
					if ok {
						b.Name = prev.Name
					}
				}
			}
		}
		b.Updated = nowMs
		u.Bookmarks[b.ID] = b
	}
	pruneBookmarkMap(u.Bookmarks)
	for _, l := range in.BookLists {
		prev, ok := u.BookLists[l.ID]
		if ok && prev.UpdatedAt >= l.UpdatedAt {
			continue
		}
		if l.Deleted {
			if l.Name == "" && ok {
				l.Name = prev.Name
			}
			l.Items = nil
		}
		u.BookLists[l.ID] = l
	}
	pruneListMap(u.BookLists)
	if err := p.saveLocked(false); err != nil {
		log.Printf("保存书签/书单同步数据失败: %v", err)
	}
	return p.snapshotLocked(u), nil
}

func (p *docSavedStore) snapshot(user string) docSavedPayload {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.snapshotLocked(p.users[user])
}

// GET /api/doc/saved 返回当前账号全部书签与书单(含删除墓碑,客户端按 deleted 过滤)。
func (s *Server) handleDocSavedGet(w http.ResponseWriter, r *http.Request) {
	if s.docSaved == nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]string{"error": "书签同步服务未就绪"})
		return
	}
	writeJSON(w, http.StatusOK, s.docSaved.snapshot(playbackUserKey(r)))
}

// POST /api/doc/saved 增量合并书签/书单并返回合并后的全量状态。
func (s *Server) handleDocSavedSync(w http.ResponseWriter, r *http.Request) {
	if s.docSaved == nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]string{"error": "书签同步服务未就绪"})
		return
	}
	var req docSavedPayload
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, docSavedMaxRequestBody))
	if err := dec.Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "请求体不是合法 JSON"})
		return
	}
	out, err := s.docSaved.merge(playbackUserKey(r), req, time.Now())
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":        true,
		"bookmarks": out.Bookmarks,
		"booklists": out.BookLists,
	})
}
