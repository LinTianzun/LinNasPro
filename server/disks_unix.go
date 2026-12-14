//go:build linux || darwin

package main

import (
	"fmt"

	"golang.org/x/sys/unix"
)

// diskUsage 返回 dir 所在卷的可用字节与总字节。
//
// Windows 走 GetDiskFreeSpaceExW;Unix 侧用 statfs(2):
// total = Blocks * Bsize,free = Bavail * Bsize(Bavail 已扣除 root 保留块)。
func diskUsage(dir string) (free uint64, total uint64, err error) {
	var st unix.Statfs_t
	if err := unix.Statfs(dir, &st); err != nil {
		return 0, 0, fmt.Errorf("statfs %s: %w", dir, err)
	}
	bs := uint64(st.Bsize)
	total = uint64(st.Blocks) * bs
	free = uint64(st.Bavail) * bs
	return free, total, nil
}
