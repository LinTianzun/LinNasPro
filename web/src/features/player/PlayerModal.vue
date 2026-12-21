<script setup lang="ts">
// 播放器弹窗:视频(/api/stream 自动判定直连或转码)与音频(/api/raw)。
// 断点续播(本地 + 服务端取较新)、外挂字幕、倍速、画中画、键盘快捷键、自动连播。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import LnIcon from '@/components/ui/LnIcon.vue'
import { usePlayerStore } from '@/stores/player'
import { toast, useToastStore } from '@/stores/toast'
import { frameUrl, rawUrl, thumbUrl } from '@/api/modules/files'
import { subtitleList, playbackGet, playbackSet, type SubTrack } from '@/api/modules/media'
import { loadLocalPos, resumePosition, saveLocalPos, shouldClear, shouldSave } from '@/lib/playerKit'
import { buildSubtitleSrc, streamBaseSeconds } from '@/lib/qualityFilters'
import { clampRate, SPEEDS, stepRate } from '@/lib/playerRate'
import { seekPreviewRatio, seekPreviewTime } from '@/lib/seekPreview'
import { canOpenExternalTools, closeMenu, externalToolsDisabledHint, toggleMenu, type PlayerMenu } from '@/lib/playerMenu'
import { useMusicStore } from '@/stores/music'
import { useQualityStore } from '@/stores/quality'
import { useVaultStore } from '@/stores/vault'
import { vaultTranscodeUrl } from '@/api/modules/vault'
import { exportProgressSuffix } from './vaultExportText'
import * as engine from '@/lib/audioEngine'
import QualityMenu from './QualityMenu.vue'
import FilterPanel from './FilterPanel.vue'
import ExternalTools from './ExternalTools.vue'
import NetworkSuggestBanner from './NetworkSuggestBanner.vue'

const player = usePlayerStore()
const toastStore = useToastStore()
const music = useMusicStore()
const quality = useQualityStore()
const vault = useVaultStore()
const route = useRoute()

// R23:循环三态改用内联 SVG(LnIcon),图标名须在 lib/icons.ts 注册。
const LOOP_META: Record<string, { icon: string; label: string }> = {
  list: { icon: 'repeat', label: '列表播放(点击切换单曲循环)' },
  one: { icon: 'repeat-1', label: '单曲循环(点击切换随机播放)' },
  random: { icon: 'shuffle', label: '随机播放(点击切换列表播放)' },
}
const loopIcon = computed(() => LOOP_META[player.loop].icon)
const loopLabel = computed(() => LOOP_META[player.loop].label)
function cycleLoop() {
  const order: ('list' | 'one' | 'random')[] = ['list', 'one', 'random']
  const next = order[(order.indexOf(player.loop) + 1) % order.length]
  player.loop = next
  music.setLoop(next)
}

const videoEl = ref<HTMLVideoElement | null>(null)
const stageEl = ref<HTMLElement | null>(null)
const playing = ref(false)
const currentTime = ref(0)
const duration = ref(0)
const volume = ref(1)
const muted = ref(false)
const rate = ref(1)
const tracks = ref<SubTrack[]>([])
const activeTrack = ref(0)
/**
 * R18:所有浮层共用一个互斥状态机 —— 打开一个自动关掉另一个,再点同一个入口关闭。
 * 倍速/字幕按 Q5 约定仍保留在底栏一级,其余(选集/画中画/浮窗/全屏/帮助)收进「更多」。
 */
const menuOpen = ref<PlayerMenu>(null)
const epThumbFailed = ref(new Set<string>())

function setMenu(next: Exclude<PlayerMenu, null>): void {
  menuOpen.value = toggleMenu(menuOpen.value, next)
}
function dismissMenu(): void {
  menuOpen.value = closeMenu()
}

function pickEpisode(i: number) {
  if (i !== player.index) player.index = i
  dismissMenu()
}

/** 快捷键帮助面板的数据(与 onKey 的真实绑定保持一致,不引入新依赖)。 */
const SHORTCUTS: { key: string; label: string }[] = [
  { key: '空格 / K', label: '播放 / 暂停' },
  { key: '← / J', label: '后退 10 秒' },
  { key: '→ / L', label: '前进 10 秒' },
  { key: '↑ / ↓', label: '音量 + / −' },
  { key: 'M', label: '静音 / 取消静音' },
  { key: 'F', label: '全屏 / 退出全屏' },
  { key: 'B / C', label: '循环切换字幕' },
  { key: '[ / ]', label: '倍速递减 / 递增(预设内)' },
  { key: 'N / P', label: '下一个 / 上一个' },
  { key: 'Esc', label: '关闭浮层 / 播放器' },
]

// SPEEDS 统一由 lib/playerRate 提供:菜单与 [ / ] 步进共用同一份预设(R21)。

const isVideo = computed(() => player.mode === 'video')
const cur = computed(() => player.current)

// E04 外置工具入口:激活票据绑的是当前文件,拿不到路径就没有可激活的目标。
// 用 engine 的 ready(已拿到真实时长)判断「已经真正在播」,避免刚点开、还没有画面的空窗期。
const extToolsReady = computed(() => canOpenExternalTools({ vpath: cur.value?.path, playing: !!duration.value }))
const extToolsHint = computed(() => externalToolsDisabledHint({ vpath: cur.value?.path, playing: !!duration.value }))
/** 当前文件所在目录(虚拟路径的父级),标题栏副标题展示 */
const curDir = computed(() => {
  const p = cur.value?.path ?? ''
  const idx = p.lastIndexOf('/')
  return idx > 0 ? p.slice(0, idx) : '/'
})

// ---------- 浮窗(可拖动 / 缩放) ----------
const floatStyle = computed(() => {
  if (!player.floating) return {}
  const r = player.floatRect
  return { left: r.x + 'px', top: r.y + 'px', width: r.w + 'px', height: r.h + 'px' }
})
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
// ---------- 画质(T04/T05)状态 ----------
// 切档只换 <video src>,在 loadedmetadata 后 seek 回原位置;不触碰进度保存/清除与播放列表序号。
const streamOverride = ref('')
const switchingQuality = ref(false)
let pendingQualitySeek: {
  time: number
  play: boolean
  rate: number
  from: string
  /** 目标档位 id(即使新档位尚未进入 store.profiles 也要记住实际在播的档位)。 */
  profileId?: string
  fallback?: boolean
} | null = null
// 当前 <video> 实际在播的档位(与 store.currentProfileId 可能短暂不同:切档中/刷新列表回退时)。
let playingProfileId = 'original'
// 保险箱条目：原始直链只用作「原画」源；一旦切到非原画/滤镜档位，会复用同一条
// 保险箱临时导出源拼 /api/stream?profile=...，此时但仍保留原始直链以便切回原画。
const vaultRawByPath = new Map<string, string>()

