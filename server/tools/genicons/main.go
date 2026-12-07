// Command genicons 生成 LinNasPro 的 Windows 托盘图标(.ico)。
//
// 设计约束见 docs/COEXISTENCE.md §6:必须与上游 LinNAS 的图标一眼可分。
// 当前随版本发布的是 assets/app-icon.png 里的品牌头像(居中裁剪等比缩放);
// 不带 -from 时仍使用内置的「琥珀圆角方块双盘位」自绘图案作为兜底,
// 该图案在形状与颜色两个维度都与上游的蓝色圆形对勾区分,且 16×16 可读。
//
// 用法(在 server/ 目录下):
//
//	# 内置自绘图案(原有能力)
//	go run ./tools/genicons -out assets/linNasPro.ico
//
//	# 从项目内源图采样(居中裁剪 + 等比缩放),同时导出浏览器 favicon
//	go run ./tools/genicons -from assets/app-icon.png -out assets/linNasPro.ico \
//	    -png ../.probe/tray-preview.png -favicon ../web/public/favicon.png -favicon-size 192
//
// 只依赖标准库。输出的是**未压缩 DIB(BMP)条目**的 ICO,而不是 PNG 压缩条目:
// 托盘通过 getlantern/systray → Win32 `LoadImage(LR_LOADFROMFILE)` 加载,
// `LoadImage` 对 PNG 压缩的 ICO 支持并不可靠,而 DIB 条目在所有 Windows 版本都可用。
package main

import (
	"bytes"
	"encoding/binary"
	"flag"
	"fmt"
	"image"
	"image/color"
	"image/png"
	"log"
	"math"
	"os"
	"path/filepath"
)

// sourceImage 是 -from 指定的源图;nil 表示使用内置自绘图案(sample)。
var sourceImage image.Image

// 调色板:与 Android 端 res/values/colors.xml 的 ic_accent / ic_bg 保持一致。
var (
	amber = color.NRGBA{R: 0xF5, G: 0xA5, B: 0x24, A: 0xFF}
	ink   = color.NRGBA{R: 0x0B, G: 0x12, B: 0x20, A: 0xFF}
)

const (
	// supersample 是抗锯齿的超采样倍数:按 4× 渲染再平均。
	supersample = 4
	// defaultSizes 覆盖托盘(16/24/32)与资源管理器缩略图(48/64/128)。
	// 不含 256:未压缩 DIB 的 256×256 条目单张就 270 KB,而托盘用不到。
	defaultSizes = "16,24,32,48,64,128"
)

func main() {
	out := flag.String("out", filepath.Join("assets", "linNasPro.ico"), "输出 .ico 路径")
	sizesFlag := flag.String("sizes", defaultSizes, "逗号分隔的尺寸列表")
	preview := flag.String("png", "", "可选:额外导出一张 256×256 PNG 便于肉眼检查")
	from := flag.String("from", "", "可选:源 PNG 路径(居中裁剪 + 等比缩放);留空使用内置自绘图案")
	favOut := flag.String("favicon", "", "可选:从同一源图导出浏览器 favicon PNG")
	favSize := flag.Int("favicon-size", 192, "浏览器 favicon PNG 的边长")
	flag.Parse()

	sizes, err := parseSizes(*sizesFlag)
	if err != nil {
		log.Fatalf("尺寸参数无效: %v", err)
	}
	if *favSize < 16 || *favSize > 512 {
		log.Fatalf("favicon-size 超出 16..512: %d", *favSize)
	}

	// 源图必须来自仓库内的资产,不能依赖 Downloads 之类的临时路径。
	if *from != "" {
		f, err := os.Open(*from)
		if err != nil {
			log.Fatalf("打开源图 %s 失败: %v", *from, err)
		}
		sourceImage, err = png.Decode(f)
		closeErr := f.Close()
		if err != nil {
			log.Fatalf("解码源图 %s 失败: %v", *from, err)
		}
		if closeErr != nil {
			log.Fatalf("关闭源图 %s 失败: %v", *from, closeErr)
		}
		fmt.Printf("源图已加载:%s(%dx%d)\n", *from, sourceImage.Bounds().Dx(), sourceImage.Bounds().Dy())
	}
	if *favOut != "" && sourceImage == nil {
		log.Fatalf("-favicon 需要同时指定 -from(浏览器 favicon 必须与托盘图标同源)")
	}

	var payloads [][]byte
	for _, s := range sizes {
		payloads = append(payloads, encodeDIB(render(s)))
	}

	ico, err := buildICO(sizes, payloads)
	if err != nil {
		log.Fatalf("组装 ICO 失败: %v", err)
	}
	if err := os.MkdirAll(filepath.Dir(*out), 0o755); err != nil {
		log.Fatalf("创建输出目录失败: %v", err)
	}
	if err := os.WriteFile(*out, ico, 0o644); err != nil {
		log.Fatalf("写入 %s 失败: %v", *out, err)
	}
	fmt.Printf("已生成 %s(%d 个尺寸:%v,%d 字节)\n", *out, len(sizes), sizes, len(ico))

	if *preview != "" {
		if err := os.MkdirAll(filepath.Dir(*preview), 0o755); err != nil {
			log.Fatalf("创建预览目录失败: %v", err)
		}
		var buf bytes.Buffer
		if err := png.Encode(&buf, render(256)); err != nil {
			log.Fatalf("编码预览 PNG 失败: %v", err)
		}
		if err := os.WriteFile(*preview, buf.Bytes(), 0o644); err != nil {
			log.Fatalf("写入 %s 失败: %v", *preview, err)
		}
		fmt.Printf("预览已导出 %s\n", *preview)
	}

	if *favOut != "" {
		if err := os.MkdirAll(filepath.Dir(*favOut), 0o755); err != nil {
			log.Fatalf("创建 favicon 目录失败: %v", err)
		}
		var buf bytes.Buffer
		if err := png.Encode(&buf, renderFromSource(*favSize, sourceImage)); err != nil {
			log.Fatalf("编码 favicon PNG 失败: %v", err)
		}
		if err := os.WriteFile(*favOut, buf.Bytes(), 0o644); err != nil {
			log.Fatalf("写入 %s 失败: %v", *favOut, err)
		}
		fmt.Printf("浏览器 favicon 已导出 %s(%dx%d,%d 字节)\n", *favOut, *favSize, *favSize, buf.Len())
	}
}

