package main

import (
	"bytes"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestCollectVaultIntegrityDetectsDamagedContainer(t *testing.T) {
	mk := testMasterKey(t)
	root := t.TempDir()
	write := func(name string, data []byte) string {
		dst := filepath.Join(root, name+".lvault")
		if _, err := writeEncryptedStreamNamed(dst, bytes.NewReader(data), mk, name); err != nil {
			t.Fatalf("write %s: %v", name, err)
		}
		return dst
	}
	write("good.txt", bytes.Repeat([]byte("a"), 4096))
	write("good2.txt", []byte("still readable"))
	badPath := write("broken.mp4", bytes.Repeat([]byte("m"), 128*1024+17))
	// 截掉最后一个字节:长度布局与 GCM 校验都应该识别出损坏。
	fi, err := os.Stat(badPath)
	if err != nil {
		t.Fatal(err)
	}
	if err := os.Truncate(badPath, fi.Size()-1); err != nil {
		t.Fatal(err)
	}
	// 旧明文文件仍可读,不应误报。
	if err := os.WriteFile(filepath.Join(root, "legacy.txt"), []byte("legacy ok"), 0o600); err != nil {
		t.Fatal(err)
	}

	damaged, files, err := collectVaultIntegrity(mk, root, func(int, int, string) {})
	if err != nil {
		t.Fatalf("scan: %v", err)
	}
	if files != 4 {
		t.Fatalf("files=%d want 4", files)
	}
	if len(damaged) != 1 {
		t.Fatalf("damaged=%+v want 1", damaged)
	}
	if damaged[0].Name != "broken.mp4" || strings.TrimSpace(damaged[0].Reason) == "" {
		t.Fatalf("damaged item=%+v want broken.mp4 with reason", damaged[0])
	}
}

func TestVaultPlainSampleSHA256LargeFileTailDiffers(t *testing.T) {
	mk := testMasterKey(t)
	root := t.TempDir()
	base := bytes.Repeat([]byte("x"), int(vaultSampleBytes)+1000)
	alt := append([]byte(nil), base...)
	alt[len(alt)-1] = 'y' // 仅尾部 1 字节不同
	p1 := filepath.Join(root, "one.lvault")
	p2 := filepath.Join(root, "two.lvault")
	if _, err := writeEncryptedStreamNamed(p1, bytes.NewReader(base), mk, "one.bin"); err != nil {
		t.Fatal(err)
	}
	if _, err := writeEncryptedStreamNamed(p2, bytes.NewReader(alt), mk, "two.bin"); err != nil {
		t.Fatal(err)
	}
	h1, err := vaultPlainSampleSHA256(mk, p1, int64(len(base)))
	if err != nil {
		t.Fatal(err)
	}
	h2, err := vaultPlainSampleSHA256(mk, p2, int64(len(alt)))
	if err != nil {
		t.Fatal(err)
	}
	if h1 == h2 {
		t.Fatalf("sample hash should include tail bytes, got equal %s", h1)
	}
}