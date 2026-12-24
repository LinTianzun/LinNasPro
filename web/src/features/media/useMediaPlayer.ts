// 媒体库的页内视频播放器:状态(列表/索引/时间轴/加载态)、播放偏好(音量/倍速/循环/字幕,
// localStorage 跨会话保留)、全部控制函数(跳转/倍速/画中画/全屏/下一集提示)与字幕增强接线。
// 打开入口 openVideo() 由父组件的 openIn 调用;模板直接绑定解构出来的 ref。
import { computed, nextTick, ref, watch, type Ref } from 'vue'
import { useVideoExtras } from './useVideoExtras'
import { toast } from '@/stores/toast'

export function useMediaPlayer(deps: { vidHost: Ref<HTMLElement | null>; vidStage: Ref<HTMLElement | null> }) {
  const { vidHost, vidStage } = deps
  /** 页内视频播放器状态(点视频在当前页播放,不弹全屏 modal)。 */
  const vidOpen = ref(false)
  const vidEl = ref<HTMLVideoElement | null>(null)
  const vidCur = ref(0)
  const vidDur = ref(0)
  const vidSeek = ref(0)
  const vidPlaying = ref(false)
  const vidList = ref<{ path: string; name: string; size: number; modTime: number }[]>([])
  /** true = 当前列表按调用方给的顺序展示(深链分组播单),不按名称自然序重排。 */
  const vidOrdered = ref(false)
  const vidIndex = ref(0)
  /** 视频加载 / 失败 / 画中画 / 全屏 / 下一集提示:全部只属于视频态。 */
  const vidLoading = ref(false)
  const vidError = ref('')
  const vidPipOn = ref(false)
  const vidFullOn = ref(false)
  const vidNextHint = ref(false)
  let vidNextTimer: number | undefined
  const vidMenu = ref<'rate' | 'sub' | null>(null)

  /** 视频播放偏好:音量/静音/倍速/循环/字幕轨/字幕偏移,跨条目 + 跨会话保留。 */
  const VID_PREFS_KEY = 'media.videoPrefs'
  interface VidPrefs {
    vol: number
    muted: boolean
    rate: number
    loop: boolean
    subOff: boolean
    subLabel: string
    subDelay: number
  }
  function loadVidPrefs(): VidPrefs {
    try {
      const raw = localStorage.getItem(VID_PREFS_KEY)
      if (raw) {
        const p = JSON.parse(raw) as Partial<VidPrefs>
        const num = (v: unknown, fallback: number) => (typeof v === 'number' && Number.isFinite(v) ? v : fallback)
        return {
          vol: Math.min(1, Math.max(0, num(p.vol, 1))),
          muted: typeof p.muted === 'boolean' ? p.muted : false,
          rate: num(p.rate, 1) > 0 ? num(p.rate, 1) : 1,
          loop: typeof p.loop === 'boolean' ? p.loop : false,
          subOff: typeof p.subOff === 'boolean' ? p.subOff : false,
          subLabel: typeof p.subLabel === 'string' ? p.subLabel : '',
          subDelay: Math.min(10, Math.max(-10, num(p.subDelay, 0))),
        }
      }
    } catch {
      /* 隐私模式 / 损坏数据忽略 */
    }
    return { vol: 1, muted: false, rate: 1, loop: false, subOff: false, subLabel: '', subDelay: 0 }
  }
  const initialVidPrefs = loadVidPrefs()
  const vidVol = ref(initialVidPrefs.vol)
  const vidMuted = ref(initialVidPrefs.muted)
  const vidRate = ref(initialVidPrefs.rate)
  const vidLoop = ref(initialVidPrefs.loop)
  const vidSubOff = ref(initialVidPrefs.subOff)
  const vidSubLabel = ref(initialVidPrefs.subLabel)
  const vidSubDelay = ref(initialVidPrefs.subDelay)
  watch([vidVol, vidMuted, vidRate, vidLoop, vidSubOff, vidSubLabel, vidSubDelay], () => {
    try {
      localStorage.setItem(
        VID_PREFS_KEY,
        JSON.stringify({
          vol: vidVol.value,
          muted: vidMuted.value,
          rate: vidRate.value,
          loop: vidLoop.value,
          subOff: vidSubOff.value,
          subLabel: vidSubLabel.value,
          subDelay: vidSubDelay.value,
        }),
      )
    } catch {
      /* 忽略 */
    }
  })

  const RATES = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5, 3]

  /** 秒 → m:ss / h:mm:ss(播放界面时间轴用)。 */
  function fmtClock(s: number): string {
    if (!Number.isFinite(s) || s < 0) return '0:00'
    const h = Math.floor(s / 3600)
    const m = Math.floor((s % 3600) / 60)
    const sec = Math.floor(s % 60)
    return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}` : `${m}:${String(sec).padStart(2, '0')}`
  }

  /** 扩展名(无点)。 */
  function extOf(name?: string): string {
    const i = name?.lastIndexOf('.') ?? -1
    return i > 0 ? name!.slice(i + 1).toLowerCase() : ''
  }

  const currentVid = computed(() => vidList.value[vidIndex.value] ?? null)

  /**
   * 当前视频流时间轴 0 对应的整片绝对秒。
   * 原画直出(支持 Range)为 0;非原画转码流带 `t=<base>` 从断点续转时由画质层设置,
   * onVidTime 把 <video> 的相对时间换算成绝对时间,进度条/断点续播/字幕 shift 都按绝对时间。
   */
  const vidBase = ref(0)
  function setVidBase(base: number): void {
    vidBase.value = Math.max(0, Number.isFinite(base) ? base : 0)
  }

  /** 视频增强:断点续播 / 外挂字幕 / 进度悬停预览(与全屏版 PlayerModal 同源语义)。 */
  const videoExtras = useVideoExtras({
    videoEl: vidEl,
    vpath: () => currentVid.value?.path ?? '',
    active: () => vidOpen.value,
    toast,
    fmtClock,
  })
  // 模板需要自动解包的引用解构到顶层(嵌套对象的 ref 在模板里不会自动解包)。
  const {
    tracks: vidTracks,
    activeTrack: vidActiveTrack,
    seekHover: vidSeekHover,
    previewTime: vidPreviewTime,
    previewLeft: vidPreviewLeft,
    previewImg: vidPreviewImg,
    onSeekHover: vidOnSeekHover,
    clearSeekPreview: vidClearSeekPreview,
    delayLabel: vidDelayLabel,
    adjustDelay: vidAdjustDelay,
    resetDelay: vidResetDelay,
  } = videoExtras
  // 字幕偏好跨片源 / 跨会话沿用:偏移直接回填,轨道等字幕列表加载完再按 label 匹配。
  videoExtras.subtitleDelay.value = initialVidPrefs.subDelay
  watch(vidActiveTrack, (i) => {
    if (!vidTracks.value.length) return
    if (i < 0) {
      vidSubOff.value = true
      return
    }
    vidSubOff.value = false
    const t = vidTracks.value[i]
    vidSubLabel.value = t?.label || t?.name || ''
  })
  watch(videoExtras.subtitleDelay, (v) => {
    vidSubDelay.value = v
  })
  watch(vidTracks, (list) => {
    if (!list.length) return
    if (vidSubOff.value) {
      videoExtras.pickTrack(-1)
      return
    }
    const i = list.findIndex((t) => (t.label || t.name) === vidSubLabel.value)
    if (i >= 0) videoExtras.pickTrack(i)
  })

  function onVidTime() {
    const v = vidEl.value
    if (!v) return
    const base = vidBase.value
    const absCur = base + v.currentTime
    const d = v.duration
    const absDur = Number.isFinite(d) && d > 0 ? base + d : d === Infinity ? Infinity : 0
    vidCur.value = absCur
    vidDur.value = absDur
    vidSeek.value = absCur
    vidPlaying.value = !v.paused
    // 断点续播:节流写入本地 + 服务端进度(直链来源由 composable 内部跳过)。
    videoExtras.onTimeUpdate(absCur, absDur)
  }

  function vidSeekInput(e: Event) {
    const v = vidEl.value
    if (!v) return
    // 点击/拖动跳转即结束悬停,避免旧帧覆盖新位置。
    videoExtras.clearSeekPreview()
    const abs = Number((e.target as HTMLInputElement).value)
    v.currentTime = Math.max(0, abs - vidBase.value)
    vidCur.value = abs
    vidSeek.value = abs
  }
  /** 键盘操作进度条:左右 5s,Home/End 到头尾(输入框内不全局拦截,见 onPlayKey)。 */
  function vidSeekKey(e: KeyboardEvent): void {
    const v = vidEl.value
    if (!v) return
    if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
      e.preventDefault()
      e.stopPropagation()
      const d = e.key === 'ArrowLeft' ? -5 : 5
      v.currentTime = Math.min(v.duration || 0, Math.max(0, v.currentTime + d))
      onVidTime()
    } else if (e.key === 'Home' || e.key === 'End') {
      e.preventDefault()
      v.currentTime = e.key === 'Home' ? 0 : v.duration || 0
      onVidTime()
    }
  }
  function onVidWaiting(): void {
    if (!vidError.value) vidLoading.value = true
  }
  function onVidReady(): void {
    vidLoading.value = false
    vidError.value = ''
  }
  function onVidError(): void {
    vidLoading.value = false
    vidError.value = '视频加载失败,可能是文件已移动或浏览器不支持该编码'
  }
  const vidRetryTick = ref(0)
  function vidRetry(): void {
    const v = vidEl.value
    if (!v) return
    vidError.value = ''
    vidLoading.value = true
    // 换查询串绕开失败缓存;src 变化会重建 <video>。
    vidRetryTick.value++
    void nextTick(() => applyVidPrefs())
  }
  function vidSkip(sec: number): void {
    const v = vidEl.value
    if (!v) return
    v.currentTime = Math.min(v.duration || 0, Math.max(0, v.currentTime + sec))
    onVidTime()
  }
  function cancelVidNextHint(): void {
    if (vidNextTimer !== undefined) {
      window.clearTimeout(vidNextTimer)
      vidNextTimer = undefined
    }
    vidNextHint.value = false
  }
  /** 播完自动提示下一集:5 秒无操作自动续播,与「单曲循环」互斥。 */
  function onVidEnded(): void {
    vidPlaying.value = false
    if (vidLoop.value || vidIndex.value >= vidList.value.length - 1) return
    cancelVidNextHint()
    vidNextHint.value = true
    vidNextTimer = window.setTimeout(() => {
      vidNextTimer = undefined
      if (vidNextHint.value) vidPlayNext()
    }, 5000)
  }
  function vidPlayNext(): void {
    cancelVidNextHint()
    vidNext()
  }
  /** 画中画 / 全屏状态同步:按钮态跟着浏览器真实状态走,不本地瞎猜。 */
  function syncVidPip(): void {
    vidPipOn.value = !!document.pictureInPictureElement
  }
  function syncVidFull(): void {
    vidFullOn.value = !!document.fullscreenElement
  }

  function vidToggle() {
    const v = vidEl.value
    if (!v) return
    if (v.paused) v.play().catch(() => {})
    else v.pause()
  }

  /* ---------- 视频:倍速 / 循环 / 音量 / 画中画 / 全屏 / 快捷键 ---------- */
  function applyVidPrefs(): void {
    const v = vidEl.value
    if (!v) return
    v.volume = vidVol.value
    v.muted = vidMuted.value
    v.playbackRate = vidRate.value
    v.loop = vidLoop.value
  }
  function vidSetRate(r: number): void {
    vidRate.value = r
    vidMenu.value = null
    if (vidEl.value) vidEl.value.playbackRate = r
  }
  function vidCycleLoop(): void {
    vidLoop.value = !vidLoop.value
    if (vidEl.value) vidEl.value.loop = vidLoop.value
  }
  function vidToggleMute(): void {
    vidMuted.value = !vidMuted.value
    if (vidEl.value) vidEl.value.muted = vidMuted.value
  }
  function vidVolume(e: Event): void {
    const n = Number((e.target as HTMLInputElement).value)
    vidVol.value = n
    vidMuted.value = n === 0
    if (vidEl.value) {
      vidEl.value.volume = n
      vidEl.value.muted = vidMuted.value
    }
  }
  function vidNext(): void {
    if (vidIndex.value < vidList.value.length - 1) vidIndex.value++
  }
  /** 显式选轨:即使下标没变也要把偏好写下来(默认轨 0 点一次不会触发 activeTrack 变化)。 */
  function vidPickTrack(i: number): void {
    videoExtras.pickTrack(i)
    if (i < 0) {
      vidSubOff.value = true
      return
    }
    vidSubOff.value = false
    const t = vidTracks.value[i]
    vidSubLabel.value = t?.label || t?.name || ''
  }
  function vidPrev(): void {
    if (vidIndex.value > 0) vidIndex.value--
  }
  /** 页内画中画:缩成右下角深色悬浮小窗(参考图样式),不依赖浏览器原生 PiP 窗口。 */
  async function vidPip(): Promise<void> {
    if (!vidEl.value) return
    if (!vidPipOn.value && document.fullscreenElement) await document.exitFullscreen().catch(() => {})
    vidPipOn.value = !vidPipOn.value
    vidMenu.value = null
  }
  async function vidFull(): Promise<void> {
    const host = vidHost.value
    if (!host) return
    try {
      if (document.fullscreenElement) await document.exitFullscreen()
      else {
        vidPipOn.value = false
        vidMenu.value = null
        await host.requestFullscreen()
      }
    } catch {
      toast('当前浏览器不允许全屏', 'err')
    }
  }

  /** 打开视频播放界面(openIn 的视频分支;调用方已负责关掉其它两类播放态)。 */
  function openVideo(list: { path: string; name: string; size: number; modTime: number }[], i: number, opts?: { preserveOrder?: boolean }) {
    if (i < 0) return
    vidOrdered.value = !!opts?.preserveOrder
    vidList.value = list
    vidIndex.value = i
    vidOpen.value = true
  }

  /** 播放列表点击:找不到就忽略,不把索引写成 -1(会串到别的列表项)。 */
  function pickVidRow(path: string): void {
    const i = vidList.value.findIndex((x) => x.path === path)
    if (i >= 0) vidIndex.value = i
  }

  return {
    vidOpen, vidEl, vidCur, vidDur, vidSeek, vidPlaying, vidList, vidIndex, vidOrdered,
    vidLoading, vidError, vidPipOn, vidFullOn, vidNextHint, vidMenu, vidHost, vidStage,
    vidRetryTick, vidBase, setVidBase,
    vidVol, vidMuted, vidRate, vidLoop, vidSubOff, vidSubLabel, vidSubDelay,
    vidTracks, vidActiveTrack, vidSeekHover, vidPreviewTime, vidPreviewLeft, vidPreviewImg,
    vidOnSeekHover, vidClearSeekPreview, vidDelayLabel, vidAdjustDelay, vidResetDelay,
    RATES,
    currentVid,
    videoExtras,
    fmtClock, extOf,
    onVidTime, vidSeekInput, vidSeekKey, onVidWaiting, onVidReady, onVidError, vidRetry,
    vidSkip, cancelVidNextHint, onVidEnded, vidPlayNext, syncVidPip, syncVidFull,
    vidToggle, applyVidPrefs, vidSetRate, vidCycleLoop, vidToggleMute, vidVolume,
    vidNext, vidPickTrack, vidPrev, vidPip, vidFull,
    openVideo, pickVidRow,
  }
}