func parseSizes(s string) ([]int, error) {
	var sizes []int
	for _, part := range bytes.Split([]byte(s), []byte(",")) {
		var n int
		if _, err := fmt.Sscanf(string(part), "%d", &n); err != nil {
			return nil, fmt.Errorf("%q 不是整数", string(part))
		}
		if n < 8 || n > 256 {
			return nil, fmt.Errorf("尺寸 %d 超出 8..256", n)
		}
		sizes = append(sizes, n)
	}
	if len(sizes) == 0 {
		return nil, fmt.Errorf("至少需要一个尺寸")
	}
	return sizes, nil
}

// render 生成指定尺寸的图像:指定 -from 时从源图居中裁剪等比缩放,
// 否则以 supersample 倍超采样绘制内置图案再降采样,得到平滑边缘。
func render(size int) *image.NRGBA {
	if sourceImage != nil {
		return renderFromSource(size, sourceImage)
	}
	hi := size * supersample
	img := image.NewNRGBA(image.Rect(0, 0, size, size))

	for y := 0; y < size; y++ {
		for x := 0; x < size; x++ {
			var accR, accG, accB, accA uint32
			for sy := 0; sy < supersample; sy++ {
				for sx := 0; sx < supersample; sx++ {
					nx := (float64(x*supersample+sx) + 0.5) / float64(hi)
					ny := (float64(y*supersample+sy) + 0.5) / float64(hi)
					c := sample(nx, ny)
					// 预乘 alpha 后累加,避免半透明边缘出现黑边。
					accR += uint32(c.R) * uint32(c.A) / 255
					accG += uint32(c.G) * uint32(c.A) / 255
					accB += uint32(c.B) * uint32(c.A) / 255
					accA += uint32(c.A)
				}
			}
			n := uint32(supersample * supersample)
			a := accA / n
			var out color.NRGBA
			if a > 0 {
				out = color.NRGBA{
					R: uint8(accR / n * 255 / a),
					G: uint8(accG / n * 255 / a),
					B: uint8(accB / n * 255 / a),
					A: uint8(a),
				}
			}
			img.SetNRGBA(x, y, out)
		}
	}
	return img
}

// sample 返回归一化坐标 (nx,ny) 处的颜色。
//
// 造型:琥珀色圆角方块 + 两块深墨色横槽(「双盘位机架」)。
// 与上游的「蓝色圆形 + 对勾」在轮廓与色相上都不重叠。
func sample(nx, ny float64) color.NRGBA {
	const (
		outerX0, outerY0, outerX1, outerY1, outerR = 0.06, 0.06, 0.94, 0.94, 0.20
		slotX0, slotX1, slotR                      = 0.24, 0.76, 0.065
		slot1Y0, slot1Y1                           = 0.30, 0.43
		slot2Y0, slot2Y1                           = 0.57, 0.70
	)
	if !inRoundedRect(nx, ny, outerX0, outerY0, outerX1, outerY1, outerR) {
		return color.NRGBA{}
	}
	if inRoundedRect(nx, ny, slotX0, slot1Y0, slotX1, slot1Y1, slotR) ||
		inRoundedRect(nx, ny, slotX0, slot2Y0, slotX1, slot2Y1, slotR) {
		return ink
	}
	return amber
}

