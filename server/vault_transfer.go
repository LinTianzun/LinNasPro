package main

import (
	"bytes"
	"fmt"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"strings"
)

// safeVaultExportName 清理容器头解出的显示名,避免旧容器/异常数据把导出文件写到目标目录之外,
// 同时去掉 Windows 不允许的结尾点/空格。
func safeVaultExportName(name string) string {
	name = strings.ReplaceAll(name, "/", "_")
	name = strings.ReplaceAll(name, "\\", "_")
	name = strings.TrimRight(name, ". ")
	if name == "" || name == "." || name == ".." {
		return "未命名"
	}
	return name
}

// ============================================================
//  保险箱导入 / 导出的加密搬运
//
//  导入:存储库明文 → 分块加密写成 token.lvault(显示名加密进 header)→ 删源。
//  导出:读容器头解出显示名 → 解密流写明文到存储库 → 删容器。
//  目录按原结构递归处理(目录名仍明文);旧的 v1 容器 / 明文保险箱文件按兼容路径处理。
//  任何一步失败都不删源文件,半成品会被清掉,不会留下无法解密的残片。
// ============================================================

// vaultImportOne 把库里的明文文件/目录加密搬进保险箱,返回保险箱内的最终路径。
func (s *Server) vaultImportOne(vmk []byte, srcAbs, destDirAbs string) (string, error) {
	s.vaultTransferMu.Lock()
	defer s.vaultTransferMu.Unlock()
	info, err := os.Stat(srcAbs)
	if err != nil {
		return "", err
	}
	base := filepath.Base(srcAbs)
	if info.IsDir() {
		dstDir := filepath.Join(destDirAbs, vaultUniqueDirName(destDirAbs, base))
		if err := s.encryptTree(srcAbs, dstDir, vmk); err != nil {
			_ = os.RemoveAll(dstDir)
			return "", err
		}
		// 源目录即将被移入保险箱:清掉其下所有文件此前生成的明文缩略图缓存。
		s.purgeThumbForTree(srcAbs)
		if err := os.RemoveAll(srcAbs); err != nil {
			_ = os.RemoveAll(dstDir)
			return "", err
		}
		return dstDir, nil
	}
	display, dst, release := s.reserveVaultDisplay(destDirAbs, vmk, base)
	defer release()
	in, oerr := os.Open(srcAbs)
	if oerr != nil {
		return "", oerr
	}
	_, werr := writeEncryptedStreamNamed(dst, in, vmk, display)
	cerr := in.Close()
	if werr != nil {
		_ = os.Remove(dst)
		return "", werr
	}
	if cerr != nil {
		_ = os.Remove(dst)
		return "", cerr
	}
	if err := os.Remove(srcAbs); err != nil {
		_ = os.Remove(dst)
		return "", err
	}
	// 文件已移入保险箱:清除它在正常 thumbs 目录里的明文缩略图。
	s.purgeThumbFor(srcAbs)
	return dst, nil
}

// encryptTree 递归把 srcDir 的明文加密到 dstDir(每个文件一个 token.lvault 容器)。
func (s *Server) encryptTree(srcDir, dstDir string, vmk []byte) error {
	if err := os.MkdirAll(dstDir, 0o755); err != nil {
		return err
	}
	return filepath.WalkDir(srcDir, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		rel, rerr := filepath.Rel(srcDir, p)
		if rerr != nil {
			return rerr
		}
		if rel == "." {
			return nil
		}
		dst := filepath.Join(dstDir, rel)
		if d.IsDir() {
			return os.MkdirAll(dst, 0o755)
		}
		display := filepath.Base(p)
		target := s.vaultFilePath(vmk, filepath.Dir(dst), display)
		in, oerr := os.Open(p)
		if oerr != nil {
			return oerr
		}
		_, werr := writeEncryptedStreamNamed(target, in, vmk, display)
		cerr := in.Close()
		if werr != nil {
			return werr
		}
		return cerr
	})
}

// vaultExportOne 把保险箱里的文件/目录解密搬进存储库,返回存储库内的最终路径。
func (s *Server) vaultExportOne(vmk []byte, srcAbs, destDirAbs string) (string, error) {
	return s.vaultExportOneProgress(vmk, srcAbs, destDirAbs, nil)
}

