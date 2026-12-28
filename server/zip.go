package main

import (
	"archive/zip"
	"io"
	"io/fs"
	"log"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
)

// ============================================================
//  文件夹打包下载:把选中的多个文件/文件夹在服务端边打包边流式输出。
//  压缩策略:图片/音视频/压缩包等已压缩格式用 Store(不二次压缩),
//  其余用 Deflate。保险箱、回收站、排除目录、未完成上传(.part)一律跳过。
// ============================================================

// zipStoreExt 判断该扩展名的文件是否已压缩、再次 Deflate 无意义。
func zipStoreExt(ext string) bool {
	switch ext {
	case ".mp4", ".m4v", ".mkv", ".avi", ".mov", ".wmv", ".flv", ".webm", ".ts", ".rmvb",
		".mp3", ".flac", ".aac", ".m4a", ".ogg", ".opus", ".wav", ".wma",
		".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp", ".heic", ".avif",
		".zip", ".7z", ".rar", ".gz", ".bz2", ".xz", ".zst", ".iso":
		return true
	}
	return false
}

// zipSlash 把本地路径分隔符统一成 zip 要求的 "/"。
func zipSlash(p string) string { return strings.ReplaceAll(p, "\\", "/") }

// 预读窗口与单文件上限。zip.Writer 必须按顺序逐条写入,所以只能
// 「并行读、串行写」:预读把下一批文件的磁盘读与当前条目的写出
// (Deflate 压缩 / 网络发送)重叠起来,小文件多的目录打包明显更快。
// 只预读体积适中的普通文件,大文件仍由消费方边读边写,避免整块进内存;
// 预读内存上限 ≈ 窗口 × 单文件上限。
const (
	zipPrefetchWindow  = 4
	zipPrefetchMaxFile = 8 << 20 // 8MiB
)

// zipEntry 是一个待写入 zip 的条目(文件或目录)。
type zipEntry struct {
	abs     string // 本地绝对路径
	zipName string // zip 内路径(不含目录项自带的结尾 "/")
	isDir   bool
	info    os.FileInfo

	// 预读结果:必须等 done 关闭后才可读。prefetched=false 表示没有
	// 预读(目录 / 超过上限 / 读取失败),由消费方直接流式读取。
	done       chan struct{}
	data       []byte
	prefetched bool
}

// handleZip GET /api/zip?vpaths=/lib1/dir,/lib1/file.txt&name=xxx.zip
// 边打包边流式下载,不落临时文件。
func (s *Server) handleZip(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	var vpaths []string
	for _, raw := range q["vpaths"] {
		for _, v := range strings.Split(raw, ",") {
			if v = strings.TrimSpace(v); v != "" {
				vpaths = append(vpaths, v)
			}
		}
	}
	if len(vpaths) == 0 {
		writeErr(w, 400, "未选择要下载的条目")
		return
	}
	name := strings.TrimSpace(q.Get("name"))
	if name == "" {
		name = "下载"
	}
	if !strings.HasSuffix(strings.ToLower(name), ".zip") {
		name += ".zip"
	}

	type zipItem struct {
		lib  *Library
		abs  string
		base string
	}
	var items []zipItem
	used := map[string]bool{}
	for _, vp := range vpaths {
		lib, abs, err := s.cfg.Resolve(vp)
		if err != nil {
			writeErr(w, 400, err.Error())
			return
		}
		if s.inVault(abs) {
			writeErr(w, 403, "保险箱内容请通过「隐私保险箱」访问")
			return
		}
		if s.excluded(lib, abs) {
			writeErr(w, 403, "该路径已被排除")
			return
		}
		if s.inTrash(abs) {
			writeErr(w, 403, "回收站内容无法打包下载")
			return
		}
		if hasForeignSystemSegment(abs) {
			writeErr(w, 403, "该目录由 LinNasProMax 管理，已忽略")
			return
		}
		if _, err := os.Stat(abs); err != nil {
			writeErr(w, 404, "条目不存在: "+BaseVirtual(vp))
			return
		}
		base := BaseVirtual(vp)
		if base == "" || strings.EqualFold(base, lib.ID) {
			base = lib.Name
		}
		// 同名去重
		uniq := base
		for i := 1; used[uniq]; i++ {
			ext := filepath.Ext(base)
			stem := strings.TrimSuffix(base, ext)
			uniq = stem + " (" + itoa(i) + ")" + ext
		}
		used[uniq] = true
		items = append(items, zipItem{lib: lib, abs: abs, base: uniq})
	}

	w.Header().Set("Content-Type", "application/zip")
	w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+urlPathEscape(name))
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)

	zw := zip.NewWriter(w)
	vaultDir := s.vaultDir()
	// 先按顺序收集全部条目(目录 walk 只做元数据,不读正文),再统一写入,
	// 这样写入阶段才能并行预读下一批文件。
	var entries []*zipEntry
	for _, it := range items {
		info, err := os.Stat(it.abs)
		if err != nil {
			continue
		}
		if info.IsDir() {
			if err := s.collectZipEntries(it.lib, vaultDir, it.abs, it.base, &entries); err != nil {
				log.Printf("打包目录 %s 出错: %v", it.abs, err)
			}
			continue
		}
		entries = append(entries, &zipEntry{abs: it.abs, zipName: it.base, isDir: false, info: info})
	}
	writeZipEntries(zw, entries)
	if err := zw.Close(); err != nil {
		log.Printf("关闭 zip 流出错: %v", err)
	}
}

