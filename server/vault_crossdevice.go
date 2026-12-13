package main

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"syscall"
)

// ============================================================
//  保险箱跨存储库(跨物理盘)移动 / 复制
//
//  不同存储库通常落在不同物理盘,os.Rename 会返回 EXDEV(Windows:
//  ERROR_NOT_SAME_DEVICE「cannot move the file to a different disk drive」),
//  这时必须退化成「复制 + 校验大小 + 删源」。
// ============================================================

// vaultRenameFn 是移动时首选的落盘方式。默认 os.Rename;
// 测试可替换成返回 &os.LinkError{Err: syscall.EXDEV},强制走「复制+校验+删源」分支。
var vaultRenameFn = os.Rename

// errVaultDestUnavailable 表示 lib:<id> 目标对应的存储库不存在或已被禁用。
var errVaultDestUnavailable = errors.New("目标存储库不可用")

// isCrossDeviceErr 判断 rename 失败是否因为跨了物理设备。
// Linux/macOS 上是 EXDEV;Windows 上是 ERROR_NOT_SAME_DEVICE(17),
// 而 Go 的 syscall 包把 EXDEV 伪造到 APPLICATION_ERROR 段、并未导出 17 的常量。
func isCrossDeviceErr(err error) bool {
	if err == nil {
		return false
	}
	if errors.Is(err, syscall.EXDEV) {
		return true
	}
	if runtime.GOOS == "windows" {
		var errno syscall.Errno
		if errors.As(err, &errno) && uintptr(errno) == 17 {
			return true
		}
		// 兜底:某些包装层不暴露 errno,只留了系统文案。
		if strings.Contains(strings.ToLower(err.Error()), "different disk drive") {
			return true
		}
	}
	return false
}

// copyFileVerified 复制文件并校验源/目标大小一致(跨设备移动的复制分支用),
// 任何一步失败都会清掉半成品,避免留下残缺目标。
func copyFileVerified(src, dst string, mode os.FileMode) error {
	if err := copyFile(src, dst, mode); err != nil {
		_ = os.Remove(dst)
		return err
	}
	si, serr := os.Stat(src)
	if serr != nil {
		_ = os.Remove(dst)
		return serr
	}
	di, derr := os.Stat(dst)
	if derr != nil {
		_ = os.Remove(dst)
		return derr
	}
	if si.Size() != di.Size() {
		_ = os.Remove(dst)
		return fmt.Errorf("复制校验失败:源 %d 字节,目标 %d 字节", si.Size(), di.Size())
	}
	return nil
}

// ensureVaultDestDir 目标恰好是某个保险箱根目录但尚未创建(例如从没用过的存储库)时,
// 按需创建,好让用户能直接把文件移入 / 复制进该库的保险箱根。非根路径不创建。
func (s *Server) ensureVaultDestDir(destAbs string) error {
	if info, err := os.Stat(destAbs); err == nil {
		if info.IsDir() {
			return nil
		}
		return errors.New("目标不是文件夹")
	}
	for _, dir := range s.vaultDirsAll() {
		if filepath.Clean(dir) == filepath.Clean(destAbs) {
			if err := os.MkdirAll(destAbs, 0o755); err != nil {
				return err
			}
			_ = hideVaultPath(destAbs)
			return nil
		}
	}
	return os.ErrNotExist
}

// destErrStatus 把目标解析错误映射成 HTTP 状态码:只读库 403,其余(库不可用/路径非法)400。
func destErrStatus(err error) int {
	if errors.Is(err, errVaultReadOnly) {
		return 403
	}
	return 400
}

// vaultDestAbs 解析 move/copy 的目标路径,并对 lib:<id> 给出明确错误:
//   - 库不存在 / 已被禁用 → errVaultDestUnavailable(400);
//   - 库只读但还没建保险箱目录(未被 vaultRoots 收录)→ errVaultReadOnly(403)。
func (s *Server) vaultDestAbs(rel string) (string, error) {
	norm := strings.ReplaceAll(rel, "\\", "/")
	if id, _, ok := splitVaultLibRel(norm); ok {
		if _, found := s.vaultRootFor(id); !found {
			for _, l := range s.libraries() {
				if l.ID != id {
					continue
				}
				if !l.Enabled {
					return "", errVaultDestUnavailable
				}
				if l.ReadOnly {
					return "", errVaultReadOnly
				}
				return "", errVaultDestUnavailable
			}
			return "", errVaultDestUnavailable
		}
	}
	return s.vaultAbs(rel)
}

// movePathCrossDevice 把保险箱条目 abs 移到 destAbs 目录下,返回落盘后的新绝对路径。
// 同盘直接 rename;跨设备(isCrossDeviceErr)时退化为「复制 + 校验大小 + 删源」:
//   - 目录:递归复制到目标根,按新路径重算容器名(vaultRekeyTree),再删源;
//   - 加密文件:用 rewriteVaultFileAs 在目标目录按目标 token 重新生成容器后删源;
//   - 明文文件:copyFileVerified + 删源(rename 只需数据一致,无需重加密)。
func (s *Server) movePathCrossDevice(mk []byte, abs, destAbs string, encrypted, isDir bool) (string, error) {
	if isDir {
		dst := filepath.Join(destAbs, vaultUniqueDirName(destAbs, filepath.Base(abs)))
		rerr := vaultRenameFn(abs, dst)
		if rerr == nil {
			_ = s.vaultRekeyTree(mk, dst)
			_ = hideVaultPath(dst)
			return dst, nil
		}
		if !isCrossDeviceErr(rerr) {
			return "", rerr
		}
		newDir, cerr := s.copyVaultTree(mk, abs, destAbs)
		if cerr != nil {
			return "", cerr
		}
		// 复制出来的容器名虽已按目标目录生成,再走一遍 rekey 兜底
		// (v1 旧容器、手工放置的未改名容器也能被校正)。
		if kerr := s.vaultRekeyTree(mk, newDir); kerr != nil {
			_ = os.RemoveAll(newDir)
			return "", kerr
		}
		_ = hideVaultPath(newDir)
		if xerr := os.RemoveAll(abs); xerr != nil {
			return "", xerr
		}
		return newDir, nil
	}
	// 文件:显示名以容器 header 为准(加密),否则用磁盘名。
	disp := ""
	if encrypted {
		if d, _, derr := vaultContainerDisplay(mk, abs); derr == nil && d != "" {
			disp = d
		}
	}
	if disp == "" {
		disp = vaultDisplayName(filepath.Base(abs))
	}
	newDisp := s.vaultUniqueDisplay(destAbs, mk, disp)
	return s.moveVaultFile(mk, abs, destAbs, newDisp, encrypted)
}