// vaultExportOneProgress 与 vaultExportOne 相同,额外按已写出的明文字节回调进度。
func (s *Server) vaultExportOneProgress(vmk []byte, srcAbs, destDirAbs string, onBytes func(int64)) (string, error) {
	s.vaultTransferMu.Lock()
	defer s.vaultTransferMu.Unlock()
	info, err := os.Stat(srcAbs)
	if err != nil {
		return "", err
	}
	base := filepath.Base(srcAbs)
	if info.IsDir() {
		dstDir := filepath.Join(destDirAbs, base)
		if _, serr := os.Stat(dstDir); serr == nil {
			dstDir = filepath.Join(destDirAbs, uniqueName(destDirAbs, base))
		}
		// 先解密到同目录的隐藏临时目录,整棵树成功后再原子改名为最终目录。
		// 这样进程中途退出/磁盘写满时,目标库里只会留下隐藏的 .linnas-tmp-* 残片,
		// 不会出现一个「看起来正常、实际少文件」的残缺目录,也不会在恢复导出时再复制出
		// 一份「文件夹 (1)」。
		tmpDir := filepath.Join(destDirAbs, copyTempPrefix+randHex(8))
		if err := s.decryptTree(vmk, srcAbs, tmpDir, onBytes); err != nil {
			_ = os.RemoveAll(tmpDir)
			return "", err
		}
		if rerr := os.Rename(tmpDir, dstDir); rerr != nil {
			// 极少数情况目标被外部创建:换一个唯一名字再试一次,仍失败则清理临时目录。
			dstDir = filepath.Join(destDirAbs, uniqueName(destDirAbs, base))
			if rerr2 := os.Rename(tmpDir, dstDir); rerr2 != nil {
				_ = os.RemoveAll(tmpDir)
				return "", rerr
			}
		}
		if err := os.RemoveAll(srcAbs); err != nil {
			_ = os.RemoveAll(dstDir)
			return "", err
		}
		return dstDir, nil
	}
	display := safeVaultExportName(base)
	if isEncryptedContainer(srcAbs) {
		disp, _, derr := vaultContainerDisplay(vmk, srcAbs)
		if derr == nil && disp != "" {
			display = safeVaultExportName(disp)
		} else {
			display = safeVaultExportName(vaultDisplayName(base))
		}
	}
	dst := filepath.Join(destDirAbs, display)
	if _, serr := os.Stat(dst); serr == nil {
		dst = filepath.Join(destDirAbs, uniqueName(destDirAbs, display))
	}
	if err := s.exportVaultFileProgress(vmk, srcAbs, dst, onBytes); err != nil {
		// 原子写入失败时不会生成 dst(也不会碰同名的已有文件),无需在这里删除目标。
		return "", err
	}
	if err := os.Remove(srcAbs); err != nil {
		_ = os.Remove(dst)
		return "", err
	}
	return dst, nil
}

// decryptTree 递归把保险箱目录解密到 dstDir(明文)。目录名明文,文件名用 header 里的显示名。
func (s *Server) decryptTree(vmk []byte, srcDir, dstDir string, onBytes func(int64)) error {
	if err := os.MkdirAll(dstDir, 0o755); err != nil {
		return err
	}
	return filepath.WalkDir(srcDir, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		rel, rerr := filepath.Rel(srcDir, p)
		if rerr != nil {
			return rerr
		}
		if rel == "." {
			return nil
		}
		if d.IsDir() {
			return os.MkdirAll(filepath.Join(dstDir, rel), 0o755)
		}
		dst := filepath.Join(dstDir, rel)
		if isEncryptedContainer(p) {
			display, _, derr := vaultContainerDisplay(vmk, p)
			if derr != nil || display == "" {
				display = vaultDisplayName(filepath.Base(p))
			}
			display = safeVaultExportName(display)
			dir := filepath.Join(dstDir, filepath.Dir(rel))
			dst = filepath.Join(dir, display)
			if _, serr := os.Lstat(dst); serr == nil {
				// 同一目录里解出同名文件(旧 v1 容器 / 异常数据)时自动改名,绝不覆盖已解出的文件。
				dst = filepath.Join(dir, uniqueName(dir, display))
			}
			return decryptFileToProgress(vmk, p, dst, onBytes)
		}
		if _, serr := os.Lstat(dst); serr == nil {
			dir := filepath.Dir(dst)
			dst = filepath.Join(dir, uniqueName(dir, filepath.Base(dst)))
		}
		return copyFileProgress(p, dst, 0o644, onBytes)
	})
}

