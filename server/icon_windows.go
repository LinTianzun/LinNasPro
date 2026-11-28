//go:build windows

package main

import _ "embed"

// trayIconICO 是托盘图标(多尺寸、未压缩 DIB 条目的 .ico)。
//
// 由 server/tools/genicons 生成,设计约束见 docs/COEXISTENCE.md §6:
// 必须与上游 LinNAS 的图标一眼可分(琥珀圆角方块「双盘位」 vs 蓝色圆形对勾)。
// 改图标后请重新执行:
//
//	go run ./tools/genicons -out assets/linNasPro.ico
//
//go:embed assets/linNasPro.ico
var trayIconICO []byte
