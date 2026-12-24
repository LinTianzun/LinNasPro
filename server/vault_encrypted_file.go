package main

import (
	"crypto/cipher"
	"errors"
	"io"
	"os"
	"sync"
)

// encryptedFile:在 .lvault 容器上提供随机访问读取,
// 实现 io.ReaderAt + io.ReadSeeker,供 http.ServeContent 做 Range / 视频拖动。
// 解密按需进行:ReadAt 只解涉及到的块,不从头解整个文件。
// 见 docs/VAULT_ENCRYPTION.md §5。

type encryptedFile struct {
	f         *os.File
	dataStart int64
	cek       []byte
	gcm       cipher.AEAD // 整个文件复用同一个 AEAD,避免每块都重建 AES-GCM
	plainSize int64
	blockSize int
	pos       int64 // 顺序读取位置(Read/Seek 使用)

	// 单块解密缓存:上层(io.Copy / http.ServeContent)常用 32KB 缓冲,
	// 一个 64KB 密块会被拆成两次 ReadAt;没有缓存时整块要解密两遍。
	// 缓存只追加不改写旧切片,命中时调用方仅读取,无需复制。
	mu          sync.Mutex
	cachedIndex uint64
	cachedPlain []byte
	hasCache    bool
}

var _ io.ReaderAt = (*encryptedFile)(nil)
var _ io.ReadSeeker = (*encryptedFile)(nil)

func openEncryptedFile(path string, mk []byte) (*encryptedFile, error) {
	f, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	h, dataStart, err := readLvaultHeader(f)
	if err != nil {
		_ = f.Close()
		return nil, err
	}
	cek, err := unwrapCEK(mk, h.WrappedCEK, h.CekNonce)
	if err != nil {
		_ = f.Close()
		return nil, err
	}
	gcm, err := newGCM(cek)
	if err != nil {
		_ = f.Close()
		return nil, err
	}
	return &encryptedFile{f: f, dataStart: dataStart, cek: cek, gcm: gcm, plainSize: h.PlainSize, blockSize: h.BlockSize}, nil
}

func (e *encryptedFile) PlainSize() int64 { return e.plainSize }

func (e *encryptedFile) Close() error { return e.f.Close() }

// Read 支持顺序读取(ServeContent 用),内部记录位置。
func (e *encryptedFile) Read(p []byte) (int, error) {
	if len(p) == 0 {
		return 0, nil
	}
	if e.pos >= e.plainSize {
		return 0, io.EOF
	}
	n, err := e.ReadAt(p, e.pos)
	e.pos += int64(n)
	return n, err
}

func (e *encryptedFile) ReadAt(p []byte, off int64) (int, error) {
	if off < 0 {
		return 0, errors.New("保险箱:负偏移")
	}
	if off >= e.plainSize {
		if len(p) == 0 {
			return 0, nil
		}
		return 0, io.EOF
	}
	want := len(p)
	avail := e.plainSize - off
	if int64(len(p)) > avail {
		p = p[:avail]
	}
	total := 0
	for len(p) > 0 {
		blockIndex := uint64(off / int64(e.blockSize))
		inBlock := off % int64(e.blockSize)
		thisBlockPlain := blockPlainLen(blockIndex, e.plainSize, e.blockSize)
		plain, err := e.readBlock(blockIndex, thisBlockPlain)
		if err != nil {
			return total, err
		}
		start := inBlock
		n := int64(len(p))
		if n > thisBlockPlain-start {
			n = thisBlockPlain - start
		}
		copy(p[:n], plain[start:start+n])
		p = p[n:]
		off += n
		total += int(n)
	}
	// io.ReaderAt 契约:读到的字节数少于请求长度时必须返回非 nil 错误(这里是 EOF),
	// 否则 io.ReadFull / http.ServeContent 之类的调用方无法区分「读完」和「文件中途截断」。
	if total < want {
		return total, io.EOF
	}
	return total, nil
}

func (e *encryptedFile) readBlock(index uint64, plainLen int64) ([]byte, error) {
	e.mu.Lock()
	if e.hasCache && e.cachedIndex == index && int64(len(e.cachedPlain)) == plainLen {
		plain := e.cachedPlain
		e.mu.Unlock()
		return plain, nil
	}
	e.mu.Unlock()
	off := blockOffset(e.dataStart, index, e.blockSize)
	encodedLen := lvaultNonceSize + int(plainLen) + lvaultTagSize
	buf := make([]byte, encodedLen)
	if _, err := e.f.ReadAt(buf, off); err != nil {
		return nil, err
	}
	plain, err := decryptBlockWith(e.gcm, index, buf)
	if err != nil {
		return nil, err
	}
	e.mu.Lock()
	e.cachedIndex, e.cachedPlain, e.hasCache = index, plain, true
	e.mu.Unlock()
	return plain, nil
}

