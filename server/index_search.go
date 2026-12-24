package main

import (
	"database/sql"
	"strconv"
	"strings"
)

func kindForExt(ext string) string {
	switch {
	case isVideoExt(ext):
		return "video"
	case isImageExt(ext):
		return "image"
	case ext == "mp3" || ext == "flac" || ext == "wav" || ext == "aac" || ext == "ogg" || ext == "m4a" || ext == "wma":
		return "audio"
	}
	return "other"
}

// Search modes used by Index.Search and GET /api/search?type=.
const (
	SearchModeFile = "file"
	SearchModeDir  = "dir"
	SearchModeAll  = "all"
)

// normalizeSearchMode 把外部传入的 mode 归一到 file/dir/all,未知值按 file 处理。
func normalizeSearchMode(mode string) string {
	switch strings.ToLower(strings.TrimSpace(mode)) {
	case SearchModeDir:
		return SearchModeDir
	case SearchModeAll:
		return SearchModeAll
	}
	return SearchModeFile
}

// BackupNameSize 是备份去重查询的一项:文件名 + 大小。
type BackupNameSize struct {
	Name string `json:"name"`
	Size int64  `json:"size"`
}

// FindBackupMatches 判断备份目录(含子目录)中是否已有同名同大小的文件。
// 仅供相册备份去重使用:同名同大小视为同一份,避免整理到子目录后再次上传。
//
// 去重候选先在 Go 侧合并成 distinct (name,size),再用一条 VALUES 查询批量判存,
// 避免逐项一次 DB 往返(N+1)。dir 前缀对所有候选项相同,只有 name/size 逐项变化。
// 多项同 (name,size) 时,命中会把这些下标一起标 true,与逐项查询结果一致。
func (ix *Index) FindBackupMatches(libID, dir string, items []BackupNameSize) []bool {
	out := make([]bool, len(items))
	if ix == nil || len(items) == 0 {
		return out
	}
	prefix := likeEscape(strings.TrimSuffix(dir, "/")+"/") + "%"

	type cand struct {
		name string
		size int64
	}
	cands := make([]cand, 0, len(items))
	pos := make([][]int, 0, len(items)) // pos[j] = 命中第 j 个候选时应标 true 的下标
	seen := make(map[string]int, len(items))
	for i, it := range items {
		if it.Name == "" || it.Size < 0 {
			continue
		}
		key := strings.ToLower(it.Name) + "|" + strconv.FormatInt(it.Size, 10)
		if j, ok := seen[key]; ok {
			pos[j] = append(pos[j], i)
			continue
		}
		seen[key] = len(cands)
		cands = append(cands, cand{name: it.Name, size: it.Size})
		pos = append(pos, []int{i})
	}
	if len(cands) == 0 {
		return out
	}

	// 说明:modernc.org/sqlite 的 SQLite 构建不支持子查询列别名 `(VALUES ...) AS v(a,b)`,
	// 因此用默认列名 column1/column2 引用 VALUES 的两列。
	var sb strings.Builder
	sb.WriteString(`SELECT column1, column2 FROM (VALUES `)
	args := make([]any, 0, len(cands)*2+2)
	for i, c := range cands {
		if i > 0 {
			sb.WriteByte(',')
		}
		sb.WriteString(`(?,?)`)
		args = append(args, c.name, c.size)
	}
	sb.WriteString(`) WHERE EXISTS (SELECT 1 FROM files f
		WHERE f.lib_id = ? AND f.is_dir = 0 AND f.name = column1 COLLATE NOCASE AND f.size = column2
			AND f.path LIKE ? ESCAPE '\')`)
	args = append(args, libID, prefix)

	rows, err := ix.db.Query(sb.String(), args...)
	if err != nil {
		return out // 查询失败按「都不存在」处理,与原逐项查询出错时的行为一致
	}
	defer rows.Close()
	for rows.Next() {
		var name string
		var size int64
		if err := rows.Scan(&name, &size); err != nil {
			continue
		}
		if j, ok := seen[strings.ToLower(name)+"|"+strconv.FormatInt(size, 10)]; ok {
			for _, i := range pos[j] {
				out[i] = true
			}
		}
	}
	return out
}

