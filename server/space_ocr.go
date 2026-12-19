package main

// 图片附件的可选 OCR:系统装了 tesseract 时对发送的图片异步抽取文字,写入
// space_attachments.ocr_text,使消息搜索能命中图片内容。未安装时静默跳过,
// 不影响发送与现有功能;这是「有则增强、无则降级」的可选能力,不引入新依赖。

import (
	"context"
	"os/exec"
	"strings"
	"time"
)

const spaceOCRTimeout = 20 * time.Second

// 限制同时跑的 tesseract 进程数:一次发一批图片时若每条都起一个进程,
// 很容易把 NAS 的 CPU / 内存打满。OCR 本身是可选增强,排队等一会完全可接受。
var spaceOCRSem = make(chan struct{}, 2)

// spaceOCRAvailable 报告系统是否可用 tesseract(缓存结果,避免每条消息都查 PATH)。
var spaceOCRAvailable = func() bool {
	_, err := exec.LookPath("tesseract")
	return err == nil
}()

// ocrImageFile 对本地图片文件跑 tesseract,返回识别出的文本(可能为空)。
func ocrImageFile(path string) string {
	if !spaceOCRAvailable {
		return ""
	}
	ctx, cancel := context.WithTimeout(context.Background(), spaceOCRTimeout)
	defer cancel()
	out, err := exec.CommandContext(ctx, "tesseract", path, "stdout", "-l", "eng+chi_sim").Output()
	if err != nil {
		return ""
	}
	return strings.TrimSpace(string(out))
}

// asyncOCRAttachments 后台对图片附件做 OCR 并写回 ocr_text。
// 只处理真实文件(非 vpath 链接)与图片 MIME;失败静默,避免阻塞消息发送。
func (s *Server) asyncOCRAttachments(sp *spaceStore, atts []spaceAttachment) {
	if sp == nil || !spaceOCRAvailable {
		return
	}
	for _, a := range atts {
		if strings.TrimSpace(a.VPath) != "" || !strings.HasPrefix(strings.ToLower(a.Mime), "image/") {
			continue
		}
		att := a
		go func() {
			// 信号量限制并发 tesseract 进程;拿不到槽就阻塞等待,不丢弃识别任务。
			spaceOCRSem <- struct{}{}
			defer func() { <-spaceOCRSem }()
			text := ocrImageFile(sp.filePath(att.ID))
			if text == "" {
				return
			}
			_, _ = sp.db.Exec(`UPDATE space_attachments SET ocr_text = ? WHERE id = ?`, text, att.ID)
		}()
	}
}
