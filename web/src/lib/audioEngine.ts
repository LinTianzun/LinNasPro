// 音频引擎:模块级单例 <audio>,供音乐页内嵌播放器卡 / 播放器弹窗 / 迷你播放器共用。
// 暴露响应式 currentTime/duration/volume/muted/playing 与 seek/setVolume 等控制,
// 单一媒体元素避免多实例抢占;播放结束后由外部注册的 endedHook 负责循环推进。
import { ref } from 'vue'

const el = new Audio()
el.preload = 'metadata'

export const currentTime = ref(0)
export const duration = ref(0)
export const volume = ref(1)
export const muted = ref(false)
export const playing = ref(false)
export const rate = ref(1)
export const src = ref('')

let pendingSeek = 0
let endedHook: (() => void) | null = null

export function onEnded(fn: () => void): void {
  endedHook = fn
}

el.addEventListener('timeupdate', () => {
  currentTime.value = el.currentTime
  if (!duration.value && Number.isFinite(el.duration)) duration.value = el.duration
})
el.addEventListener('loadedmetadata', () => {
  duration.value = Number.isFinite(el.duration) ? el.duration : 0
  if (pendingSeek > 0) {
    const t = Math.min(pendingSeek, duration.value || pendingSeek)
    el.currentTime = t
    currentTime.value = t
    pendingSeek = 0
  }
})
el.addEventListener('durationchange', () => {
  if (Number.isFinite(el.duration)) duration.value = el.duration
})
el.addEventListener('play', () => {
  playing.value = true
})
el.addEventListener('pause', () => {
  playing.value = false
})
el.addEventListener('ended', () => {
  playing.value = false
  endedHook?.()
})

/** 换源并播放。seekTo 为恢复进度(秒),在 loadedmetadata 后应用。 */
export function load(url: string, opts: { autoplay?: boolean; seekTo?: number; rate?: number; volume?: number; muted?: boolean } = {}) {
  pendingSeek = Math.max(0, opts.seekTo ?? 0)
  currentTime.value = 0
  duration.value = 0
  src.value = url
  if (opts.volume !== undefined) setVolume(opts.volume)
  if (opts.muted !== undefined) setMuted(opts.muted)
  if (opts.rate !== undefined) setRate(opts.rate)
  el.playbackRate = rate.value
  el.src = url
  el.load()
  if (opts.autoplay !== false) void play()
}

export async function play(): Promise<void> {
  try {
    await el.play()
  } catch {
    /* 自动播放被浏览器拦截时保持暂停态 */
  }
}
export function pause(): void {
  el.pause()
}
export function toggle(): void {
  if (el.paused) void play()
  else pause()
}
export function isPaused(): boolean {
  return el.paused
}
/** 跳转到绝对秒数(0..duration)。 */
export function seek(t: number): void {
  const max = Number.isFinite(el.duration) ? el.duration : Infinity
  const v = Math.max(0, Math.min(max, t))
  el.currentTime = v
  currentTime.value = v
}
export function setVolume(v: number): void {
  const c = Math.max(0, Math.min(1, v))
  volume.value = c
  el.volume = c
  if (c > 0 && muted.value) setMuted(false)
}
export function setMuted(m: boolean): void {
  muted.value = m
  el.muted = m
}
export function toggleMute(): void {
  setMuted(!muted.value)
}
export function setRate(r: number): void {
  rate.value = r
  el.playbackRate = r
}
