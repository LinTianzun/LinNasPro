// genrsrc 把 .ico 文件打包成 Go 链接器可用的 Windows 资源对象（*.syso），
// 让 linNasPro-server.exe 在资源管理器 / 任务栏里显示自己的图标。
//
// 为什么不用 go-winres / rsrc：本仓库要求「单文件、纯标准库、无 CGO、可离线构建」，
// 而这两个工具都要额外依赖或网络。Go 链接器本身支持合并 COFF 对象里的
// .rsrc / .rsrc$xx 段（见 cmd/link/internal/ld/pe.go 的 addpersrc），
// 所以这里直接按 PE/COFF 规范生成最小对象：.rsrc$01 放资源目录树、
// .rsrc$02 放图标原始数据，数据项的 OffsetToData 用 ADDR32NB 重定位指向 .rsrc$02。
//
// 用法（在 server/ 目录下）：
//
//	go run ./tools/genrsrc -ico assets/linNasPro.ico -out rsrc_windows_amd64.syso
//
// 生成后 go build 会自动把它链进 exe；文件按 GOOS_GOARCH 命名，其它平台构建会忽略它。
package main

import (
	"encoding/binary"
	"flag"
	"fmt"
	"os"
)

const (
	rtIcon      = 3
	rtGroupIcon = 14

	imageRelAMD64Addr32NB = 0x0003

	scnCntInitializedData = 0x00000040
	scnMemRead            = 0x40000000
)

type iconEntry struct {
	width, height, colors, reserved byte
	planes, bitCount                uint16
	bytes                           uint32
	data                            []byte
}

func main() {
	icoPath := flag.String("ico", "assets/linNasPro.ico", "输入 .ico 文件")
	outPath := flag.String("out", "rsrc_windows_amd64.syso", "输出 .syso 文件")
	groupID := flag.Int("group-id", 1, "RT_GROUP_ICON 的资源 ID")
	flag.Parse()

	raw, err := os.ReadFile(*icoPath)
	if err != nil {
		fatal("读取 ico 失败: %v", err)
	}
	icons, err := parseICO(raw)
	if err != nil {
		fatal("%v", err)
	}
	obj, err := buildObject(icons, uint16(*groupID))
	if err != nil {
		fatal("%v", err)
	}
	if err := os.WriteFile(*outPath, obj, 0o644); err != nil {
		fatal("写出失败: %v", err)
	}
	fmt.Printf("ok: %s -> %s (%d 个图标, %d 字节)\n", *icoPath, *outPath, len(icons), len(obj))
}

func fatal(format string, args ...any) {
	fmt.Fprintf(os.Stderr, format+"\n", args...)
	os.Exit(1)
}

func parseICO(b []byte) ([]iconEntry, error) {
	if len(b) < 6 {
		return nil, fmt.Errorf("ico 太短")
	}
	if binary.LittleEndian.Uint16(b[0:]) != 0 || binary.LittleEndian.Uint16(b[2:]) != 1 {
		return nil, fmt.Errorf("不是 ICO 文件（reserved=%d type=%d）", binary.LittleEndian.Uint16(b[0:]), binary.LittleEndian.Uint16(b[2:]))
	}
	n := int(binary.LittleEndian.Uint16(b[4:]))
	if n == 0 {
		return nil, fmt.Errorf("ico 里没有图像")
	}
	if len(b) < 6+16*n {
		return nil, fmt.Errorf("ico 目录被截断")
	}
	out := make([]iconEntry, 0, n)
	for i := 0; i < n; i++ {
		p := 6 + 16*i
		size := binary.LittleEndian.Uint32(b[p+8:])
		off := binary.LittleEndian.Uint32(b[p+12:])
		if int(off)+int(size) > len(b) {
			return nil, fmt.Errorf("第 %d 个图标数据越界", i)
		}
		blob := make([]byte, size)
		copy(blob, b[off:off+size])
		out = append(out, iconEntry{
			width:    b[p+0],
			height:   b[p+1],
			colors:   b[p+2],
			reserved: b[p+3],
			planes:   binary.LittleEndian.Uint16(b[p+4:]),
			bitCount: binary.LittleEndian.Uint16(b[p+6:]),
			bytes:    size,
			data:     blob,
		})
	}
	return out, nil
}

