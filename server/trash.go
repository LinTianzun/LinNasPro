package main

import (
	"encoding/json"
	"io/fs"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"sort"
	"strings"
	"sync"
	"time"
	"unicode/utf16"
)

// ============================================================
//  回收站:删除的文件先移到存储库内的 .linNasTrash 目录,
//  可在界面上恢复或彻底删除。
// ============================================================

type trashItem struct {
	ID        string `json:"id"`
	Name      string `json:"name"`
	OrigPath  string `json:"origPath"` // 原始位置(绝对路径)
	LibID     string `json:"libId"`
	Size      int64  `json:"size"`
	ModTime   int64  `json:"modTime"`
	IsDir     bool   `json:"isDir"`
	TrashedAt int64  `json:"trashedAt"`
}

// trashDirFor returns the trash folder of a library (inside the library root).
func trashDirFor(lib *Library) string {
	if lib == nil {
		return ""
	}
	return filepath.Join(lib.Path, ".linNasTrash")
}

// trashDirForLib returns the trash folder of a library value.
func trashDirForLib(lib Library) string {
	return filepath.Join(lib.Path, ".linNasTrash")
}

// findTrashDir returns the trash dir containing abs, if any.
func (s *Server) findTrashDir(abs string) (string, bool) {
	for _, lib := range s.cfg.Libraries {
		td := trashDirForLib(lib)
		if td != "" && withinRoot(td, abs) {
			return td, true
		}
	}
	return "", false
}

// inTrash reports whether abs is inside some library's trash folder.
func (s *Server) inTrash(abs string) bool {
	_, ok := s.findTrashDir(abs)
	return ok
}

// trashItemMetaPath stores the original location of a trashed item.
func trashMetaPath(trashDir, id string) string {
	return filepath.Join(trashDir, ".meta", id+".json")
}

// validTrashID 确认 id 是单个文件名组件,避免从请求参数拼 meta 路径时越出 .meta 目录。
// 兼容旧版 id(含原文件名中的中文/空格等),只拒绝路径分隔符、ADS 冒号与 . / ..。
func validTrashID(id string) bool {
	if id == "" || id == "." || id == ".." {
		return false
	}
	if strings.ContainsAny(id, `/\:`) || strings.ContainsRune(id, 0) {
		return false
	}
	return filepath.Base(id) == id
}

// newTrashID 生成短随机回收站 ID。
// 旧实现用「秒级时间戳-原文件名主干」:
//   - 同一秒删除 a.txt 与 a.jpg(主干相同),或同名文件连续删除,id 冲突导致 meta 互相覆盖、
//     列表出现重复 ID、恢复/彻底删除作用到错误条目;
//   - 原文件名很长时 id+"__"+name 或 .meta/<id>.json 易超过文件名长度上限,meta 落盘失败后无法恢复。
//
// 现在改为固定长度的时间戳 + 随机后缀,并在落盘前确认 meta 与目标文件都不存在。
// trashNameUnits 返回单个文件名组件在目标平台上的长度单位:
// Windows/NTFS 按 UTF-16 码元(255 上限),类 Unix 按字节(255 上限)。
func trashNameUnits(name string) int {
	if runtime.GOOS == "windows" {
		return len(utf16.Encode([]rune(name)))
	}
	return len(name)
}

// trashStoredName 计算回收站里实际存放的物理文件名 "<id>__<name>"。
// 原文件名接近系统文件名长度上限时,加上 id 前缀会超限导致移动/复制失败;
// 这里保留扩展名并对主干做确定性截断。完整原名始终保存在 .meta 里,
// 列表/恢复/彻底删除都通过同一函数计算路径,不依赖物理文件名反推原名。
// 长度未超限时原样返回,兼容旧版本已写入的回收站条目。
func trashStoredName(id, name string) string {
	full := id + "__" + name
	const maxUnits = 250 // 留 5 个单位余量
	if trashNameUnits(full) <= maxUnits {
		return full
	}
	ext := filepath.Ext(name)
	if ext == name || trashNameUnits(ext) > 24 {
		ext = ""
	}
	stem := []rune(strings.TrimSuffix(name, ext))
	for len(stem) > 0 && trashNameUnits(id+"__"+string(stem)+ext) > maxUnits {
		cut := len(stem) / 8
		if cut < 1 {
			cut = 1
		}
		stem = stem[:len(stem)-cut]
	}
	if len(stem) == 0 {
		return id + ext
	}
	return id + "__" + string(stem) + ext
}

