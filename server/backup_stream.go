package main

import (
	"archive/tar"
	"bufio"
	"bytes"
	"compress/gzip"
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/sha256"
	"database/sql"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

func prepareBackupTarget(target, dataDir string) (string, error) {
	target = strings.TrimSpace(target)
	if target == "" {
		return "", errors.New("尚未设置备份目标目录")
	}
	abs, err := filepath.Abs(target)
	if err != nil {
		return "", fmt.Errorf("备份目录无效: %w", err)
	}
	if dataDir != "" {
		dataAbs, err := filepath.Abs(dataDir)
		if err == nil && pathWithin(abs, dataAbs) {
			return "", errors.New("备份目录不能位于数据目录内")
		}
	}
	if err := os.MkdirAll(abs, 0o755); err != nil {
		return "", fmt.Errorf("无法创建备份目录: %w", err)
	}
	probe, err := os.CreateTemp(abs, ".linnas-probe-*")
	if err != nil {
		return "", fmt.Errorf("备份目录不可写: %w", err)
	}
	probeName := probe.Name()
	_ = probe.Close()
	_ = os.Remove(probeName)
	return abs, nil
}

// pathWithin 判断 child 是否等于 parent 或位于 parent 之下(忽略大小写)。
func pathWithin(child, parent string) bool {
	c := strings.TrimRight(filepath.Clean(child), `\/`)
	p := strings.TrimRight(filepath.Clean(parent), `\/`)
	if c == "" || p == "" {
		return false
	}
	if strings.EqualFold(c, p) {
		return true
	}
	return strings.HasPrefix(strings.ToLower(c), strings.ToLower(p)+string(os.PathSeparator)) ||
		strings.HasPrefix(strings.ToLower(c), strings.ToLower(p)+"/")
}

// nextBackupName 生成 linnas-backup-时间戳.lnbak;同一秒重复时追加序号。
func nextBackupName(target string, now time.Time) string {
	base := "linnas-backup-" + now.Format("20060102-150405")
	name := base + backupArchiveExt
	for i := 2; ; i++ {
		if _, err := os.Stat(filepath.Join(target, name)); errors.Is(err, os.ErrNotExist) {
			return name
		}
		name = fmt.Sprintf("%s-%d%s", base, i, backupArchiveExt)
	}
}

// pruneBackups 只保留最近 keep 份归档(按文件名排序,时间戳可直接比较)。
func pruneBackups(target string, keep int) {
	if keep <= 0 {
		return
	}
	matches, err := filepath.Glob(filepath.Join(target, "linnas-backup-*"+backupArchiveExt))
	if err != nil {
		return
	}
	sort.Sort(sort.Reverse(sort.StringSlice(matches)))
	for i, p := range matches {
		if i < keep {
			continue
		}
		if err := os.Remove(p); err == nil {
			log.Printf("轮换旧备份: %s", filepath.Base(p))
		}
	}
}

// ---- 状态清单收集 ----

type backupEntry struct {
	Name string // tar 内的相对路径(正斜杠)
	Path string // 源文件路径;Data 非空时忽略
	Data []byte
}

// collectBackupEntries 汇总所有需要备份的文件,数据库使用一致快照。
func (s *Server) collectBackupEntries(tmpDir string) ([]backupEntry, error) {
	entries, err := s.snapshotDatabases(tmpDir)
	if err != nil {
		return nil, err
	}
	seen := map[string]bool{}
	for _, e := range entries {
		seen[e.Name] = true
	}
	add := func(rel, path string) {
		rel = filepath.ToSlash(rel)
		if seen[rel] {
			return
		}
		info, err := os.Stat(path)
		if err != nil || !info.Mode().IsRegular() {
			return
		}
		seen[rel] = true
		entries = append(entries, backupEntry{Name: rel, Path: path})
	}
	for _, rel := range backupStateFiles {
		add(rel, filepath.Join(s.cfg.DataDir, rel))
	}
	matches, _ := filepath.Glob(filepath.Join(s.cfg.DataDir, "organize", "journal-*.jsonl"))
	for _, m := range matches {
		if rel, err := filepath.Rel(s.cfg.DataDir, m); err == nil {
			add(rel, m)
		}
	}
	for _, dir := range []string{"vault", filepath.Join("space", "files")} {
		root := filepath.Join(s.cfg.DataDir, dir)
		_ = filepath.WalkDir(root, func(path string, d fs.DirEntry, err error) error {
			if err != nil || d.IsDir() {
				return nil
			}
			if rel, relErr := filepath.Rel(s.cfg.DataDir, path); relErr == nil {
				add(rel, path)
			}
			return nil
		})
	}
	sort.Slice(entries, func(i, j int) bool { return entries[i].Name < entries[j].Name })
	if len(entries) == 0 {
		return nil, errors.New("数据目录为空,没有可备份的状态文件")
	}
	return entries, nil
}

// snapshotDatabases 用 VACUUM INTO 导出 index.db 与 space.db 的一致快照。
// 数据库尚未打开时退回复制原始文件(连同 WAL/SHM)。
func (s *Server) snapshotDatabases(tmpDir string) ([]backupEntry, error) {
	var out []backupEntry
	if s.index != nil && s.index.db != nil {
		dst := filepath.Join(tmpDir, "index.db")
		if err := vacuumInto(s.index.db, dst); err != nil {
			return nil, fmt.Errorf("快照索引数据库失败: %w", err)
		}
		out = append(out, backupEntry{Name: "index.db", Path: dst})
	} else {
		out = append(out, rawDBEntries(s.cfg.DataDir, "index.db")...)
	}
	s.spaceMu.Lock()
	sp := s.space
	s.spaceMu.Unlock()
	if sp != nil && sp.db != nil {
		dst := filepath.Join(tmpDir, "space.db")
		if err := vacuumInto(sp.db, dst); err != nil {
			return nil, fmt.Errorf("快照对话空间数据库失败: %w", err)
		}
		out = append(out, backupEntry{Name: "space.db", Path: dst})
	} else {
		out = append(out, rawDBEntries(s.cfg.DataDir, "space.db")...)
	}
	return out, nil
}

func rawDBEntries(dataDir, base string) []backupEntry {
	var out []backupEntry
	for _, suffix := range []string{"", "-wal", "-shm"} {
		p := filepath.Join(dataDir, base+suffix)
		if info, err := os.Stat(p); err == nil && info.Mode().IsRegular() {
			out = append(out, backupEntry{Name: base + suffix, Path: p})
		}
	}
	return out
}

// vacuumInto 在 busy 时重试一次,生成一致的数据库副本。
func vacuumInto(db *sql.DB, dst string) error {
	var lastErr error
	for attempt := 0; attempt < 2; attempt++ {
		_ = os.Remove(dst)
		if _, err := db.Exec("VACUUM INTO " + sqlQuote(dst)); err == nil {
			return nil
		} else {
			lastErr = err
		}
		time.Sleep(500 * time.Millisecond)
	}
	return lastErr
}

func sqlQuote(s string) string {
	return "'" + strings.ReplaceAll(s, "'", "''") + "'"
}

// ---- 归档写入 / 读取 ----

type backupManifestFile struct {
	Path   string `json:"path"`
	Size   int64  `json:"size"`
	SHA256 string `json:"sha256"`
}

type backupManifest struct {
	Format    int                  `json:"format"`
	CreatedAt int64                `json:"createdAt"`
	Version   string               `json:"version"`
	Encrypted bool                 `json:"encrypted"`
	Files     []backupManifestFile `json:"files"`
}

// writeBackupStream 写入头 + (可选加密的) tar.gz。
func writeBackupStream(dst io.Writer, password string, entries []backupEntry) error {
	password = strings.TrimSpace(password)
	encrypted := password != ""
	salt := make([]byte, 16)
	prefix := make([]byte, 8)
	var aead cipher.AEAD
	if encrypted {
		if _, err := rand.Read(salt); err != nil {
			return err
		}
		if _, err := rand.Read(prefix); err != nil {
			return err
		}
		key := pbkdf2Key([]byte(password), salt, backupKDFIter, backupKDFKeyLen)
		block, err := aes.NewCipher(key)
		if err != nil {
			return err
		}
		if aead, err = cipher.NewGCM(block); err != nil {
			return err
		}
	}
	if err := writeBackupHeader(dst, encrypted, salt, prefix); err != nil {
		return err
	}

	var sink io.Writer = dst
	var cw *backupChunkWriter
	if encrypted {
		cw = &backupChunkWriter{w: dst, aead: aead, prefix: prefix, buf: make([]byte, 0, backupChunkSize)}
		sink = cw
	}
	bw := bufio.NewWriterSize(sink, 64<<10)
	if _, _, err := writeTarGz(bw, entries); err != nil {
		return err
	}
	if err := bw.Flush(); err != nil {
		return err
	}
	if cw != nil {
		return cw.Close()
	}
	return nil
}

func writeBackupHeader(w io.Writer, encrypted bool, salt, prefix []byte) error {
	h := make([]byte, 0, backupHeaderSize)
	h = append(h, backupMagic...)
	h = append(h, backupFormat)
	if encrypted {
		h = append(h, 1)
	} else {
		h = append(h, 0)
	}
	if len(salt) != 16 || len(prefix) != 8 {
		return errors.New("备份头参数错误")
	}
	h = append(h, salt...)
	h = append(h, prefix...)
	var cs [4]byte
	binary.BigEndian.PutUint32(cs[:], backupChunkSize)
	h = append(h, cs[:]...)
	_, err := w.Write(h)
	return err
}

// writeTarGz 把条目与 manifest 写进 tar.gz,返回清单与条目数。
func writeTarGz(out io.Writer, entries []backupEntry) (backupManifest, int, error) {
	manifest := backupManifest{
		Format:    backupFormat,
		CreatedAt: time.Now().Unix(),
		Version:   Version,
		Files:     make([]backupManifestFile, 0, len(entries)),
	}
	gz := gzip.NewWriter(out)
	tw := tar.NewWriter(gz)
	now := time.Now()
	for _, e := range entries {
		var (
			body io.Reader
			size int64
			mod  time.Time
			f    *os.File
		)
		if e.Data != nil {
			size = int64(len(e.Data))
			body = bytes.NewReader(e.Data)
			mod = now
		} else {
			info, err := os.Stat(e.Path)
			if err != nil {
				continue
			}
			opened, err := os.Open(e.Path)
			if err != nil {
				continue
			}
			f = opened
			size = info.Size()
			mod = info.ModTime()
			body = f
		}
		name := filepath.ToSlash(e.Name)
		hdr := &tar.Header{Name: name, Mode: 0o600, Size: size, ModTime: mod, Typeflag: tar.TypeReg}
		if err := tw.WriteHeader(hdr); err != nil {
			if f != nil {
				_ = f.Close()
			}
			return manifest, 0, err
		}
		h := sha256.New()
		n, err := io.Copy(tw, io.TeeReader(body, h))
		if f != nil {
			_ = f.Close()
		}
		if err != nil {
			return manifest, 0, err
		}
		manifest.Files = append(manifest.Files, backupManifestFile{
			Path: name, Size: n, SHA256: hex.EncodeToString(h.Sum(nil)),
		})
	}
	raw, err := json.MarshalIndent(manifest, "", "  ")
	if err != nil {
		return manifest, 0, err
	}
	hdr := &tar.Header{Name: "manifest.json", Mode: 0o600, Size: int64(len(raw)), ModTime: now, Typeflag: tar.TypeReg}
	if err := tw.WriteHeader(hdr); err != nil {
		return manifest, 0, err
	}
	if _, err := tw.Write(raw); err != nil {
		return manifest, 0, err
	}
	if err := tw.Close(); err != nil {
		return manifest, 0, err
	}
	if err := gz.Close(); err != nil {
		return manifest, 0, err
	}
	return manifest, len(manifest.Files), nil
}

// backupChunkWriter 把明文按固定大小分块加密,每块前缀 uint32 明文长度。
type backupChunkWriter struct {
	w       io.Writer
	aead    cipher.AEAD
	prefix  []byte
	counter uint32
	buf     []byte
}

func (c *backupChunkWriter) Write(p []byte) (int, error) {
	total := len(p)
	for len(p) > 0 {
		space := backupChunkSize - len(c.buf)
		if space > len(p) {
			space = len(p)
		}
		c.buf = append(c.buf, p[:space]...)
		p = p[space:]
		if len(c.buf) == backupChunkSize {
			if err := c.flush(); err != nil {
				return total - len(p), err
			}
		}
	}
	return total, nil
}

func (c *backupChunkWriter) flush() error {
	if len(c.buf) == 0 {
		return nil
	}
	nonce := make([]byte, 12)
	copy(nonce, c.prefix)
	binary.BigEndian.PutUint32(nonce[8:], c.counter)
	c.counter++
	sealed := c.aead.Seal(nil, nonce, c.buf, nil)
	var lenBuf [4]byte
	binary.BigEndian.PutUint32(lenBuf[:], uint32(len(c.buf)))
	if _, err := c.w.Write(lenBuf[:]); err != nil {
		return err
	}
	if _, err := c.w.Write(sealed); err != nil {
		return err
	}
	c.buf = c.buf[:0]
	return nil
}

func (c *backupChunkWriter) Close() error { return c.flush() }

// backupChunkReader 解密密文块,验证失败说明口令错误或归档损坏。
type backupChunkReader struct {
	r       *bufio.Reader
	aead    cipher.AEAD
	prefix  []byte
	counter uint32
	pending []byte
}

func (c *backupChunkReader) Read(p []byte) (int, error) {
	for len(c.pending) == 0 {
		var lenBuf [4]byte
		if _, err := io.ReadFull(c.r, lenBuf[:]); err != nil {
			if err == io.EOF {
				return 0, io.EOF
			}
			if err == io.ErrUnexpectedEOF {
				return 0, errors.New("备份归档不完整")
			}
			return 0, err
		}
		n := int(binary.BigEndian.Uint32(lenBuf[:]))
		if n <= 0 || n > backupChunkSize {
			return 0, errors.New("备份归档块长度异常")
		}
		sealed := make([]byte, n+backupTagSize)
		if _, err := io.ReadFull(c.r, sealed); err != nil {
			return 0, errors.New("备份归档不完整")
		}
		nonce := make([]byte, 12)
		copy(nonce, c.prefix)
		binary.BigEndian.PutUint32(nonce[8:], c.counter)
		c.counter++
		plain, err := c.aead.Open(nil, nonce, sealed, nil)
		if err != nil {
			return 0, errors.New("备份口令错误或归档已损坏")
		}
		c.pending = plain
	}
	n := copy(p, c.pending)
	c.pending = c.pending[n:]
	return n, nil
}

// openBackupStream 校验头并返回明文读取器。
