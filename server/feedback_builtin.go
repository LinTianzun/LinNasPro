package main

import (
	"encoding/hex"
	"strings"
)

// 以下两个变量只由 scripts/release.ps1 在打包时通过 -ldflags -X 注入；
// 源码与普通 go build / go test 中保持为空，不会把发布用配置提交进仓库。
//
// 注意：任何随安装包分发的凭据都无法做到绝对不可提取，这里仅做 XOR+hex
// 混淆以避免明文出现在 `strings` / 日志中；请只使用最小权限（仅单仓库
// Issues 读写）的 fine-grained token，并做好吊销轮换准备。
var (
	feedbackBuiltinRepo      string
	feedbackBuiltinSecretHex string
)

var feedbackBuiltinMask = []byte("LinNasPro-Feedback-2026")

func builtinFeedbackConfig() (repo, token string) {
	repo = strings.TrimSpace(feedbackBuiltinRepo)
	enc := strings.TrimSpace(feedbackBuiltinSecretHex)
	if enc == "" {
		return repo, ""
	}
	raw, err := hex.DecodeString(enc)
	if err != nil || len(raw) == 0 {
		return repo, ""
	}
	out := make([]byte, len(raw))
	for i, b := range raw {
		out[i] = b ^ feedbackBuiltinMask[i%len(feedbackBuiltinMask)]
	}
	return repo, strings.TrimSpace(string(out))
}