// trashEntryPath 返回某条回收站条目对应的物理路径。
func trashEntryPath(td, id, name string) string {
	return filepath.Join(td, trashStoredName(id, name))
}

func newTrashID(td, name string) (id, dst string) {
	for i := 0; ; i++ {
		id = time.Now().Format("20060102-150405") + "-" + randHex(4)
		if i > 0 {
			id += "-" + itoa(i)
		}
		dst = trashEntryPath(td, id, name)
		if _, err := os.Stat(dst); err == nil {
			continue
		}
		if _, err := os.Stat(trashMetaPath(td, id)); err == nil {
			continue
		}
		return id, dst
	}
}

// moveToTrash moves abs into the library's trash folder and records where it
// came from, so it can be restored.
func (s *Server) moveToTrash(lib *Library, abs string) (string, error) {
	td := trashDirForLib(*lib)
	if td == "" {
		return "", errNoLibrary
	}
	if err := os.MkdirAll(filepath.Join(td, ".meta"), 0o755); err != nil {
		return "", err
	}
	name := filepath.Base(abs)
	id, dst := newTrashID(td, name)
	if err := renameWithRetry(abs, dst); err != nil {
		// 跨盘:复制到隐藏临时目标并校验,再改名,最后删除源。
		if cerr := copyVerified(abs, dst); cerr != nil {
			return "", cerr
		}
		if rerr := os.RemoveAll(abs); rerr != nil {
			_ = os.RemoveAll(dst)
			return "", rerr
		}
	}
	item := trashItem{
		ID:        id,
		Name:      name,
		OrigPath:  abs,
		LibID:     lib.ID,
		TrashedAt: time.Now().Unix(),
	}
	if info, err := os.Stat(dst); err == nil {
		item.Size = info.Size()
		item.ModTime = info.ModTime().Unix()
		item.IsDir = info.IsDir()
	}
	if raw, err := json.Marshal(item); err == nil {
		if err := os.WriteFile(trashMetaPath(td, id), raw, 0o644); err != nil {
			log.Printf("回收站元数据落盘失败 id=%s: %v", id, err)
		}
	}
	invalidateDirCache(filepath.Dir(abs))
	return dst, nil
}

// renameWithRetry 对 Windows 上短暂的文件占用(杀毒 / 索引器)做少量重试。
func renameWithRetry(src, dst string) error {
	var err error
	for i := 0; i < 3; i++ {
		if err = os.Rename(src, dst); err == nil {
			return nil
		}
		if os.IsNotExist(err) {
			return err
		}
		time.Sleep(time.Duration(120*(i+1)) * time.Millisecond)
	}
	return err
}

func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	neg := n < 0
	if neg {
		n = -n
	}
	var b []byte
	for n > 0 {
		b = append([]byte{byte('0' + n%10)}, b...)
		n /= 10
	}
	if neg {
		return "-" + string(b)
	}
	return string(b)
}

