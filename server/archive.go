package main

// ============================================================
//  归档格式识别与统一遍历(zip / tar / tar.gz / tgz / gz)
//
//  预览与解压都通过 archiveWalker 顺序读取条目,共用同一套安全校验,
//  避免为每种格式各写一份预览 / 解压逻辑。
//
//  说明:
//   - zip 可按中央目录随机打开条目;tar / tar.gz / gz 只能顺序读取,
//     调用方必须消费或主动跳过当前条目内容,walker 负责丢弃剩余部分;
//   - gz 不是归档,按"单个文件"处理,输出名去掉 .gz 扩展名;
//   - 符号链接 / 硬链接 / 设备文件 / 加密条目标记为不可安全写出。
// ============================================================

import (
	"archive/tar"
	"archive/zip"
	"compress/gzip"
	"context"
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"fmt"
	"hash/crc32"
	"io"
	"os"
	"path/filepath"
	"sort"
	"strings"
)

type archiveKind int

const (
	archiveNone archiveKind = iota
	archiveZip
	archiveTar
	archiveTarGz
	archiveGz
)

// errStopWalk 让遍历提前结束;walker 把它当作正常结束,不再继续扫描。
var errStopWalk = errors.New("archive: stop walk")

// archiveKindOf 按扩展名识别归档格式(不区分大小写)。
// 注意 .tar.gz 必须先于 .gz 判断。
func archiveKindOf(name string) archiveKind {
	lower := strings.ToLower(strings.TrimSpace(name))
	switch {
	case strings.HasSuffix(lower, ".zip"):
		return archiveZip
	case strings.HasSuffix(lower, ".tar.gz"), strings.HasSuffix(lower, ".tgz"):
		return archiveTarGz
	case strings.HasSuffix(lower, ".tar"):
		return archiveTar
	case strings.HasSuffix(lower, ".gz"):
		return archiveGz
	}
	return archiveNone
}

// archiveLabel 返回给用户看的格式名,用于错误提示。
func archiveLabel(k archiveKind) string {
	switch k {
	case archiveZip:
		return "ZIP"
	case archiveTar:
		return "TAR"
	case archiveTarGz:
		return "TAR.GZ"
	case archiveGz:
		return "GZ"
	}
	return "归档"
}

// archiveEntry 是遍历时暴露给调用方的条目元数据。
type archiveEntry struct {
	Name       string
	IsDir      bool
	Size       int64 // 未压缩大小;无法得知时为 -1
	Compressed int64 // 压缩后大小;仅 zip 可得,其它为 -1
	ModTime    int64
	Regular    bool // 可安全写成普通文件
	Symlink    bool
	Encrypt    bool
	Unsup      bool // 硬链接 / 设备 / FIFO / 非常规压缩等不可安全还原的条目
	// CRC32/CRC32Known 用于归档指纹:zip 中央目录自带 CRC(无需解压),
	// tar / gz 没有内容 CRC,CRC32Known=false,由指纹计算时读取正文补算。
	CRC32      uint32
	CRC32Known bool
}

// archiveWalker 顺序遍历归档;r 仅在一次回调内有效。
type archiveWalker interface {
	Walk(ctx context.Context, fn func(e archiveEntry, r io.Reader) error) error
	Close() error
}