// Search does a substring match on names (case-insensitive via LIKE).
// mode: file(默认,只匹配文件) / dir(只匹配文件夹) / all(文件+文件夹,目录优先)。
// 关键词够长时走 files_fts trigram 索引(GO-P-01),否则退回 LIKE 全表扫描:
// trigram 至少需要 3 个字符,过短的关键词无法建令牌。
func (ix *Index) Search(q string, libID string, limit int, mode string) ([]IndexHit, error) {
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	q = strings.TrimSpace(q)
	if q == "" {
		return []IndexHit{}, nil
	}
	mode = normalizeSearchMode(mode)
	if useNameFTS(q) {
		return ix.searchNameFTS(q, libID, limit, mode)
	}
	args := []any{"%" + q + "%"}
	where := "name LIKE ?"
	switch mode {
	case SearchModeDir:
		where += " AND is_dir = 1"
	case SearchModeAll:
		// 文件与文件夹都返回
	default:
		where += " AND is_dir = 0"
	}
	if libID != "" {
		where += " AND lib_id = ?"
		args = append(args, libID)
	}
	order := searchOrderSQL(mode, "")
	args = append(args, limit)
	rows, err := ix.db.Query(`SELECT lib_id,path,name,size,mod_time,kind FROM files WHERE `+where+
		` ORDER BY `+order+` LIMIT ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanHits(rows)
}

// searchNameFTS 用 files_fts 的 trigram 索引做子串匹配,再按 rowid 回连 files
// 取完整行。语义与 LIKE 版本一致(文件名子串、大小写不敏感、同样的排序与 limit)。
func (ix *Index) searchNameFTS(q, libID string, limit int, mode string) ([]IndexHit, error) {
	// ftsPhrase 把关键词包成 FTS5 短语:既避免 MATCH 语法注入,又保留子串语义。
	args := []any{ftsPhrase(q)}
	where := "files_fts MATCH ?"
	switch mode {
	case SearchModeDir:
		where += " AND f.is_dir = 1"
	case SearchModeAll:
		// 文件与文件夹都返回
	default:
		where += " AND f.is_dir = 0"
	}
	if libID != "" {
		where += " AND f.lib_id = ?"
		args = append(args, libID)
	}
	args = append(args, limit)
	rows, err := ix.db.Query(`SELECT f.lib_id,f.path,f.name,f.size,f.mod_time,f.kind
		FROM files_fts JOIN files AS f ON f.rowid = files_fts.rowid
		WHERE `+where+` ORDER BY `+searchOrderSQL(mode, "f.")+` LIMIT ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanHits(rows)
}

// Media lists files of one kind (video/image/audio) for the media view.
// hidden 为「不在媒体库展示」的完整虚拟前缀(如 /lib1/dir),命中的路径被排除。
func (ix *Index) Media(kind, libID, sortBy string, offset, limit int, hidden []string) ([]IndexHit, error) {
	return ix.QueryMedia(MediaQuery{
		Kind: kind, LibID: libID, SortBy: sortBy, Offset: offset, Limit: limit, Hidden: hidden,
	})
}

// MediaQuery 是媒体库列表的筛选条件。
type MediaQuery struct {
	Kind          string
	LibID         string
	SortBy        string // taken|mtime|name|size
	Order         string // asc|desc,默认时间倒序
	Prefix        string // 虚拟路径前缀(相册下钻),含子目录
	From          int64  // taken_time >= From(0 表示不限)
	To            int64  // taken_time <= To(0 表示不限)
	MinSize       int64  // size >= MinSize(0 表示不限)
	Ext           string // 扩展名精确筛选(小写,不含点;如 pdf/epub)
	Offset, Limit int
	Hidden        []string
}

// QueryMedia 按时间轴 / 相册 / 大小等条件查询媒体。
// 时间排序统一使用 taken_time(图片优先 EXIF,缺失回退修改时间),
// 迁移时已保证旧行 taken_time = mod_time,因此不会出现空时间。
func (ix *Index) QueryMedia(q MediaQuery) ([]IndexHit, error) {
	if q.Limit <= 0 || q.Limit > 500 {
		q.Limit = 100
	}
	if q.Offset < 0 {
		q.Offset = 0
	}
	asc := q.Order == "asc"
	order := "name COLLATE NOCASE ASC"
	switch q.SortBy {
	case "mtime", "taken":
		if asc {
			order = "taken_time ASC"
		} else {
			order = "taken_time DESC"
		}
	case "size":
		if asc {
			order = "size ASC"
		} else {
			order = "size DESC"
		}
	default:
		if asc {
			order = "name COLLATE NOCASE ASC"
		} else {
			order = "name COLLATE NOCASE DESC"
		}
	}
	args := []any{q.Kind}
	where := "kind = ? AND is_dir = 0"
	if q.Kind == "doc" {
		// 文档在索引里落在 kind='other',按扩展名筛选(与 /api/files/by-kind 同一口径)。
		where = "kind = 'other' AND (" + likeAnyExt("name", docExts) + ") AND is_dir = 0"
		args = nil
	}
	if q.LibID != "" {
		where += " AND lib_id = ?"
		args = append(args, q.LibID)
	}
	if q.Prefix != "" {
		prefix := strings.TrimSuffix(strings.ReplaceAll(q.Prefix, "\\", "/"), "/")
		where += ` AND (path = ? COLLATE NOCASE OR path LIKE ? ESCAPE '\')`
		args = append(args, prefix, likeEscape(prefix)+"/%")
	}
	if q.From > 0 {
		where += " AND taken_time >= ?"
		args = append(args, q.From)
	}
	if q.To > 0 {
		where += " AND taken_time <= ?"
		args = append(args, q.To)
	}
	if q.MinSize > 0 {
		where += " AND size >= ?"
		args = append(args, q.MinSize)
	}
	if q.Ext != "" {
		where += " AND lower(name) LIKE ?"
		args = append(args, "%."+strings.ToLower(q.Ext))
	}
	// 排除「不在媒体库展示」的前缀:等于前缀本身,或位于其子目录下。
	for _, prefix := range q.Hidden {
		prefix = strings.TrimSuffix(strings.ReplaceAll(prefix, "\\", "/"), "/")
		if prefix == "" {
			continue
		}
		where += ` AND path <> ? COLLATE NOCASE AND path NOT LIKE ? ESCAPE '\'`
		args = append(args, prefix, likeEscape(prefix)+"/%")
	}
	args = append(args, q.Limit, q.Offset)
	rows, err := ix.db.Query(`SELECT lib_id,path,name,size,mod_time,kind,taken_time FROM files WHERE `+where+
		` ORDER BY `+order+` LIMIT ? OFFSET ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanMediaHits(rows)
}

// scanMediaHits 读取带 taken_time 的媒体行。
func scanMediaHits(rows *sql.Rows) ([]IndexHit, error) {
	out := []IndexHit{}
	for rows.Next() {
		var h IndexHit
		if err := rows.Scan(&h.LibID, &h.Path, &h.Name, &h.Size, &h.ModTime, &h.Kind, &h.TakenTime); err != nil {
			return nil, err
		}
		if h.TakenTime <= 0 {
			h.TakenTime = h.ModTime
		}
		out = append(out, h)
	}
	return out, rows.Err()
}

// exifBackfillMetaKey 记录「旧索引的 EXIF 拍摄时间已回填」,避免每次启动重复扫描图片头。
func naturalLess(a, b string) bool {
	i, j := 0, 0
	for i < len(a) && j < len(b) {
		ca, cb := a[i], b[j]
		da, db := ca >= '0' && ca <= '9', cb >= '0' && cb <= '9'
		if da && db {
			si, sj := i, j
			for i < len(a) && a[i] >= '0' && a[i] <= '9' {
				i++
			}
			for j < len(b) && b[j] >= '0' && b[j] <= '9' {
				j++
			}
			na := strings.TrimLeft(a[si:i], "0")
			nb := strings.TrimLeft(b[sj:j], "0")
			if len(na) != len(nb) {
				return len(na) < len(nb)
			}
			if na != nb {
				return na < nb
			}
			continue
		}
		if ca != cb {
			return ca < cb
		}
		i++
		j++
	}
	return len(a)-i < len(b)-j
}

func scanHits(rows *sql.Rows) ([]IndexHit, error) {
	out := []IndexHit{}
	for rows.Next() {
		var h IndexHit
		if err := rows.Scan(&h.LibID, &h.Path, &h.Name, &h.Size, &h.ModTime, &h.Kind); err != nil {
			return nil, err
		}
		out = append(out, h)
	}
	return out, rows.Err()
}

// Stats returns counts per kind.
func (ix *Index) Stats() map[string]int {
	out := map[string]int{}
	rows, err := ix.db.Query(`SELECT kind, COUNT(*) FROM files GROUP BY kind`)
	if err != nil {
		return out
	}
	defer rows.Close()
	for rows.Next() {
		var k string
		var n int
		if rows.Scan(&k, &n) == nil {
			out[k] = n
		}
	}
	return out
}

// Status returns scan state for the API.
func (ix *Index) Status() map[string]any {
	ix.mu.Lock()
	defer ix.mu.Unlock()
	var last int64
	if !ix.lastScan.IsZero() {
		last = ix.lastScan.Unix()
	}
	return map[string]any{
		"scanning":  ix.scanning,
		"note":      ix.scanNote,
		"fileCount": ix.fileCount,
		"lastScan":  last,
	}
}
