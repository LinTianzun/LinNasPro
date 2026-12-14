//go:build windows

package main

import (
	"fmt"
	"syscall"
	"unsafe"
)

var procGetDiskFree = modkernel32.NewProc("GetDiskFreeSpaceExW")

// diskUsage returns free and total bytes for the volume containing dir.
func diskUsage(dir string) (free uint64, total uint64, err error) {
	utf16, err := syscall.UTF16PtrFromString(dir)
	if err != nil {
		return 0, 0, err
	}
	var freeToCaller, totalBytes, totalFree uint64
	r1, _, callErr := procGetDiskFree.Call(
		uintptr(unsafe.Pointer(utf16)),
		uintptr(unsafe.Pointer(&freeToCaller)),
		uintptr(unsafe.Pointer(&totalBytes)),
		uintptr(unsafe.Pointer(&totalFree)),
	)
	if r1 == 0 {
		return 0, 0, fmt.Errorf("GetDiskFreeSpaceExW: %v", callErr)
	}
	return totalFree, totalBytes, nil
}