// listTrash returns trashed items of one library (or all libraries).
//
// 每个条目对应 .meta/<id>.json 里的一小段 JSON,原来在 ReadDir 的循环里同步
// ReadFile,条目多时就是 N 次串行小 IO。这里改成「先收集目录项,再并发读 meta,
// 最后按下标组装」:条目顺序与统计口径完全不变,但墙钟时间从 N×t 降到约 N/8×t。
func (s *Server) listTrash(libID string) []trashItem {
	out := []trashItem{}
	for _, lib := range s.cfg.Libraries {
		if libID != "" && lib.ID != libID {
			continue
		}
		td := trashDirForLib(lib)
		if td == "" {
			continue
		}
		ents, err := os.ReadDir(td)
		if err != nil {
			continue
		}

		type trashEnt struct {
			id    string
			name  string // 目录项里的原始文件名(去掉 "<id>__" 前缀)
			entry fs.DirEntry
		}
		items := make([]trashEnt, 0, len(ents))
		for _, e := range ents {
			name := e.Name()
			sep := strings.Index(name, "__")
			if name == ".meta" || sep < 0 {
				continue
			}
			items = append(items, trashEnt{id: name[:sep], name: name[sep+len("__"):], entry: e})
		}

		// 并发读 meta:互不依赖,失败一律当作「meta 缺失」走回退分支。
		metas := make([]*trashItem, len(items))
		sem := make(chan struct{}, trashMetaWorkers)
		var wg sync.WaitGroup
		for i := range items {
			wg.Add(1)
			sem <- struct{}{}
			go func(i int) {
				defer wg.Done()
				defer func() { <-sem }()
				raw, rerr := os.ReadFile(trashMetaPath(td, items[i].id))
				if rerr != nil {
					return
				}
				var m trashItem
				if json.Unmarshal(raw, &m) == nil {
					metas[i] = &m
				}
			}(i)
		}
		wg.Wait()

		for i, e := range items {
			it := trashItem{ID: e.id, LibID: lib.ID, Name: e.name}
			// 用 DirEntry.Info():Windows 上 ReadDir 已带回文件大小,这里不再多一次 stat。
			if info, ierr := e.entry.Info(); ierr == nil {
				it.TrashedAt = info.ModTime().Unix()
				it.Size = info.Size()
				it.ModTime = info.ModTime().Unix()
				it.IsDir = info.IsDir()
			}
			if m := metas[i]; m != nil {
				m.ID = e.id
				m.LibID = lib.ID
				it = *m
			}
			if it.Name == "" {
				// meta 缺失/损坏时用目录项里的原始文件名(去掉 "<id>__" 前缀)。
				// 不能用 e.Name() 全名:清空/按龄清理会按 id+"__"+Name 拼路径,
				// 带上 id 前缀会拼出不存在的路径,导致静默删不掉(残留文件)。
				it.Name = e.name
			}
			out = append(out, it)
		}
	}
	sort.Slice(out, func(i, j int) bool { return out[i].TrashedAt > out[j].TrashedAt })
	return out
}

// listTrashPaged 按「删除时刻」倒序分页。排序键取 .meta 文件的 mtime(meta 在删除时写一次),
// meta 缺失才退化成条目 mtime;这样只需要一页的 ReadFile + Info,而不是为排序把整个回收站
// 的 meta 都读一遍。同一秒内的并列按 库/id 排,保证翻页结果稳定不重不漏。
func (s *Server) listTrashPaged(libID string, offset, limit int, f aggFilter) ([]trashItem, int) {
	type ref struct {
		id, name string
		entry    fs.DirEntry
		lib      *Library
		td       string
		key      int64
	}
	refs := []ref{}
	for i := range s.cfg.Libraries {
		lib := &s.cfg.Libraries[i]
		if libID != "" && lib.ID != libID {
			continue
		}
		td := trashDirForLib(*lib)
		if td == "" {
			continue
		}
		ents, err := os.ReadDir(td)
		if err != nil {
			continue
		}
		metaTimes := make(map[string]int64)
		if mes, merr := os.ReadDir(filepath.Join(td, ".meta")); merr == nil {
			for _, me := range mes {
				if me.IsDir() || !strings.HasSuffix(me.Name(), ".json") {
					continue
				}
				if info, ierr := me.Info(); ierr == nil {
					metaTimes[strings.TrimSuffix(me.Name(), ".json")] = info.ModTime().Unix()
				}
			}
		}
		for _, e := range ents {
			name := e.Name()
			sep := strings.Index(name, "__")
			if name == ".meta" || sep < 0 {
				continue
			}
			id := name[:sep]
			itemName := name[sep+2:]
			key := metaTimes[id]
			isDir := false
			if info, ierr := e.Info(); ierr == nil {
				isDir = info.IsDir()
				if key == 0 {
					key = info.ModTime().Unix()
				}
			}
			if f.active() {
				origPath, trashedAt := "", key
				// 关键词命中原始路径、按删除时间筛选时才需要读 meta;
				// 只按库/类型筛可以用目录项信息完成,不打断未筛选时的快路径。
				if f.needTrashMeta() {
					if raw, rerr := os.ReadFile(trashMetaPath(td, id)); rerr == nil {
						var m trashItem
						if json.Unmarshal(raw, &m) == nil {
							origPath = m.OrigPath
							if m.TrashedAt > 0 {
								trashedAt = m.TrashedAt
							}
						}
					}
				}
				if !f.match(itemName, origPath, lib.ID, isDir, trashedAt) {
					continue
				}
			}
			refs = append(refs, ref{id: id, name: itemName, entry: e, lib: lib, td: td, key: key})
		}
	}
	sort.Slice(refs, func(i, j int) bool {
		if refs[i].key != refs[j].key {
			return refs[i].key > refs[j].key
		}
		if refs[i].lib.ID != refs[j].lib.ID {
			return refs[i].lib.ID < refs[j].lib.ID
		}
		return refs[i].id < refs[j].id
	})
	total := len(refs)
	from, to := (pageSpec{offset: offset, limit: limit, paged: true}).bounds(total)
	out := make([]trashItem, 0, to-from)
	for _, r := range refs[from:to] {
		it := trashItem{ID: r.id, LibID: r.lib.ID, Name: r.name}
		if info, ierr := r.entry.Info(); ierr == nil {
			it.TrashedAt = info.ModTime().Unix()
			it.Size = info.Size()
			it.ModTime = info.ModTime().Unix()
			it.IsDir = info.IsDir()
		}
		if raw, rerr := os.ReadFile(trashMetaPath(r.td, r.id)); rerr == nil {
			var m trashItem
			if json.Unmarshal(raw, &m) == nil {
				m.ID = r.id
				m.LibID = r.lib.ID
				it = m
			}
		}
		if it.Name == "" {
			it.Name = r.name
		}
		out = append(out, it)
	}
	return out, total
}

