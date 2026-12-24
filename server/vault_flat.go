package main

import (
	"net/http"
	"sort"
	"strconv"
	"strings"
)

// vaultFlatCounts 是「全部文件 / 按类型」左栏数字的权威口径。
// counts 统计的是全量条目(不受本次 q/kind 过滤影响),前端切筛选时数字不会跳。
type vaultFlatCounts struct {
	Dirs  int            `json:"dirs"`
	Files int            `json:"files"`
	Bytes int64          `json:"bytes"`
	Kinds map[string]int `json:"kinds"`
}

// vaultKindOf 与 Web 端 fileKind 对齐:audio 归入 other(左栏没有独立音乐 Tab)。
func vaultKindOf(name string) string {
	i := strings.LastIndex(name, ".")
	if i < 0 {
		return "other"
	}
	ext := strings.ToLower(name[i+1:])
	switch ext {
	case "mp4", "mkv", "avi", "mov", "wmv", "flv", "rmvb", "rm", "webm", "m4v", "ts", "mpg", "mpeg", "3gp":
		return "video"
	case "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "svg", "ico":
		return "image"
	case "txt", "md", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv", "json", "xml", "html", "srt", "ass", "vtt":
		return "doc"
	case "zip", "rar", "7z", "tar", "gz", "bz2", "xz":
		return "archive"
	default:
		return "other"
	}
}

// vaultFlatLimit 默认每页 120 条,上限 500 条;limit=0 表示只要 counts。
const (
	vaultFlatLimit      = 120
	vaultFlatMaxLimit   = 500
	vaultFlatMaxEntries = 20000
)

// handleVaultFlat GET /api/vault/flat?q=&kind=&from=&to=&min=&max=&sort=&order=&offset=&limit=
// 替代前端递归 ls 的 walkVault:服务端一次遍历,返回分页条目 + 全量统计。
func (s *Server) handleVaultFlat(w http.ResponseWriter, r *http.Request) {
	mk, ok := s.vaultRequestKey(w, r)
	if !ok {
		return
	}
	defer zeroKeyBytes(mk)

	q := strings.ToLower(strings.TrimSpace(r.URL.Query().Get("q")))
	kind := r.URL.Query().Get("kind")
	from := queryInt64(r, "from")
	to := queryInt64(r, "to")
	minBytes := queryInt64(r, "min")
	maxBytes := queryInt64(r, "max")
	sortBy := r.URL.Query().Get("sort")
	if sortBy != "size" && sortBy != "mtime" {
		sortBy = "name"
	}
	desc := strings.EqualFold(r.URL.Query().Get("order"), "desc")
	offset := queryInt(r, "offset")
	if offset < 0 {
		offset = 0
	}
	limit := queryInt(r, "limit")
	if r.URL.Query().Get("limit") == "" {
		limit = vaultFlatLimit
	}
	if limit < 0 || limit > vaultFlatMaxLimit {
		limit = vaultFlatMaxLimit
	}

	user := currentUserName(r)
	counts := vaultFlatCounts{Kinds: map[string]int{}}
	all := make([]vaultEntry, 0, vaultFlatLimit)
	// path 可选:只递归遍历该目录(及其子目录),用于目录内递归搜索;
	// 不传时保持旧行为——从根遍历整个保险箱。
	startPath := strings.Trim(strings.TrimSpace(r.URL.Query().Get("path")), "/")
	queue := []string{startPath}
	visited := map[string]bool{}
	for len(queue) > 0 && len(all) < vaultFlatMaxEntries {
		rel := queue[0]
		queue = queue[1:]
		if visited[rel] {
			continue
		}
		visited[rel] = true
		items, err := s.listVaultDir(mk, rel, user)
		if err != nil {
			continue
		}
		for _, e := range items {
			all = append(all, e)
			if e.IsDir {
				counts.Dirs++
				queue = append(queue, e.Path)
				continue
			}
			counts.Files++
			counts.Bytes += e.Size
			counts.Kinds[vaultKindOf(e.Name)]++
			if len(all) >= vaultFlatMaxEntries {
				break
			}
		}
	}

	items := make([]vaultEntry, 0, len(all))
	for _, e := range all {
		if kind != "" {
			if e.IsDir || vaultKindOf(e.Name) != kind {
				continue
			}
		}
		if q != "" && !strings.Contains(strings.ToLower(e.Name), q) && !strings.Contains(strings.ToLower(e.Path), q) {
			continue
		}
		if !e.IsDir {
			if from > 0 && e.ModTime < from {
				continue
			}
			if to > 0 && e.ModTime > to {
				continue
			}
			if minBytes >= 0 && e.Size < minBytes {
				continue
			}
			if maxBytes >= 0 && e.Size > maxBytes {
				continue
			}
		}
		items = append(items, e)
	}
	sort.SliceStable(items, func(i, j int) bool {
		if items[i].IsDir != items[j].IsDir {
			return items[i].IsDir
		}
		switch sortBy {
		case "size":
			if desc {
				return items[i].Size > items[j].Size
			}
			return items[i].Size < items[j].Size
		case "mtime":
			if desc {
				return items[i].ModTime > items[j].ModTime
			}
			return items[i].ModTime < items[j].ModTime
		default:
			if desc {
				return strings.ToLower(items[i].Name) > strings.ToLower(items[j].Name)
			}
			return strings.ToLower(items[i].Name) < strings.ToLower(items[j].Name)
		}
	})
	total := len(items)
	page := []vaultEntry{}
	if limit > 0 && offset < total {
		end := offset + limit
		if end > total {
			end = total
		}
		page = items[offset:end]
	}
	writeJSON(w, 200, map[string]any{
		"items":  page,
		"total":  total,
		"offset": offset,
		"limit":  limit,
		"counts": counts,
	})
}

func queryInt(r *http.Request, key string) int {
	n, err := strconv.Atoi(strings.TrimSpace(r.URL.Query().Get(key)))
	if err != nil {
		return 0
	}
	return n
}

func queryInt64(r *http.Request, key string) int64 {
	n, err := strconv.ParseInt(strings.TrimSpace(r.URL.Query().Get(key)), 10, 64)
	if err != nil {
		return -1
	}
	return n
}
