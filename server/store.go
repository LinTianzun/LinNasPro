package main

import (
	"errors"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// copyTempPrefix 是移动/复制过程中使用的隐藏临时目标前缀。
// 以它开头的条目不会出现在浏览、搜索、索引与打包下载里;正常路径会在成功后改名,
// 只有进程崩溃才可能留下残留(可安全删除)。
const copyTempPrefix = ".linnas-tmp-"

var (
	errBadPath   = pathError{"非法路径"}
	errNoLibrary = pathError{"存储库不存在或已禁用"}
	errReadOnly  = pathError{"存储库为只读"}
)

// rootReal 缓存「库根路径 → 真实路径」:每个文件请求都会走
// verifyRealPath → finalPath(库根),即一次 open + 两次 Win32 调用。
// 库根在配置不变期间是常量,缓存后每请求省掉这对 syscall;库根变更(路径不同)
// 自然失效。失败结果不缓存:可移动盘离线/恢复不能被 stale 缓存锁死。
var (
	rootRealMu     sync.Mutex
	rootRealCache = map[string]string{}
)

// cachedFinalRoot 返回库根的真实路径,命中缓存直接返回。
func cachedFinalRoot(root string) (string, error) {
	key := strings.ToLower(filepath.Clean(root))
	rootRealMu.Lock()
	real, ok := rootRealCache[key]
	rootRealMu.Unlock()
	if ok {
		return real, nil
	}
	real, err := finalPath(filepath.Clean(root))
	if err != nil {
		return "", err
	}
	rootRealMu.Lock()
	rootRealCache[key] = real
	rootRealMu.Unlock()
	return real, nil
}

// pathError is a user-facing error message.
type pathError struct{ msg string }

func (e pathError) Error() string { return e.msg }

// Resolve converts a virtual path like /lib1/movies/foo.mp4 into the library
// it belongs to and the absolute filesystem path. It guards against any
// path traversal escaping the library root.
func (c *Config) Resolve(vpath string) (*Library, string, error) {
	if vpath == "" {
		vpath = "/"
	}
	vpath = strings.ReplaceAll(vpath, "\\", "/")
	vpath = path.Clean("/" + strings.TrimPrefix(vpath, "/"))

	parts := strings.Split(strings.TrimPrefix(vpath, "/"), "/")
	libID := parts[0]
	if libID == "" {
		return nil, "", errNoLibrary
	}
	lib := c.LibraryByID(libID)
	if lib == nil || !lib.Enabled {
		return nil, "", errNoLibrary
	}
	rel := ""
	if len(parts) > 1 {
		rel = strings.Join(parts[1:], "/")
	}
	abs := filepath.Clean(lib.Path)
	if rel != "" {
		abs = filepath.Join(lib.Path, filepath.FromSlash(rel))
	}
	if !withinRoot(lib.Path, abs) {
		return nil, "", errBadPath
	}
	// 词法边界只能挡住 ../;存储库内的符号链接 / Windows junction 仍可能指向库外,
	// 因此再解析一次真实路径并复核根目录。返回的仍是词法路径,调用方行为不变。
	if err := verifyRealPath(lib.Path, abs); err != nil {
		return nil, "", err
	}
	return lib, abs, nil
}

// verifyRealPath 解析符号链接 / Windows junction 后,确认 abs 的真实位置仍在 root 内。
// 库根不存在时放行(后续 Stat 会返回不存在),避免把「存储库暂时离线」误判为非法路径。
func verifyRealPath(root, abs string) error {
	_, err := realPathInRoot(root, abs)
	return err
}

// realPathInRoot 返回 abs 经符号链接 / junction 解析后的真实路径,并确认它仍在 root 内。
// 库根不存在时按原样放行(返回 filepath.Clean(abs), nil)。
func realPathInRoot(root, abs string) (string, error) {
	rootReal, err := cachedFinalRoot(root)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return filepath.Clean(abs), nil
		}
		return "", errBadPath
	}
	rel, err := filepath.Rel(filepath.Clean(root), abs)
	if err != nil || strings.HasPrefix(rel, "..") {
		return "", errBadPath
	}
	real, err := resolveRealPath(rootReal, filepath.Join(rootReal, rel))
	if err != nil {
		return "", errBadPath
	}
	if !withinRoot(rootReal, real) {
		return "", errBadPath
	}
	return real, nil
}

