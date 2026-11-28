//go:build windows

package main

import (
	"os"
	"path/filepath"
	"testing"
	"unsafe"

	"golang.org/x/sys/windows"
)

// 托盘图标是编译期内嵌的字节,格式错了只有运行时才会发现(任务栏空白)。
// 这里用托盘库实际走的同一条路径验证:
// getlantern/systray 会把 ICO 写到临时文件,再调用
// LoadImage(NULL, path, IMAGE_ICON, 0, 0, LR_LOADFROMFILE|LR_DEFAULTSIZE)。
func TestTrayIconLoadsWithLoadImage(t *testing.T) {
	if len(trayIconICO) == 0 {
		t.Fatal("trayIconICO 为空:assets/linNasPro.ico 未被内嵌")
	}

	path := filepath.Join(t.TempDir(), "tray.ico")
	if err := os.WriteFile(path, trayIconICO, 0o600); err != nil {
		t.Fatalf("写入临时图标失败: %v", err)
	}
	pathPtr, err := windows.UTF16PtrFromString(path)
	if err != nil {
		t.Fatalf("路径转 UTF16 失败: %v", err)
	}

	user32 := windows.NewLazySystemDLL("user32.dll")
	loadImage := user32.NewProc("LoadImageW")
	destroyIcon := user32.NewProc("DestroyIcon")

	const (
		imageIcon      = 1
		lrLoadFromFile = 0x00000010
		lrDefaultSize  = 0x00000040
	)

	// 0 对应 LR_DEFAULTSIZE;其余是托盘/资源管理器实际会请求的尺寸。
	for _, size := range []uintptr{0, 16, 24, 32, 48} {
		h, _, callErr := loadImage.Call(
			0,
			uintptr(unsafe.Pointer(pathPtr)),
			imageIcon,
			size,
			size,
			lrLoadFromFile|lrDefaultSize,
		)
		if h == 0 {
			t.Fatalf("LoadImage(size=%d) 失败: %v(ICO 可能用了不受支持的 PNG 压缩条目)", size, callErr)
		}
		destroyIcon.Call(h)
	}
}
