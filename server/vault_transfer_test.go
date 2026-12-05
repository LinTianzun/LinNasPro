package main

import (
	"bytes"
	"os"
	"path/filepath"
	"testing"
)

// 保险箱容器的负向用例:主密钥错误 / 长度不对 / 容器被截断时,
// 导出解密必须失败,不能吐出半截明文或静默成功。

func TestVaultDecryptRejectsWrongKey(t *testing.T) {
	dir := t.TempDir()
	key := bytes.Repeat([]byte{7}, 32)
	src := filepath.Join(dir, "a.lvault")
	if _, err := writeEncryptedStreamNamed(src, bytes.NewReader([]byte("topsecret")), key, "a.txt"); err != nil {
		t.Fatalf("writeEncryptedStreamNamed: %v", err)
	}

	dst := filepath.Join(dir, "out.txt")
	wrong := bytes.Repeat([]byte{9}, 32)
	if err := decryptFileTo(wrong, src, dst); err == nil {
		t.Fatal("错误主密钥应解密失败")
	}

	if err := decryptFileTo(key, src, dst); err != nil {
		t.Fatalf("正确主密钥应解密成功: %v", err)
	}
	got, err := os.ReadFile(dst)
	if err != nil {
		t.Fatal(err)
	}
	if string(got) != "topsecret" {
		t.Fatalf("解密内容不符: %q", got)
	}
}

func TestVaultDecryptRejectsBadKeyLength(t *testing.T) {
	dir := t.TempDir()
	key := bytes.Repeat([]byte{7}, 32)
	src := filepath.Join(dir, "a.lvault")
	if _, err := writeEncryptedStreamNamed(src, bytes.NewReader([]byte("x")), key, "a.txt"); err != nil {
		t.Fatal(err)
	}
	dst := filepath.Join(dir, "out.txt")
	if err := decryptFileTo(key[:16], src, dst); err == nil {
		t.Fatal("主密钥长度不足应报错")
	}
}

// 容器被截断(拷贝/下载中断)时不能解出内容。
func TestVaultDecryptRejectsTruncatedContainer(t *testing.T) {
	dir := t.TempDir()
	key := bytes.Repeat([]byte{7}, 32)
	src := filepath.Join(dir, "a.lvault")
	payload := bytes.Repeat([]byte("0123456789"), 4096) // 40KB,跨多个密文块
	if _, err := writeEncryptedStreamNamed(src, bytes.NewReader(payload), key, "a.txt"); err != nil {
		t.Fatal(err)
	}

	raw, err := os.ReadFile(src)
	if err != nil {
		t.Fatal(err)
	}
	cut := filepath.Join(dir, "cut.lvault")
	if err := os.WriteFile(cut, raw[:len(raw)-1024], 0o600); err != nil {
		t.Fatal(err)
	}

	dst := filepath.Join(dir, "out.bin")
	if err := decryptFileTo(key, cut, dst); err == nil {
		t.Fatal("截断容器应解密失败")
	}
}

// 非容器文件(误把普通文件当 .lvault)应被头部校验挡住。
func TestVaultDecryptRejectsNonContainer(t *testing.T) {
	dir := t.TempDir()
	key := bytes.Repeat([]byte{7}, 32)
	src := filepath.Join(dir, "plain.lvault")
	if err := os.WriteFile(src, bytes.Repeat([]byte("z"), 512), 0o600); err != nil {
		t.Fatal(err)
	}
	dst := filepath.Join(dir, "out.bin")
	if err := decryptFileTo(key, src, dst); err == nil {
		t.Fatal("非容器文件应被拒绝")
	}
}