// resolveRealPath 解析 abs 的真实路径;路径尾部尚不存在时,解析最近的已存在父目录后拼回缺失部分。
// root 用于限制向上查找的范围,任何越界或遇到不可解析的组件都返回错误。
func resolveRealPath(root, abs string) (string, error) {
	abs = filepath.Clean(abs)
	current := abs
	var missing []string
	for {
		real, err := finalPath(current)
		if err == nil {
			for i := len(missing) - 1; i >= 0; i-- {
				real = filepath.Join(real, missing[i])
			}
			return filepath.Clean(real), nil
		}
		if !errors.Is(err, os.ErrNotExist) {
			return "", err
		}
		if _, lstatErr := os.Lstat(current); lstatErr == nil {
			return "", os.ErrPermission
		} else if !errors.Is(lstatErr, os.ErrNotExist) {
			return "", lstatErr
		}
		parent := filepath.Dir(current)
		if parent == current || !withinRoot(root, parent) {
			return "", os.ErrPermission
		}
		missing = append(missing, filepath.Base(current))
		current = parent
	}
}

// VirtualPath builds the virtual path for an absolute path inside lib.
func VirtualPath(lib *Library, abs string) string {
	rel, err := filepath.Rel(filepath.Clean(lib.Path), filepath.Clean(abs))
	if err != nil || strings.HasPrefix(rel, "..") {
		return "/" + lib.ID
	}
	rel = filepath.ToSlash(rel)
	if rel == "." || rel == "" {
		return "/" + lib.ID
	}
	return "/" + lib.ID + "/" + rel
}

// withinRoot reports whether p is root itself or inside root (case-insensitive
// on Windows).
func withinRoot(root, p string) bool {
	root = strings.ToLower(filepath.Clean(root))
	p = strings.ToLower(filepath.Clean(p))
	if p == root {
		return true
	}
	if !strings.HasSuffix(root, string(filepath.Separator)) {
		root += string(filepath.Separator)
	}
	return strings.HasPrefix(p, root)
}

// SafeName reports whether a bare file/dir name is acceptable.
func SafeName(name string) bool {
	if name == "" || name == "." || name == ".." {
		return false
	}
	if strings.ContainsAny(name, `<>:"/\|?*`) {
		return false
	}
	if strings.EqualFold(name, "con") || strings.EqualFold(name, "nul") ||
		strings.EqualFold(name, "aux") {
		return false
	}
	return len(name) <= 255
}

// ExcludedAbs reports whether abs lies inside one of the library's excluded
// sub-paths (relative to the library root).
func (c *Config) ExcludedAbs(lib *Library, abs string) bool {
	if lib == nil || len(lib.Exclude) == 0 {
		return false
	}
	root := filepath.Clean(lib.Path)
	for _, ex := range lib.Exclude {
		ex = strings.Trim(strings.ReplaceAll(ex, "\\", "/"), "/")
		if ex == "" {
			continue
		}
		target := filepath.Join(root, filepath.FromSlash(ex))
		if withinRoot(target, abs) {
			return true
		}
	}
	return false
}

// cleanExcludes normalises a user-supplied list of excluded sub-paths:
// trims whitespace, converts backslashes to slashes, strips leading/trailing
// slashes and drops empty entries.
func cleanExcludes(in []string) []string {
	if len(in) == 0 {
		return nil
	}
	out := make([]string, 0, len(in))
	seen := make(map[string]bool, len(in))
	for _, ex := range in {
		ex = strings.TrimSpace(strings.ReplaceAll(ex, "\\", "/"))
		ex = strings.Trim(ex, "/")
		if ex == "" || seen[ex] {
			continue
		}
		seen[ex] = true
		out = append(out, ex)
	}
	if len(out) == 0 {
		return nil
	}
	return out
}

// JoinVirtual joins a virtual dir path with a bare name.
func JoinVirtual(dir, name string) string {
	dir = strings.TrimSuffix(dir, "/")
	if dir == "" {
		return "/" + name
	}
	return dir + "/" + name
}

// DirVirtual returns the parent virtual directory of a virtual path.
func DirVirtual(vp string) string {
	vp = strings.TrimSuffix(vp, "/")
	i := strings.LastIndex(vp, "/")
	if i <= 0 {
		return "/"
	}
	return vp[:i]
}

// BaseVirtual returns the last element of a virtual path.
func BaseVirtual(vp string) string {
	vp = strings.TrimSuffix(vp, "/")
	i := strings.LastIndex(vp, "/")
	return vp[i+1:]
}