// openArchive 按格式打开归档,只做格式级别的初始化(不保证内容完整)。
func openArchive(abs string, kind archiveKind) (archiveWalker, error) {
	switch kind {
	case archiveZip:
		zr, err := zip.OpenReader(abs)
		if err != nil {
			return nil, err
		}
		return &zipWalker{zr: zr}, nil
	case archiveTar:
		f, err := os.Open(abs)
		if err != nil {
			return nil, err
		}
		return &tarWalker{f: f, tr: tar.NewReader(f)}, nil
	case archiveTarGz:
		f, err := os.Open(abs)
		if err != nil {
			return nil, err
		}
		gz, err := gzip.NewReader(f)
		if err != nil {
			_ = f.Close()
			return nil, err
		}
		return &tarWalker{f: f, tr: tar.NewReader(gz), gz: gz}, nil
	case archiveGz:
		f, err := os.Open(abs)
		if err != nil {
			return nil, err
		}
		gz, err := gzip.NewReader(f)
		if err != nil {
			_ = f.Close()
			return nil, err
		}
		name := strings.TrimSuffix(filepath.Base(abs), filepath.Ext(abs))
		return &gzWalker{f: f, gz: gz, name: name, size: gzipSizeHint(f)}, nil
	}
	return nil, errors.New("不支持的归档格式")
}

// validateArchive 快速校验归档能否被正确识别,供解压接口同步返回 400。
func validateArchive(abs string, kind archiveKind) error {
	switch kind {
	case archiveZip:
		zr, err := zip.OpenReader(abs)
		if err != nil {
			return err
		}
		return zr.Close()
	case archiveTar:
		f, err := os.Open(abs)
		if err != nil {
			return err
		}
		defer f.Close()
		if _, err := tar.NewReader(f).Next(); err != nil && err != io.EOF {
			return err
		}
		return nil
	case archiveTarGz, archiveGz:
		f, err := os.Open(abs)
		if err != nil {
			return err
		}
		defer f.Close()
		gz, err := gzip.NewReader(f)
		if err != nil {
			return err
		}
		return gz.Close()
	}
	return errors.New("不支持的归档格式")
}

// errReader 用于条目打开失败时占位,让调用方在读取阶段拿到错误。
type errReader struct{ err error }

func (r errReader) Read([]byte) (int, error) { return 0, r.err }

// ---------------------------- ZIP ----------------------------

type zipWalker struct{ zr *zip.ReadCloser }

func (w *zipWalker) Walk(ctx context.Context, fn func(archiveEntry, io.Reader) error) error {
	for _, f := range w.zr.File {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		isDir := strings.HasSuffix(f.Name, "/") || f.FileInfo().IsDir()
		mode := f.Mode()
		e := archiveEntry{
			Name:       f.Name,
			IsDir:      isDir,
			Size:       zipEntrySize(f),
			Compressed: zipEntryCompressed(f),
			ModTime:    f.Modified.Unix(),
			Symlink:    mode&os.ModeSymlink != 0,
			Encrypt:    f.Flags&0x1 != 0,
			Unsup:      zipUnsupportedMethod(f),
			CRC32:      f.CRC32,
			CRC32Known: true,
		}
		e.Regular = !isDir && mode.IsRegular()
		if !isDir && !e.Regular && !e.Symlink {
			e.Unsup = true
		}

		var r io.Reader
		rc, openErr := f.Open()
		if openErr == nil {
			r = rc
		} else {
			r = errReader{err: openErr}
		}
		werr := fn(e, r)
		if rc != nil {
			_ = rc.Close()
		}
		if werr != nil {
			if errors.Is(werr, errStopWalk) {
				return nil
			}
			return werr
		}
	}
	return nil
}

func (w *zipWalker) Close() error { return w.zr.Close() }

// ---------------------------- TAR / TAR.GZ ----------------------------

type tarWalker struct {
	f  *os.File
	tr *tar.Reader
	gz *gzip.Reader
}