// Seek 实现 io.Seeker(相对明文流,语义与 os.File 一致)。
func (e *encryptedFile) Seek(offset int64, whence int) (int64, error) {
	var abs int64
	switch whence {
	case io.SeekStart:
		abs = offset
	case io.SeekCurrent:
		abs = e.pos + offset
	case io.SeekEnd:
		abs = e.plainSize + offset
	default:
		return 0, errors.New("保险箱:不支持的 whence")
	}
	if abs < 0 {
		return 0, errors.New("保险箱:负偏移")
	}
	e.pos = abs
	return abs, nil
}

// writeEncryptedToFile 加密写入:保留函数名供容器单测使用(不带文件名)。
func writeEncryptedToFile(dstPath string, src io.Reader, mk []byte) (int64, error) {
	return writeEncryptedStreamNamed(dstPath, src, mk, "")
}

// writeEncryptedStream 把明文 src 流式加密写入 dstPath(不加密文件名)。
func writeEncryptedStream(dstPath string, src io.Reader, mk []byte) (int64, error) {
	return writeEncryptedStreamNamed(dstPath, src, mk, "")
}

// writeEncryptedStreamNamed 把明文 src 流式加密写入 dstPath,返回明文字节数。
// displayName 非空时把显示名加密后写进 header(磁盘文件名是 token,不含显示名)。
//
// 明文只在内存里停留一个块(64KB),磁盘上只出现密文;头部区先占位、
// 数据写完后再回填,因此不需要把整份密文缓冲在内存,也不需要二次拷贝。
// 出错时会删掉半成品文件,避免保险箱里留下无法解密的残片。
func writeEncryptedStreamNamed(dstPath string, src io.Reader, mk []byte, displayName string) (int64, error) {
	if err := ensureCEKLen(mk); err != nil {
		return 0, err
	}
	cek, err := newCEK()
	if err != nil {
		return 0, err
	}
	gcm, err := newGCM(cek)
	if err != nil {
		return 0, err
	}
	wrapped, cekNonce, err := wrapCEK(mk, cek)
	if err != nil {
		return 0, err
	}
	var nameEnc, nameNonce string
	if displayName != "" {
		nameEnc, nameNonce, err = sealVaultName(mk, displayName)
		if err != nil {
			return 0, err
		}
	}
	// 写入前按最坏情况的 PlainSize 预检头部大小:显示名超长时直接失败,
	// 不必把整份文件加密一遍才在回填头部时报错(旧版会白跑一次全量加密)。
	probe := lvaultHeader{
		WrappedCEK: wrapped,
		CekNonce:   cekNonce,
		PlainSize:  int64(1) << 62,
		BlockSize:  lvaultBlockSize,
		Name:       nameEnc,
		NameNonce:  nameNonce,
	}
	if err := lvaultHeaderFits(probe, lvaultHeaderReserve); err != nil {
		return 0, err
	}
	f, err := os.OpenFile(dstPath, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o600)
	if err != nil {
		return 0, err
	}
	committed := false
	defer func() {
		_ = f.Close()
		if !committed {
			_ = os.Remove(dstPath)
		}
	}()

	// 预留固定头部区,数据从 lvaultHeaderReserve 开始写。
	if _, err := f.Seek(lvaultHeaderReserve, io.SeekStart); err != nil {
		return 0, err
	}
	var plain [lvaultBlockSize]byte
	var total int64
	var index uint64
	for {
		n, rerr := io.ReadFull(src, plain[:])
		if n > 0 {
			encoded := encryptBlockWith(gcm, index, plain[:n])
			// 短写必须当错误:os.File.Write 在磁盘满 / 网络盘抖动时可能只写一部分
			// 而返回 nil 错。漏检会写出一份「头部声明 PlainSize、数据区却少一块」的
			// 容器,回放时中途解密失败,且旧版已删除,用户无从察觉。
			if nw, werr := f.Write(encoded); werr != nil {
				return 0, werr
			} else if nw != len(encoded) {
				return 0, io.ErrShortWrite
			}
			total += int64(n)
			index++
		}
		if rerr == io.EOF || rerr == io.ErrUnexpectedEOF {
			break
		}
		if rerr != nil {
			return 0, rerr
		}
	}

	h := lvaultHeader{
		WrappedCEK: wrapped,
		CekNonce:   cekNonce,
		PlainSize:  total,
		BlockSize:  lvaultBlockSize,
		Name:       nameEnc,
		NameNonce:  nameNonce,
	}
	if n, err := writeLvaultHeaderFixed(f, h, lvaultHeaderReserve); err != nil {
		return 0, err
	} else if n != int64(lvaultHeaderReserve) {
		return 0, io.ErrShortWrite
	}
	if err := f.Sync(); err != nil {
		return 0, err
	}
	if err := f.Close(); err != nil {
		return 0, err
	}
	committed = true
	return total, nil
}

func ensureCEKLen(mk []byte) error {
	if len(mk) != 32 {
		return errors.New("保险箱:主密钥长度必须为 32 字节")
	}
	return nil
}