/** 该条目是否来自保险箱直链(或已切过保险箱临时流)。 */
function isVaultPlaybackItem(item: { path: string; src?: string } | null | undefined): boolean {
  if (!item) return false
  return vaultRawByPath.has(item.path) || (!!item.src && item.src.includes('/api/vault/raw'))
}

/** 给 /api/stream 地址追加画质档位(original 保持无 profile,与普通视频一致)。 */
function appendStreamProfile(url: string, profileId: string): string {
  if (!url || !profileId || profileId === 'original') return url
  if (/[?&]profile=/.test(url)) return url
  return `${url}${url.includes('?') ? '&' : '?'}profile=${encodeURIComponent(profileId)}&client=pc`
}

/** 给流地址追加起播秒数 t(已有 t 时不动)。 */
function appendStreamTime(url: string, time: number): string {
  const t = Math.floor(Number(time) || 0)
  if (!url || t <= 0 || /[?&]t=/.test(url)) return url
  return `${url}${url.includes('?') ? '&' : '?'}t=${t}`
}
// 深链 ?profile=:每次打开弹窗只校验/应用一次;应用前阻止记忆档把实际流先切走。
let deepLinkChecked = false
let deepLinkTarget = ''
let deepLinkSeq = 0
let deepLinkWaiting = false

/** CSS 滤镜预览(§5.3):仅在浏览器本地叠在 <video> 上,不发出任何请求。 */
const videoFilterStyle = computed(() => (quality.previewCss ? { filter: quality.previewCss } : undefined))

/** 底栏清晰度入口文案(取自服务端 label,缺省回退「清晰度」)。 */
const qualityBarLabel = computed(() => (quality.currentLabel || '').trim() || '清晰度')
/** 底栏滤镜入口是否处于激活态(本地预览中,或当前烧录档位带滤镜)。 */
const filterBarActive = computed(() => {
  if (quality.hasPreview) return true
  const filters = (quality.currentProfile as { filters?: unknown[] } | null)?.filters
  return Array.isArray(filters) && filters.length > 0
})

const src = computed(() => {
  if (!cur.value) return ''
  if (cur.value.src) return cur.value.src
  // 画质档位(T04):普通视频按当前档位拼流地址(original 不带 profile,与老地址一致)。
  if (isVideo.value) return streamOverride.value || quality.streamSrc(cur.value.path)
  return rawUrl(cur.value.path)
})

// 转码流带 ?t=<秒> 起播时,播放器时间轴从 0 开始而字幕仍是整片绝对时间:
// 给字幕 URL 追加 shift=<秒>,由服务端把 cue 时间整体前移(否则切换清晰度/续播后字幕错位或“消失”)。
const subShift = computed(() => {
  return streamBaseSeconds(src.value)
})
function trackSrc(url: string): string {
  return buildSubtitleSrc(url, src.value)
}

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

// ---------- 换源与恢复 ----------
let saveTimer: number | null = null

watch(
  () => [player.open, player.index, player.mode] as const,
  async ([open]) => {
    // 切集/关窗:作废在途的保险箱转码导出,新视频重新获得一次兜底机会。
    vaultFallbackSeq++
    vaultFallbackBusy = false
    vaultFallbackTried.clear()
    cancelVaultExport()
    if (!open) {
      // 关窗:清掉切档次态与滤镜预览,避免下次打开残留(也避免关窗时 <video> 卸载触发误报错)。
      streamOverride.value = ''
      pendingQualitySeek = null
      switchingQuality.value = false
      playingProfileId = 'original'
      quality.resetForNewVideo()
      playingProfileId = quality.currentProfileId
      deepLinkChecked = false
      deepLinkTarget = ''
      deepLinkWaiting = false
      deepLinkSeq++
      clearSeekPreview()
      return
    }
    if (!cur.value) return
    // 新视频/换集:画质回到原画、清空滤镜预览与切档次态;可用档位异步拉取(失败不阻断原画起播)。
    streamOverride.value = ''
    pendingQualitySeek = null
    switchingQuality.value = false
    playingProfileId = 'original'
    if (cur.value.src?.includes('/api/vault/raw')) vaultRawByPath.set(cur.value.path, cur.value.src)
    quality.resetForNewVideo()
    // 保险箱直链默认就是原画:不要沿用普通视频记忆的转码档位,避免界面显示与实际流不一致。
    if (isVaultPlaybackItem(cur.value)) quality.currentProfileId = 'original'
    playingProfileId = quality.currentProfileId
    clearSeekPreview()
    tracks.value = []
    activeTrack.value = 0
    currentTime.value = 0
    duration.value = 0
    if (!isVideo.value) {
      // 音频换源/续播由 audioController 统一驱动 audioEngine,这里不重复加载。
      return
    }
    void quality.ensureLoaded('pc')
    // 深链带画质档位:等档位列表就绪后校验并应用(无效静默按记忆档试听)。
    if (!cur.value.src && !deepLinkChecked) {
      const id = queryProfileId()
      if (id) {
        deepLinkChecked = true
        deepLinkTarget = id
        const seq = ++deepLinkSeq
        void applyDeepLink(seq, id)
      }
    }
    if (cur.value.src) {
      // 直链来源(保险箱):不查字幕/服务端进度,直接播放。
      await nextTick()
      if (switchingQuality.value) return
      const el = videoEl.value
      if (el) {
        el.playbackRate = rate.value
        const onMeta = () => {
          el.removeEventListener('loadedmetadata', onMeta)
          // 切档换源中由 onVideoLoadedMetadata 负责 seek 恢复,这里不能再按断点逻辑改写位置。
          if (switchingQuality.value) return
          duration.value = el.duration || 0
          void el.play().catch(() => {})
        }
        if (el.readyState >= 1) onMeta()
        else el.addEventListener('loadedmetadata', onMeta)
      }
      return
    }
    {
      // 字幕列表
      try {
        tracks.value = await subtitleList(cur.value.path)
      } catch {
        tracks.value = []
      }
      // 字幕 <track> 元素随列表异步渲染;等 DOM 更新后按 activeTrack 重新应用 mode。
      await nextTick()
      applyTextTracks()
      // 断点续播:本地 + 服务端取较新
      const vp = cur.value.path
      const local = loadLocalPos(vp)
      let remote = null as Awaited<ReturnType<typeof playbackGet>> | null
      try {
        remote = await playbackGet(vp)
      } catch {
        remote = null
      }
      await nextTick()
      if (switchingQuality.value) return
      const el = videoEl.value
      if (el) {
        el.playbackRate = rate.value
        const onMeta = () => {
          el.removeEventListener('loadedmetadata', onMeta)
          if (switchingQuality.value) return
          duration.value = el.duration || 0
          const pos = resumePosition(local, remote, el.duration || 0)
          if (pos > 0) {
            el.currentTime = pos
            toast(`已恢复到 ${fmtClock(pos)}`, 'info')
          }
          void el.play().catch(() => {})
        }
        if (el.readyState >= 1) onMeta()
        else el.addEventListener('loadedmetadata', onMeta)
      }
    }
  },
  { immediate: true },
)