func (w *tarWalker) Walk(ctx context.Context, fn func(archiveEntry, io.Reader) error) error {
	for {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		hdr, err := w.tr.Next()
		if err == io.EOF {
			return nil
		}
		if err != nil {
			return err
		}
		switch hdr.Typeflag {
		case tar.TypeXGlobalHeader, tar.TypeXHeader, tar.TypeGNULongName, tar.TypeGNULongLink:
			continue // 扩展头由 archive/tar 内部处理,这里跳过
		}
		e := archiveEntry{
			Name:       hdr.Name,
			Size:       hdr.Size,
			Compressed: -1,
			ModTime:    hdr.ModTime.Unix(),
		}
		switch hdr.Typeflag {
		case tar.TypeDir:
			e.IsDir = true
		case tar.TypeReg, tar.TypeRegA:
			e.Regular = true
		case tar.TypeSymlink:
			e.Symlink = true
		case tar.TypeLink:
			e.Unsup = true // 硬链接:安全起见不还原
		default:
			e.Unsup = true // 设备 / FIFO / 其它特殊条目
		}
		if werr := fn(e, w.tr); werr != nil {
			if errors.Is(werr, errStopWalk) {
				return nil
			}
			return werr
		}
	}
}

func (w *tarWalker) Close() error {
	var err error
	if w.gz != nil {
		err = w.gz.Close()
	}
	if cerr := w.f.Close(); cerr != nil && err == nil {
		err = cerr
	}
	return err
}

// ---------------------------- GZ(单文件) ----------------------------

type gzWalker struct {
	f    *os.File
	gz   *gzip.Reader
	name string
	size int64
}

func (w *gzWalker) Walk(ctx context.Context, fn func(archiveEntry, io.Reader) error) error {
	if ctx.Err() != nil {
		return ctx.Err()
	}
	e := archiveEntry{Name: w.name, Size: w.size, Compressed: -1, Regular: true}
	if err := fn(e, w.gz); err != nil && !errors.Is(err, errStopWalk) {
		return err
	}
	return nil
}

func (w *gzWalker) Close() error {
	err := w.gz.Close()
	if cerr := w.f.Close(); cerr != nil && err == nil {
		err = cerr
	}
	return err
}

// gzipSizeHint 读取 gzip 尾部 ISIZE(未压缩大小 mod 2^32)用于预览显示;
// 不可用时返回 -1。超过 4 GiB 的归档会回绕,仅作参考。
func gzipSizeHint(f *os.File) int64 {
	st, err := f.Stat()
	if err != nil || st.Size() < 4 {
		return -1
	}
	var buf [4]byte
	if _, err := f.ReadAt(buf[:], st.Size()-4); err != nil {
		return -1
	}
	size := int64(binary.LittleEndian.Uint32(buf[:]))
	if size < 0 || size > 1<<62 {
		return -1
	}
	return size
}

// archiveScanResult 是一次预扫描的统计结果。
type archiveScanResult struct {
	Skipped []string
	Files   int      // 可解压的普通文件数
	Picked  int      // 选中的条目数(含目录)
	Bytes   int64    // 选中文件未压缩大小合计
	TooMany bool     // 选中条目超过上限
	Missing []string // 白名单里在归档中不存在的条目(原始请求串)
}