// exportVaultFile 把一个保险箱文件写成明文:dst 为存储库里的目标明文路径。
func (s *Server) exportVaultFile(vmk []byte, srcAbs, dst string) error {
	return s.exportVaultFileProgress(vmk, srcAbs, dst, nil)
}

func (s *Server) exportVaultFileProgress(vmk []byte, srcAbs, dst string, onBytes func(int64)) error {
	if !isEncryptedContainer(srcAbs) {
		// 旧的明文保险箱文件(M3 迁移前):直接复制出来。
		return copyFileProgress(srcAbs, dst, 0o644, onBytes)
	}
	return decryptFileToProgress(vmk, srcAbs, dst, onBytes)
}

// decryptFileTo 把 .lvault 容器解密流写入 dst(明文),不在磁盘留明文临时文件。
func decryptFileTo(vmk []byte, srcAbs, dst string) error {
	return decryptFileToProgress(vmk, srcAbs, dst, nil)
}

func decryptFileToProgress(vmk []byte, srcAbs, dst string, onBytes func(int64)) error {
	ef, err := openEncryptedFile(srcAbs, vmk)
	if err != nil {
		return err
	}
	defer func() { _ = ef.Close() }()
	// 先写同目录下的隐藏临时文件,字节数核对通过并落盘后再原子改名成最终文件名。
	// 失败或进程中途退出都不会留下半截的正式文件;也不会碰已存在的同名文件。
	tmp := filepath.Join(filepath.Dir(dst), copyTempPrefix+randHex(8))
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o644)
	if err != nil {
		return err
	}
	committed := false
	defer func() {
		_ = out.Close()
		if !committed {
			_ = os.Remove(tmp)
		}
	}()
	sr := io.NewSectionReader(ef, 0, ef.PlainSize())
	written, cerr := io.Copy(out, progressReader{r: sr, on: onBytes})
	if cerr == nil && written != ef.PlainSize() {
		// 分块 AEAD 只校验「已有的块」,容器末尾被截断时缺失的那几块看起来就是
		// 正常 EOF,不会报错。必须自己核对字节数,否则会静默导出半截明文。
		cerr = fmt.Errorf("保险箱容器不完整: 期望 %d 字节,实际 %d 字节", ef.PlainSize(), written)
	}
	if cerr != nil {
		return cerr
	}
	if err := out.Sync(); err != nil {
		return err
	}
	if err := out.Close(); err != nil {
		return err
	}
	if err := os.Rename(tmp, dst); err != nil {
		return err
	}
	committed = true
	return nil
}

// progressReader 在读取时按字节回调(用于保险箱导出/导入的实时进度)。
type progressReader struct {
	r  io.Reader
	on func(int64)
}

func (p progressReader) Read(b []byte) (int, error) {
	n, err := p.r.Read(b)
	if n > 0 && p.on != nil {
		p.on(int64(n))
	}
	return n, err
}

// copyFileProgress 复制文件并按已写入字节回调进度(临时文件 + 核对字节数 + 原子改名)。
func copyFileProgress(src, dst string, mode os.FileMode, onBytes func(int64)) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer func() { _ = in.Close() }()
	info, serr := in.Stat()
	tmp := filepath.Join(filepath.Dir(dst), copyTempPrefix+randHex(8))
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_EXCL|os.O_WRONLY, mode)
	if err != nil {
		return err
	}
	committed := false
	defer func() {
		_ = out.Close()
		if !committed {
			_ = os.Remove(tmp)
		}
	}()
	written, cerr := io.Copy(out, progressReader{r: in, on: onBytes})
	if cerr == nil && serr == nil && written != info.Size() {
		cerr = fmt.Errorf("导出文件不完整: 期望 %d 字节,实际 %d 字节", info.Size(), written)
	}
	if cerr != nil {
		return cerr
	}
	if err := out.Sync(); err != nil {
		return err
	}
	if err := out.Close(); err != nil {
		return err
	}
	if err := os.Rename(tmp, dst); err != nil {
		return err
	}
	committed = true
	return nil
}

