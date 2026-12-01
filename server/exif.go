package main

import (
	"encoding/binary"
	"io"
	"os"
	"strconv"
	"strings"
	"time"
)

// ============================================================
//  轻量 EXIF 解析(纯 Go,不引入外部依赖)
//  只读取 JPEG 文件头部的 APP1 段,提取拍摄时间与常用相机参数。
//  解析失败或字段缺失时返回零值,调用方回退到文件修改时间。
// ============================================================

// exifInfo 是一张照片可提取的 EXIF 摘要。
type exifInfo struct {
	ShotTime    int64   // EXIF 拍摄时间(unix 秒);0 表示没有可用时间
	Make        string  // 厂商
	Model       string  // 型号
	Lens        string  // 镜头
	ISO         int     // 感光度
	FNumber     float64 // 光圈
	Exposure    string  // 快门,如 "1/125s"
	FocalLength float64 // 焦距(mm)
	Orientation int     // 方向标记
}

// exifReadLimit 是读取的文件头字节数:EXIF APP1 紧随 SOI,256KB 足够覆盖。
const exifReadLimit = 256 * 1024

// readEXIF 读取文件头部并解析 EXIF;非 JPEG 或没有 EXIF 时返回零值。
func readEXIF(abs string) exifInfo {
	f, err := os.Open(abs)
	if err != nil {
		return exifInfo{}
	}
	defer f.Close()
	buf := make([]byte, exifReadLimit)
	n, err := io.ReadFull(f, buf)
	if err != nil && err != io.ErrUnexpectedEOF && err != io.EOF {
		return exifInfo{}
	}
	return parseJPEGEXIF(buf[:n])
}

// exifShotTime 只取拍摄时间,方便索引扫描时使用。
func exifShotTime(abs string) int64 {
	return readEXIF(abs).ShotTime
}

// parseJPEGEXIF 在 JPEG 段中寻找 APP1(Exif)并解析 TIFF 结构。
func parseJPEGEXIF(buf []byte) exifInfo {
	if len(buf) < 4 || buf[0] != 0xFF || buf[1] != 0xD8 {
		return exifInfo{}
	}
	off := 2
	for off+4 <= len(buf) {
		if buf[off] != 0xFF {
			off++
			continue
		}
		marker := buf[off+1]
		// 无长度的独立标记。
		if marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7) {
			off += 2
			continue
		}
		if marker == 0xD9 || marker == 0xDA { // EOI / SOS:后面是图像数据
			break
		}
		segLen := int(binary.BigEndian.Uint16(buf[off+2 : off+4]))
		if segLen < 2 || off+2+segLen > len(buf) {
			break
		}
		payload := buf[off+4 : off+2+segLen]
		if marker == 0xE1 && len(payload) >= 6 && string(payload[:6]) == "Exif\x00\x00" {
			return parseTIFFEXIF(payload[6:])
		}
		off += 2 + segLen
	}
	return exifInfo{}
}

// parseTIFFEXIF 解析 Exif APP1 里的 TIFF/IFD 结构。
func parseTIFFEXIF(t []byte) exifInfo {
	var info exifInfo
	if len(t) < 8 {
		return info
	}
	var order binary.ByteOrder
	switch {
	case t[0] == 'I' && t[1] == 'I':
		order = binary.LittleEndian
	case t[0] == 'M' && t[1] == 'M':
		order = binary.BigEndian
	default:
		return info
	}
	if order.Uint16(t[2:4]) != 42 {
		return info
	}
	ifd0 := int(order.Uint32(t[4:8]))
	seen := map[int]bool{}
	dateTime, dateOriginal := "", ""
	parseIFD(t, order, ifd0, seen, &info, &dateTime, &dateOriginal)
	// DateTimeOriginal 更准确;缺失时退回 IFD0 的 DateTime(修改时间)。
	if ts := parseEXIFDate(dateOriginal); ts > 0 {
		info.ShotTime = ts
	} else if ts := parseEXIFDate(dateTime); ts > 0 {
		info.ShotTime = ts
	}
	return info
}