// archivePreScan 遍历归档做安全过滤与限额统计,不写入任何文件。
// 选中条目的危险/不支持项会记入 Skipped;返回的 error 表示归档读取失败。
func archivePreScan(w archiveWalker, entries []string) (archiveScanResult, error) {
	var res archiveScanResult
	// 预先把白名单归一化:目录项可省略(按前缀覆盖其下条目),
	// 走一遍归档顺便记录每条选择是否真的命中,用于「缺失条目」校验。
	type selState struct {
		raw     string
		clean   string
		valid   bool
		matched bool
	}
	sels := make([]selState, 0, len(entries))
	for _, raw := range entries {
		r := strings.TrimSpace(raw)
		if r == "" {
			continue
		}
		clean, ok := zipEntryPath(r)
		sels = append(sels, selState{raw: raw, clean: clean, valid: ok})
	}
	markMatches := func(clean string) {
		for i := range sels {
			if !sels[i].valid {
				continue
			}
			if clean == sels[i].clean || strings.HasPrefix(clean, sels[i].clean+"/") {
				sels[i].matched = true
			}
		}
	}
	err := w.Walk(context.Background(), func(e archiveEntry, _ io.Reader) error {
		clean, ok := zipEntryPath(e.Name)
		if !ok {
			res.Skipped = appendSkip(res.Skipped, e.Name+"(路径不安全)")
			return nil
		}
		markMatches(clean)
		if !zipEntrySelected(clean, entries) {
			return nil
		}
		if e.Encrypt {
			res.Skipped = appendSkip(res.Skipped, clean+"(加密条目)")
			return nil
		}
		if e.Symlink {
			res.Skipped = appendSkip(res.Skipped, clean+"(符号链接)")
			return nil
		}
		if e.Unsup {
			res.Skipped = appendSkip(res.Skipped, clean+"(不支持的条目类型)")
			return nil
		}
		if !e.IsDir {
			if !e.Regular {
				res.Skipped = appendSkip(res.Skipped, clean+"(非普通文件)")
				return nil
			}
			if e.Size > zipExtractMaxTotal {
				res.Skipped = appendSkip(res.Skipped, clean+"(超过单次解压上限)")
				return nil
			}
			if e.Compressed > 0 && e.Size > zipExtractRatioFloor &&
				e.Size/e.Compressed > zipExtractMaxRatio {
				res.Skipped = appendSkip(res.Skipped, clean+"(压缩比异常)")
				return nil
			}
			if e.Size > 0 {
				res.Bytes += e.Size
			}
			res.Files++
		}
		res.Picked++
		if res.Picked > zipExtractMaxEntries {
			res.TooMany = true
			return errStopWalk
		}
		return nil
	})
	for _, st := range sels {
		if !st.valid || !st.matched {
			res.Missing = append(res.Missing, st.raw)
		}
	}
	return res, err
}

// ---------------------------- 打包完整性校验 / 摘要 ----------------------------

// zipPostPackVerify 控制打包任务完成后是否重新打开 zip 校验条目数与 CRC。
// 默认开启(可选关闭);测试可临时切换。
var zipPostPackVerify = true

// fileSHA256 流式计算文件的 SHA-256,返回十六进制摘要与文件字节数。
// 采用流式复制,不把整包读入内存,适合大文件场景。
func fileSHA256(abs string) (string, int64, error) {
	f, err := os.Open(abs)
	if err != nil {
		return "", 0, err
	}
	defer f.Close()
	h := sha256.New()
	n, err := io.Copy(h, f)
	if err != nil {
		return "", 0, err
	}
	return hex.EncodeToString(h.Sum(nil)), n, nil
}

// zipVerifyResult 是打包后完整性校验的统计结果。
type zipVerifyResult struct {
	Entries int   // 归档条目总数(含目录项)
	Bytes   int64 // 解压后正文总字节
}

// verifyZipArchive 重新打开 zip,逐条目读取正文以校验 CRC(读到 io.EOF 即通过),
// 同时统计条目数与解压后总字节。wantEntries >= 0 时校验条目数是否一致(不一致报错)。
// 正文以 256 KiB 缓冲流式拷到 io.Discard,不会把大文件整块读入内存。
func verifyZipArchive(abs string, wantEntries int) (zipVerifyResult, error) {
	zr, err := zip.OpenReader(abs)
	if err != nil {
		return zipVerifyResult{}, err
	}
	defer zr.Close()

	var res zipVerifyResult
	buf := make([]byte, 256*1024)
	for _, f := range zr.File {
		res.Entries++
		if f.FileInfo().IsDir() {
			continue
		}
		rc, oerr := f.Open()
		if oerr != nil {
			return res, fmt.Errorf("条目 %q 无法打开: %w", f.Name, oerr)
		}
		n, cerr := io.CopyBuffer(io.Discard, rc, buf)
		_ = rc.Close()
		if cerr != nil {
			return res, fmt.Errorf("条目 %q CRC 校验失败: %w", f.Name, cerr)
		}
		res.Bytes += n
	}
	if wantEntries >= 0 && res.Entries != wantEntries {
		return res, fmt.Errorf("条目数不符: 期望 %d, 实际 %d", wantEntries, res.Entries)
	}
	return res, nil
}