// ListEntries describes one directory entry for the API.
type ListEntries struct {
	Name        string `json:"name"`
	IsDir       bool   `json:"isDir"`
	Size        int64  `json:"size"`
	ModTime     int64  `json:"modTime"` // unix seconds
	MediaHidden bool   `json:"mediaHidden"`
}

const (
	// dirCacheTTL 是目录列表缓存的有效期:浏览是读多写少,3 秒内的新上传/
	// 改名/删除最多延迟 3 秒可见,换掉「每次请求全盘 ReadDir」。
	dirCacheTTL = 3 * time.Second
	// dirCacheMax 限制缓存目录数,防长期运行无界增长。
	dirCacheMax = 128
)

type dirCacheEntry struct {
	entries []ListEntries
	expires int64
}

var (
	dirCacheMu       sync.Mutex
	dirCache         = map[string]dirCacheEntry{}
	dirCacheInflight = map[string]chan struct{}{}
	// dirCacheGen 在主动失效时递增;读取期间如果发生过写操作,读完的结果不再回填,
	// 避免「写前启动的读」把旧目录内容重新塞回缓存。
	dirCacheGen uint64
)

func dirCacheKey(abs string) string {
	return strings.ToLower(filepath.Clean(abs))
}

// invalidateDirCache 在落盘写操作成功后主动失效相关目录缓存,避免 UI 在
// 3 秒 TTL 内仍看到旧的目录列表(例如新建/改名/删除/归档后立即刷新)。
func invalidateDirCache(paths ...string) {
	dirCacheMu.Lock()
	dirCacheGen++
	n := 0
	for _, p := range paths {
		if strings.TrimSpace(p) == "" {
			continue
		}
		delete(dirCache, dirCacheKey(p))
		n++
	}
	// 一个有效路径都没给(例如整库恢复/大范围外部变更)时清空全部缓存,
	// 否则旧条目在 TTL 内仍会被命中。
	if n == 0 {
		dirCache = make(map[string]dirCacheEntry)
	}
	dirCacheMu.Unlock()
}

// cachedDirEntries 返回目录条目:短 TTL 缓存 + 同一目录并发的单飞。
// 等待者等生产者结束后重查缓存;错误不进缓存(目录被删/无权限每次重试)。
func cachedDirEntries(abs string) ([]ListEntries, error) {
	key := dirCacheKey(abs)
	now := time.Now().UnixNano()
	dirCacheMu.Lock()
	if e, ok := dirCache[key]; ok && e.expires > now {
		entries := e.entries
		dirCacheMu.Unlock()
		return entries, nil
	}
	if ch, ok := dirCacheInflight[key]; ok {
		dirCacheMu.Unlock()
		<-ch
		return cachedDirEntries(abs)
	}
	gen := dirCacheGen
	ch := make(chan struct{})
	dirCacheInflight[key] = ch
	dirCacheMu.Unlock()

	entries, err := dirEntries(abs)

	dirCacheMu.Lock()
	delete(dirCacheInflight, key)
	// 写操作期间曾递增代数:结果可能是写前快照,不回填,留给下一次读取重新读盘。
	if err == nil && gen == dirCacheGen {
		dirCache[key] = dirCacheEntry{entries: entries, expires: now + dirCacheTTL.Nanoseconds()}
		if len(dirCache) > dirCacheMax {
			pruneDirCacheLocked(now)
		}
	}
	dirCacheMu.Unlock()
	close(ch)
	if err != nil {
		return nil, err
	}
	return entries, nil
}

// pruneDirCacheLocked 清理过期条目;仍超上限时丢弃最早的一半。
// 调用方必须持有 dirCacheMu。
func pruneDirCacheLocked(now int64) {
	for k, e := range dirCache {
		if e.expires <= now {
			delete(dirCache, k)
		}
	}
	if len(dirCache) <= dirCacheMax {
		return
	}
	keys := make([]string, 0, len(dirCache))
	for k := range dirCache {
		keys = append(keys, k)
	}
	sort.Slice(keys, func(i, j int) bool { return dirCache[keys[i]].expires < dirCache[keys[j]].expires })
	for _, k := range keys[:len(keys)/2] {
		delete(dirCache, k)
	}
}