// collectZipEntries 递归收集一个目录下的条目(保持 WalkDir 顺序),只做
// 元数据收集、不写入;写入统一交给 writeZipEntries 以便并行预读。
func (s *Server) collectZipEntries(lib *Library, vaultDir, abs, zipName string, out *[]*zipEntry) error {
	root := abs
	return filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil // 跳过不可读项
		}
		if p == root {
			return nil
		}
		dec := indexWalkDecision(s.cfg, lib, vaultDir, p, d)
		if dec.skipSubtree {
			return fs.SkipDir
		}
		if dec.skip {
			return nil
		}
		rel, relErr := filepath.Rel(root, p)
		if relErr != nil {
			return nil
		}
		info, ierr := d.Info()
		if ierr != nil {
			return nil
		}
		*out = append(*out, &zipEntry{
			abs:     p,
			zipName: path.Join(zipName, zipSlash(rel)),
			isDir:   d.IsDir(),
			info:    info,
		})
		return nil
	})
}

// writeZipEntries 按收集顺序把条目写进 zip。条目多于一个时并行预读文件
// 正文,让磁盘读与上一条的写出重叠;写入本身始终串行(zip.Writer 的约束)。
//
// 预读用「窗口令牌」限流:worker 先领一个令牌再取下标,消费方写完一条才把
// 令牌还回去,于是「已派发但尚未写出」的条目数始终不超过窗口,内存有界
// (窗口 × 单文件上限)。令牌必须在消费方手里归还、而不是 worker 写完就还,
// 否则 worker 会抢跑到很远、把还没写出的正文全捏在内存里。
func writeZipEntries(zw *zip.Writer, entries []*zipEntry) {
	n := len(entries)
	if n == 0 {
		return
	}
	if n == 1 {
		// 单条目没有可重叠的对象,直接写,省掉预读缓冲。
		writeOneZipEntry(zw, entries[0])
		return
	}
	for _, e := range entries {
		e.done = make(chan struct{})
	}
	tokens := make(chan struct{}, zipPrefetchWindow)
	for i := 0; i < zipPrefetchWindow; i++ {
		tokens <- struct{}{}
	}
	var next atomic.Int64
	for w := 0; w < zipPrefetchWindow; w++ {
		go func() {
			for {
				<-tokens // 先领窗口名额,再取下标
				idx := int(next.Add(1) - 1)
				if idx < 0 || idx >= n {
					tokens <- struct{}{} // 没领到条目,把名额还回去
					return
				}
				e := entries[idx]
				if !e.isDir && e.info != nil {
					if size := e.info.Size(); size > 0 && size <= zipPrefetchMaxFile {
						if data, err := os.ReadFile(e.abs); err == nil {
							e.data = data
							e.prefetched = true
						}
					}
				}
				close(e.done)
				// 名额不在此归还,由消费方写完该条目后归还。
			}
		}()
	}
	for _, e := range entries {
		<-e.done
		writeOneZipEntry(zw, e)
		e.data = nil         // 及时释放,避免整包正文驻留内存
		tokens <- struct{}{} // 归还该条目占用的窗口名额
	}
}

// writeOneZipEntry 写入单个条目:已预读的直接写缓冲,否则流式读取。
func writeOneZipEntry(zw *zip.Writer, e *zipEntry) {
	if e.isDir {
		// 写入目录项(保留空目录结构)
		hdr, err := zip.FileInfoHeader(e.info)
		if err != nil {
			return
		}
		hdr.Name = e.zipName + "/"
		hdr.Method = zip.Store
		_, _ = zw.CreateHeader(hdr)
		return
	}
	hdr, err := zip.FileInfoHeader(e.info)
	if err != nil {
		log.Printf("打包文件 %s 出错: %v", e.abs, err)
		return
	}
	hdr.Name = e.zipName
	if zipStoreExt(strings.ToLower(filepath.Ext(e.abs))) {
		hdr.Method = zip.Store
	} else {
		hdr.Method = zip.Deflate
	}
	dst, err := zw.CreateHeader(hdr)
	if err != nil {
		log.Printf("打包文件 %s 出错: %v", e.abs, err)
		return
	}
	if e.prefetched {
		if _, err := dst.Write(e.data); err != nil {
			log.Printf("打包文件 %s 出错: %v", e.abs, err)
		}
		return
	}
	if err := copyZipFile(dst, e.abs); err != nil {
		log.Printf("打包文件 %s 出错: %v", e.abs, err)
	}
}

// zipCopyBufPool 复用流式拷贝缓冲,减少大文件打包时的分配与 GC。
var zipCopyBufPool = sync.Pool{New: func() any { b := make([]byte, 256<<10); return &b }}

// copyZipFile 流式把文件正文拷进 zip(用于未预读的条目)。
func copyZipFile(dst io.Writer, abs string) error {
	f, err := os.Open(abs)
	if err != nil {
		return err
	}
	defer f.Close()
	bp := zipCopyBufPool.Get().(*[]byte)
	defer zipCopyBufPool.Put(bp)
	_, err = io.CopyBuffer(dst, f, *bp)
	return err
}