// buildObject 生成 COFF 对象：两个段 + 一条符号（.rsrc$02 段符号）+ 每张图一条重定位。
func buildObject(icons []iconEntry, groupID uint16) ([]byte, error) {
	// ---- .rsrc$02：图标原始数据 + 组图标结构 ----
	var dataSec []byte
	addBlob := func(p []byte) uint32 {
		off := uint32(len(dataSec))
		dataSec = append(dataSec, p...)
		for len(dataSec)%4 != 0 { // 资源数据按 4 字节对齐
			dataSec = append(dataSec, 0)
		}
		return off
	}
	iconOffs := make([]uint32, len(icons))
	for i, ic := range icons {
		iconOffs[i] = addBlob(ic.data)
	}
	groupOff := addBlob(buildGroupDir(icons, groupID))

	// ---- .rsrc$01：资源目录树 ----
	dir := make([]byte, 0, 512)
	writeDir := func(named, ids uint16) { // IMAGE_RESOURCE_DIRECTORY
		dir = appendU32s(dir, 0, 0)             // Characteristics / TimeDateStamp
		dir = appendU16s(dir, 0, 0, named, ids) // Major / Minor / Named / Id
	}
	writeEntry := func(id uint32, offset uint32, isDir bool) {
		if isDir {
			offset |= 0x80000000
		}
		dir = appendU32s(dir, id, offset)
	}

	// 预留位置：先算偏移，再回填，避免写死魔数。
	writeDir(0, 2)
	rootEntryIconOff := len(dir)
	writeEntry(rtIcon, 0, true)
	writeEntry(rtGroupIcon, 0, true) // 偏移稍后回填
	iconDirOff := len(dir)
	writeDir(0, uint16(len(icons)))
	iconEntryOff := len(dir)
	for i := range icons {
		writeEntry(uint32(i+1), 0, false)
	}
	groupDirOff := len(dir)
	writeDir(0, 1)
	groupEntryOff := len(dir)
	writeEntry(uint32(groupID), 0, false)

	iconDataEntryOff := make([]int, len(icons))
	for i := range icons {
		iconDataEntryOff[i] = len(dir)
		dir = appendU32s(dir, 0, icons[i].bytes, 0, 0) // OffsetToData(重定位回填) / Size / CodePage / Reserved
	}
	groupDataEntryOff := len(dir)
	dir = appendU32s(dir, 0, uint32(len(buildGroupDir(icons, groupID))), 0, 0)

	// 回填目录偏移
	putU32(dir[rootEntryIconOff+4:], uint32(iconDirOff)|0x80000000)
	putU32(dir[rootEntryOffGroup(rootEntryIconOff)+4:], uint32(groupDirOff)|0x80000000)
	for i := range icons {
		putU32(dir[iconEntryOff+8*i+4:], uint32(iconDataEntryOff[i]))
	}
	putU32(dir[groupEntryOff+4:], uint32(groupDataEntryOff))
	for i := range icons {
		putU32(dir[iconDataEntryOff[i]:], iconOffs[i])
	}
	putU32(dir[groupDataEntryOff:], groupOff)

	// ---- 重定位：每个数据项的 OffsetToData ----
	var relocs []reloc
	for _, o := range iconDataEntryOff {
		relocs = append(relocs, reloc{off: uint32(o)})
	}
	relocs = append(relocs, reloc{off: uint32(groupDataEntryOff)})

	s1 := byteSection{name: ".rsrc$01", data: dir, relocs: relocs}
	s2 := byteSection{name: ".rsrc$02", data: dataSec}
	return assemble(s1, s2), nil
}

func rootEntryOffGroup(rootEntry int) int { return rootEntry + 8 } // 第二个根条目（RT_GROUP_ICON）

func buildGroupDir(icons []iconEntry, groupID uint16) []byte {
	b := make([]byte, 0, 6+14*len(icons))
	b = appendU16s(b, 0, 1, uint16(len(icons))) // reserved / type=1 / count
	for i, ic := range icons {
		b = append(b, ic.width, ic.height, ic.colors, ic.reserved)
		b = appendU16s(b, ic.planes, ic.bitCount)
		b = appendU32s(b, ic.bytes)
		b = appendU16s(b, uint16(i+1))
	}
	return b
}

