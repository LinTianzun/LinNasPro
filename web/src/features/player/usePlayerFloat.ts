import { frameUrl } from '@/api/modules/files'
import type { Ref } from 'vue'

export function usePlayerFloat(deps: {
  player: { floatRect: Ref<{ x: number; y: number; w: number; h: number } | null> }
  stageEl: Ref<HTMLElement | null>
  videoEl: Ref<HTMLVideoElement | null>
  isVideo: Ref<boolean>
  cur: Ref<{ path: string } | null>
}) {
export function usePlayerFloat() {
let dragState: { x: number; y: number } | null = null
function onDragStart(e: PointerEvent) {
  if (!player.floating) return
  if ((e.target as HTMLElement).closest('button')) return
  const r = player.floatRect
  dragState = { x: e.clientX - r.x, y: e.clientY - r.y }
  window.addEventListener('pointermove', onDragMove)
  window.addEventListener('pointerup', onDragEnd)
}
function onDragMove(e: PointerEvent) {
  if (!dragState) return
  player.setFloatRect({ x: e.clientX - dragState.x, y: e.clientY - dragState.y })
}
function onDragEnd() {
  dragState = null
  window.removeEventListener('pointermove', onDragMove)
  window.removeEventListener('pointerup', onDragEnd)
}
let resizeState: { sx: number; sy: number; sw: number; sh: number } | null = null
function onResizeStart(e: PointerEvent) {
  e.preventDefault()
  e.stopPropagation()
  const r = player.floatRect
  resizeState = { sx: e.clientX, sy: e.clientY, sw: r.w, sh: r.h }
  window.addEventListener('pointermove', onResizeMove)
  window.addEventListener('pointerup', onResizeEnd)
}
function onResizeMove(e: PointerEvent) {
  if (!resizeState) return
  player.setFloatRect({ w: resizeState.sw + (e.clientX - resizeState.sx), h: resizeState.sh + (e.clientY - resizeState.sy) })
}
function onResizeEnd() {
  resizeState = null
  window.removeEventListener('pointermove', onResizeMove)
  window.removeEventListener('pointerup', onResizeEnd)
}
function onVideoDblClick() {
  if (player.floating) {
    player.toggleFloating()
    return
  }
  toggleFullscreen()
}
function stopFloatListeners() {
  dragState = null
  resizeState = null
  window.removeEventListener('pointermove', onDragMove)
  window.removeEventListener('pointerup', onDragEnd)
  window.removeEventListener('pointermove', onResizeMove)
  window.removeEventListener('pointerup', onResizeEnd)
}

// 音频态:引擎是单一事实源,把它的状态同步到本地显示 ref(模板与控制函数共读)。
watch(
  [engine.playing, engine.currentTime, engine.duration, engine.volume, engine.muted],
  ([p, t, d, v, m]) => {
    if (isVideo.value) return
    playing.value = p
    currentTime.value = t
    duration.value = d
    volume.value = v
    muted.value = m
  },
  { immediate: true },
)
const src = computed(() => {
  if (!cur.value) return ''
  if (cur.value.src) return cur.value.src
  if (isVideo.value) return streamUrl(`/api/stream?vpath=${encodeURIComponent(cur.value.path)}`)
  return rawUrl(cur.value.path)
})

function fmtClock(s: number): string {
  if (!Number.isFinite(s) || s < 0) return '0:00'
  const h = Math.floor(s / 3600)
  const m = Math.floor((s % 3600) / 60)
  const sec = Math.floor(s % 60)
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}` : `${m}:${String(sec).padStart(2, '0')}`
}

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

  return {
    onDragStart, onDragMove, onDragEnd,
    onResizeStart, onResizeMove, onResizeEnd,
    stopFloatListeners,
    seekHover, previewTime, previewRatio, previewImg,
    onSeekHover, loadPreviewFrame, clearSeekPreview,
  }
}