// ---------- 画质切档(T04) ----------
/** 发起一次保进度的档位切换;切档中/直链/无视频元素时返回 false。 */
function startQualitySwitch(targetId: string, src?: string): boolean {
  const el = videoEl.value
  const item = cur.value
  if (!el || !item || switchingQuality.value) return false
  const vaultItem = isVaultPlaybackItem(item)
  if (!vaultItem && item.src) return false
  const from = playingProfileId || quality.currentProfileId
  const t = Math.floor(el.currentTime)
  const raw = vaultRawByPath.get(item.path) || (item.src?.includes('/api/vault/raw') ? item.src : '')
  // 保险箱条目单独走「导出临时源 → /api/stream?profile=」,不依赖普通文件的 streamOverride。
  if (vaultItem) {
    quality.resetPreviewFilters()
    dismissMenu()
    const idx = player.index
    const listRef = player.list
    const play = !el.paused
    const rate = el.playbackRate
    if (targetId === 'original') {
      if (!raw) return false
      quality.setProfile('original')
      pendingQualitySeek = { time: t, play, rate, from, profileId: 'original' }
      switchingQuality.value = true
      player.list[idx] = { ...item, src: appendStreamTime(raw, Math.ceil(t)) }
      return true
    }
    quality.setProfile(targetId)
    pendingQualitySeek = { time: t, play, rate, from, profileId: targetId }
    switchingQuality.value = true
    void switchVaultQuality(idx, listRef, item, targetId, raw, t, play, rate)
    return true
  }
  // 先置 switchingQuality 再 setProfile:避免下面的 currentProfileId watcher 重入。
  pendingQualitySeek = {
    time: el.currentTime,
    play: !el.paused,
    rate: el.playbackRate,
    from,
    profileId: targetId,
  }
  switchingQuality.value = true
  // 切档时清掉本地 CSS 预览:服务端烧录后的流已带效果,叠加会重复作用。
  quality.resetPreviewFilters()
  // 新烧录档位可能还没进 quality.profiles(load 失败);只要调用方给了现成 src 就照常切。
  if (!quality.setProfile(targetId) && !src) {
    switchingQuality.value = false
    pendingQualitySeek = null
    void quality.load()
    return false
  }
  // 转码从当前进度附近起播(t 为整数秒,向下取整);服务端返回的 url 已带 profile。
  let next = src || quality.streamSrc(item.path, targetId)
  if (t > 0 && !/[?&]t=/.test(next)) next += `&t=${t}`
  streamOverride.value = next
  dismissMenu()
  return true
}

/** 保险箱切档/滤镜应用:复用异步导出临时源,再加上目标 profile 起播(保留进度/播放状态)。 */
async function switchVaultQuality(
  idx: number,
  listRef: typeof player.list,
  item: (typeof player.list)[number],
  targetId: string,
  raw: string,
  time: number,
  play: boolean,
  rate: number,
): Promise<void> {
  const seq = ++vaultFallbackSeq
  vaultFallbackBusy = true
  const { url: base, cancelled } = await exportVaultTempSource(item, seq)
  if (seq !== vaultFallbackSeq) return
  vaultFallbackBusy = false
  if (!player.open || player.index !== idx || player.list !== listRef || cur.value?.path !== item.path) return
  if (cancelled || !base) {
    switchingQuality.value = false
    pendingQualitySeek = null
    quality.setProfile(playingProfileId || 'original')
    if (cancelled) toast('已取消导出', 'info')
    else toast('视频源加载失败', 'err')
    return
  }
  const next = appendStreamTime(appendStreamProfile(base, targetId), time)
  if (raw) vaultRawByPath.set(item.path, raw)
  player.list[idx] = { ...item, src: next }
  if (rate > 0 && videoEl.value) videoEl.value.playbackRate = rate
  if (play) void videoEl.value?.play().catch(() => {})
}

function onQualitySelect(payload: { profileId: string; src: string }): void {
  startQualitySwitch(payload.profileId, payload.src)
}

function onFilterSelect(payload: { profileId: string; src: string }): void {
  // 服务端刚烧录出来的自定义档位:可能尚未出现在 quality.profiles,startQualitySwitch 允许仅凭 src 切换。
  startQualitySwitch(payload.profileId, payload.src)
}

// 档位列表刷新后 store 可能把失效的 currentProfileId 回退到别的档位:
// 正在播放旧档位流时同步把 <video> 切到新档位(保进度),避免菜单高亮与实际流脱节。
watch(
  () => quality.currentProfileId,
  (id) => {
    if (!cur.value || cur.value.src || !isVideo.value) return
    if (switchingQuality.value || !id || id === playingProfileId) return
    if (deepLinkTarget && id !== deepLinkTarget) return
    if (!videoEl.value) return
    startQualitySwitch(id)
  },
)