// vaultMovePlainIntoVault 是导入的快速路径:先把明文原样搬进保险箱目录
// (同盘 rename 几乎瞬时;跨盘退化为带进度复制),随后由后台加密任务改写为 .lvault。
// 因此「导入」不再等待加密完成,大文件目录也能很快看到。
func (s *Server) vaultMovePlainIntoVault(srcAbs, destDirAbs string, mk []byte, onBytes func(int64)) (string, error) {
	s.vaultTransferMu.Lock()
	defer s.vaultTransferMu.Unlock()
	info, err := os.Stat(srcAbs)
	if err != nil {
		return "", err
	}
	base := filepath.Base(srcAbs)
	if info.IsDir() {
		// 只有目标目录里现有的内容全部与源目录对应文件一致(典型是上次跨盘复制中断留下的半成品)
		// 才续写到原目录;否则一律另起唯一名字,绝不把用户已有同名目录/其他文件合并覆盖。
		dstDir := filepath.Join(destDirAbs, base)
		existedDst := false
		if _, serr := os.Lstat(dstDir); serr == nil {
			existedDst = true
			if !vaultDirResumable(srcAbs, dstDir) {
				dstDir = filepath.Join(destDirAbs, vaultUniqueDirName(destDirAbs, base))
				existedDst = false
			}
		} else if !os.IsNotExist(serr) {
			return "", serr
		}
		if rerr := os.Rename(srcAbs, dstDir); rerr != nil {
			// 跨盘/目标目录已存在:复制到目标目录;失败时新目录整目录清理,续写旧目录则保留已有进度(源均保持不动)。
			if cerr := copyTreeProgress(srcAbs, dstDir, onBytes); cerr != nil {
				if !existedDst {
					_ = os.RemoveAll(dstDir)
				}
				return "", cerr
			}
			if rerr2 := os.RemoveAll(srcAbs); rerr2 != nil {
				_ = os.RemoveAll(dstDir)
				return "", rerr2
			}
		} else if onBytes != nil {
			onBytes(dirPlainBytes(dstDir))
		}
		s.purgeThumbForTree(srcAbs)
		return dstDir, nil
	}
	display := s.vaultUniqueDisplay(destDirAbs, mk, base)
	dst := filepath.Join(destDirAbs, display)
	if rerr := os.Rename(srcAbs, dst); rerr != nil {
		// 跨盘:先写 .part 再原子改名,避免自动加密扫到半成品。
		tmp := dst + ".part"
		if cerr := copyFileWithBytes(srcAbs, tmp, onBytes); cerr != nil {
			_ = os.Remove(tmp)
			return "", cerr
		}
		if rerr2 := os.Rename(tmp, dst); rerr2 != nil {
			_ = os.Remove(tmp)
			return "", rerr2
		}
		if rerr2 := os.Remove(srcAbs); rerr2 != nil {
			_ = os.Remove(dst)
			return "", rerr2
		}
	} else if onBytes != nil {
		onBytes(info.Size())
	}
	s.purgeThumbFor(srcAbs)
	return dst, nil
}

// copyFileWithBytes 复制文件并在成功/失败时都按已复制字节回调。
func copyFileWithBytes(src, dst string, onBytes func(int64)) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer func() { _ = in.Close() }()
	out, err := os.OpenFile(dst, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o644)
	if err != nil {
		return err
	}
	if _, cerr := io.Copy(out, progressReader{r: in, on: onBytes}); cerr != nil {
		_ = out.Close()
		return cerr
	}
	return out.Close()
}