// ---------------------------- 归档指纹(重复归档识别) ----------------------------

const (
	// archiveFingerprintMaxEntries 是参与指纹计算的条目上限,超过则放弃(视为不可比较)。
	archiveFingerprintMaxEntries = 20000
	// archiveFingerprintMaxBytes 是 tar/gz 补算 CRC 时允许读取的正文上限(500MB)。
	archiveFingerprintMaxBytes = int64(500) << 20
)

// archiveFingerprintEntry 是指纹里的一条记录:相对路径 + CRC32 + 未压缩大小。
type archiveFingerprintEntry struct {
	Rel   string
	CRC32 uint32
	Size  int64
}

// archiveFingerprintDigest 计算指纹摘要:条目数 + 排序后每行 "相对路径|CRC32|大小" 的 SHA-256。
// 先按 (路径,大小,CRC) 排序,保证结果与条目顺序无关、稳定可复现。
func archiveFingerprintDigest(entries []archiveFingerprintEntry) string {
	sorted := make([]archiveFingerprintEntry, len(entries))
	copy(sorted, entries)
	sort.Slice(sorted, func(i, j int) bool {
		if sorted[i].Rel != sorted[j].Rel {
			return sorted[i].Rel < sorted[j].Rel
		}
		if sorted[i].Size != sorted[j].Size {
			return sorted[i].Size < sorted[j].Size
		}
		return sorted[i].CRC32 < sorted[j].CRC32
	})
	h := sha256.New()
	fmt.Fprintf(h, "n=%d\n", len(sorted))
	for _, e := range sorted {
		fmt.Fprintf(h, "%s|%08x|%d\n", e.Rel, e.CRC32, e.Size)
	}
	return hex.EncodeToString(h.Sum(nil))
}

// archiveFingerprint 计算指定归档的指纹,返回摘要与参与计算的条目数。
// zip 直接取中央目录 CRC(不读正文);tar / gz 没有内容 CRC,读取正文累计(受 500MB 上限约束)。
// 只统计可安全写出的普通文件条目,目录 / 符号链接等不计入。
func archiveFingerprint(abs string, kind archiveKind) (string, int, error) {
	w, err := openArchive(abs, kind)
	if err != nil {
		return "", 0, err
	}
	defer w.Close()

	var entries []archiveFingerprintEntry
	var read int64
	tooMany := false
	walkErr := w.Walk(context.Background(), func(e archiveEntry, r io.Reader) error {
		if e.IsDir || !e.Regular {
			return nil
		}
		rel, ok := zipEntryPath(e.Name)
		if !ok || rel == "" {
			return nil
		}
		if len(entries) >= archiveFingerprintMaxEntries {
			tooMany = true
			return errStopWalk
		}
		crc := e.CRC32
		size := e.Size
		if !e.CRC32Known {
			h := crc32.NewIEEE()
			budget := archiveFingerprintMaxBytes - read
			if budget <= 0 {
				return errors.New("归档正文超过指纹读取上限")
			}
			n, cErr := io.Copy(h, io.LimitReader(r, budget))
			read += n
			if cErr != nil {
				return cErr
			}
			if read >= archiveFingerprintMaxBytes && n == budget {
				return errors.New("归档正文超过指纹读取上限")
			}
			crc = h.Sum32()
			if size < 0 {
				size = n
			}
		}
		entries = append(entries, archiveFingerprintEntry{Rel: rel, CRC32: crc, Size: size})
		return nil
	})
	if walkErr != nil {
		return "", 0, walkErr
	}
	if tooMany {
		return "", 0, errors.New("归档条目过多,跳过指纹")
	}
	return archiveFingerprintDigest(entries), len(entries), nil
}
