package main

import (
	"path/filepath"
	"testing"
)

// TestArchiveFingerprintDigestOrderIndependent 校验指纹摘要与条目顺序无关、
// 且对条目数 / 内容(CRC)变化敏感。
func TestArchiveFingerprintDigestOrderIndependent(t *testing.T) {
	a := []archiveFingerprintEntry{
		{Rel: "a.txt", CRC32: 0x11111111, Size: 10},
		{Rel: "sub/b.txt", CRC32: 0x22222222, Size: 20},
	}
	b := []archiveFingerprintEntry{
		{Rel: "sub/b.txt", CRC32: 0x22222222, Size: 20},
		{Rel: "a.txt", CRC32: 0x11111111, Size: 10},
	}
	if archiveFingerprintDigest(a) != archiveFingerprintDigest(b) {
		t.Fatal("条目顺序不同不应改变指纹")
	}
	c := []archiveFingerprintEntry{
		{Rel: "a.txt", CRC32: 0x33333333, Size: 10},
		{Rel: "sub/b.txt", CRC32: 0x22222222, Size: 20},
	}
	if archiveFingerprintDigest(a) == archiveFingerprintDigest(c) {
		t.Fatal("内容(CRC)变化应改变指纹")
	}
	d := []archiveFingerprintEntry{{Rel: "a.txt", CRC32: 0x11111111, Size: 10}}
	if archiveFingerprintDigest(a) == archiveFingerprintDigest(d) {
		t.Fatal("条目数变化应改变指纹")
	}
}

// TestArchiveFingerprintStableAcrossZipEntryOrder 校验真实 zip 在写入顺序不同、
// 内容相同的情况下指纹一致,内容不同则指纹不同。
func TestArchiveFingerprintStableAcrossZipEntryOrder(t *testing.T) {
	_, libDir := newZipTestServer(t)
	p1 := filepath.Join(libDir, "p1.zip")
	p2 := filepath.Join(libDir, "p2.zip")
	writeSeedZip(t, p1, []zipSeed{
		{name: "a.txt", body: "aaa"},
		{name: "dir/b.txt", body: "bbb"},
	})
	writeSeedZip(t, p2, []zipSeed{
		{name: "dir/b.txt", body: "bbb"},
		{name: "a.txt", body: "aaa"},
	})
	d1, n1, err := archiveFingerprint(p1, archiveZip)
	if err != nil {
		t.Fatal(err)
	}
	d2, n2, err := archiveFingerprint(p2, archiveZip)
	if err != nil {
		t.Fatal(err)
	}
	if n1 != 2 || n2 != 2 {
		t.Fatalf("条目数 = %d / %d, want 2", n1, n2)
	}
	if d1 != d2 {
		t.Fatalf("相同内容、不同写入顺序的 zip 指纹应一致: %s vs %s", d1, d2)
	}
	p3 := filepath.Join(libDir, "p3.zip")
	writeSeedZip(t, p3, []zipSeed{
		{name: "a.txt", body: "aaa"},
		{name: "dir/b.txt", body: "BBB"},
	})
	d3, _, err := archiveFingerprint(p3, archiveZip)
	if err != nil {
		t.Fatal(err)
	}
	if d3 == d1 {
		t.Fatal("不同内容的 zip 指纹不应相同")
	}
}

// TestArchiveFingerprintTar 校验 tar(无内容 CRC,需读取正文)也能计算稳定指纹。
func TestArchiveFingerprintTar(t *testing.T) {
	_, libDir := newZipTestServer(t)
	p := filepath.Join(libDir, "x.tar")
	writeSeedTar(t, p, []zipSeed{
		{name: "a.txt", body: "aaa"},
		{name: "b.txt", body: "bbb"},
	}, false)
	d, n, err := archiveFingerprint(p, archiveTar)
	if err != nil {
		t.Fatal(err)
	}
	if n != 2 || d == "" {
		t.Fatalf("tar 指纹 n=%d digest=%q", n, d)
	}
	d2, _, err := archiveFingerprint(p, archiveTar)
	if err != nil {
		t.Fatal(err)
	}
	if d != d2 {
		t.Fatal("同一 tar 重复计算指纹应一致")
	}
}