// trashMetaWorkers 是并发读取回收站 meta 的并发度。
// meta 都是同一目录下的小文件,并发主要是把等待时间叠起来,不必开太大。
const trashMetaWorkers = 8

// findTrashItem 按 id 定位回收站中的单个条目,不遍历整个回收站。
//
// listTrash 会为每个条目 ReadFile 一个 .meta JSON;只需要一个条目时那是
// O(回收站条目数) 的浪费(第四轮审查 GO-P-09:缩略图/恢复/彻底删除都走这条路)。
// 这里直接读该 id 的 meta;meta 缺失或损坏时退化为单次 ReadDir 的前缀匹配,
// 仍然不做每项 ReadFile。id 截取规则与 listTrash 完全一致(取第一个 "__")。
func (s *Server) findTrashItem(lib *Library, id string) (trashItem, string, bool) {
	td := trashDirFor(lib)
	if td == "" || !validTrashID(id) {
		return trashItem{}, "", false
	}
	if raw, err := os.ReadFile(trashMetaPath(td, id)); err == nil {
		var it trashItem
		if json.Unmarshal(raw, &it) == nil && it.Name != "" && it.Name != "." && it.Name != ".." &&
			!strings.ContainsAny(it.Name, `/\`) {
			src := trashEntryPath(td, id, it.Name)
			if _, serr := os.Stat(src); serr == nil {
				it.ID = id
				it.LibID = lib.ID
				return it, src, true
			}
		}
	}
	ents, err := os.ReadDir(td)
	if err != nil {
		return trashItem{}, "", false
	}
	for _, e := range ents {
		name := e.Name()
		sep := strings.Index(name, "__")
		if name == ".meta" || sep < 0 || name[:sep] != id {
			continue
		}
		// Name 与 listTrash 的回退分支保持一致(目录项里的原始文件名),
		// 避免同一 条目在列表/缩略图/恢复三处显示不同的名字。
		it := trashItem{ID: id, LibID: lib.ID, Name: name[sep+2:]}
		if info, ierr := e.Info(); ierr == nil {
			it.TrashedAt = info.ModTime().Unix()
			it.Size = info.Size()
			it.ModTime = info.ModTime().Unix()
			it.IsDir = info.IsDir()
		}
		return it, filepath.Join(td, name), true
	}
	return trashItem{}, "", false
}

// trashUsage 统计回收站条目数与非目录条目总字节数,只读目录项,不解析 .meta。
// 供首页仪表盘这类只需要汇总数字的调用方使用:listTrash 会为每个条目额外读一个
// JSON meta 文件,条目多时全部是浪费(meta 里的 Size/IsDir 就是入回收站时
// os.Stat 的同一份数据,目录项直接给得出来)。
func (s *Server) trashUsage() (count int, bytes int64) {
	for _, lib := range s.cfg.Libraries {
		td := trashDirForLib(lib)
		if td == "" {
			continue
		}
		ents, err := os.ReadDir(td)
		if err != nil {
			continue
		}
		for _, e := range ents {
			if e.Name() == ".meta" || !strings.Contains(e.Name(), "__") {
				continue
			}
			count++
			if info, ierr := e.Info(); ierr == nil && !info.IsDir() {
				bytes += info.Size()
			}
		}
	}
	return count, bytes
}

// handleTrashList GET /api/trash?lib=
// handleTrashList GET /api/trash?lib=&limit=&offset=
// 不传 limit 时仍返回裸数组(老契约);分页时返回 {items,total,offset,limit}。
func (s *Server) handleTrashList(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	lib := q.Get("lib")
	p := parsePageSpec(q)
	f := parseAggFilter(q)
	if !p.paged && !f.active() {
		writeJSON(w, 200, s.listTrash(lib))
		return
	}
	items, total := s.listTrashPaged(lib, p.offset, p.limit, f)
	if !p.paged {
		writePageJSON(w, items, total, p, true)
		return
	}
	writePageJSON(w, items, total, p, f.active())
}

// handleTrashThumb GET /api/trash/thumb?id=&lib=&w= — 回收站内图片/视频的缩略图。
// 回收站文件实际存放在 .linNasTrash 内,列表接口只给虚拟信息,这里按 id 定位真实文件。
func (s *Server) handleTrashThumb(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	libID := strings.TrimSpace(r.URL.Query().Get("lib"))
	if id == "" || libID == "" {
		writeErr(w, 400, "缺少 id 或 lib 参数")
		return
	}
	lib := s.cfg.LibraryByID(libID)
	if lib == nil {
		writeErr(w, 404, "存储库不存在")
		return
	}
	it, src, ok := s.findTrashItem(lib, id)
	if !ok {
		writeErr(w, 404, "回收站中没有该文件")
		return
	}
	if it.IsDir {
		writeErr(w, 400, "文件夹没有缩略图")
		return
	}
	if info, err := os.Stat(src); err != nil || info.IsDir() {
		writeErr(w, 404, "文件不存在")
		return
	}
	s.serveThumbAbs(w, r, src, thumbWidth(r))
}

// handleTrashRestore POST /api/trash/restore {id, lib, dest?}
// dest 为空时回原位置;否则是目标目录的虚拟路径(如 /lib1/归档),按 move/copy 同一套
// Resolve 校验:越界、保险箱、排除目录、只读库一律拒绝,避免把回收站内容写到库外。
func (s *Server) handleTrashRestore(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID   string `json:"id"`
		Lib  string `json:"lib"`
		Dest string `json:"dest,omitempty"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	lib := s.cfg.LibraryByID(req.Lib)
	if lib == nil {
		writeErr(w, 404, "存储库不存在")
		return
	}
	td := trashDirFor(lib)
	it, src, ok := s.findTrashItem(lib, req.ID)
	if !ok {
		writeErr(w, 404, "回收站中没有该文件")
		return
	}
	if _, err := os.Stat(src); err != nil {
		writeErr(w, 404, "文件不存在")
		return
	}
	dst := it.OrigPath
	if dst == "" && strings.TrimSpace(req.Dest) == "" {
		writeErr(w, 400, "缺少原始位置")
		return
	}
	if dest := strings.TrimSpace(req.Dest); dest != "" {
		destLib, destAbs, err := s.cfg.Resolve(dest)
		if err != nil {
			writeErr(w, 400, "目标目录无效: "+err.Error())
			return
		}
		if destLib.ID != lib.ID {
			writeErr(w, 400, "只能恢复到原存储库内")
			return
		}
		if s.inVault(destAbs) || s.excluded(destLib, destAbs) || destLib.ReadOnly || s.inTrash(destAbs) {
			writeErr(w, 403, "目标目录不可写")
			return
		}
		if info, err := os.Stat(destAbs); err != nil || !info.IsDir() {
			writeErr(w, 404, "目标目录不存在")
			return
		}
		dst = filepath.Join(destAbs, it.Name)
	} else {
		// 默认回原位置:OrigPath 来自回收站 meta,恢复前也必须做越界/符号链接复核,
		// 不能只信历史记录(与显式 dest 走同一套 Resolve 校验)。
		if !withinRoot(lib.Path, dst) {
			writeErr(w, 400, "原始位置无效")
			return
		}
		if rl, _, err := s.cfg.Resolve(VirtualPath(lib, dst)); err != nil || rl == nil || rl.ID != lib.ID {
			writeErr(w, 400, "原始位置无效")
			return
		}
		// 隐式回原位置也必须和显式 dest 执行同一套写守卫:回收站期间库可能被设为只读、
		// 原目录可能被排除/划入保险箱,这些情况下都不能再写进去。
		if lib.ReadOnly || s.inVault(dst) || s.excluded(lib, dst) || s.inTrash(dst) {
			writeErr(w, 403, "原位置不可写(存储库只读或目录已被排除)")
			return
		}
	}
	if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
		writeErr(w, 500, "创建目录失败")
		return
	}
	if _, err := os.Stat(dst); err == nil {
		dst = filepath.Join(filepath.Dir(dst), uniqueName(filepath.Dir(dst), filepath.Base(dst)))
	}
	if err := os.Rename(src, dst); err != nil {
		if cerr := copyVerified(src, dst); cerr != nil {
			writeErr(w, 500, "恢复失败: "+cerr.Error())
			return
		}
		if rerr := os.RemoveAll(src); rerr != nil {
			writeErr(w, 500, "已恢复到原位置,但清理回收站副本失败: "+rerr.Error())
			return
		}
	}
	_ = os.Remove(trashMetaPath(td, it.ID))
	invalidateDirCache(filepath.Dir(dst))
	s.indexUpdate(IndexChange{Add: VirtualPath(lib, dst)})
	writeJSON(w, 200, map[string]string{"restored": dst})
}

// handleTrashDelete POST /api/trash/delete {id, lib}  彻底删除
func (s *Server) handleTrashDelete(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID  string `json:"id"`
		Lib string `json:"lib"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	lib := s.cfg.LibraryByID(req.Lib)
	if lib == nil {
		writeErr(w, 404, "存储库不存在")
		return
	}
	td := trashDirFor(lib)
	it, src, ok := s.findTrashItem(lib, req.ID)
	if !ok {
		writeErr(w, 404, "回收站中没有该文件")
		return
	}
	_ = os.RemoveAll(src)
	_ = os.Remove(trashMetaPath(td, it.ID))
	writeJSON(w, 200, map[string]bool{"ok": true})
}

// handleTrashEmpty POST /api/trash/empty {lib}  清空回收站
func (s *Server) handleTrashEmpty(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Lib string `json:"lib"`
	}
	_ = readJSON(r, &req)
	count := 0
	// 一次遍历全部条目再按库分组:原先在库循环里各自调 listTrash(lib.ID),
	// 每库都要重新枚举一遍所有库的回收站 → O(库数²)。(第四轮审查 GO-P-09)
	items := s.listTrash("")
	for _, it := range items {
		if req.Lib != "" && it.LibID != req.Lib {
			continue
		}
		lib := s.cfg.LibraryByID(it.LibID)
		if lib == nil {
			continue
		}
		td := trashDirFor(lib)
		_ = os.RemoveAll(trashEntryPath(td, it.ID, it.Name))
		_ = os.Remove(trashMetaPath(td, it.ID))
		count++
	}
	writeJSON(w, 200, map[string]int{"count": count})
}

// cleanTrashByAge 删除回收站里 TrashedAt 早于 days 天的条目,返回清理数量。
// days <= 0 时不做任何事(表示关闭自动清理)。
func (s *Server) cleanTrashByAge(days int) int {
	if days <= 0 {
		return 0
	}
	cutoff := time.Now().Add(-time.Duration(days) * 24 * time.Hour).Unix()
	removed := 0
	for _, lib := range s.cfg.Libraries {
		td := trashDirForLib(lib)
		if td == "" {
			continue
		}
		for _, it := range s.listTrash(lib.ID) {
			if it.TrashedAt == 0 || it.TrashedAt > cutoff {
				continue
			}
			_ = os.RemoveAll(trashEntryPath(td, it.ID, it.Name))
			_ = os.Remove(trashMetaPath(td, it.ID))
			removed++
		}
	}
	return removed
}

// cleanTrashBySize 在回收站总占用超过 maxBytes 时按「最旧优先」淘汰,
// 返回清理条目数与释放字节数。maxBytes <= 0 表示不限制。
//
// 保留天数只能约束「多久」:用户删掉一个 200 GB 的目录,回收站立刻就能把盘撑满,
// 而 30 天保留期帮不上忙,所以这里再压一层字节上限。
//
// 两条安全规则:
//   - **永远保留最新的那一项**:用户刚删的东西不能被容量上限瞬间吃掉,
//     否则「删除」在用户眼里就等于永久删除,与回收站语义相反;
//   - 单条目本身就超过上限时也保留它(并在调用侧打日志),不为了凑数字而丢数据。
func (s *Server) cleanTrashBySize(maxBytes int64) (removed int, freed int64) {
	if maxBytes <= 0 {
		return 0, 0
	}
	type trashEntry struct {
		lib  Library
		td   string
		item trashItem
		size int64
	}
	var all []trashEntry
	var total int64
	for _, lib := range s.cfg.Libraries {
		td := trashDirForLib(lib)
		if td == "" {
			continue
		}
		for _, it := range s.listTrash(lib.ID) {
			full := trashEntryPath(td, it.ID, it.Name)
			sz := it.Size
			if it.IsDir {
				// 目录项在入回收站时 stat 到的是目录本身的大小(通常 4 KB),
				// 必须递归统计才反映真实占用。条目数量少,6 小时一次可接受。
				sz = pathSize(full)
			}
			all = append(all, trashEntry{lib: lib, td: td, item: it, size: sz})
			total += sz
		}
	}
	if total <= maxBytes {
		return 0, 0
	}
	sort.SliceStable(all, func(i, j int) bool {
		return all[i].item.TrashedAt < all[j].item.TrashedAt
	})
	for i := 0; i < len(all)-1; i++ { // 最后一项(最新)始终保留
		if total <= maxBytes {
			break
		}
		e := all[i]
		if err := os.RemoveAll(trashEntryPath(e.td, e.item.ID, e.item.Name)); err != nil {
			continue
		}
		_ = os.Remove(trashMetaPath(e.td, e.item.ID))
		total -= e.size
		freed += e.size
		removed++
	}
	if total > maxBytes {
		// 淘汰完所有旧条目后仍然超限:说明保留的最新一项本身就超过上限。
		// 按设计保留它(用户刚删的东西不能被容量上限吃掉),但必须留痕,
		// 否则「容量上限」长期形同虚设而无人知晓。
		newest := all[len(all)-1]
		log.Printf("回收站容量上限 %d 字节仍超 %.1f MB:保留的最新一项「%s」自身 %.1f MB,未淘汰",
			maxBytes, float64(total)/(1024*1024), newest.item.Name, float64(newest.size)/(1024*1024))
	}
	return removed, freed
}

// pathSize 递归统计路径占用的字节数(文件直接取大小;目录累加子项)。
// 读不到的子项按 0 计,不因为个别权限问题让整次统计失败。
func pathSize(p string) int64 {
	var total int64
	err := filepath.WalkDir(p, func(_ string, d os.DirEntry, err error) error {
		if err != nil || d == nil || d.IsDir() {
			return nil
		}
		if info, ierr := d.Info(); ierr == nil {
			total += info.Size()
		}
		return nil
	})
	if err != nil {
		return total
	}
	return total
}