func inRoundedRect(px, py, x0, y0, x1, y1, r float64) bool {
	if px < x0 || px > x1 || py < y0 || py > y1 {
		return false
	}
	cx := clamp(px, x0+r, x1-r)
	cy := clamp(py, y0+r, y1-r)
	dx, dy := px-cx, py-cy
	return dx*dx+dy*dy <= r*r
}

func clamp(v, lo, hi float64) float64 {
	if v < lo {
		return lo
	}
	if v > hi {
		return hi
	}
	return v
}

// renderFromSource 把源图居中裁剪为正方形,再等比缩放到 size×size,不做拉伸。
// 缩小时用面积采样(box filter)避免锯齿;放大时用双线性插值。
func renderFromSource(size int, src image.Image) *image.NRGBA {
	out := image.NewNRGBA(image.Rect(0, 0, size, size))
	if src == nil || size <= 0 {
		return out
	}
	b := src.Bounds()
	side := b.Dx()
	if b.Dy() < side {
		side = b.Dy()
	}
	if side <= 0 {
		return out
	}
	// 居中裁剪:非正方形源图只裁掉长边两侧,主体不偏移。
	x0 := b.Min.X + (b.Dx()-side)/2
	y0 := b.Min.Y + (b.Dy()-side)/2

	if side >= size {
		// 面积采样:每个目标像素覆盖源图中的一个矩形,预乘 alpha 后累加再平均。
		for y := 0; y < size; y++ {
			sy0 := y0 + y*side/size
			sy1 := y0 + (y+1)*side/size
			if sy1 <= sy0 {
				sy1 = sy0 + 1
			}
			for x := 0; x < size; x++ {
				sx0 := x0 + x*side/size
				sx1 := x0 + (x+1)*side/size
				if sx1 <= sx0 {
					sx1 = sx0 + 1
				}
				var sumR, sumG, sumB, sumA uint64
				for sy := sy0; sy < sy1; sy++ {
					for sx := sx0; sx < sx1; sx++ {
						c := color.NRGBAModel.Convert(src.At(sx, sy)).(color.NRGBA)
						a := uint64(c.A)
						sumR += uint64(c.R) * a
						sumG += uint64(c.G) * a
						sumB += uint64(c.B) * a
						sumA += a
					}
				}
				denom := maxU64(sumA, 1)
				count := uint64((sx1 - sx0) * (sy1 - sy0))
				out.SetNRGBA(x, y, color.NRGBA{
					R: uint8(sumR / denom),
					G: uint8(sumG / denom),
					B: uint8(sumB / denom),
					A: uint8(sumA / count),
				})
			}
		}
		return out
	}

	// 放大:双线性插值,边缘像素钳制到裁剪框内。
	for y := 0; y < size; y++ {
		fy := (float64(y)+0.5)*float64(side)/float64(size) - 0.5
		iy := int(math.Floor(fy))
		wy := fy - float64(iy)
		for x := 0; x < size; x++ {
			fx := (float64(x)+0.5)*float64(side)/float64(size) - 0.5
			ix := int(math.Floor(fx))
			wx := fx - float64(ix)
			c00 := nrgbaAtClamped(src, x0, y0, ix, iy, side)
			c10 := nrgbaAtClamped(src, x0, y0, ix+1, iy, side)
			c01 := nrgbaAtClamped(src, x0, y0, ix, iy+1, side)
			c11 := nrgbaAtClamped(src, x0, y0, ix+1, iy+1, side)
			out.SetNRGBA(x, y, blendNRGBA(blendNRGBA(c00, c10, wx), blendNRGBA(c01, c11, wx), wy))
		}
	}
	return out
}

func maxU64(a, b uint64) uint64 {
	if a > b {
		return a
	}
	return b
}

// nrgbaAtClamped 读取裁剪框内相对坐标 (x,y) 的像素,越界时钳制到边界。
func nrgbaAtClamped(src image.Image, ox, oy, x, y, side int) color.NRGBA {
	if x < 0 {
		x = 0
	} else if x >= side {
		x = side - 1
	}
	if y < 0 {
		y = 0
	} else if y >= side {
		y = side - 1
	}
	return color.NRGBAModel.Convert(src.At(ox+x, oy+y)).(color.NRGBA)
}