/** 按 activeTrack 应用 <video>.textTracks 的 mode(选中=showing,其余 disabled;activeTrack<0 全 disabled)。 */
function applyTextTracks(): void {
  const el = videoEl.value
  if (!el) return
  const idx = activeTrack.value
  Array.from(el.textTracks).forEach((tt, i) => {
    tt.mode = i === idx ? 'showing' : 'disabled'
  })
}

function onVideoLoadedMetadata(): void {
  const p = pendingQualitySeek
  const el = videoEl.value
  if (!el) return
  if (!p) {
    applyTextTracks()
    return
  }
  pendingQualitySeek = null
  const d = el.duration || 0
  const limit = Number.isFinite(d) && d > 0 ? Math.max(0, d - 0.05) : Infinity
  const target = Math.min(Math.max(0, p.time), limit)
  el.playbackRate = clampRate(p.rate || 1)
  if (target > 0) el.currentTime = target
  currentTime.value = target
  duration.value = d
  if (p.play) void el.play().catch(() => {})
  else el.pause()
  playingProfileId = p.profileId || quality.currentProfileId
  switchingQuality.value = false
  // 换源后浏览器会重建/重置 textTracks:恢复进度/播放后重新应用当前字幕选择。
  applyTextTracks()
}

// ---------- 保险箱直链失败兜底:(每轮播放只尝试一次整文件导出转码) ----------
// 直链(/api/vault/raw)按块解密 + Range,能原生解码的容器秒开;浏览器解不了的
// (HEVC/AVI/WMV/RMVB 等)出错后才导出一次性临时源走 /api/stream?force=1。
// 导出大文件可能要好几分钟,所以期间保留进度、提示用户,并允许切集作废在途请求。
let vaultFallbackSeq = 0
let vaultFallbackBusy = false
const vaultFallbackTried = new Set<string>()
// 在途导出任务(切集 / 关窗 / 组件卸载时中止并通知服务端取消)与进度提示。
let vaultExportAbort: AbortController | null = null
let vaultExportToastId = 0
// 用户主动点 toast 上的「取消」:中止后不要误报「视频源加载失败」。
let vaultExportCancelled = false

/** 取消在途的保险箱导出任务并收掉进度提示;没有任务时是空操作。 */
function cancelVaultExport(userInitiated = false): void {
  if (userInitiated) vaultExportCancelled = true
  if (vaultExportAbort) {
    vaultExportAbort.abort()
    vaultExportAbort = null
  }
  if (vaultExportToastId) {
    toastStore.remove(vaultExportToastId)
    vaultExportToastId = 0
  }
}

/** 导出保险箱临时源(异步任务 + 进度 toast + 可取消);返回临时流基址或标记取消。 */
async function exportVaultTempSource(
  item: { path: string },
  seq: number,
): Promise<{ url: string; cancelled: boolean }> {
  cancelVaultExport()
  vaultExportCancelled = false
  const ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null
  vaultExportAbort = ctrl
  const exportToastId = toastStore.push(
    '该视频需要转码，正在导出临时源…',
    'info',
    60_000,
    { label: '取消', run: () => cancelVaultExport(true) },
  )
  vaultExportToastId = exportToastId
  let lastPercent = -1
  let next = ''
  try {
    next = await vaultTranscodeUrl(vault.vt, item.path, {
      signal: ctrl?.signal,
      onProgress: (p, info) => {
        // 已切集 / 关窗或下一次兜底开始后,旧任务的进度不再更新提示。
        if (seq !== vaultFallbackSeq || p === lastPercent) return
        lastPercent = p
        const base = `该视频需要转码，正在导出临时源 ${p}%`
        toastStore.update(exportToastId, `${base}${exportProgressSuffix(info)}…`, 60_000)
      },
    })
  } catch {
    next = ''
  }
  if (seq !== vaultFallbackSeq) return { url: '', cancelled: false }
  const wasCancelled = vaultExportCancelled
  vaultExportCancelled = false
  if (vaultExportAbort === ctrl) vaultExportAbort = null
  if (vaultExportToastId === exportToastId) {
    toastStore.remove(exportToastId)
    vaultExportToastId = 0
  }
  return { url: next, cancelled: wasCancelled }
}

async function tryVaultRawFallback(): Promise<void> {
  const item = cur.value
  if (!isVideo.value || !item?.src || !item.src.includes('/api/vault/raw') || !vault.vt) return
  if (vaultFallbackTried.has(item.path)) {
    toast('视频源加载失败', 'err')
    return
  }
  if (vaultFallbackBusy) return
  vaultFallbackTried.add(item.path)
  const seq = ++vaultFallbackSeq
  const idx = player.index
  const listRef = player.list
  const el = videoEl.value
  const time = el?.currentTime ?? currentTime.value ?? 0
  const play = el ? !el.paused && !el.ended : true
  const rate = el?.playbackRate ?? 1
  vaultFallbackBusy = true
  vaultRawByPath.set(item.path, item.src)
  const { url: next, cancelled: wasCancelled } = await exportVaultTempSource(item, seq)
  if (seq !== vaultFallbackSeq) return
  vaultFallbackBusy = false
  if (!player.open || player.index !== idx || player.list !== listRef || cur.value?.path !== item.path) return
  if (wasCancelled) {
    toast('已取消导出', 'info')
    return
  }
  if (!next) {
    toast('视频源加载失败', 'err')
    return
  }
  // 复用切档的 pendingQualitySeek:新源 loadedmetadata 后 seek 回原位并按原状态续播。
  const profileId = quality.currentProfileId || 'original'
  pendingQualitySeek = {
    time,
    play,
    rate,
    from: playingProfileId,
    profileId,
    fallback: true,
  }
  switchingQuality.value = true
  const withProfile = appendStreamTime(appendStreamProfile(next, profileId), time)
  player.list[idx] = { ...player.list[idx], src: withProfile }
}