// parseIFD 遍历一个 IFD;遇到 Exif 子 IFD 指针时递归一次。
func parseIFD(t []byte, order binary.ByteOrder, off int, seen map[int]bool,
	info *exifInfo, dateTime, dateOriginal *string) {
	if off <= 0 || off+2 > len(t) || seen[off] {
		return
	}
	seen[off] = true
	count := int(order.Uint16(t[off : off+2]))
	base := off + 2
	for i := 0; i < count; i++ {
		e := base + i*12
		if e+12 > len(t) {
			return
		}
		tag := order.Uint16(t[e : e+2])
		typ := order.Uint16(t[e+2 : e+4])
		n := int(order.Uint32(t[e+4 : e+8]))
		val, ok := exifValue(t, order, typ, n, e+8)
		if !ok {
			continue
		}
		switch tag {
		case 0x010F: // Make
			info.Make = trimEXIFString(val)
		case 0x0110: // Model
			info.Model = trimEXIFString(val)
		case 0xA434: // LensModel
			info.Lens = trimEXIFString(val)
		case 0x0112: // Orientation
			info.Orientation = int(exifUint(val, order))
		case 0x0132: // DateTime
			if *dateTime == "" {
				*dateTime = trimEXIFString(val)
			}
		case 0x9003: // DateTimeOriginal
			if *dateOriginal == "" {
				*dateOriginal = trimEXIFString(val)
			}
		case 0x829A: // ExposureTime
			if r, ok := exifRational(val, order); ok {
				info.Exposure = formatExposure(r)
			}
		case 0x829D: // FNumber
			if r, ok := exifRational(val, order); ok {
				info.FNumber = r
			}
		case 0x8827: // ISOSpeedRatings
			info.ISO = int(exifUint(val, order))
		case 0x920A: // FocalLength
			if r, ok := exifRational(val, order); ok {
				info.FocalLength = r
			}
		case 0x8769: // ExifIFD 指针(在主 IFD 中)
			sub := int(exifUint(val, order))
			parseIFD(t, order, sub, seen, info, dateTime, dateOriginal)
		}
	}
}

// exifValue 返回一个条目的原始值字节。inline 为条目内联的 4 字节。
func exifValue(t []byte, order binary.ByteOrder, typ uint16, count, inlineOff int) ([]byte, bool) {
	unit := 0
	switch typ {
	case 1, 2, 7: // BYTE / ASCII / UNDEFINED
		unit = 1
	case 3: // SHORT
		unit = 2
	case 4, 9: // LONG / SLONG
		unit = 4
	case 5, 10: // RATIONAL / SRATIONAL
		unit = 8
	default:
		return nil, false
	}
	total := unit * count
	if total <= 0 || count < 0 {
		return nil, false
	}
	if total <= 4 {
		if inlineOff+total > len(t) {
			return nil, false
		}
		return t[inlineOff : inlineOff+total], true
	}
	if inlineOff+4 > len(t) {
		return nil, false
	}
	start := int(order.Uint32(t[inlineOff : inlineOff+4]))
	if start < 0 || start+total > len(t) {
		return nil, false
	}
	return t[start : start+total], true
}

func exifUint(v []byte, order binary.ByteOrder) uint64 {
	switch {
	case len(v) >= 4:
		return uint64(order.Uint32(v[:4]))
	case len(v) >= 2:
		return uint64(order.Uint16(v[:2]))
	case len(v) >= 1:
		return uint64(v[0])
	}
	return 0
}

func exifRational(v []byte, order binary.ByteOrder) (float64, bool) {
	if len(v) < 8 {
		return 0, false
	}
	num := order.Uint32(v[:4])
	den := order.Uint32(v[4:8])
	if den == 0 {
		return 0, false
	}
	return float64(num) / float64(den), true
}

func trimEXIFString(v []byte) string {
	s := string(v)
	if i := strings.IndexByte(s, 0); i >= 0 {
		s = s[:i]
	}
	return strings.TrimSpace(s)
}

// formatExposure 把快门时间格式化成常见写法:1/125s、2s。
func formatExposure(sec float64) string {
	if sec <= 0 {
		return ""
	}
	if sec >= 1 {
		return strconv.FormatFloat(sec, 'f', 1, 64) + "s"
	}
	den := int(1/sec + 0.5)
	if den <= 0 {
		return ""
	}
	return "1/" + strconv.Itoa(den) + "s"
}

// parseEXIFDate 解析 "2006:01:02 15:04:05"(相机本地时间),
// 并做基本合理性校验,避免 0000:00:00 之类脏值污染时间轴。
func parseEXIFDate(s string) int64 {
	s = strings.TrimSpace(s)
	if len(s) < 19 {
		return 0
	}
	t, err := time.ParseInLocation("2006:01:02 15:04:05", s[:19], time.Local)
	if err != nil {
		return 0
	}
	ts := t.Unix()
	if ts < 0 || time.Unix(ts, 0).After(time.Now().AddDate(2, 0, 0)) {
		return 0
	}
	return ts
}