// blendNRGBA 在预乘 alpha 空间线性插值两色,再还原为直系 NRGBA。
func blendNRGBA(a, b color.NRGBA, t float64) color.NRGBA {
	af, bf := float64(a.A)/255, float64(b.A)/255
	blend := func(ca, cb uint8) uint8 {
		v := (1-t)*float64(ca)*af + t*float64(cb)*bf
		alpha := (1-t)*af + t*bf
		if alpha <= 0 {
			return 0
		}
		n := int(v*255/alpha + 0.5)
		if n < 0 {
			return 0
		}
		if n > 255 {
			return 255
		}
		return uint8(n)
	}
	alpha := (1-t)*af + t*bf
	return color.NRGBA{
		R: blend(a.R, b.R),
		G: blend(a.G, b.G),
		B: blend(a.B, b.B),
		A: uint8(alpha*255 + 0.5),
	}
}

// buildICO 组装 ICO 容器:6 字节目录头 + 每尺寸 16 字节目录项 + PNG 数据。
// 宽/高写 0 表示 256(Vista 起的约定)。
func buildICO(sizes []int, payloads [][]byte) ([]byte, error) {
	if len(sizes) != len(payloads) {
		return nil, fmt.Errorf("尺寸与数据数量不一致")
	}
	var buf bytes.Buffer
	// ICONDIR
	binary.Write(&buf, binary.LittleEndian, uint16(0)) // reserved
	binary.Write(&buf, binary.LittleEndian, uint16(1)) // type = icon
	binary.Write(&buf, binary.LittleEndian, uint16(len(sizes)))

	offset := 6 + 16*len(sizes)
	for i, s := range sizes {
		dim := byte(s)
		if s >= 256 {
			dim = 0
		}
		buf.WriteByte(dim)                                  // width
		buf.WriteByte(dim)                                  // height
		buf.WriteByte(0)                                    // palette count
		buf.WriteByte(0)                                    // reserved
		binary.Write(&buf, binary.LittleEndian, uint16(1))  // color planes
		binary.Write(&buf, binary.LittleEndian, uint16(32)) // bits per pixel
		binary.Write(&buf, binary.LittleEndian, uint32(len(payloads[i])))
		binary.Write(&buf, binary.LittleEndian, uint32(offset))
		offset += len(payloads[i])
	}
	for _, p := range payloads {
		buf.Write(p)
	}
	return buf.Bytes(), nil
}

// encodeDIB 把图像编码成 ICO 内嵌的未压缩 DIB 条目:
// BITMAPINFOHEADER(biHeight 为 2×高,因为后面还跟着 AND 掩码)+ 自下而上的 BGRA 位图 + 1bpp AND 掩码。
// 相比 PNG 压缩条目,这种格式被 Win32 `LoadImage` 普遍支持。
func encodeDIB(img *image.NRGBA) []byte {
	b := img.Bounds()
	w, h := b.Dx(), b.Dy()

	var buf bytes.Buffer
	// BITMAPINFOHEADER
	binary.Write(&buf, binary.LittleEndian, uint32(40))    // biSize
	binary.Write(&buf, binary.LittleEndian, int32(w))      // biWidth
	binary.Write(&buf, binary.LittleEndian, int32(h*2))    // biHeight(XOR + AND)
	binary.Write(&buf, binary.LittleEndian, uint16(1))     // biPlanes
	binary.Write(&buf, binary.LittleEndian, uint16(32))    // biBitCount
	binary.Write(&buf, binary.LittleEndian, uint32(0))     // biCompression = BI_RGB
	binary.Write(&buf, binary.LittleEndian, uint32(w*h*4)) // biSizeImage
	binary.Write(&buf, binary.LittleEndian, int32(0))      // biXPelsPerMeter
	binary.Write(&buf, binary.LittleEndian, int32(0))      // biYPelsPerMeter
	binary.Write(&buf, binary.LittleEndian, uint32(0))     // biClrUsed
	binary.Write(&buf, binary.LittleEndian, uint32(0))     // biClrImportant

	// XOR 位图:自下而上,BGRA
	for y := h - 1; y >= 0; y-- {
		for x := 0; x < w; x++ {
			c := img.NRGBAAt(x, y)
			buf.Write([]byte{c.B, c.G, c.R, c.A})
		}
	}

	// AND 掩码:1bpp,自下而上,每行按 4 字节对齐;alpha 为 0 的像素置 1(透明)。
	rowBytes := ((w + 31) / 32) * 4
	mask := make([]byte, rowBytes*h)
	for y := 0; y < h; y++ {
		srcY := h - 1 - y
		for x := 0; x < w; x++ {
			if img.NRGBAAt(x, srcY).A == 0 {
				mask[y*rowBytes+x/8] |= 0x80 >> uint(x%8)
			}
		}
	}
	buf.Write(mask)

	return buf.Bytes()
}