type byteSection struct {
	name   string
	data   []byte
	relocs []reloc
}

type reloc = struct{ off uint32 }

// assemble 拼出 COFF 对象文件（amd64）。
func assemble(secs ...byteSection) []byte {
	const fileHeaderSize = 20
	const secHeaderSize = 40
	const symSize = 18

	type layout struct {
		dataOff  int
		relocOff int
	}
	lay := make([]layout, len(secs))
	cur := fileHeaderSize + secHeaderSize*len(secs)
	cur = align4(cur)
	for i, s := range secs {
		lay[i].dataOff = cur
		cur += len(s.data)
		if len(s.relocs) > 0 {
			cur = align4(cur)
			lay[i].relocOff = cur
			cur += 10 * len(s.relocs)
		}
		cur = align4(cur)
	}
	symOff := cur
	strOff := symOff + symSize*len(secs)
	total := strOff + 4

	out := make([]byte, total)
	le := binary.LittleEndian

	// COFF 头
	le.PutUint16(out[0:], 0x8664) // IMAGE_FILE_MACHINE_AMD64
	le.PutUint16(out[2:], uint16(len(secs)))
	le.PutUint32(out[4:], 0)
	le.PutUint32(out[8:], uint32(symOff))
	le.PutUint32(out[12:], uint32(len(secs)))
	le.PutUint16(out[16:], 0)
	le.PutUint16(out[18:], 0)

	// 段头 + 段数据 + 重定位
	for i, s := range secs {
		p := fileHeaderSize + secHeaderSize*i
		var name [8]byte
		copy(name[:], s.name)
		copy(out[p:p+8], name[:])
		le.PutUint32(out[p+8:], uint32(len(s.data)))      // VirtualSize
		le.PutUint32(out[p+12:], 0)                       // VirtualAddress
		le.PutUint32(out[p+16:], uint32(len(s.data)))     // SizeOfRawData
		le.PutUint32(out[p+20:], uint32(lay[i].dataOff))  // PointerToRawData
		le.PutUint32(out[p+24:], uint32(lay[i].relocOff)) // PointerToRelocations
		le.PutUint32(out[p+28:], 0)                       // PointerToLinenumbers
		le.PutUint16(out[p+32:], uint16(len(s.relocs)))   // NumberOfRelocations
		le.PutUint16(out[p+34:], 0)                       // NumberOfLinenumbers
		le.PutUint32(out[p+36:], scnCntInitializedData|scnMemRead)

		copy(out[lay[i].dataOff:], s.data)
		rp := lay[i].relocOff
		for _, r := range s.relocs {
			le.PutUint32(out[rp:], r.off)
			le.PutUint32(out[rp+4:], uint32(iTargetSym))
			le.PutUint16(out[rp+8:], imageRelAMD64Addr32NB)
			rp += 10
		}
	}

	// 符号表：每个段一个 STATIC 段符号
	sp := symOff
	for i, s := range secs {
		var name [8]byte
		copy(name[:], s.name)
		copy(out[sp:sp+8], name[:])
		le.PutUint32(out[sp+8:], 0)            // Value
		le.PutUint16(out[sp+12:], uint16(i+1)) // SectionNumber
		le.PutUint16(out[sp+14:], 0)           // Type
		out[sp+16] = 3                         // IMAGE_SYM_CLASS_STATIC
		out[sp+17] = 0                         // NumberOfAuxSymbols
		sp += symSize
	}
	le.PutUint32(out[strOff:], 4) // 空字符串表，只含长度字段
	return out
}

func align4(n int) int { return (n + 3) &^ 3 }

// iTargetSym 是重定位默认指向的符号下标：第二个段（.rsrc$02）的段符号。
const iTargetSym = 1

func appendU16s(b []byte, vs ...uint16) []byte {
	for _, v := range vs {
		b = binary.LittleEndian.AppendUint16(b, v)
	}
	return b
}

func appendU32s(b []byte, vs ...uint32) []byte {
	for _, v := range vs {
		b = binary.LittleEndian.AppendUint32(b, v)
	}
	return b
}

func putU32(b []byte, v uint32) { binary.LittleEndian.PutUint32(b, v) }
