// 播放器进度条悬停画面预览(第6批从 PlayerModal 抽出,纯搬移无行为变更)
import { computed, ref } from 'vue'
import { frameUrl } from '@/api/modules/files'
import { seekPreviewRatio, seekPreviewTime } from '@/lib/seekPreview'
import type { PlayItem } from '@/stores/player'

interface SeekPreviewDeps {
  isVideo: { readonly value: boolean }
  cur: { readonly value: PlayItem | null }
  duration: { readonly value: number }
}

export function usePlayerSeekPreview(deps: SeekPreviewDeps) {
  const { isVideo, cur, duration } = deps

  // ---------- R20:进度条悬停画面预览 ----------
  // 默认只显示时间文字;服务端有截图能力(200)才叠加画面。503/404/无 ffmpeg
  // 一律静默降级,不弹错、不刷屏。请求用序号 + 定时器清理,防止旧响应覆盖新位置。
  const seekHover = ref(false)
  const previewTime = ref(0)
  const previewRatio = ref(0)
  const previewImg = ref('')
  // clamp 保证 140px 宽的浮层在窄屏两端也不会溢出容器。
  const previewLeft = computed(() => `clamp(70px, ${(previewRatio.value * 100).toFixed(2)}%, calc(100% - 70px))`)
  let previewTimer: number | null = null
  let previewSeq = 0
  let previewImage: HTMLImageElement | null = null

  /** 丢弃在途预加载:先摘回调再清 src,避免触发 onerror 误伤新一轮请求。 */
  function abortPreviewImage(): void {
    if (!previewImage) return
    previewImage.onload = null
    previewImage.onerror = null
    previewImage.src = ''
    previewImage = null
  }

  /** 清掉定时器、在途请求与画面;移出/跳播/换源/关窗都走这里。 */
  function clearSeekPreview(): void {
    if (previewTimer !== null) {
      window.clearTimeout(previewTimer)
      previewTimer = null
    }
    abortPreviewImage()
    previewSeq++
    seekHover.value = false
    previewImg.value = ''
  }

  function onSeekHover(e: MouseEvent): void {
    // 音频与保险箱直链(无 vpath)不请求截图,仍可显示时间文字。
    if (!isVideo.value) return
    const el = e.currentTarget as HTMLElement | null
    if (!el) return
    const rect = el.getBoundingClientRect()
    previewTime.value = seekPreviewTime(e.clientX, rect, duration.value)
    previewRatio.value = seekPreviewRatio(e.clientX, rect)
    seekHover.value = true
    if (previewTimer !== null) window.clearTimeout(previewTimer)
    const t = previewTime.value
    previewTimer = window.setTimeout(() => {
      previewTimer = null
      loadPreviewFrame(t)
    }, 150)
  }

  function loadPreviewFrame(t: number): void {
    const item = cur.value
    if (!item?.path || item.src) return
    abortPreviewImage()
    const seq = ++previewSeq
    // 新一轮请求先抹掉上一位置的画面,避免新时间配上旧画面的错配闪烁。
    previewImg.value = ''
    const url = frameUrl(item.path, t, 200)
    const img = new Image()
    previewImage = img
    img.decoding = 'async'
    img.onload = () => {
      // 序号不符说明鼠标已移到别处 / 已跳播 / 已关窗,旧帧直接丢弃。
      if (seq !== previewSeq) return
      previewImg.value = url
    }
    img.onerror = () => {
      // 失败静默降级:保留 previewImg='' → tooltip 只显示时间文字。
      if (seq === previewSeq) previewImg.value = ''
    }
    img.src = url
  }

  return { seekHover, previewTime, previewRatio, previewImg, previewLeft, clearSeekPreview, onSeekHover }
}