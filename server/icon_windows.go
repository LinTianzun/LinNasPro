//go:build windows

package main

import _ "embed"

// trayIconICO 是托盘图标(多尺寸、未压缩 DIB 条目的 .ico)。
//
// 由 server/tools/genicons 从 assets/app-icon.png 采样生成(居中裁剪 + 等比缩放,
// 未压缩 DIB 条目),设计约束见 docs/COEXISTENCE.md §6:必须与上游 LinNAS 的图标一眼可分。
// 改图标后请重新执行:
//
//	go run ./tools/genicons -from assets/app-icon.png -out assets/linNasPro.ico
//
//go:embed assets/linNasPro.ico
var trayIconICO []byte