function onVideoError(): void {
  const p = pendingQualitySeek
  const item = cur.value
  if (!switchingQuality.value || !p) {
    void tryVaultRawFallback()
    return
  }
  // 保险箱切档/滤镜后的转码流失败:退回原始直链(原画)并恢复原档位状态。
  if (isVaultPlaybackItem(item) && item) {
    const raw = vaultRawByPath.get(item.path)
    const back = p.from && p.from !== 'original' ? p.from : 'original'
    if (raw) {
      quality.setProfile(back)
      pendingQualitySeek = { ...p, profileId: back, fallback: true }
      switchingQuality.value = true
      const idx = player.index
      player.list[idx] = { ...player.list[idx], src: appendStreamTime(raw, p.time) }
      toast('该清晰度流加载失败,已切回原画', 'err')
      return
    }
    switchingQuality.value = false
    pendingQualitySeek = null
    toast('视频源加载失败', 'err')
    return
  }
  // 新档流加载失败:尽量回退到切档前档位,并保留待恢复位置等回退源的 metadata 再 seek。
  if (!p.fallback) {
    p.fallback = true
    if (p.from && p.from !== quality.currentProfileId && quality.setProfile(p.from)) {
      streamOverride.value = ''
      toast('该清晰度流加载失败,已切回原清晰度', 'err')
      return
    }
    // 切档前档位也已不可用(被管理员停用/删除):强制回原画并保持待恢复位置。
    quality.resetForNewVideo()
    streamOverride.value = ''
    toast('该清晰度流加载失败,已切回原画', 'err')
    return
  }
  // 回退源也失败(或无法回退):停止卡在切换态,保留播放器可手动重选。
  switchingQuality.value = false
  pendingQualitySeek = null
  streamOverride.value = ''
  playingProfileId = quality.currentProfileId
  toast('视频源加载失败', 'err')
}

/** 路由 hash query 里的 ?profile= (可能为空/数组,取首个并 trim)。 */
function queryProfileId(): string {
  const raw = route.query.profile
  const first = Array.isArray(raw) ? raw[0] : raw
  return typeof first === 'string' ? first.trim() : ''
}

/** 深链画质档位:列表就绪后校验可用性,首次打开时切到目标档并保持自动播放。 */
async function applyDeepLink(seq: number, id: string): Promise<void> {
  await quality.ensureLoaded('pc')
  await nextTick()
  if (seq !== deepLinkSeq || !player.open || !isVideo.value || !cur.value || cur.value.src) {
    if (seq === deepLinkSeq) deepLinkTarget = ''
    return
  }
  if (!quality.applyDeepLinkProfile(id)) {
    if (seq === deepLinkSeq) {
      deepLinkTarget = ''
      if (!switchingQuality.value) playingProfileId = quality.currentProfileId
    }
    return
  }
  if (playingProfileId === id) {
    deepLinkTarget = ''
    return
  }
  if (!videoEl.value) {
    playingProfileId = id
    deepLinkTarget = ''
    return
  }
  if (switchingQuality.value) {
    deepLinkWaiting = true
    return
  }
  if (startQualitySwitch(id)) {
    // 刚打开尚未起播时 el.paused 为 true,深链目标流到达后仍需要自动播放。
    if (pendingQualitySeek) pendingQualitySeek.play = true
    deepLinkTarget = ''
  }
}

// 深链应用时恰逢一次切档在飞:等它结束再切到深链目标(否则实际流与 store 档位脱节)。
watch(switchingQuality, (v) => {
  if (v || !deepLinkWaiting) return
  deepLinkWaiting = false
  if (!player.open || !isVideo.value || !cur.value || cur.value.src) return
  if (deepLinkTarget && quality.currentProfileId === deepLinkTarget && playingProfileId !== deepLinkTarget && videoEl.value) {
    if (startQualitySwitch(deepLinkTarget) && pendingQualitySeek) pendingQualitySeek.play = true
  }
  deepLinkTarget = ''
})

// ---------- 进度保存 ----------
function persistProgress(force = false) {
  const item = cur.value
  if (!item) return
  if (item.src) return // 保险箱等直链来源不写服务端播放进度
  if (switchingQuality.value) {
    // 切档换源期间 <video> 的进度事件不可信:定时保存直接丢弃;关窗强制保存用切档前位置。
    if (!force || !pendingQualitySeek) return
    currentTime.value = pendingQualitySeek.time
  }
  const pos = currentTime.value
  const dur = duration.value || 0
  if (shouldClear(pos, dur)) {
    saveLocalPos(item.path, 0, 0)
    void playbackSet(item.path, 0, dur).catch(() => {})
    return
  }
  if (!force && !shouldSave(pos, dur)) return
  saveLocalPos(item.path, pos, dur)
  void playbackSet(item.path, pos, dur).catch(() => {})
}

function onTimeUpdate() {
  // 音频进度由 audioEngine 内部监听 + audioController 回写,这里只处理视频。
  if (!isVideo.value) return
  const el = videoEl.value
  if (!el) return
  if (switchingQuality.value) return
  currentTime.value = el.currentTime
  duration.value = el.duration || duration.value
  if (saveTimer === null) {
    saveTimer = window.setTimeout(() => {
      saveTimer = null
      persistProgress()
    }, 10000)
  }
}

// ---------- 控制 ----------
let sleepTicker: number | null = null

