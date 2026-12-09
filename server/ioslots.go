package main

import (
	"os"
	"strconv"
)

// ioSlots 限制同时进行的磁盘密集型操作(上传分块写入、转码)数量。
// 机械硬盘上多个并行上传再叠加转码,磁头会在随机小 IO 间来回摆动,
// 吞吐反而下降;令牌把「同时在飞」的磁盘操作压到一个小窗口。
// 默认 4,SSD 或高并发场景可用 LINNAS_IO_SLOTS 调大(硬上限 32)。
var ioSlots = make(chan struct{}, ioSlotCount())

func ioSlotCount() int {
	if v := os.Getenv("LINNAS_IO_SLOTS"); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			if n > 32 {
				n = 32
			}
			return n
		}
	}
	return 4
}

// acquireIOSlot 阻塞直到拿到一个磁盘操作名额;releaseIOSlot 归还。
func acquireIOSlot() { ioSlots <- struct{}{} }

func releaseIOSlot() { <-ioSlots }
