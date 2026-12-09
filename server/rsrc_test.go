package main

import (
	"encoding/binary"
	"os"
	"testing"
)

// TestRsrcObjectWellFormed 守住 server/rsrc_windows_amd64.syso 与 assets/linNasPro.ico 的一致性：
// 改了 ico 却忘了重新生成 syso（或生成器退化），exe 图标就会悄悄变回默认图标。
func TestRsrcObjectWellFormed(t *testing.T) {
	obj, err := os.ReadFile("rsrc_windows_amd64.syso")
	if err != nil {
		t.Fatalf("缺少 rsrc_windows_amd64.syso（在 server/ 下跑 go run ./tools/genrsrc -ico assets/linNasPro.ico -out rsrc_windows_amd64.syso）: %v", err)
	}
	if len(obj) < 20+2*40 {
		t.Fatalf("syso 太短: %d", len(obj))
	}
	le := binary.LittleEndian
	if m := le.Uint16(obj[0:]); m != 0x8664 {
		t.Fatalf("COFF machine=%#x，期望 amd64(0x8664)", m)
	}
	nsec := int(le.Uint16(obj[2:]))
	if nsec != 2 {
		t.Fatalf("段数=%d，期望 2（.rsrc$01 + .rsrc$02）", nsec)
	}
	secName := func(i int) string {
		p := 20 + 40*i
		b := obj[p : p+8]
		n := 0
		for n < 8 && b[n] != 0 {
			n++
		}
		return string(b[:n])
	}
	if a, b := secName(0), secName(1); a != ".rsrc$01" || b != ".rsrc$02" {
		t.Fatalf("段名=%q,%q，期望 .rsrc$01,.rsrc$02", a, b)
	}

	data := func(i int) []byte {
		p := 20 + 40*i
		size := int(le.Uint32(obj[p+16:]))
		off := int(le.Uint32(obj[p+20:]))
		if off+size > len(obj) {
			t.Fatalf("第 %d 段数据越界", i)
		}
		return obj[off : off+size]
	}
	dir, dataSec := data(0), data(1)
	if nrel := le.Uint16(obj[20+32:]); nrel == 0 {
		t.Fatal(".rsrc$01 没有重定位，数据项 OffsetToData 不会被链接器修正")
	}

	// 目录树：根目录两个 Id 条目（RT_ICON=3、RT_GROUP_ICON=14）
	if ids := le.Uint16(dir[14:]); ids != 2 {
		t.Fatalf("根目录 Id 条目=%d，期望 2", ids)
	}
	type entry struct{ id, off uint32 }
	readEntries := func(off int) []entry {
		named := int(le.Uint16(dir[off+12:]))
		ids := int(le.Uint16(dir[off+14:]))
		out := make([]entry, 0, named+ids)
		for k := 0; k < named+ids; k++ {
			p := off + 16 + 8*k
			out = append(out, entry{le.Uint32(dir[p:]), le.Uint32(dir[p+4:])})
		}
		return out
	}
	var groupDirOff uint32
	for _, e := range readEntries(0) {
		if e.id == 14 {
			groupDirOff = e.off & 0x7fffffff
		}
	}
	if groupDirOff == 0 {
		t.Fatal("资源目录里没有 RT_GROUP_ICON")
	}
	groups := readEntries(int(groupDirOff))
	if len(groups) != 1 {
		t.Fatalf("RT_GROUP_ICON 条目=%d，期望 1", len(groups))
	}
	dp := int(groups[0].off & 0x7fffffff)
	// syso 里 OffsetToData 存的是重定位加数，即该 blob 在 .rsrc$02 内的偏移。
	blobOff := int(le.Uint32(dir[dp:]))
	blobSize := int(le.Uint32(dir[dp+4:]))
	if blobOff < 0 || blobOff+blobSize > len(dataSec) {
		t.Fatalf("组图标数据越界 off=%d size=%d (dataSec=%d)", blobOff, blobSize, len(dataSec))
	}
	grp := dataSec[blobOff : blobOff+blobSize]

	// 与 ico 目录逐项比对
	ico, err := os.ReadFile("assets/linNasPro.ico")
	if err != nil {
		t.Fatalf("读 ico 失败: %v", err)
	}
	icoCount := int(le.Uint16(ico[4:]))
	if cnt := int(le.Uint16(grp[4:])); cnt != icoCount {
		t.Fatalf("组图标条目=%d，与 ico 的 %d 张图不一致（改了 ico 没重新生成 syso？）", cnt, icoCount)
	}
	for i := 0; i < icoCount; i++ {
		want := le.Uint32(ico[6+16*i+8:]) // ico ICONDIRENTRY.bytesInRes
		got := le.Uint32(grp[6+14*i+8:])  // GRPICONDIRENTRY.bytesInRes
		if want != got {
			t.Fatalf("第 %d 张图字节数 syso=%d ico=%d", i, got, want)
		}
		if id := le.Uint16(grp[6+14*i+12:]); int(id) != i+1 {
			t.Fatalf("第 %d 张图资源 id=%d，期望 %d", i, id, i+1)
		}
	}
}
