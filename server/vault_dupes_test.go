package main

import (
	"bytes"
	"os"
	"path/filepath"
	"testing"
)

// 保险箱重复扫描:同大小同内容才算重复;大小不同、内容不同都不该进组;
// 封面专用目录不参与;旧明文文件也要算进来。
func TestCollectVaultDuplicates(t *testing.T) {
	mk := testMasterKey(t)
	root := t.TempDir()

	writeC := func(name string, plain []byte) string {
		dst := filepath.Join(root, name+".lvault")
		if _, err := writeEncryptedStreamNamed(dst, bytes.NewReader(plain), mk, name); err != nil {
			t.Fatalf("write %s: %v", name, err)
		}
		return dst
	}
	dupA := bytes.Repeat([]byte("a"), 2048)
	dupB := bytes.Repeat([]byte("b"), 1024)
	writeC("a1.png", dupA)
	writeC("a2.png", dupA)           // 与 a1 完全重复
	writeC("b1.bin", dupB[:512])     // 只有 512 字节,和 b2 不同大小
	writeC("b2.bin", dupB)           // 1024 字节,无人配对
	writeC("c1.txt", []byte("hello")) // 内容不同、大小相同
	writeC("c2.txt", []byte("world"))
	// 封面目录里的文件不参与
	covDir := filepath.Join(root, vaultCoversDir)
	if err := os.MkdirAll(covDir, 0o755); err != nil {
		t.Fatal(err)
	}
	if _, err := writeEncryptedStreamNamed(filepath.Join(covDir, "k.lvault"), bytes.NewReader(dupA), mk, "cover.png"); err != nil {
		t.Fatal(err)
	}

	groups, files, err := collectVaultDuplicates(mk, root, func(int, int, string) {})
	if err != nil {
		t.Fatalf("scan: %v", err)
	}
	if files != 6 {
		t.Fatalf("scanned files = %d, want 6", files)
	}
	if len(groups) != 1 {
		t.Fatalf("groups = %d, want 1 (%+v)", len(groups), groups)
	}
	g := groups[0]
	if len(g.Files) != 2 || g.Size != int64(len(dupA)) {
		t.Fatalf("group = %+v, want 2 files of %d bytes", g, len(dupA))
	}
	if g.Waste != int64(len(dupA)) {
		t.Fatalf("waste = %d, want %d", g.Waste, len(dupA))
	}
	names := []string{g.Files[0].Name, g.Files[1].Name}
	if names[0] != "a1.png" || names[1] != "a2.png" {
		t.Fatalf("names = %v", names)
	}
}

// 旧明文文件(未迁移)之间也要能找出重复。
func TestCollectVaultDuplicatesLegacyPlaintext(t *testing.T) {
	mk := testMasterKey(t)
	root := t.TempDir()
	plain := bytes.Repeat([]byte("q"), 700)
	for _, n := range []string{"old1.txt", "old2.txt"} {
		if err := os.WriteFile(filepath.Join(root, n), plain, 0o600); err != nil {
			t.Fatal(err)
		}
	}
	groups, files, err := collectVaultDuplicates(mk, root, func(int, int, string) {})
	if err != nil || files != 2 || len(groups) != 1 || len(groups[0].Files) != 2 {
		t.Fatalf("groups=%+v files=%d err=%v", groups, files, err)
	}
}