// vaultDirResumable 判断已存在的目标目录能否安全当作「上次跨盘复制中断的半成品」续写:
// 目标目录里每个条目都必须在源目录里有同名同类型条目(即目标内容只是源目录的子集)。
// 目标里出现源目录没有的条目(用户已有目录/旧导入结果)就返回 false,改用唯一新目录。
// 续写时若某个同名文件内容与源不同,会先把它改名保留再由 copyTreeProgress 写入源文件,不丢数据。
func vaultDirResumable(srcDir, dstDir string) bool {
	ok := true
	_ = filepath.WalkDir(dstDir, func(p string, d fs.DirEntry, walkErr error) error {
		if walkErr != nil {
			ok = false
			return walkErr
		}
		rel, err := filepath.Rel(dstDir, p)
		if err != nil {
			ok = false
			return err
		}
		if rel == "." {
			return nil
		}
		sp := filepath.Join(srcDir, rel)
		si, serr := os.Lstat(sp)
		if serr != nil {
			ok = false
			return fs.SkipAll
		}
		if d.IsDir() {
			if !si.IsDir() || d.Type()&fs.ModeSymlink != 0 {
				ok = false
				return fs.SkipAll
			}
			return nil
		}
		if !si.Mode().IsRegular() || !d.Type().IsRegular() {
			ok = false
			return fs.SkipAll
		}
		return nil
	})
	return ok
}

func sameFileContent(a, b string, size int64) bool {
	fa, err := os.Open(a)
	if err != nil {
		return false
	}
	defer func() { _ = fa.Close() }()
	fb, err := os.Open(b)
	if err != nil {
		return false
	}
	defer func() { _ = fb.Close() }()
	ba := make([]byte, 64*1024)
	bb := make([]byte, 64*1024)
	var read int64
	for read < size {
		na, ea := fa.Read(ba)
		nb, eb := fb.Read(bb)
		if na != nb || !bytes.Equal(ba[:na], bb[:nb]) {
			return false
		}
		read += int64(na)
		if na == 0 || ea == io.EOF || eb == io.EOF {
			break
		}
		if ea != nil || eb != nil {
			return false
		}
	}
	return true
}

// copyTreeProgress 跨盘复制整棵目录,按文件字节回调进度。
func copyTreeProgress(srcDir, dstDir string, onBytes func(int64)) error {
	if err := os.MkdirAll(dstDir, 0o755); err != nil {
		return err
	}
	return filepath.WalkDir(srcDir, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		rel, rerr := filepath.Rel(srcDir, p)
		if rerr != nil {
			return rerr
		}
		if rel == "." {
			return nil
		}
		dst := filepath.Join(dstDir, rel)
		if d.IsDir() {
			return os.MkdirAll(dst, 0o755)
		}
		if existing, serr := os.Lstat(dst); serr == nil {
			if existing.Mode().IsRegular() {
				if srcInfo, ierr := d.Info(); ierr == nil && existing.Size() == srcInfo.Size() && sameFileContent(p, dst, srcInfo.Size()) {
					if onBytes != nil {
						onBytes(srcInfo.Size())
					}
					return nil
				}
				// 同名但内容不同:保留旧文件(改名),再写入源文件,避免续写覆盖已有数据。
				if nerr := os.Rename(dst, filepath.Join(filepath.Dir(dst), uniqueName(filepath.Dir(dst), filepath.Base(dst)))); nerr != nil {
					return nerr
				}
			} else {
				return fmt.Errorf("目标条目不是普通文件: %s", rel)
			}
		}
		tmp := dst + ".part"
		if cerr := copyFileWithBytes(p, tmp, onBytes); cerr != nil {
			_ = os.Remove(tmp)
			return cerr
		}
		if rerr := os.Rename(tmp, dst); rerr != nil {
			_ = os.Remove(tmp)
			return rerr
		}
		return nil
	})
}

// dirPlainBytes 统计目录下文件的明文总字节数。
func dirPlainBytes(root string) int64 {
	var total int64
	_ = filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() {
			return nil
		}
		if info, ierr := d.Info(); ierr == nil {
			total += info.Size()
		}
		return nil
	})
	return total
}
