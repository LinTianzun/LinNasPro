package main

import (
	"encoding/binary"
	"os"
	"path/filepath"
	"testing"
)

// buildTestEXIFTIFF 构造一个最小 TIFF/IFD0 + ExifIFD:
// Make/Model/DateTimeOriginal/ExposureTime/FNumber/ISO/FocalLength。
func buildTestEXIFTIFF() []byte {
	order := binary.LittleEndian
	buf := make([]byte, 180)
	copy(buf[0:2], "II")
	order.PutUint16(buf[2:4], 42)
	order.PutUint32(buf[4:8], 8) // IFD0

	putEntry := func(off int, tag, typ uint16, count, value uint32) {
		order.PutUint16(buf[off:off+2], tag)
		order.PutUint16(buf[off+2:off+4], typ)
		order.PutUint32(buf[off+4:off+8], count)
		order.PutUint32(buf[off+8:off+12], value)
	}

	// IFD0: 3 个条目。
	order.PutUint16(buf[8:10], 3)
	putEntry(10, 0x010F, 2, 8, 116) // Make → data
	putEntry(22, 0x0110, 2, 5, 124) // Model → data
	putEntry(34, 0x8769, 4, 1, 50)  // ExifIFD 指针(内联 = 50)
	order.PutUint32(buf[46:50], 0)  // next IFD

	// ExifIFD 在 50: 5 个条目。
	order.PutUint16(buf[50:52], 5)
	putEntry(52, 0x9003, 2, 20, 129) // DateTimeOriginal → data
	putEntry(64, 0x829A, 5, 1, 149)  // ExposureTime → data
	putEntry(76, 0x829D, 5, 1, 157)  // FNumber → data
	putEntry(88, 0x8827, 3, 1, 200)  // ISO 内联
	putEntry(100, 0x920A, 5, 1, 165) // FocalLength → data
	order.PutUint32(buf[112:116], 0)

	// 数据区。
	copy(buf[116:124], []byte("TestCam\x00"))
	copy(buf[124:129], []byte("X100\x00"))
	copy(buf[129:149], []byte("2020:05:04 12:34:56\x00"))
	order.PutUint32(buf[149:153], 1)
	order.PutUint32(buf[153:157], 125)
	order.PutUint32(buf[157:161], 28)
	order.PutUint32(buf[161:165], 10)
	order.PutUint32(buf[165:169], 500)
	order.PutUint32(buf[169:173], 10)
	return buf
}

// wrapJPEGAPP1 把 TIFF 数据包进 JPEG 的 APP1 段。
func wrapJPEGAPP1(tiff []byte) []byte {
	payload := append([]byte("Exif\x00\x00"), tiff...)
	seg := make([]byte, 4)
	seg[0], seg[1] = 0xFF, 0xE1
	binary.BigEndian.PutUint16(seg[2:4], uint16(len(payload)+2))
	out := []byte{0xFF, 0xD8}
	out = append(out, seg...)
	out = append(out, payload...)
	out = append(out, 0xFF, 0xD9)
	return out
}

func TestParseJPEGEXIF(t *testing.T) {
	info := parseJPEGEXIF(wrapJPEGAPP1(buildTestEXIFTIFF()))
	if info.Make != "TestCam" || info.Model != "X100" {
		t.Fatalf("make/model = %q/%q", info.Make, info.Model)
	}
	if info.ISO != 200 {
		t.Fatalf("iso = %d, want 200", info.ISO)
	}
	if info.FNumber < 2.79 || info.FNumber > 2.81 {
		t.Fatalf("fnumber = %v, want 2.8", info.FNumber)
	}
	if info.FocalLength != 50 {
		t.Fatalf("focal = %v, want 50", info.FocalLength)
	}
	if info.Exposure != "1/125s" {
		t.Fatalf("exposure = %q, want 1/125s", info.Exposure)
	}
	want := parseEXIFDate("2020:05:04 12:34:56")
	if want == 0 || info.ShotTime != want {
		t.Fatalf("shotTime = %d, want %d", info.ShotTime, want)
	}
}

func TestParseJPEGEXIFRejectsNonJPEG(t *testing.T) {
	if info := parseJPEGEXIF([]byte("not a jpeg")); info.ShotTime != 0 {
		t.Fatalf("non-jpeg should have no shot time, got %d", info.ShotTime)
	}
	// 截断的 EXIF 不应 panic。
	raw := wrapJPEGAPP1(buildTestEXIFTIFF())
	if info := parseJPEGEXIF(raw[:20]); info.ShotTime != 0 {
		t.Fatalf("truncated exif should have no shot time")
	}
}

func TestReadEXIFFileFallback(t *testing.T) {
	dir := t.TempDir()
	// 普通 JPEG(无 EXIF):拍摄时间为 0,调用方回退文件修改时间。
	plain := filepath.Join(dir, "plain.jpg")
	if err := os.WriteFile(plain, []byte{0xFF, 0xD8, 0xFF, 0xD9}, 0o644); err != nil {
		t.Fatal(err)
	}
	if ts := exifShotTime(plain); ts != 0 {
		t.Fatalf("plain jpeg shot time = %d, want 0", ts)
	}
	if ts := exifShotTime(filepath.Join(dir, "missing.jpg")); ts != 0 {
		t.Fatalf("missing file shot time = %d, want 0", ts)
	}

	withEXIF := filepath.Join(dir, "exif.jpg")
	if err := os.WriteFile(withEXIF, wrapJPEGAPP1(buildTestEXIFTIFF()), 0o644); err != nil {
		t.Fatal(err)
	}
	if got, want := exifShotTime(withEXIF), parseEXIFDate("2020:05:04 12:34:56"); got != want {
		t.Fatalf("exif shot time = %d, want %d", got, want)
	}
}

func TestParseEXIFDateSanity(t *testing.T) {
	if parseEXIFDate("0000:00:00 00:00:00") != 0 {
		t.Fatal("zero date must be rejected")
	}
	if parseEXIFDate("") != 0 || parseEXIFDate("2020-05-04") != 0 {
		t.Fatal("invalid formats must be rejected")
	}
	if parseEXIFDate("2020:05:04 12:34:56") == 0 {
		t.Fatal("valid date must parse")
	}
}

func TestFormatExposure(t *testing.T) {
	if got := formatExposure(1.0 / 125); got != "1/125s" {
		t.Fatalf("exposure = %q", got)
	}
	if got := formatExposure(2); got != "2.0s" {
		t.Fatalf("exposure = %q", got)
	}
	if got := formatExposure(0); got != "" {
		t.Fatalf("zero exposure = %q", got)
	}
}
