package main

import (
	"net/url"
	"path/filepath"
	"strconv"
	"strings"
)

// 聚合列表的可选筛选:与 web/src/features/browse/aggRows.ts + trashFilter.ts 同一口径。
// 只在显式带参数时生效;不传时行为完全不变。
type aggFilter struct {
	q    string
	kind string
	lib  string
	from int64
	to   int64
}

var (
	aggVideoExts = extSet("mp4", "mkv", "avi", "mov", "wmv", "flv", "rmvb", "rm", "webm", "m4v", "ts", "mpg", "mpeg", "3gp")
	aggImageExts = extSet("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "svg", "ico")
	aggAudioExts = extSet("mp3", "flac", "wav", "aac", "ogg", "m4a", "wma", "opus", "ape")
	aggDocExts   = extSet("txt", "md", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv", "json", "xml", "html", "srt", "ass", "vtt")
	aggZipExts   = extSet("zip", "rar", "7z", "tar", "gz", "bz2", "xz")
)

func extSet(exts ...string) map[string]bool {
	m := make(map[string]bool, len(exts))
	for _, e := range exts {
		m[e] = true
	}
	return m
}

func aggKindOf(name string, isDir bool) string {
	if isDir {
		return "folder"
	}
	ext := strings.TrimPrefix(strings.ToLower(filepath.Ext(name)), ".")
	switch {
	case aggVideoExts[ext]:
		return "video"
	case aggImageExts[ext]:
		return "image"
	case aggAudioExts[ext]:
		return "audio"
	case aggDocExts[ext]:
		return "doc"
	case aggZipExts[ext]:
		return "archive"
	}
	return "other"
}

func parseAggFilter(q url.Values) aggFilter {
	f := aggFilter{
		q:    strings.ToLower(strings.TrimSpace(q.Get("q"))),
		kind: strings.ToLower(strings.TrimSpace(q.Get("kind"))),
		lib:  strings.TrimSpace(q.Get("lib")),
	}
	switch f.kind {
	case "all":
		f.kind = ""
	case "folder", "image", "video", "audio", "doc", "archive", "other":
	default:
		f.kind = ""
	}
	f.from, _ = strconv.ParseInt(q.Get("from"), 10, 64)
	f.to, _ = strconv.ParseInt(q.Get("to"), 10, 64)
	if f.from < 0 {
		f.from = 0
	}
	if f.to < 0 {
		f.to = 0
	}
	return f
}

func (f aggFilter) active() bool {
	return f.q != "" || f.kind != "" || f.lib != "" || f.from > 0 || f.to > 0
}

// needTrashMeta 判断是否需要为了筛选读取 meta(关键词命中原始路径、按删除时间筛选)。
// 仅按库/类型筛选可以用目录项信息完成,不必多读一遍 meta。
func (f aggFilter) needTrashMeta() bool {
	return f.q != "" || f.from > 0 || f.to > 0
}

// match 名称/路径/库/类型/时间都命中才算。t 为 Unix 秒,0 表示该项不参与时间筛选。
func (f aggFilter) match(name, vpath, lib string, isDir bool, t int64) bool {
	if f.kind != "" && aggKindOf(name, isDir) != f.kind {
		return false
	}
	if f.lib != "" && lib != f.lib {
		return false
	}
	if f.q != "" && !strings.Contains(strings.ToLower(name), f.q) &&
		!strings.Contains(strings.ToLower(vpath), f.q) {
		return false
	}
	if f.from > 0 && t > 0 && t < f.from {
		return false
	}
	if f.to > 0 && t > 0 && t > f.to {
		return false
	}
	return true
}