function togglePlay() {
  if (!isVideo.value) {
    engine.toggle()
    return
  }
  const el = videoEl.value
  if (!el) return
  if (el.paused) void el.play()
  else el.pause()
}
function seekBy(sec: number) {
  if (!isVideo.value) {
    engine.seek(engine.currentTime.value + sec)
    return
  }
  const el = videoEl.value
  if (!el) return
  el.currentTime = Math.max(0, Math.min(el.duration || Infinity, el.currentTime + sec))
}
function onSeek(e: Event) {
  // 点击/拖动跳转即视为结束悬停:立即清理在途预览,避免旧帧覆盖新位置。
  clearSeekPreview()
  const v = Number((e.target as HTMLInputElement).value)
  if (!isVideo.value) {
    engine.seek(v)
    return
  }
  const el = videoEl.value
  if (!el) return
  el.currentTime = v
}
function setRate(value: number) {
  rate.value = clampRate(value)
  if (videoEl.value) videoEl.value.playbackRate = rate.value
  else engine.setRate(rate.value)
}
function onVolume(e: Event) {
  const v = Number((e.target as HTMLInputElement).value)
  volume.value = v
  if (isVideo.value) {
    if (videoEl.value) videoEl.value.volume = v
  } else {
    engine.setVolume(v)
  }
}
function toggleMute() {
  muted.value = !muted.value
  if (isVideo.value) {
    if (videoEl.value) videoEl.value.muted = muted.value
  } else {
    engine.setMuted(muted.value)
  }
}
async function togglePip() {
  const el = videoEl.value
  if (!el || !document.pictureInPictureEnabled) {
    toast('当前浏览器不支持画中画', 'err')
    return
  }
  try {
    if (document.pictureInPictureElement) await document.exitPictureInPicture()
    else await el.requestPictureInPicture()
  } catch {
    toast('画中画启动失败', 'err')
  }
}
function toggleFullscreen() {
  const host = isVideo.value ? videoEl.value?.parentElement ?? null : stageEl.value
  if (!host) return
  if (document.fullscreenElement) void document.exitFullscreen()
  else void host.requestFullscreen().catch(() => {})
}
function onNext(): boolean {
  return player.next()
}
function onPrev(): boolean {
  return player.prev()
}
function close() {
  vaultFallbackSeq++
  vaultFallbackBusy = false
  cancelVaultExport()
  clearSeekPreview()
  persistProgress(true)
  streamOverride.value = ''
  pendingQualitySeek = null
  switchingQuality.value = false
  playingProfileId = 'original'
  quality.resetForNewVideo()
  playingProfileId = quality.currentProfileId
  deepLinkChecked = false
  deepLinkTarget = ''
  deepLinkWaiting = false
  deepLinkSeq++
  player.close()
}
function onEnded() {
  // 音频结束由 audioEngine 的 endedHook(audioController)统一处理,这里只处理视频。
  if (!isVideo.value) return
  if (switchingQuality.value) return
  persistProgress(true)
  const r = player.advance()
  if (r === 'replay') {
    const el = videoEl.value
    if (el) {
      el.currentTime = 0
      void el.play()
    }
  } else if (r === 'stop') {
    player.close()
  }
  // 'next':index 已变化,watch 会自动换源
}
function pickTrack(i: number) {
  activeTrack.value = i
  applyTextTracks()
}

/** 字幕循环:关 → 第 1 条 → 第 2 条 → … → 关 */
function cycleTrack() {
  if (tracks.value.length === 0) return
  const next = activeTrack.value + 1
  if (next >= tracks.value.length) {
    activeTrack.value = -1
    pickTrack(-1)
    toast('字幕已关闭', 'info')
  } else {
    activeTrack.value = next
    pickTrack(next)
    toast(`字幕:${tracks.value[next].label}`, 'ok')
  }
}

