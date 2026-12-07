package main

import (
	"bytes"
	"encoding/binary"
	"image"
	"image/color"
	"testing"
)

// 托盘走 LoadImage(LR_LOADFROMFILE),只认未压缩 DIB:每个条目必须是
// BITMAPINFOHEADER(biSize=40,biCompression=BI_RGB,32bpp),不能是 PNG 压缩条目。
func TestBuildICOUsesUncompressedDIB(t *testing.T) {
	sizes := []int{16, 24, 32, 48, 64, 128}
	payloads := make([][]byte, len(sizes))
	for i, s := range sizes {
		payloads[i] = encodeDIB(image.NewNRGBA(image.Rect(0, 0, s, s)))
	}

	ico, err := buildICO(sizes, payloads)
	if err != nil {
		t.Fatalf("buildICO 失败: %v", err)
	}
	if got := binary.LittleEndian.Uint16(ico[4:6]); int(got) != len(sizes) {
		t.Fatalf("ICO 条目数 = %d, want %d", got, len(sizes))
	}

	for i, s := range sizes {
		entry := ico[6+16*i : 6+16*(i+1)]
		if got := int(entry[0]); got != s {
			t.Fatalf("第 %d 条目宽度 = %d, want %d", i, got, s)
		}
		bpp := binary.LittleEndian.Uint16(entry[6:8])
		if bpp != 32 {
			t.Fatalf("第 %d 条目 bpp = %d, want 32", i, bpp)
		}
		size := int(binary.LittleEndian.Uint32(entry[8:12]))
		offset := int(binary.LittleEndian.Uint32(entry[12:16]))
		if offset < 0 || offset+size > len(ico) {
			t.Fatalf("第 %d 条目越界:offset=%d size=%d total=%d", i, offset, size, len(ico))
		}
		payload := ico[offset : offset+size]
		if got := binary.LittleEndian.Uint32(payload[0:4]); got != 40 {
			t.Fatalf("第 %d 条目 biSize = %d, want 40(未压缩 DIB)", i, got)
		}
		if got := binary.LittleEndian.Uint32(payload[16:20]); got != 0 {
			t.Fatalf("第 %d 条目 biCompression = %d, want 0(BI_RGB)", i, got)
		}
		if bytes.Equal(payload[:4], []byte{0x89, 'P', 'N', 'G'}) {
			t.Fatalf("第 %d 条目是 PNG 压缩条目,LoadImage 会静默失败", i)
		}
	}
}

// 源图必须是居中裁剪而不是拉伸:4×2 的图裁剪成正方形后应取中间两列。
func TestRenderFromSourceCenterCrops(t *testing.T) {
	src := image.NewNRGBA(image.Rect(0, 0, 4, 2))
	red := color.NRGBA{R: 255, A: 255}
	blue := color.NRGBA{B: 255, A: 255}
	for y := 0; y < 2; y++ {
		src.SetNRGBA(0, y, red)
		src.SetNRGBA(1, y, red)
		src.SetNRGBA(2, y, blue)
		src.SetNRGBA(3, y, blue)
	}

	got := renderFromSource(2, src)
	if got.Bounds() != image.Rect(0, 0, 2, 2) {
		t.Fatalf("输出尺寸 = %v, want (0,0)-(2,2)", got.Bounds())
	}
	if c := got.NRGBAAt(0, 0); c.R < 250 || c.B > 5 {
		t.Fatalf("左半应来自源图第 1 列(红),实际 %+v", c)
	}
	if c := got.NRGBAAt(1, 0); c.B < 250 || c.R > 5 {
		t.Fatalf("右半应来自源图第 2 列(蓝),实际 %+v", c)
	}

	// 放大路径(双线性)也必须产出完整不透明的图像。
	up := renderFromSource(8, src)
	for y := 0; y < 8; y++ {
		for x := 0; x < 8; x++ {
			if up.NRGBAAt(x, y).A == 0 {
				t.Fatalf("放大图像 (%d,%d) 意外透明", x, y)
			}
		}
	}
}
