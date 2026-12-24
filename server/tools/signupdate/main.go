// signupdate 用 Ed25519 私钥给服务端更新包生成 .sig 签名文件（base64，单行）。
//
// 用法：
//
//	go run ./tools/signupdate -key <私钥文件> -file <exe 路径>
//	go run ./tools/signupdate -key <私钥文件> -genkey -out <私钥文件>
//
// 私钥文件内容为 32 字节 seed 的 base64（或 64 字节私钥的 base64/hex）。
// 公钥会打印到 stdout（base64），配置到服务端环境变量 LINNAS_UPDATE_PUBKEY 即可启用验签。
package main

import (
	"crypto/ed25519"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"flag"
	"fmt"
	"os"
	"strings"
)

func main() {
	keyPath := flag.String("key", "", "Ed25519 私钥文件路径（base64/hex）")
	filePath := flag.String("file", "", "待签名的更新包路径")
	genkey := flag.Bool("genkey", false, "生成新的私钥文件")
	showPub := flag.Bool("pubkey", false, "只打印 -key 对应的公钥（用于发布脚本注入内置校验公钥）")
	outPath := flag.String("out", "", "-genkey 时的输出路径（默认 -key）")
	flag.Parse()

	if *genkey {
		dest := *outPath
		if dest == "" {
			dest = *keyPath
		}
		if dest == "" {
			fmt.Fprintln(os.Stderr, "-genkey 需要 -out 或 -key 指定输出路径")
			os.Exit(2)
		}
		if _, err := os.Stat(dest); err == nil {
			fmt.Fprintf(os.Stderr, "拒绝覆盖已有私钥：%s\n", dest)
			os.Exit(2)
		}
		pub, priv, err := ed25519.GenerateKey(rand.Reader)
		if err != nil {
			fmt.Fprintln(os.Stderr, "生成密钥失败:", err)
			os.Exit(1)
		}
		seed := priv.Seed()
		if err := os.WriteFile(dest, []byte(base64.StdEncoding.EncodeToString(seed)+"\n"), 0o600); err != nil {
			fmt.Fprintln(os.Stderr, "写入私钥失败:", err)
			os.Exit(1)
		}
		fmt.Printf("private_key=%s\npublic_key=%s\n", dest, base64.StdEncoding.EncodeToString(pub))
		return
	}
	if *keyPath == "" || (!*showPub && *filePath == "") {
		fmt.Fprintln(os.Stderr, "需要 -key 与 -file（或 -pubkey）")
		os.Exit(2)
	}
	raw, err := os.ReadFile(*keyPath)
	if err != nil {
		fmt.Fprintln(os.Stderr, "读取私钥失败:", err)
		os.Exit(1)
	}
	priv, err := parsePrivateKey(strings.TrimSpace(string(raw)))
	if err != nil {
		fmt.Fprintln(os.Stderr, "解析私钥失败:", err)
		os.Exit(1)
	}
	if *showPub {
		fmt.Println(base64.StdEncoding.EncodeToString(priv.Public().(ed25519.PublicKey)))
		return
	}
	data, err := os.ReadFile(*filePath)
	if err != nil {
		fmt.Fprintln(os.Stderr, "读取待签名文件失败:", err)
		os.Exit(1)
	}
	sig := ed25519.Sign(priv, data)
	sigPath := *filePath + ".sig"
	if err := os.WriteFile(sigPath, []byte(base64.StdEncoding.EncodeToString(sig)+"\n"), 0o644); err != nil {
		fmt.Fprintln(os.Stderr, "写入签名失败:", err)
		os.Exit(1)
	}
	fmt.Printf("signed %s -> %s\npublic_key=%s\n", *filePath, sigPath, base64.StdEncoding.EncodeToString(priv.Public().(ed25519.PublicKey)))
}

func parsePrivateKey(s string) (ed25519.PrivateKey, error) {
	s = strings.TrimSpace(strings.TrimPrefix(strings.TrimPrefix(s, "ed25519:"), "ED25519:"))
	var candidates [][]byte
	if b, err := hex.DecodeString(s); err == nil {
		candidates = append(candidates, b)
	}
	for _, enc := range []*base64.Encoding{base64.StdEncoding, base64.RawStdEncoding, base64.URLEncoding, base64.RawURLEncoding} {
		if b, err := enc.DecodeString(s); err == nil {
			candidates = append(candidates, b)
		}
	}
	for _, b := range candidates {
		switch len(b) {
		case ed25519.SeedSize:
			return ed25519.NewKeyFromSeed(b), nil
		case ed25519.PrivateKeySize:
			return ed25519.PrivateKey(b), nil
		}
	}
	return nil, fmt.Errorf("私钥须为 32 字节 seed 或 64 字节私钥（base64/hex）")
}