// dirEntries lists abs directory, sorted dirs-first then case-insensitive name.
func dirEntries(abs string) ([]ListEntries, error) {
	ents, err := os.ReadDir(abs)
	if err != nil {
		return nil, err
	}
	out := make([]ListEntries, 0, len(ents))
	for _, e := range ents {
		info, err := e.Info()
		if err != nil {
			continue // raced delete etc.
		}
		size := info.Size()
		if e.IsDir() {
			size = 0
		}
		out = append(out, ListEntries{
			Name:    e.Name(),
			IsDir:   e.IsDir(),
			Size:    size,
			ModTime: info.ModTime().Unix(),
		})
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].IsDir != out[j].IsDir {
			return out[i].IsDir
		}
		return strings.ToLower(out[i].Name) < strings.ToLower(out[j].Name)
	})
	return out, nil
}

// isForeignSystemName 判断是否为 LinNasProMax 在存储库里创建的保留目录名。
// 这些目录属于另一个应用的私有数据区，LinNasPro 的「我的文件」必须完全忽略：
// 不出现在列表 / 搜索 / 索引 / 打包下载里，也不能通过直链读写。
func isForeignSystemName(name string) bool {
	name = strings.TrimSpace(name)
	return strings.EqualFold(name, ".linNasMaxTrash") || strings.EqualFold(name, ".linNasSpace")
}

// hasForeignSystemSegment 检查绝对路径中是否包含 LinNasProMax 的保留目录。
func hasForeignSystemSegment(abs string) bool {
	if abs == "" {
		return false
	}
	for _, seg := range strings.FieldsFunc(filepath.Clean(abs), func(r rune) bool {
		return r == '/' || r == '\\'
	}) {
		if isForeignSystemName(seg) {
			return true
		}
	}
	return false
}

// isSystemHiddenEntry 判断一个条目是否为不应出现在文件浏览 / 搜索 / 索引 /
// 打包下载里的操作系统条目(回收站、卷影信息、页面文件等)或保险箱隐藏目录。
// 保险箱目录名(.linNasVault)在任意层级都隐藏,兼容旧版布局。
func isSystemHiddenEntry(name string, isDir bool) bool {
	ln := strings.ToLower(strings.TrimSpace(name))
	if ln == "" {
		return false
	}
	// 移动/复制的隐藏临时目标(见 copyTempPrefix),不属于用户数据。
	if strings.HasPrefix(ln, copyTempPrefix) {
		return true
	}
	// LinNasProMax 创建在库根的隐藏目录(.linNasMaxTrash / .linNasSpace)。
	if isForeignSystemName(name) {
		return true
	}
	if isDir && strings.HasPrefix(ln, ".linnasvault") {
		return true
	}
	if isDir {
		switch ln {
		case "$recycle.bin", "recycler", "system volume information", "found.000",
			"recovery", "config.msi", "msocache", "$winreagent",
			"$windows.~bt", "$windows.~ws", "$sysreset":
			return true
		}
		return false
	}
	switch ln {
	case "pagefile.sys", "hiberfil.sys", "swapfile.sys",
		"desktop.ini", "thumbs.db", "bootmgr", "bootnxt",
		"dumpstack.log.tmp", "dumpstack.log", "ntuser.dat", "ntuser.ini":
		return true
	}
	return false
}

// dirEntriesFiltered is dirEntries plus the library's excluded sub-paths and
// the hidden vault/trash directories.
func (s *Server) dirEntriesFiltered(lib *Library, abs string) ([]ListEntries, error) {
	ents, err := cachedDirEntries(abs)
	if err != nil {
		return nil, err
	}
	vaultDir := filepath.Clean(s.vaultDir())
	trashDir := ""
	if lib != nil {
		trashDir = filepath.Clean(trashDirFor(lib))
	}
	out := make([]ListEntries, 0, len(ents))
	prefixes := mediaHiddenPrefixes(s.cfg)
	for _, e := range ents {
		if isSystemHiddenEntry(e.Name, e.IsDir) {
			continue // 系统条目 / 保险箱目录一律隐藏
		}
		child := filepath.Join(abs, e.Name)
		clean := filepath.Clean(child)
		if clean == vaultDir || (trashDir != "" && clean == trashDir) {
			continue
		}
		if e.IsDir && s.cfg.ExcludedAbs(lib, child) {
			continue
		}
		// 未完成的上传(.part)不显示,避免污染目录
		if !e.IsDir && strings.HasSuffix(strings.ToLower(e.Name), ".part") {
			continue
		}
		if lib != nil {
			e.MediaHidden = vpathMediaHidden(prefixes, VirtualPath(lib, child))
		}
		out = append(out, e)
	}
	return out, nil
}