// 键盘快捷键
function onKey(e: KeyboardEvent) {
  if (!player.open) return
  const target = e.target as HTMLElement
  if (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA') return
  switch (e.key) {
    case ' ':
      e.preventDefault()
      togglePlay()
      break
    case 'ArrowLeft':
      e.preventDefault()
      seekBy(-10)
      break
    case 'ArrowRight':
      e.preventDefault()
      seekBy(10)
      break
    case 'ArrowUp':
      e.preventDefault()
      setVolumeTo(volume.value + 0.1)
      break
    case 'ArrowDown':
      e.preventDefault()
      setVolumeTo(volume.value - 0.1)
      break
    case 'm':
    case 'M':
      toggleMute()
      break
    case 'j':
    case 'J':
      e.preventDefault()
      seekBy(-10)
      break
    case 'l':
    case 'L':
      e.preventDefault()
      seekBy(10)
      break
    case 'k':
    case 'K':
      e.preventDefault()
      togglePlay()
      break
    case 'f':
    case 'F':
      e.preventDefault()
      void toggleFullscreen()
      break
    case 'b':
    case 'B':
    case 'c':
    case 'C':
      cycleTrack()
      break
    case '[':
      // R21:在 SPEEDS 预设内步进,边界夹取;不再产出 0.5/1.75 等菜单外值。
      setRate(stepRate(rate.value, -1))
      break
    case ']':
      setRate(stepRate(rate.value, 1))
      break
    case 'n':
    case 'N':
      if (!onNext()) toast('已经是最后一个了', 'info')
      break
    case 'p':
    case 'P':
      if (!onPrev()) toast('已经是第一个了', 'info')
      break
    case 'Escape':
      // 有浮层时 Esc 先关浮层;无浮层时保留既有「Esc 关闭播放器」语义。
      if (menuOpen.value) dismissMenu()
      else close()
      break
  }
}
function setVolumeTo(v: number) {
  v = Math.max(0, Math.min(1, v))
  volume.value = v
  muted.value = v === 0
  if (isVideo.value) {
    if (videoEl.value) {
      videoEl.value.volume = v
      videoEl.value.muted = muted.value
    }
  } else {
    engine.setVolume(v)
    engine.setMuted(muted.value)
  }
}

// 迷你播放器命令:toggleTick 变化时切换播放状态
watch(
  () => player.toggleTick,
  () => togglePlay(),
)
function bumpPlaying() {
  player.playingTick++
}

/** 视口变化后重新夹取浮窗,避免窗口被拖到可视区外。 */
function onWinResize() {
  if (player.floating) player.setFloatRect({})
}

onMounted(() => {
  window.addEventListener('keydown', onKey)
  window.addEventListener('resize', onWinResize)
  // 睡眠定时检查(音乐页设置 player.sleepAt)
  sleepTicker = window.setInterval(() => {
    if (isVideo.value && player.sleepAt > 0 && Date.now() >= player.sleepAt) {
      player.sleepAt = 0
      videoEl.value?.pause()
      toast('睡眠时间到,已暂停播放', 'info')
    }
    // 音频的睡眠定时由 audioController 统一处理。
  }, 1000)
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey)
  window.removeEventListener('resize', onWinResize)
  if (saveTimer !== null) window.clearTimeout(saveTimer)
  if (sleepTicker !== null) window.clearInterval(sleepTicker)
  clearSeekPreview()
  stopFloatListeners()
  vaultFallbackSeq++
  cancelVaultExport()
})
</script>
<template>
  <Teleport to="body">
    <Transition name="pl">
      <div v-show="player.open && !player.minimized" class="pl__wrap" :class="{ 'pl__wrap--float': player.floating }" :style="floatStyle" @click="dismissMenu">
        <!-- R18 顶栏精简为 5 个元素:图标 / 标题·目录·计数 / 循环 / 最小化 / 关闭。
             上一个/下一个移入「更多」菜单,键盘 N/P 仍可直接用。 -->
        <header class="pl__top" :class="{ 'pl__top--drag': player.floating }" @pointerdown="onDragStart">
          <LnIcon :name="isVideo ? 'video' : 'music'" :size="16" />
          <span class="pl__title" :title="`${cur?.name || ''}${curDir && curDir !== '/' ? ' · ' + curDir : ''}`">
            {{ cur?.name }}
            <small v-if="curDir && curDir !== '/'" class="pl__dir">{{ curDir }}</small>
            <small class="pl__count">{{ player.index + 1 }}/{{ player.list.length }}</small>
          </span>
          <button class="pl__btn" type="button" :title="loopLabel" @click.stop="cycleLoop">
            <LnIcon :name="loopIcon" :size="18" />
          </button>
          <button class="pl__btn" type="button" title="最小化到迷你播放器" @click.stop="player.minimize()">
            <LnIcon name="chevron-right" :size="18" />
          </button>
          <button class="pl__btn pl__btn--close" type="button" title="关闭 (Esc)" @click.stop="close">
            <LnIcon name="x" :size="18" />
          </button>
        </header>

        <div ref="stageEl" class="pl__stage" :class="{ 'pl__stage--audio': !isVideo }">
          <!-- 音频形态 -->
          <div v-if="!isVideo" class="pl__audio">
            <div class="pl__disc" :class="{ 'pl__disc--spin': playing }">
              <LnIcon name="music" :size="52" />
            </div>
            <p class="pl__audio-name">{{ cur?.name }}</p>
          </div>

          <video
            v-if="isVideo"
            ref="videoEl"
            class="pl__video"
            :src="src"
            :style="videoFilterStyle"
            autoplay
            preload="auto"
            playsinline
            @loadedmetadata="onVideoLoadedMetadata"
            @error="onVideoError"
            @play="playing = true; bumpPlaying()"
            @pause="playing = false; bumpPlaying()"
            @timeupdate="onTimeUpdate"
            @ended="onEnded"
            @click="togglePlay"
            @dblclick="onVideoDblClick"
          >
            <track
              v-for="(t, i) in tracks"
              :key="`${t.url}|${subShift}`"
              kind="subtitles"
              :label="t.label"
              :srclang="t.lang || 'zh'"
              :src="trackSrc(t.url)"
              :default="i === activeTrack"
              @load="applyTextTracks"
            >
          </video>
          <NetworkSuggestBanner
            v-if="isVideo"
            class="pl__netbanner"
            @apply="startQualitySwitch"
          />
          <div
            v-if="isVideo && quality.previewVignette > 0"
            class="pl__vignette"
            :style="{ opacity: quality.previewVignette }"
            aria-hidden="true"
            data-testid="player-vignette"
          />
          <!-- 音频由 audioEngine 单例承载(音乐页内嵌卡 + 迷你播放器共用),全屏弹窗不再持有 <audio>。 -->
        </div>

        <footer class="pl__bar">
          <button class="pl__btn" type="button" title="播放/暂停 (空格)" @click="togglePlay">
            <LnIcon :name="playing ? 'pause' : 'play'" :size="18" />
          </button>
          <span class="pl__time">{{ fmtClock(currentTime) }}</span>
          <div class="pl__seek-wrap">
            <input
              class="pl__seek"
              type="range"
              min="0"
              :max="duration || 0"
              step="0.5"
              :value="currentTime"
              data-testid="pl-seek"
              @input="onSeek"
              @mousemove="onSeekHover"
              @mouseleave="clearSeekPreview()"
            >
            <!-- R20:默认只有时间文字;截图成功才叠加 <img>,失败静默降级。 -->
            <div
              v-if="seekHover"
              class="pl__preview"
              :style="{ left: previewLeft }"
              data-testid="pl-seek-preview"
            >
              <img v-if="previewImg" class="pl__preview-img" :src="previewImg" alt="">
              <span class="pl__preview-time">{{ fmtClock(previewTime) }}</span>
            </div>
          </div>
          <span class="pl__time">{{ fmtClock(duration) }}</span>
          <button class="pl__btn" type="button" :title="muted ? '取消静音 (M)' : '静音 (M)'" @click="toggleMute">
            <LnIcon :name="muted || volume === 0 ? 'volume-off' : 'volume'" :size="16" />
          </button>
          <input class="pl__vol" type="range" min="0" max="1" step="0.05" :value="muted ? 0 : volume" @input="onVolume">

          <!-- R18 主行只留播放/时间/进度/音量;Q5 约定倍速与字幕保留一级可达。 -->
          <template v-if="isVideo">
            <button
              class="pl__btn pl__btn--text pl__quality-btn"
              type="button"
              title="清晰度"
              data-testid="pl-quality"
              @click.stop="setMenu('quality')"
            >
              <span class="pl__quality-label">{{ qualityBarLabel }}</span>
            </button>
            <button
              class="pl__btn pl__filter-btn"
              :class="{ 'pl__filter-btn--on': filterBarActive }"
              type="button"
              title="画面滤镜"
              data-testid="pl-filter"
              @click.stop="setMenu('filter')"
            >
              <LnIcon name="film" :size="16" />
              <span class="pl__filter-text">滤镜</span>
            </button>
            <span class="pl__bar-sep" />
            <button class="pl__btn" type="button" title="字幕 (B / C)" data-testid="pl-sub" :disabled="!tracks.length" @click.stop="setMenu('sub')">
              <LnIcon name="cc" :size="17" />
            </button>
            <button class="pl__btn" type="button" title="倍速 ([ / ])" data-testid="pl-rate" @click.stop="setMenu('rate')">
              <span class="pl__rate-label">{{ rate }}×</span>
            </button>
            <button class="pl__btn" type="button" title="更多" data-testid="pl-more" @click.stop="setMenu('more')">
              <LnIcon name="more" :size="17" />
            </button>
          </template>
        </footer>

        <!-- 浮窗缩放手柄 -->
        <div v-if="player.floating" class="pl__resize" @pointerdown="onResizeStart"></div>

        <!-- 播放列表抽屉:列出当前播放范围(文件夹 / 媒体库)内其余条目,点击即切换 -->
        <aside v-if="menuOpen === 'ep' && isVideo" class="pl__ep" @click.stop>
          <header class="pl__ep-head">
            <span>播放列表</span>
            <span class="pl__ep-count">{{ player.index + 1 }} / {{ player.list.length }}</span>
            <button class="pl__btn" type="button" title="关闭选集" @click="dismissMenu">
              <LnIcon name="x" :size="16" />
            </button>
          </header>
          <div class="pl__ep-list">
            <button
              v-for="(it, i) in player.list"
              :key="it.path"
              class="pl__ep-item"
              :class="{ 'pl__ep-item--on': i === player.index }"
              type="button"
              @click="pickEpisode(i)"
            >
              <span class="pl__ep-thumb">
                <img decoding="async" v-if="!epThumbFailed.has(it.path)" :src="it.thumb ?? thumbUrl(it.path, 160)" loading="lazy" alt="" @error="epThumbFailed.add(it.path)">
                <LnIcon v-else name="video" :size="18" />
                <span v-if="i === player.index" class="pl__ep-playing"><LnIcon name="play" :size="14" /></span>
              </span>
              <span class="pl__ep-name" :title="it.name">{{ it.name }}</span>
            </button>
          </div>
        </aside>

        <!-- 倍速菜单(一级入口,与 [ / ] 共用 SPEEDS) -->
        <div v-if="menuOpen === 'rate'" class="pl__menu pl__menu--rate" @click.stop>
          <button
            v-for="s in SPEEDS"
            :key="s"
            class="pl__menu-item"
            :class="{ 'pl__menu-item--on': rate === s }"
            type="button"
            @click="setRate(s); dismissMenu()"
          >
            {{ s }}×
          </button>
        </div>

        <!-- R22 字幕选择菜单:列出全部轨道 + 关闭字幕;快捷键 B/C 仍循环 -->
        <div v-if="menuOpen === 'sub'" class="pl__menu pl__menu--sub" @click.stop>
          <div class="pl__menu-head">字幕</div>
          <button class="pl__menu-item" :class="{ 'pl__menu-item--on': activeTrack < 0 }" type="button" data-testid="pl-sub-off" @click="pickTrack(-1); dismissMenu()">
            关闭字幕
          </button>
          <button
            v-for="(tr, i) in tracks"
            :key="tr.url"
            class="pl__menu-item"
            :class="{ 'pl__menu-item--on': activeTrack === i }"
            type="button"
            :data-testid="`pl-sub-${i}`"
            @click="pickTrack(i); dismissMenu()"
          >
            {{ tr.label || `轨道 ${i + 1}` }}
          </button>
        </div>

        <!-- R18 更多菜单:选集 / 上一个下一个 / 画中画 / 浮窗 / 全屏 / 快捷键帮助 -->
        <div v-if="menuOpen === 'more'" class="pl__menu pl__menu--more" @click.stop>
          <button v-if="player.list.length > 1" class="pl__menu-item" type="button" data-testid="pl-more-ep" @click="setMenu('ep')">
            <LnIcon name="list" :size="15" /><span>选集</span>
          </button>
          <LnBtn
            v-if="isVideo"
            variant="ghost"
            size="sm"
            block
            icon="link"
            class="pl__menu-ln"
            data-testid="pl-more-exttools"
            :disabled="!extToolsReady"
            :title="extToolsHint"
            @click="setMenu('exttools')"
          >外置工具</LnBtn>
          <button class="pl__menu-item" type="button" :disabled="!player.hasPrev" @click="onPrev(); dismissMenu()">
            <LnIcon name="prev" :size="15" /><span>上一个 (P)</span>
          </button>
          <button class="pl__menu-item" type="button" :disabled="!player.hasNext" @click="onNext(); dismissMenu()">
            <LnIcon name="next" :size="15" /><span>下一个 (N)</span>
          </button>
          <button class="pl__menu-item" type="button" @click="togglePip(); dismissMenu()">
            <LnIcon name="pip" :size="15" /><span>画中画</span>
          </button>
          <button class="pl__menu-item" type="button" @click="player.toggleFloating(); dismissMenu()">
            <LnIcon :name="player.floating ? 'maximize' : 'minimize'" :size="15" /><span>{{ player.floating ? '返回全屏' : '浮窗模式' }}</span>
          </button>
          <button class="pl__menu-item" type="button" @click="toggleFullscreen(); dismissMenu()">
            <LnIcon name="maximize" :size="15" /><span>全屏 (F)</span>
          </button>
          <button class="pl__menu-item" type="button" data-testid="pl-more-help" @click="setMenu('help')">
            <LnIcon name="help" :size="15" /><span>快捷键帮助</span>
          </button>
        </div>

        <div v-if="menuOpen === 'help'" class="pl__menu pl__menu--help" @click.stop>
          <div class="pl__menu-head">快捷键</div>
          <div v-for="s in SHORTCUTS" :key="s.key" class="pl__help-row">
            <kbd>{{ s.key }}</kbd><span>{{ s.label }}</span>
          </div>
        </div>

        <!-- T04 清晰度菜单:普通视频与保险箱视频共用(保险箱切档时按需导出临时源) -->
        <QualityMenu
          v-if="menuOpen === 'quality' && isVideo"
          :vpath="cur?.path ?? ''"
          :switching="switchingQuality"
          @select="onQualitySelect"
          @close="dismissMenu"
        />
        <!-- T05/T06 滤镜:滑块本地预览,「应用到播放」由服务端烧录成新档位 -->
        <FilterPanel
          v-if="menuOpen === 'filter' && isVideo"
          :vpath="cur?.path || ''"
          :switching="switchingQuality"
          @select="onFilterSelect"
          @close="dismissMenu"
        />
        <!-- E04 外置工具子页:按类型分派指引 / 深链 / 转码档位;excluded[].notApplicableReason 原样展示 -->
        <ExternalTools
          v-if="menuOpen === 'exttools' && isVideo"
          class="pl__exttools"
          :vpath="cur?.path || ''"
          @close="dismissMenu"
        />
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped src="./playerModal.css"></style>
