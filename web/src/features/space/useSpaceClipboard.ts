// 对话空间的复制能力：文本降级到 execCommand、图片优先写剪贴板再回落复制链接。
// 从 SpaceView.vue 拆出，避免主视图因交互细节继续膨胀。
import type { SpaceAttachment, SpaceMessage } from '@/api/modules/space'
import { messageCopyText } from '@/lib/space'
import { toast } from '@/stores/toast'
import { attachmentUrl, canCopyImage } from './spaceModel'

export function useSpaceClipboard() {
  const copyImageSupported = canCopyImage()

  async function writeClipboardText(value: string): Promise<boolean> {
    try {
      await navigator.clipboard.writeText(value)
      return true
    } catch {
      // 非安全上下文 / 旧浏览器：退回到临时 textarea。
      try {
        const ta = document.createElement('textarea')
        ta.value = value
        ta.style.position = 'fixed'
        ta.style.opacity = '0'
        document.body.appendChild(ta)
        ta.select()
        const ok = document.execCommand('copy')
        ta.remove()
        return ok
      } catch {
        return false
      }
    }
  }

  async function copyText(text: string, ok = '已复制'): Promise<void> {
    const value = text.trim()
    if (!value) {
      toast('没有可复制的文字', 'info')
      return
    }
    const done = await writeClipboardText(value)
    toast(done ? ok : '复制失败，请手动选择文字', done ? 'ok' : 'err')
  }

  function absoluteUrl(u: string): string {
    try {
      return new URL(u, window.location.origin).toString()
    } catch {
      return u
    }
  }

  /** 把任意图片 blob 转成 PNG，ClipboardItem 对 image/png 兼容性最好。 */
  async function blobToPng(blob: Blob): Promise<Blob> {
    if (blob.type === 'image/png') return blob
    const bmp = await createImageBitmap(blob)
    const canvas = document.createElement('canvas')
    canvas.width = bmp.width
    canvas.height = bmp.height
    const ctx = canvas.getContext('2d')
    if (!ctx) return blob
    ctx.drawImage(bmp, 0, 0)
    return await new Promise<Blob>((resolve) => canvas.toBlob((b) => resolve(b ?? blob), 'image/png'))
  }

  /** 复制图片：优先写图片，失败回落复制链接并说明原因。 */
  async function copyImage(a: SpaceAttachment): Promise<void> {
    const url = attachmentUrl(a)
    if (copyImageSupported) {
      try {
        const res = await fetch(url)
        if (!res.ok) throw new Error(`HTTP ${res.status}`)
        const png = await blobToPng(await res.blob())
        await navigator.clipboard.write([new ClipboardItem({ 'image/png': png })])
        toast('图片已复制到剪贴板', 'ok')
        return
      } catch {
        /* 写入失败，继续回落复制链接 */
      }
    }
    const done = await writeClipboardText(absoluteUrl(url))
    if (!done) {
      toast('复制图片失败，请打开图片后手动保存', 'err')
    } else if (copyImageSupported) {
      toast('无法写入剪贴板图片，已复制图片链接', 'info')
    } else {
      toast('当前环境不支持复制图片（需 HTTPS），已复制图片链接', 'info')
    }
  }

  function copyMessage(m: SpaceMessage): void {
    void copyText(messageCopyText(m))
  }

  return { copyImageSupported, copyText, copyImage, copyMessage }
}
