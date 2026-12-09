// 页内视频播放增强:断点续播(本地 + 服务端取较新)、外挂字幕、进度条悬停画面预览。
// 与全屏版 PlayerModal 同源语义;纯策略复用 lib/playerKit 与 lib/seekPreview。
// 本 composable 不挂组件生命周期:由调用方在换源 / timeupdate / loadedmetadata / 卸载时显式驱动,
// 便于单测,也便于页内版与全屏版复用同一套编排。
import { computed, ref, type Ref } from 'vue'
import {
  loadLocalPos,
  resumePosition,
  saveLocalPos,
  shouldClear,
  shouldSave,
  type ProgressRecord,
} from '@/lib/playerKit'
import { seekPreviewRatio, seekPreviewTime } from '@/lib/seekPreview'
import { subtitleList, playbackGet, playbackSet, type SubTrack, type PlaybackInfo } from '@/api/modules/media'
import { frameUrl } from '@/api/modules/files'

export type ToastFn = (msg: string, kind?: 'info' | 'ok' | 'err') => void

export interface VideoExtrasOptions {
  videoEl: Ref<HTMLVideoElement | null>
  /** 当前片源虚拟路径;空串 = 直链来源(保险箱 src),跳过服务端字幕/进度能力 */
  vpath: () => string
  /** 播放界面是否打开(关闭时忽略悬停预览) */
  active: () => boolean
  toast: ToastFn
  fmtClock: (s: number) => string
}

export function useVideoExtras(opts: VideoExtrasOptions) {
  const { videoEl, vpath, active, toast, fmtClock } = opts

  // ---------- 外挂字幕 ----------
  const tracks = ref<SubTrack[]>([])
  const activeTrack = ref(0)
  /** 字幕时间偏移(秒):正值 = 字幕延后,负值 = 字幕提前;跨片源沿用。 */
  const subtitleDelay = ref(0)
  const DELAY_MIN = -10
  const DELAY_MAX = 10
  const delayLabel = computed(() =>
    subtitleDelay.value === 0 ? '0s' : `${subtitleDelay.value > 0 ? '+' : ''}${subtitleDelay.value.toFixed(1)}s`,
  )
  const originalCueTimes = new WeakMap<TextTrackCue, { start: number; end: number }>()
  const delayBoundTracks = new WeakSet<TextTrack>()

  /** 把偏移写回 cue 时间:始终基于初次读取的原始时间重算,反复微调不累积。 */
  function applySubtitleDelay(): void {
    const el = videoEl.value
    if (!el) return
    for (const tt of Array.from(el.textTracks)) {
      if (tt.mode !== 'showing') continue
      const cues = tt.cues
      if (!cues) continue
      for (const cue of Array.from(cues)) {
        let orig = originalCueTimes.get(cue)
        if (!orig) {
          orig = { start: cue.startTime, end: cue.endTime }
          originalCueTimes.set(cue, orig)
        }
        try {
          cue.startTime = Math.max(0, orig.start + subtitleDelay.value)
          cue.endTime = Math.max(cue.startTime, orig.end + subtitleDelay.value)
        } catch {
          // 个别浏览器不允许写 cue 时间:静默降级,不打断播放。
        }
      }
    }
  }

  /** 字幕轨道是 <track> 异步加载的,load 事件到达后要重挂偏移。 */
  function bindTrackLoads(): void {
    const el = videoEl.value
    if (!el) return
    for (const tt of Array.from(el.textTracks)) {
      if (delayBoundTracks.has(tt)) continue
      delayBoundTracks.add(tt)
      // 兼容单测 / 极简 TextTrack 实现:没有事件接口时只跳过监听,不影响切轨。
      if (typeof tt.addEventListener === 'function') tt.addEventListener('load', applySubtitleDelay)
    }
  }

  function adjustDelay(delta: number): void {
    // 没有字幕轨时不产生无意义提示(控制栏按钮本身也是 disabled)。
    if (!tracks.value.length) return
    const next = Math.max(
      DELAY_MIN,
      Math.min(DELAY_MAX, Math.round((subtitleDelay.value + delta) * 10) / 10),
    )
    if (next === subtitleDelay.value) return
    subtitleDelay.value = next
    applySubtitleDelay()
    toast(`字幕时间偏移 ${delayLabel.value}`, 'info')
  }

  function resetDelay(): void {
    if (subtitleDelay.value === 0) return
    subtitleDelay.value = 0
    applySubtitleDelay()
    toast('字幕时间偏移已复位', 'info')
  }

  function pickTrack(i: number): void {
    activeTrack.value = i
    const el = videoEl.value
    if (!el) return
    Array.from(el.textTracks).forEach((tt, idx) => {
      tt.mode = idx === i ? 'showing' : 'disabled'
    })
    bindTrackLoads()
    applySubtitleDelay()
  }

  /** 关 → 第 1 条 → … → 关,与全屏版 B/C 快捷键同序。 */
  function cycleTrack(): void {
    if (!tracks.value.length) return
    const next = activeTrack.value + 1
    if (next >= tracks.value.length) {
      pickTrack(-1)
      toast('字幕已关闭', 'info')
    } else {
      pickTrack(next)
      toast(`字幕:${tracks.value[next].label}`, 'ok')
    }
  }

  // ---------- 断点续播 ----------
  let sourceSeq = 0
  let resumeDone = false
  let dataReady = false
  let metaReady = false
  let pendingLocal: ProgressRecord | null = null
  let pendingRemote: PlaybackInfo | null = null
  let saveTimer: ReturnType<typeof setTimeout> | null = null
  let lastPos = 0
  let lastDur = 0

  /** 数据、元数据都就绪后应用一次恢复位置;任一顺序到达都安全。 */
  function tryApplyResume(): void {
    if (resumeDone || !dataReady || !metaReady) return
    const el = videoEl.value
    if (!el) return
    resumeDone = true
    const pos = resumePosition(pendingLocal, pendingRemote, el.duration || 0)
    if (pos > 0) {
      el.currentTime = pos
      toast(`已恢复到 ${fmtClock(pos)}`, 'info')
    }
  }

  /** 换源:清字幕与预览、加载新字幕与进度。在 watch(vidIndex) 里调用。 */
  function onSourceChange(): void {
    const seq = ++sourceSeq
    clearSeekPreview()
    tracks.value = []
    activeTrack.value = 0
    resumeDone = false
    dataReady = false
    metaReady = false
    pendingLocal = null
    pendingRemote = null
    const vp = vpath()
    if (!vp) {
      // 直链来源:无服务端字幕/进度,数据视为就绪但不恢复。
      dataReady = true
      return
    }
    void Promise.all([
      subtitleList(vp).catch(() => [] as SubTrack[]),
      playbackGet(vp).catch(() => null),
    ]).then(([subs, pb]) => {
      // 旧源的异步返回不得覆盖新源。
      if (seq !== sourceSeq) return
      tracks.value = subs
      pendingLocal = loadLocalPos(vp)
      pendingRemote = pb
      dataReady = true
      tryApplyResume()
    })
  }

  /** 元数据就绪:@loadedmetadata 里调用。 */
  function onLoadedMetadata(): void {
    metaReady = true
    bindTrackLoads()
    applySubtitleDelay()
    tryApplyResume()
  }

  function flushSave(pos: number, dur: number): void {
    const vp = vpath()
    if (!vp) return
    if (shouldClear(pos, dur)) {
      saveLocalPos(vp, 0, 0)
      void playbackSet(vp, 0, dur).catch(() => {})
      return
    }
    if (!shouldSave(pos, dur)) return
    saveLocalPos(vp, pos, dur)
    void playbackSet(vp, pos, dur).catch(() => {})
  }

  /** timeupdate:10 秒节流保存,避免每帧写 localStorage / 打服务端。 */
  function onTimeUpdate(pos: number, dur: number): void {
    lastPos = pos
    lastDur = dur
    if (saveTimer !== null) return
    saveTimer = setTimeout(() => {
      saveTimer = null
      flushSave(lastPos, lastDur)
    }, 10000)
  }

  // ---------- 进度条悬停画面预览 ----------
  const seekHover = ref(false)
  const previewTime = ref(0)
  const previewRatio = ref(0)
  const previewImg = ref('')
  const previewLeft = computed(() => `clamp(70px, ${(previewRatio.value * 100).toFixed(2)}%, calc(100% - 70px))`)
  let previewTimer: ReturnType<typeof setTimeout> | null = null
  let previewSeq = 0
  let previewImage: HTMLImageElement | null = null

  function abortPreviewImage(): void {
    if (!previewImage) return
    previewImage.onload = null
    previewImage.onerror = null
    previewImage.src = ''
    previewImage = null
  }

  function clearSeekPreview(): void {
    if (previewTimer !== null) {
      clearTimeout(previewTimer)
      previewTimer = null
    }
    abortPreviewImage()
    previewSeq++
    seekHover.value = false
    previewImg.value = ''
  }

  function onSeekHover(e: MouseEvent, dur: number): void {
    if (!active()) return
    const el = e.currentTarget as HTMLElement | null
    if (!el) return
    const rect = el.getBoundingClientRect()
    previewTime.value = seekPreviewTime(e.clientX, rect, dur)
    previewRatio.value = seekPreviewRatio(e.clientX, rect)
    seekHover.value = true
    if (previewTimer !== null) clearTimeout(previewTimer)
    const t = previewTime.value
    const vp = vpath()
    previewTimer = setTimeout(() => {
      previewTimer = null
      if (!vp) return
      abortPreviewImage()
      const seq = ++previewSeq
      previewImg.value = ''
      const url = frameUrl(vp, t, 200)
      const img = new Image()
      previewImage = img
      img.decoding = 'async'
      img.onload = () => {
        if (seq === previewSeq) previewImg.value = url
      }
      img.onerror = () => {
        if (seq === previewSeq) previewImg.value = ''
      }
      img.src = url
    }, 150)
  }

  /** 卸载 / 关闭:清定时器与在途请求,强制保存最后一次进度。 */
  function dispose(pos = lastPos, dur = lastDur): void {
    sourceSeq++
    if (saveTimer !== null) {
      clearTimeout(saveTimer)
      saveTimer = null
    }
    clearSeekPreview()
    flushSave(pos, dur)
  }

  return {
    tracks,
    activeTrack,
    pickTrack,
    cycleTrack,
    subtitleDelay,
    delayLabel,
    adjustDelay,
    resetDelay,
    onSourceChange,
    onLoadedMetadata,
    onTimeUpdate,
    flushSave,
    seekHover,
    previewTime,
    previewRatio,
    previewImg,
    previewLeft,
    onSeekHover,
    clearSeekPreview,
    dispose,
  }
}
