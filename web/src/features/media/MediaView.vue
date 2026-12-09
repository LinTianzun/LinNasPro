<script setup lang="ts">
// 媒体库:视频/图片/音频三态 + 时间轴 / 网格 / 文件夹 / 相册分类;
// 支持年份/月份/大小筛选、自动相册、媒体信息与重复照片识别。
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import LnModal from '@/components/ui/LnModal.vue'
import {
  mediaList,
  mediaStats,
  type IndexHit,
  type MediaAlbum,
  type MediaStats,
  type MediaType,
} from '@/api/modules/media'
import { collectionAddEntries, collectionCreate } from '@/api/modules/collection'
import { info as fileInfo, rawDownloadUrl, rawUrl, thumbUrl, type InfoResult } from '@/api/modules/files'
import { streamUrl } from '@/api/client'
import { dupScan, dupStatus, overview, type DupStatus } from '@/api/modules/storage'
import { useAppStore } from '@/stores/app'
import { useTaskStore } from '@/stores/tasks'
import { toast } from '@/stores/toast'
import { fileKind, fmtSize, fmtTime } from '@/lib/format'
import { buildTimeline, fmtDuration, monthRange } from '@/lib/mediaTimeline'
import MusicView from '@/features/music/MusicView.vue'
import { useVideoExtras } from './useVideoExtras'
import { useImageStage } from './useImageStage'

const router = useRouter()
const route = useRoute()
/** 音乐播放界面内联在媒体库里展示(不跳转),选中「播放」或点音频时打开。 */
const playInline = ref(false)
/** 页内视频播放器状态(点视频在当前页播放,不弹全屏 modal)。 */
const vidOpen = ref(false)
const vidEl = ref<HTMLVideoElement | null>(null)
const vidCur = ref(0)
const vidDur = ref(0)
const vidSeek = ref(0)
const vidPlaying = ref(false)
const vidList = ref<{ path: string; name: string; size: number; modTime: number }[]>([])
const vidIndex = ref(0)
/** 页内图片查看器状态(点图片在当前页查看,不弹全屏 viewer)。 */
const imgOpen = ref(false)
const imgList = ref<{ path: string; name: string; size: number; modTime: number }[]>([])
const imgIndex = ref(0)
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
/** 视频加载 / 失败 / 画中画 / 全屏 / 下一集提示:全部只属于视频态,不串到图片/音乐。 */
const vidLoading = ref(false)
const vidError = ref('')
const vidPipOn = ref(false)
const vidFullOn = ref(false)
const vidNextHint = ref(false)
let vidNextTimer: number | undefined
const vidMenu = ref<'rate' | 'sub' | null>(null)
const vidHost = ref<HTMLElement | null>(null)
const vidStage = ref<HTMLElement | null>(null)
const imgStage = ref<HTMLElement | null>(null)
const thumbStrip = ref<HTMLElement | null>(null)
const RATES = [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5, 3]
/** 图片查看器:缩放/旋转/幻灯片/EXIF 信息。 */
const imgZoom = ref(1)
const imgRotate = ref(0)
const imgSlide = ref(false)
const imgInfo = ref<InfoResult | null>(null)
const imgInfoBusy = ref(false)
let imgSlideTimer: number | undefined
/** 播放/查看列表的搜索词(与目录 chip 叠加)。 */
const playerFilter = ref('')
const playStart = ref('')
/** 播放器右侧列表的行结构(三种类型共用,但它属于各自类型,不跨类型复用)。 */
type PlayerRow = { path: string; name: string; size: number; modTime: number }
/**
 * 等待新类型数据到位后再自动进入播放态的标记。
 * 切类型时绝不能拿上一类型的 visibleHits 去塞给新播放器。
 */
const autoPlayType = ref<MediaType | null>(null)
/** 图片加载失败兜底:按 path 记录,重试时清掉并用新查询串重新取原图。 */
const imgFailed = ref<Set<string>>(new Set())
const imgRetry = ref(0)
const app = useAppStore()
const tasks = useTaskStore()

const TYPES: { key: MediaType; label: string; icon: string }[] = [
  { key: 'video', label: '视频', icon: 'video' },
  { key: 'image', label: '图片', icon: 'image' },
  { key: 'audio', label: '音频', icon: 'music' },
]
type ViewMode = 'timeline' | 'grid' | 'folder' | 'albums'
const VIEWS: { key: ViewMode; label: string }[] = [
  { key: 'timeline', label: '时间轴' },
  { key: 'grid', label: '网格' },
  { key: 'folder', label: '文件夹' },
  { key: 'albums', label: '相册' },
]

const type = ref<MediaType>('image')
/** 三类媒体的总量(来自 /api/overview 的 kinds),只用于页头副标题。 */
const counts = ref({ video: 0, image: 0, audio: 0 })
const visibleViews = computed(() =>
  type.value === 'image' ? VIEWS : VIEWS.filter((v) => v.key === 'folder' || v.key === 'grid'),
)
function visibilityRules() {
  toast('Exclude 完全隐藏并跳过索引；MediaHide 仍索引、可在文件浏览与搜索访问，只是不出现在媒体库', 'ok')
}
const lib = ref('')
const sort = ref<'taken' | 'name' | 'size'>('taken')
const view = ref<ViewMode>('folder')
const year = ref('')
const month = ref('')
const minSizeMB = ref(0)
const albumPrefix = ref('')
const albumName = ref('')
const hits = ref<IndexHit[]>([])
const loading = ref(false)
const error = ref('')
const offset = ref(0)
// 图片缩略图需要现生成,首批少拉一点,滚动时再补,首屏更快。
const pageSize = () => (type.value === 'image' ? 60 : 100)
const exhausted = ref(false)
const thumbFailed = ref(new Set<string>())
const collapsed = ref(new Set<string>())
/** 用户手动「收起」的分组:后续继续加载新数据时不再自动展开,尊重用户的意图。 */
const userCollapsed = ref(new Set<string>())
const stats = ref<MediaStats | null>(null)
/** 文件夹视图的容器:用于实测每行能放几张卡片(宽度随窗口 / 侧栏变化)。 */
const groupsWrap = ref<HTMLElement | null>(null)
/** 当前网格每行的卡片数;收起时只保留一行预览。 */
const gridCols = ref(5)
let gridObserver: ResizeObserver | null = null

function measureGridCols() {
  const wrap = groupsWrap.value
  if (!wrap) return
  const grid = wrap.querySelector<HTMLElement>('.media__grid')
  if (grid) {
    const cols = getComputedStyle(grid).gridTemplateColumns.split(' ').filter(Boolean).length
    if (cols > 0) {
      gridCols.value = cols
      return
    }
  }
  // 所有分组都收起时页面上没有 .media__grid,退化成用一行卡片实测列数:
  // 只按默认值 5 取切片会在宽屏上只铺半行,看起来就像「收起没生效」。
  const row = wrap.querySelector<HTMLElement>('.media__row')
  const card = row?.querySelector<HTMLElement>('.mcard')
  // 首次渲染时卡片可能还没排版(宽高为 0/极小),此时算出来的列数会离谱,宁可不更新。
  if (row && card && card.offsetWidth >= 60 && row.clientWidth >= 60) {
    const gap = parseFloat(getComputedStyle(row).columnGap) || 0
    const cols = Math.max(1, Math.round((row.clientWidth + gap) / (card.offsetWidth + gap)))
    gridCols.value = cols
  }
}

watch(groupsWrap, (el) => {
  gridObserver?.disconnect()
  gridObserver = null
  if (!el) return
  gridObserver = new ResizeObserver(() => measureGridCols())
  gridObserver.observe(el)
  void nextTick(measureGridCols)
})

/** 分组占几行:按实际列数计算,避免窄屏 / 宽屏下收起阈值错位。 */
function groupRows(g: { items: unknown[] }): number {
  return Math.ceil(g.items.length / Math.max(1, gridCols.value))
}

/**
 * 超过一行就提供收起(视频 / 音频文件夹常常正好两行,也需要能收起);
 * 只有一行或更少的文件夹不显示无效的收起按钮。
 */
function groupCollapsible(g: { items: unknown[] }): boolean {
  return groupRows(g) > 1
}

// 分帧渲染:大库一次性挂载全部卡片会卡顿,每帧最多追加 80 项,直到全部渲染完。
const RENDER_BATCH = 80
/** 列表超过该阈值时分帧渲染(RENDER_BATCH);不再用 content-visibility——
 *  contain-intrinsic-size 估算高度与实际卡片高度不符,图片加载前后会跳变。 */
const VIRTUAL_THRESHOLD = 200
const renderedCount = ref(0)
/** 当前可见(已渲染)的切片;hits 仍是完整数据 */
const visibleHits = computed(() => hits.value.slice(0, renderedCount.value))
const denseGrid = computed(() => hits.value.length > VIRTUAL_THRESHOLD)
let rafId = 0

function cancelRender() {
  if (rafId) {
    cancelAnimationFrame(rafId)
    rafId = 0
  }
}

function pump() {
  rafId = 0
  renderedCount.value = Math.min(renderedCount.value + RENDER_BATCH, hits.value.length)
  if (renderedCount.value < hits.value.length) rafId = requestAnimationFrame(pump)
}

/** 列表重建(切标签 / 换库 / 改排序):先渲染首屏一批,其余分帧补齐 */
function resetRender() {
  cancelRender()
  renderedCount.value = Math.min(RENDER_BATCH, hits.value.length)
  if (renderedCount.value < hits.value.length) rafId = requestAnimationFrame(pump)
}

/** 追加数据(加载更多):保留已渲染卡片,只为新增项分帧补齐 */
function continueRender() {
  if (rafId || renderedCount.value >= hits.value.length) return
  rafId = requestAnimationFrame(pump)
}

function timeRange(): { from?: number; to?: number } {
  if (!year.value) return {}
  const r = monthRange(Number(year.value), month.value ? Number(month.value) : undefined)
  return { from: r.from, to: r.to }
}

/** 请求序号:筛选条件快速切换时,只采纳最后一次请求的响应。 */
let loadSeq = 0

async function load(reset = true) {
  if (loading.value && !reset) return
  const seq = ++loadSeq
  loading.value = true
  error.value = ''
  try {
    if (reset) {
      offset.value = 0
      exhausted.value = false
      hits.value = []
      collapsed.value = new Set()
      userCollapsed.value = new Set()
      // 分组的「首次自动收起」要跟着新列表重来,否则切回旧文件夹会一次铺出几百张卡。
      seenGroups.clear()
    }
    const range = timeRange()
    const r = await mediaList(type.value, {
      lib: lib.value,
      sort: sort.value,
      order: 'desc',
      prefix: albumPrefix.value || undefined,
      from: range.from,
      to: range.to,
      minSizeMB: minSizeMB.value || undefined,
      offset: offset.value,
      limit: pageSize(),
    })
    if (seq !== loadSeq) return
    const before = hits.value.length
    hits.value = reset ? r : [...hits.value, ...r]
    if (!reset && r.length) {
      // 加载更多:只把新数据登记为「已见过」,不再自作主张把分组展开。
      // 之前「新增项自动展开」会让用户点过「收起」的文件夹一滚动就又铺开,看起来就是收起失败;
      // 收起预览里的 slice(0, gridCols) 仍然是同一行,展开后自然能看到新内容。
      for (const h of hits.value.slice(before)) {
        const idx = h.path.lastIndexOf('/')
        seenGroups.add(idx > 0 ? h.path.slice(0, idx) : `/${h.libId}`)
      }
    }
    if (reset) resetRender()
    else continueRender()
    if (r.length < pageSize()) exhausted.value = true
    offset.value += r.length
    // 切类型/播放中加载完成后,只用「新类型自己的」hits 启动播放器。
    if (seq === loadSeq && autoPlayType.value === type.value) {
      const t = autoPlayType.value
      autoPlayType.value = null
      startTypePlayer(t, hits.value.map((h) => ({ path: h.path, name: h.name, size: h.size, modTime: h.modTime })))
    }
  } catch (e) {
    if (seq === loadSeq) {
      error.value = e instanceof Error ? e.message : '查询失败'
      autoPlayType.value = null
    }
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

async function loadStats() {
  if (type.value !== 'image') {
    stats.value = null
    return
  }
  try {
    stats.value = await mediaStats('image', { lib: lib.value, prefix: albumPrefix.value || undefined })
  } catch {
    stats.value = null
  }
}

// 切 type/lib 会同时重置 albumPrefix / year / month。若这些依赖各自挂 watch,
// 一次切换会连发多次 load + 多次 loadStats。用一个标志把「批量重置」塌缩成一次刷新。
let resetting = false
watch([type, lib], () => {
  if (type.value !== 'image' && (view.value === 'timeline' || view.value === 'albums')) view.value = 'grid'
  resetting = true
  albumPrefix.value = ''
  albumName.value = ''
  year.value = ''
  month.value = ''
  nextTick(() => {
    resetting = false
    void load(true)
    void loadStats()
  })
})
watch(albumPrefix, () => {
  if (!resetting) void loadStats()
})
watch([sort, year, month, minSizeMB, albumPrefix], () => {
  if (resetting) return
  // 年份变化后月份可能已不在新列表里:先清空月份,让这次 watcher 再跑一遍;
  // 这样「清月份」和「年份变化」只产生一次 load,不会连发两次请求。
  if (month.value && !monthOptions.value.some((o) => o.value === month.value)) {
    month.value = ''
    return
  }
  void load(true)
})

// ---- 自动加载更多(列表底部哨兵) ----
const sentinel = ref<HTMLElement | null>(null)
let observer: IntersectionObserver | null = null
watch(sentinel, (el) => {
  observer?.disconnect()
  if (!el) return
  observer = new IntersectionObserver(
    (entries) => {
      if (entries.some((e) => e.isIntersecting)) loadMore()
    },
    { rootMargin: '400px' },
  )
  observer.observe(el)
})

// loadMore 的在飞守卫:IntersectionObserver 回调可能因 rootMargin 重叠连发,
// 只靠 loading.value 不够(load 内部置位前就有窗口),这里显式挡住第二次进入。
let loadingMore = false
function loadMore() {
  if (loading.value || exhausted.value || hits.value.length === 0 || loadingMore) return
  loadingMore = true
  void load(false).finally(() => { loadingMore = false })
}

// ---- 重复照片 ----
const dupOpen = ref(false)
const dupBusy = ref(false)
const dup = ref<DupStatus | null>(null)
let dupTimer = 0
const dupGroups = computed(() => (dup.value?.groups ?? []).filter((g) => Array.isArray(g.files) && g.files.length > 0))
const dupPct = computed(() => {
  const p = dup.value?.progress
  if (!p || !p.total) return 0
  return Math.min(100, Math.round((p.done / p.total) * 100))
})
const dupWaste = computed(() =>
  dupGroups.value.reduce((sum, g) => sum + g.size * (g.files.length - 1), 0),
)

async function openDuplicates() {
  dupOpen.value = true
  dupBusy.value = true
  try {
    await dupScan({ kind: 'image', minSizeMB: 0, lib: lib.value || undefined })
    await pollDup()
  } catch (e) {
    toast(e instanceof Error ? e.message : '重复照片扫描失败', 'err')
  } finally {
    dupBusy.value = false
  }
}

async function pollDup() {
  try {
    dup.value = await dupStatus()
    if (dup.value.scanning) {
      dupTimer = window.setTimeout(() => void pollDup(), 1200)
    }
  } catch {
    /* 轮询失败下次重试 */
  }
}

// ---- 媒体信息 ----
const infoOpen = ref(false)
const infoBusy = ref(false)
const infoData = ref<InfoResult | null>(null)

async function showInfo(h: IndexHit) {
  infoOpen.value = true
  infoBusy.value = true
  infoData.value = null
  try {
    infoData.value = await fileInfo(h.path)
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取媒体信息失败', 'err')
  } finally {
    infoBusy.value = false
  }
}

/**
 * 合集 / 收藏夹里双击媒体后的深链:/media?type=video&play=<vpath>&list=<json>。
 * 直接用传入的列表进播放态,不等媒体索引加载,保证「双击即看」。
 */
function openDeepLink(): void {
  const play = String(route.query.play || '')
  if (!play) return
  let rows: PlayerRow[] = []
  try {
    const raw = JSON.parse(String(route.query.list || '[]')) as unknown
    if (Array.isArray(raw)) {
      rows = raw
        .filter((x): x is { path: string; name: string } =>
          !!x && typeof x === 'object' && typeof (x as { path?: unknown }).path === 'string')
        .map((x) => ({ path: x.path, name: x.name || x.path.split('/').pop() || '', size: 0, modTime: 0 }))
    }
  } catch {
    /* 坏深链只退化为单条播放,不影响媒体库本身 */
  }
  if (!rows.length) rows = [{ path: play, name: play.split('/').pop() || '媒体', size: 0, modTime: 0 }]
  const idx = Math.max(0, rows.findIndex((x) => x.path === play))
  void nextTick(() => openIn(rows, idx))
}

onMounted(() => {
  void overview()
    .then((r) => {
      counts.value = { video: r.kinds.video, image: r.kinds.image, audio: r.kinds.audio }
    })
    .catch(() => {})

  // 支持 /media?type=audio 这类深链(旧「音乐」入口重定向到这里,音乐长期并入媒体库)
  const q = route.query.type
  if (q === 'audio' || q === 'video' || q === 'image') type.value = q
  openDeepLink()
  void loadStats()
  void load(true)
  window.addEventListener('keydown', onPlayKey)
  window.addEventListener('popstate', onPlayerPopState)
  window.addEventListener('mousemove', imageStage.onMove)
  window.addEventListener('mouseup', imageStage.onUp)
  document.addEventListener('enterpictureinpicture', syncVidPip)
  document.addEventListener('leavepictureinpicture', syncVidPip)
  document.addEventListener('fullscreenchange', syncVidFull)
})
// 深链切换类型(如 /media?type=video)时彻底退出播放态并清空各类型列表,
// 避免上一类型的路径串进新类型的播放器。
watch(
  () => route.query.type,
  () => {
    closePlayers(true)
    autoPlayType.value = null
  },
)

onUnmounted(() => {
  cancelRender()
  observer?.disconnect()
  gridObserver?.disconnect()
  window.clearTimeout(dupTimer)
  cancelVidNextHint()
  window.removeEventListener('keydown', onPlayKey)
  window.removeEventListener('popstate', onPlayerPopState)
  window.removeEventListener('mousemove', imageStage.onMove)
  window.removeEventListener('mouseup', imageStage.onUp)
  document.removeEventListener('enterpictureinpicture', syncVidPip)
  document.removeEventListener('leavepictureinpicture', syncVidPip)
  document.removeEventListener('fullscreenchange', syncVidFull)
  videoExtras.dispose(vidCur.value, vidDur.value)
  imageStage.unbindTouch()
  stopImgSlide()
})

function thumbFailedOnce(p: string) {
  thumbFailed.value.add(p)
}
const isThumbable = (h: IndexHit) => (type.value === 'image' || type.value === 'video') && !thumbFailed.value.has(h.path)

/** 打开:图片 → 页内查看器;音频 → 页内播放界面;视频 → 页内播放器。均不跳页、不弹全屏。 */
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

function onVidTime() {
  const v = vidEl.value
  if (!v) return
  vidCur.value = v.currentTime
  vidDur.value = v.duration || 0
  vidSeek.value = v.currentTime
  vidPlaying.value = !v.paused
  // 断点续播:节流写入本地 + 服务端进度(直链来源由 composable 内部跳过)。
  videoExtras.onTimeUpdate(v.currentTime, v.duration || 0)
}

function vidSeekInput(e: Event) {
  const v = vidEl.value
  if (!v) return
  // 点击/拖动跳转即结束悬停,避免旧帧覆盖新位置。
  videoExtras.clearSeekPreview()
  v.currentTime = Number((e.target as HTMLInputElement).value)
  vidCur.value = v.currentTime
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

function imgFull() {
  const cur = imgList.value[imgIndex.value]
  if (cur) window.open(rawUrl(cur.path), '_blank')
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
async function vidPip(): Promise<void> {
  const v = vidEl.value
  if (!v) return
  try {
    if (document.pictureInPictureElement) await document.exitPictureInPicture()
    else await v.requestPictureInPicture()
  } catch {
    toast('当前浏览器不支持画中画', 'err')
  }
}
async function vidFull(): Promise<void> {
  const host = vidHost.value
  if (!host) return
  try {
    if (document.fullscreenElement) await document.exitFullscreen()
    else await host.requestFullscreen()
  } catch {
    toast('当前浏览器不允许全屏', 'err')
  }
}

/* ---------- 图片:缩放 / 旋转 / 幻灯片 / 信息 ---------- */
// 工具栏/快捷键的缩放旋转委托给 imageStage:中心锚点缩放 + 统一 Transform(含平移)。
// imageStage 在下方实例化,这些函数在事件触发时(setup 完成后)调用,不存在时序问题。
function imgZoomBy(d: number): void {
  imageStage.zoomBy(d)
}
function imgRotateBy(d: number): void {
  imageStage.rotateByStep(d)
}
function imgReset(): void {
  imageStage.reset()
}
function imgStep(d: number): void {
  const n = imgIndex.value + d
  if (n >= 0 && n < imgList.value.length) imgIndex.value = n
}
/** 胶片条跟随当前图片:把激活小图滚到可视区中央,避免切到第 N 张时条还停在最左侧。 */
function scrollActiveThumb(): void {
  const host = thumbStrip.value
  if (!host) return
  const item = host.children[imgIndex.value] as HTMLElement | undefined
  if (!item) return
  const left = item.offsetLeft - (host.clientWidth - item.offsetWidth) / 2
  const target = Math.max(0, Math.min(left, host.scrollWidth - host.clientWidth))
  if (Math.abs(target - host.scrollLeft) > 2) host.scrollTo({ left: target, behavior: 'smooth' })
}
function stopImgSlide(): void {
  imgSlide.value = false
  if (imgSlideTimer) {
    window.clearInterval(imgSlideTimer)
    imgSlideTimer = undefined
  }
}
function imgToggleSlide(): void {
  if (imgSlide.value) {
    stopImgSlide()
    return
  }
  imgSlide.value = true
  imgSlideTimer = window.setInterval(() => {
    if (imgIndex.value < imgList.value.length - 1) imgIndex.value++
    else imgIndex.value = 0
  }, 3000)
}
async function loadImgInfo(): Promise<void> {
  const cur = imgList.value[imgIndex.value]
  imgInfo.value = null
  if (!cur) return
  imgInfoBusy.value = true
  try {
    imgInfo.value = await fileInfo(cur.path)
    // 查看区大小固定,不随图片横竖/尺寸变化(用户明确要求)。图片只按统一舞台等比缩放。
  } catch {
    imgInfo.value = null
  } finally {
    imgInfoBusy.value = false
  }
}
/** 播放界面的「返回媒体库」:三类统一走同一退出逻辑。 */
function backToLibrary(): void {
  closePlayers(false)
}

/** 真正的页面滚动容器是布局里的 .shell__main(不是 window),两者都要照顾。 */
function scrollHost(): HTMLElement | null {
  return document.querySelector<HTMLElement>('.shell__main')
}
/** 进入播放界面前的滚动位置;关闭后还原,避免从列表中部点开、返回时弹回顶部。 */
let playerEntryScrollTop = 0
function rememberPlayerScroll(): void {
  playerEntryScrollTop = scrollHost()?.scrollTop ?? window.scrollY
}
function restorePlayerScroll(): void {
  // 浏览区重新挂载后高度才恢复;连补两帧,等列表行落定再还原。
  void nextTick(() => requestAnimationFrame(() => {
    const host = scrollHost()
    if (host) host.scrollTop = playerEntryScrollTop
    window.scrollTo(0, playerEntryScrollTop)
    requestAnimationFrame(() => {
      const again = scrollHost()
      if (again) again.scrollTop = playerEntryScrollTop
    })
  }))
}
/** 打开播放界面时把容器与文档一起归位,避免从列表中段点开时舞台停在半空。 */
function resetPlayerScroll(): void {
  const host = scrollHost()
  if (host) host.scrollTop = 0
  window.scrollTo({ top: 0 })
}

/**
 * 播放态压一条同 URL 的历史记录:浏览器「后退」先退出播放界面,而不是直接离开媒体库。
 * 主动关闭时把这条记录消费掉,避免下次后退多退一页。
 */
let playerHistoryPushed = false
function pushPlayerHistory(): void {
  if (playerHistoryPushed) return
  try {
    history.pushState({ ...(history.state || {}), mediaPlayer: true }, '')
    playerHistoryPushed = true
  } catch {
    /* 隐私模式 / 沙箱限制:退化为只能点按钮退出 */
  }
}
function onPlayerPopState(): void {
  if (!playerHistoryPushed) return
  playerHistoryPushed = false
  if (playingNow.value) closePlayers(false)
}

/** 图片加载失败:标记 path 并允许按新查询串重试,不整页白屏。 */
function onImgError(): void {
  const cur = imgList.value[imgIndex.value]
  if (cur) imgFailed.value = new Set([...imgFailed.value, cur.path])
}
function imgRetryLoad(): void {
  imgRetry.value++
  imgFailed.value = new Set()
}

function imgDownload(): void {
  const cur = imgList.value[imgIndex.value]
  if (!cur) return
  toast(`已开始下载:${cur.name}`, 'info')
  void tasks.downloadRaw(cur.path, cur.name, rawDownloadUrl(cur.path))
}
async function copyImgPath(): Promise<void> {
  const cur = imgList.value[imgIndex.value]
  if (!cur) return
  try {
    await navigator.clipboard.writeText(cur.path)
    toast('路径已复制', 'ok')
  } catch {
    toast('复制失败,请手动复制', 'err')
  }
}

/* ---------- 播放态隔离:三种类型各自持有列表与索引 ---------- */
/**
 * 完整退出所有播放/查看态。clearLists=true 时同时清空列表与索引,
 * 用于「切换类型」和深链切换;普通返回只关界面,保留当前类型的列表。
 */
function closePlayers(clearLists: boolean): void {
  const wasOpen = vidOpen.value || imgOpen.value || playInline.value
  stopImgSlide()
  // 关闭前强制保存视频进度:此时 vpath() 仍指向当前片源,清零 vidCur 之后就读不到了。
  if (vidOpen.value) videoExtras.dispose(vidCur.value, vidDur.value)
  playInline.value = false
  vidOpen.value = false
  imgOpen.value = false
  vidMenu.value = null
  vidCur.value = 0
  vidDur.value = 0
  vidSeek.value = 0
  vidPlaying.value = false
  vidLoading.value = false
  vidError.value = ''
  cancelVidNextHint()
  imgReset()
  imgInfo.value = null
  imgInfoBusy.value = false
  imgFailed.value = new Set()
  listChip.value = ''
  playerFilter.value = ''
  if (clearLists) {
    vidList.value = []
    vidIndex.value = 0
    imgList.value = []
    imgIndex.value = 0
    playStart.value = ''
  }
  if (wasOpen) {
    restorePlayerScroll()
    if (playerHistoryPushed) {
      playerHistoryPushed = false
      history.back()
    }
  }
}

/** 用指定类型自己的列表进入对应播放界面(不读其他类型的状态)。 */
function startTypePlayer(t: MediaType, list: PlayerRow[]): void {
  if (!list.length) return
  if (t === 'audio') {
    openMusicInline(list[0]?.path)
  } else if (t === 'image') {
    imgList.value = list
    imgIndex.value = 0
    imgOpen.value = true
  } else {
    vidList.value = list
    vidIndex.value = 0
    vidOpen.value = true
  }
}

/* ---------- 播放界面快捷键(输入框内不拦截) ---------- */
function onPlayKey(e: KeyboardEvent): void {
  const t = e.target as HTMLElement | null
  if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)) return
  if (vidOpen.value) {
    const v = vidEl.value
    if (e.key === ' ' || e.key === 'k') {
      e.preventDefault()
      vidToggle()
    } else if (e.key === 'ArrowLeft') {
      e.preventDefault()
      if (v) v.currentTime = Math.max(0, v.currentTime - 5)
    } else if (e.key === 'ArrowRight') {
      e.preventDefault()
      if (v) v.currentTime = Math.min(v.duration || 0, v.currentTime + 5)
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      vidVolume({ target: { value: String(Math.min(1, vidVol.value + 0.05)) } } as unknown as Event)
    } else if (e.key === 'ArrowDown') {
      e.preventDefault()
      vidVolume({ target: { value: String(Math.max(0, vidVol.value - 0.05)) } } as unknown as Event)
    } else if (e.key === 'm' || e.key === 'M') {
      vidToggleMute()
    } else if (e.key === 'n' || e.key === 'N') {
      // 队列导航:下一条 / 上一条 / 首尾。
      e.preventDefault()
      vidPlayNext()
    } else if (e.key === 'p' || e.key === 'P') {
      e.preventDefault()
      vidPrev()
    } else if (e.key === 'Home') {
      e.preventDefault()
      if (vidList.value.length) vidIndex.value = 0
    } else if (e.key === 'End') {
      e.preventDefault()
      if (vidList.value.length) vidIndex.value = vidList.value.length - 1
    } else if (e.key === 'b' || e.key === 'B' || e.key === 'c' || e.key === 'C') {
      // 字幕循环:关 → 第 1 条 → … → 关(无字幕时不提示)。
      videoExtras.cycleTrack()
    } else if (e.key === '[') {
      // 字幕提前 0.5 秒(与 [ ] 调音轨偏移的习惯一致)。
      e.preventDefault()
      videoExtras.adjustDelay(-0.5)
    } else if (e.key === ']') {
      e.preventDefault()
      videoExtras.adjustDelay(0.5)
    } else if (e.key === 'f' || e.key === 'F') {
      void vidFull()
    } else if (e.key === 'Escape') {
      backToLibrary()
    }
    return
  }
  if (imgOpen.value) {
    if (e.key === 'ArrowLeft') {
      e.preventDefault()
      imgStep(-1)
    } else if (e.key === 'ArrowRight') {
      e.preventDefault()
      imgStep(1)
    } else if (e.key === 'n' || e.key === 'N') {
      e.preventDefault()
      imgStep(1)
    } else if (e.key === 'p' || e.key === 'P') {
      e.preventDefault()
      imgStep(-1)
    } else if (e.key === 'Home') {
      e.preventDefault()
      if (imgList.value.length) imgIndex.value = 0
    } else if (e.key === 'End') {
      e.preventDefault()
      if (imgList.value.length) imgIndex.value = imgList.value.length - 1
    } else if (e.key === '+' || e.key === '=') {
      e.preventDefault()
      imgZoomBy(0.2)
    } else if (e.key === '-') {
      e.preventDefault()
      imgZoomBy(-0.2)
    } else if (e.key === '0') {
      imgReset()
    } else if (e.key === 'r' || e.key === 'R') {
      imgRotateBy(90)
    } else if (e.key === 'Escape') {
      backToLibrary()
    }
  }
}

watch(vidOpen, (open) => {
  if (open) {
    rememberPlayerScroll()
    pushPlayerHistory()
    playerFilter.value = ''
    // 首次打开时 vidIndex 仍是 0、watch(vidIndex) 不会触发,这里加载首片源的字幕/进度。
    videoExtras.onSourceChange()
    void nextTick(() => {
      applyVidPrefs()
      focusStage(vidStage.value)
      // 浏览区随播放界面整体卸载,容器高度骤减;不显式归位的话会被钳到新高度、页面猛地一跳。
      resetPlayerScroll()
    })
  } else {
    vidMenu.value = null
  }
})
watch(vidIndex, () => {
  vidCur.value = 0
  vidDur.value = 0
  vidSeek.value = 0
  vidPlaying.value = false
  vidLoading.value = true
  vidError.value = ''
  cancelVidNextHint()
  // 换源:清字幕、加载新字幕与进度;恢复位置在 <video> 的 loadedmetadata 事件里应用。
  videoExtras.onSourceChange()
  void nextTick(() => {
    applyVidPrefs()
    void vidEl.value?.play().catch(() => {})
    void scrollActiveRow()
  })
})
watch(imgOpen, (open) => {
  if (open) {
    rememberPlayerScroll()
    pushPlayerHistory()
    playerFilter.value = ''
    imgReset()
    imgFailed.value = new Set()
    imageStage.markLoading()
    imageStage.preloadNeighbors(imgIndex.value)
    void loadImgInfo()
    void nextTick(() => {
      focusStage(imgStage.value)
      imageStage.bindTouch()
      scrollActiveThumb()
      // 与视频同理:浏览区卸载后容器高度骤减,显式归位避免滚动位置被钳制跳动。
      resetPlayerScroll()
    })
  } else {
    stopImgSlide()
    imageStage.unbindTouch()
  }
})
watch(imgIndex, () => {
  // 切换/打开图片时复位缩放旋转,否则上一张大图的放大状态会让新图「尺寸变大」。
  imgReset()
  imgFailed.value = new Set()
  imageStage.markLoading()
  imageStage.preloadNeighbors(imgIndex.value)
  if (imgOpen.value) void loadImgInfo()
  void nextTick(scrollActiveThumb)
})
/** 打开播放/查看界面后把键盘焦点落到舞台,空格/方向键立即可用。 */
function focusStage(el: HTMLElement | null): void {
  el?.focus({ preventScroll: true })
}
/** 播放列表点击:找不到就忽略,不把索引写成 -1(会串到别的列表项)。 */
function pickVidRow(path: string): void {
  const i = vidList.value.findIndex((x) => x.path === path)
  if (i >= 0) vidIndex.value = i
}
function pickImgRow(path: string): void {
  const i = imgList.value.findIndex((x) => x.path === path)
  if (i >= 0) imgIndex.value = i
}
function openIn(list: PlayerRow[], i: number) {
  if (i < 0) return
  // 点卡片打开另一条内容时,先关掉其它两类的播放态,但不能拿它们的列表充数。
  closePlayers(false)
  imgReset()
  if (type.value === 'image') {
    imgList.value = list
    imgIndex.value = i
    imgOpen.value = true
  } else if (type.value === 'audio') {
    // 音乐在当前页展开播放界面(不跳转)。
    openMusicInline(list[i]?.path)
  } else {
    vidList.value = list
    vidIndex.value = i
    vidOpen.value = true
  }
}

/**
 * 选择类型:任何情况下都先完整关闭并清空三类播放态,再切 type。
 * 若原本正在播放(或点播放时数据尚未到位),在「新类型自己的」列表加载完成后
 * 自动进入对应播放界面;绝不再复用上一类型的 visibleHits。
 */
function pickType(t: MediaType) {
  if (t === type.value) {
    // 再点当前类型 = 退出播放回到浏览态。
    if (playingNow.value || autoPlayType.value) closePlayers(true)
    autoPlayType.value = null
    return
  }
  const keepPlaying = playingNow.value || autoPlayType.value !== null
  closePlayers(true)
  autoPlayType.value = keepPlaying ? t : null
  type.value = t
}
function pickView(v: ViewMode) {
  if (playingNow.value) restorePlayerScroll()
  playInline.value = false
  vidOpen.value = false
  imgOpen.value = false
  view.value = v
}

/** 当前类型是否正处于页内播放/查看界面(「播放」按钮的选中态)。 */
const playingNow = computed(
  () => (type.value === 'audio' && playInline.value) || (type.value === 'image' && imgOpen.value) || (type.value === 'video' && vidOpen.value),
)

/** 播放器右侧列表:当前激活列表(视频 / 图片)。 */
const activePlayerList = computed<PlayerRow[]>(() =>
  type.value === 'image' ? imgList.value : type.value === 'video' ? vidList.value : [],
)
const currentVid = computed(() => vidList.value[vidIndex.value] ?? null)
const currentImg = computed(() => imgList.value[imgIndex.value] ?? null)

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
/** 原图地址:重试时追加查询参数绕开浏览器缓存;失败态由 imgFailed 接管。 */
const imgSrc = computed(() => {
  const cur = currentImg.value
  if (!cur) return ''
  const base = rawUrl(cur.path)
  return imgRetry.value ? `${base}&retry=${imgRetry.value}` : base
})
const imgHasFailed = computed(() => !!currentImg.value && imgFailed.value.has(currentImg.value.path))
/** 列表筛选 chip(「全部」+ 各条目父目录名)。 */
const listChip = ref('')
/** 选集升/降序:只影响列表展示,不改 vidIndex/imgIndex 指向的原始列表。 */
const listOrder = ref<'asc' | 'desc'>('asc')
function toggleListOrder(): void {
  listOrder.value = listOrder.value === 'asc' ? 'desc' : 'asc'
}
/** 图片适应模式:contain=完整显示(默认),width=放大到占满舞台宽度。 */
const imgFit = ref<'contain' | 'width'>('contain')
function toggleImgFit(): void {
  imgFit.value = imgFit.value === 'contain' ? 'width' : 'contain'
}

/** 图片查看增强:滚轮/双指缩放(指针锚点)、拖拽平移、双击放大、相邻预取、加载淡入。 */
const imageStage = useImageStage({
  stageEl: imgStage,
  scale: imgZoom,
  rotation: imgRotate,
  enabled: () => imgOpen.value,
  canPrev: () => imgIndex.value > 0,
  canNext: () => imgIndex.value < imgList.value.length - 1,
  onStep: (d) => imgStep(d),
  onManual: () => stopImgSlide(),
  srcAt: (i) => {
    const row = imgList.value[i]
    return row ? rawUrl(row.path) : ''
  },
})
// 模板需要自动解包的引用。
const { loaded: imgLoaded, transformStyle: imgTransformStyle } = imageStage
/** 当前播放项自动滚进视野,长播放列表不用手动找。
 *  只滚侧栏自身:侧栏不滚动(内容不满一屏)时绝不劫持页面滚动——
 *  scrollIntoView 会连带滚动所有可滚动祖先(含 window),切换卡片时整页被拽走(用户报「跳到」)。 */
function scrollActiveRow(): void {
  if (!vidOpen.value && !imgOpen.value) return
  const host = document.querySelector<HTMLElement>('.med__side')
  const active = host?.querySelector<HTMLElement>('.med__listrow.on')
  if (!host || !active) return
  if (host.scrollHeight <= host.clientHeight + 2) return
  const delta =
    active.getBoundingClientRect().top - host.getBoundingClientRect().top + host.scrollTop - host.scrollTop
  const target = Math.min(Math.max(host.scrollTop + delta, 0), host.scrollHeight - host.clientHeight)
  if (Math.abs(target - host.scrollTop) > 4) host.scrollTo({ top: target, behavior: 'smooth' })
}
watch([vidIndex, imgIndex, listChip, playerFilter], () => {
  void nextTick(scrollActiveRow)
})
const chipOptions = computed<{ value: string; label: string }[]>(() => {
  const folders = Array.from(
    new Set(activePlayerList.value.map((x) => x.path.split('/').slice(0, -1).join('/')).filter(Boolean)),
  )
  return [{ value: '', label: '全部' }, ...folders.map((f) => ({ value: f, label: f.split('/').pop() ?? f }))]
})
const filteredPlayerList = computed(() => {
  let rows = activePlayerList.value
  if (listChip.value) rows = rows.filter((x) => x.path.split('/').slice(0, -1).join('/') === listChip.value)
  const kw = playerFilter.value.trim().toLowerCase()
  if (kw) rows = rows.filter((x) => x.name.toLowerCase().includes(kw))
  // 按名称自然序(选集 01/02/10 不跳序),方向由列表头的正序/反序按钮控制。
  const ordered = [...rows].sort((a, b) =>
    a.name.localeCompare(b.name, 'zh-CN', { numeric: true, sensitivity: 'base' }),
  )
  return listOrder.value === 'desc' ? ordered.reverse() : ordered
})
/** 新建播单(合集):把当前列表条目一并加入。 */
const plNewOpen = ref(false)
const plNewName = ref('')
async function createPlayerList() {
  const name = plNewName.value.trim()
  if (!name) return
  try {
    const c = await collectionCreate(name)
    const rows = filteredPlayerList.value
    if (rows.length) await collectionAddEntries(c.id, rows.map((r) => r.path))
    plNewOpen.value = false
    toast(`已创建播单「${name}」并加入 ${rows.length} 项`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建播单失败', 'err')
  }
}

/**
 * 「播放」不是与类型互斥的第四个选项,而是**当前类型的播放动作**:
 * 视频 → 播放器页面;图片 → 图片查看器;音乐 → 当前页的音乐播放界面。
 */
function playCurrent() {
  // 数据还在加载时先记下意图,等 load() 完成后用新类型的 hits 启动,
  // 避免切类型后点到「播放」时误用上一类型的残留数据。
  if (loading.value && !hits.value.length) {
    autoPlayType.value = type.value
    toast('正在加载媒体…', 'info')
    return
  }
  const list = hits.value.map((h) => ({ path: h.path, name: h.name, size: h.size, modTime: h.modTime }))
  if (!list.length) {
    autoPlayType.value = null
    toast('这里还没有可以播放的内容', 'err')
    return
  }
  startTypePlayer(type.value, list)
}

/** 在当前页展开播放界面;path 指定时从这首开始播。 */
function openMusicInline(path?: string) {
  // 音频与视频/图片查看互斥,状态不共用。
  if (!playInline.value && !vidOpen.value && !imgOpen.value) {
    rememberPlayerScroll()
    pushPlayerHistory()
  }
  vidOpen.value = false
  imgOpen.value = false
  stopImgSlide()
  playStart.value = path || ''
  playInline.value = true
  // 内联播放器同样替换浏览区,显式归位避免滚动位置被钳制跳动。
  void nextTick(resetPlayerScroll)
}
function openItem(h: IndexHit) {
  const all = hits.value
  openIn(
    all.map((x) => ({ path: x.path, name: x.name, size: x.size, modTime: x.modTime })),
    all.findIndex((x) => x.path === h.path),
  )
}
/** 分组视图:选集范围收敛到当前文件夹。 */
/** 音频:把分组拼成播放列表交给全局播放器。 */
function playGroup(g: MediaGroup) {
  const list = g.items.map((it) => ({ path: it.h.path, name: it.h.name }))
  if (list.length) openMusicInline(list[0]?.path)
}

/** 音频:当前筛选结果全量播放。 */
function playAllAudio() {
  const list = hits.value.map((h) => ({ path: h.path, name: h.name }))
  if (list.length) openMusicInline(list[0]?.path)
}

function openGroup(g: MediaGroup, path: string) {
  openIn(
    g.items.map((x) => ({ path: x.h.path, name: x.h.name, size: x.h.size, modTime: x.h.modTime })),
    g.items.findIndex((x) => x.h.path === path),
  )
}

/** 卡片 hover:打开所在文件夹(跳转浏览页并定位父目录)。 */
function openFolder(h: { libId?: string; path: string }) {
  const idx = h.path.lastIndexOf('/')
  const parent = idx > 0 ? h.path.slice(0, idx) : `/${h.path.split('/')[1] ?? ''}`
  const libId = h.libId || h.path.split('/')[1] || ''
  router.push({ path: '/browse', query: { lib: libId, path: parent } })
}


const libName = (id: string) => app.libs.find((l) => l.id === id)?.name ?? id

function download(h: { name: string; path: string }) {
  toast(`已开始下载:${h.name}`, 'info')
  void tasks.downloadRaw(h.path, h.name, rawDownloadUrl(h.path))
}

/** 父目录聚合:组头可折叠,收起时行末「+N 展开」磁贴。 */
interface MediaGroup { key: string; name: string; items: { h: IndexHit; i: number }[] }
const groups = computed<MediaGroup[]>(() => {
  const map = new Map<string, { h: IndexHit; i: number }[]>()
  visibleHits.value.forEach((h, i) => {
    const idx = h.path.lastIndexOf('/')
    const parent = idx > 0 ? h.path.slice(0, idx) : `/${h.libId}`
    const arr = map.get(parent) ?? []
    arr.push({ h, i })
    map.set(parent, arr)
  })
  return Array.from(map.entries()).map(([key, items]) => ({
    key,
    name: key.slice(key.lastIndexOf('/') + 1) || libName(items[0].h.libId),
    items,
  }))
})
/** 原型里分组默认只铺一行、右侧给「展开全部」;这里首次出现某个分组时自动收起。 */
const seenGroups = new Set<string>()
watch(
  groups,
  (gs) => {
    for (const g of gs) {
      if (!seenGroups.has(g.key) && groupCollapsible(g)) {
        seenGroups.add(g.key)
        collapsed.value.add(g.key)
      }
    }
    // 分组(或数据)变了之后重新量一次列数:收起态下页面里没有 .media__grid,
    // 只能靠一行卡片实测;量晚了就会沿用默认 5,宽屏上只铺半行。
    void nextTick(measureGridCols)
  },
  { immediate: true },
)

function toggleGroup(key: string) {
  // 用新 Set 赋值触发更新,避免原地修改 Set 在某些浏览器 / 版本下不刷新视图。
  const next = new Set(collapsed.value)
  const folded = new Set(userCollapsed.value)
  if (next.has(key)) {
    next.delete(key)
    folded.delete(key)
  } else {
    next.add(key)
    folded.add(key)
  }
  collapsed.value = next
  userCollapsed.value = folded
  // 展开后网格出现、收起后网格消失,两种形态都要重新量一次列数。
  void nextTick(measureGridCols)
}

// ---- 时间轴 / 相册 ----
const timeline = computed(() => buildTimeline(visibleHits.value))
const albums = computed<MediaAlbum[]>(() => stats.value?.albums ?? [])
function openAlbum(a: MediaAlbum) {
  albumPrefix.value = a.path
  albumName.value = a.name
  year.value = ''
  month.value = ''
  view.value = 'timeline'
}
function exitAlbum() {
  albumPrefix.value = ''
  albumName.value = ''
}

const libOptions = computed(() => [
  { value: '', label: '全部存储库' },
  ...app.enabledLibs.map((l) => ({ value: l.id, label: l.name })),
])
const sortOptions = [
  { value: 'taken', label: '最新' },
  { value: 'name', label: '名称' },
  { value: 'size', label: '大小' },
]
const yearOptions = computed(() => [
  { value: '', label: '全部年份' },
  ...(stats.value?.years ?? []).map((y) => ({ value: y.year, label: `${y.year} (${y.count})` })),
])
const monthOptions = computed(() => {
  const all = [{ value: '', label: '全部月份' }]
  if (!year.value) return all
  const months = (stats.value?.months ?? []).filter((m) => m.year === year.value)
  return all.concat(months.map((m) => ({ value: String(m.month), label: `${m.month}月 (${m.count})` })))
})
const sizeOptions = [
  { value: 0, label: '全部大小' },
  { value: 2, label: '大于 2MB' },
  { value: 10, label: '大于 10MB' },
  { value: 50, label: '大于 50MB' },
]
</script>

<template>
  <div class="media">
    <div class="med__head">
      <div class="med__hd-main">
        <div class="med__crumb">
          <b>媒体</b>
          <LnIcon name="chevron-right" :size="12" />
          <b>媒体库</b>
        </div>
        <h1 class="med__h1">媒体库</h1>
        <p class="med__sub">
          视频 {{ counts.video }} · 图片 {{ counts.image }} · 音乐 {{ counts.audio }} · MediaHide 的内容不出现在媒体库，但仍可搜索
        </p>
      </div>
      <div class="med__acts">
        <LnBtn variant="ghost" size="sm" icon="shield" @click="visibilityRules">可见性规则</LnBtn>
      </div>
    </div>

    <div class="med__bar">
      <span class="med__axis">类型</span>
      <div class="med__seg">
        <button
          v-for="t in TYPES"
          :key="t.key"
          type="button"
          :class="{ on: type === t.key }"
          @click="pickType(t.key)"
        >
          {{ t.key === 'audio' ? '音乐' : t.label }}
        </button>
        <span class="med__seg-split" aria-hidden="true" />
        <button
          class="med__seg-go"
          type="button"
          :class="{ on: playingNow }"
          data-testid="media-play-page"
          :title="type === 'audio' ? '在当前页打开音乐播放界面' : type === 'image' ? '打开图片查看器' : '打开播放器'"
          @click="playCurrent"
        >
          <LnIcon name="play" :size="12" />
          播放
        </button>
      </div>
      <template v-if="!playingNow">
        <span class="med__axis">视图</span>
        <div class="med__seg">
          <button
            v-for="v in visibleViews"
            :key="v.key"
            type="button"
            :class="{ on: view === v.key }"
            @click="pickView(v.key)"
          >
            {{ v.key === 'grid' ? '全部' : v.label }}
          </button>
        </div>
      </template>
      <div v-if="!playingNow" class="med__tools">
        <LnSelect v-model="lib" class="media__select" :options="libOptions" title="按存储库筛选" />
        <LnSelect v-if="type === 'image' && view === 'albums'" v-model="year" class="media__select" :options="yearOptions" title="按年份筛选" />
        <LnSelect
          v-if="type === 'image' && view === 'albums' && year"
          v-model="month"
          class="media__select"
          :options="monthOptions"
          title="按月份筛选"
        />
        <LnSelect v-if="view !== 'albums'" v-model="minSizeMB" class="media__select" :options="sizeOptions" title="按大小筛选" />
        <LnSelect v-if="view !== 'albums'" v-model="sort" class="media__select" :options="sortOptions" title="排序" />
        <LnBtn
          v-if="type === 'audio' && !playingNow"
          variant="primary"
          size="sm"
          icon="play"
          :disabled="!hits.length"
          @click="playAllAudio"
        >
          播放全部 · {{ hits.length }} 首
        </LnBtn>
        <LnBtn v-if="type === 'image'" variant="tonal" size="sm" icon="copy" @click="openDuplicates">重复照片</LnBtn>
      </div>
    </div>

    <div v-if="playInline" class="med__player" data-testid="media-player-inline">
      <div class="med__player-bar">
        <button class="media__back" type="button" @click="backToLibrary">
          <LnIcon name="chevron-left" :size="15" /> 返回媒体库
        </button>
        <span class="med__player-hint">音乐播放界面 · {{ lib ? lib : '全部存储库' }}</span>
      </div>
      <MusicView embedded :init-lib="lib" :init-path="playStart" />
    </div>

    <!-- 页内视频播放器:顶部返回条 + 左观看卡 + 右播放列表卡(与音乐播放器同构) -->
    <div v-if="vidOpen" class="med__play" data-testid="media-player-inline-video">
      <div class="med__player-bar">
        <button class="media__back" type="button" @click="backToLibrary">
          <LnIcon name="chevron-left" :size="15" /> 返回媒体库
        </button>
        <span class="med__player-hint">视频播放 · {{ lib ? libName(lib) : '全部存储库' }}</span>
        <span class="med__player-count">{{ vidIndex + 1 }} / {{ vidList.length }}</span>
        <span class="med__barspacer" />
        <button v-if="currentVid" class="med__barop" type="button" title="下载" @click="download(currentVid)">
          <LnIcon name="download" :size="15" /><span>下载</span>
        </button>
        <button v-if="currentVid" class="med__barop" type="button" title="打开所在文件夹" @click="openFolder(currentVid)">
          <LnIcon name="folder" :size="15" /><span>所在文件夹</span>
        </button>
      </div>

      <div class="med__hero">
        <div ref="vidHost" class="med__player-card" @click="vidMenu = null">
          <div class="med__glow" aria-hidden="true"></div>
          <div ref="vidStage" class="med__stage med__stage--video" tabindex="0" aria-label="视频播放区,空格播放/暂停,方向键快进快退" data-testid="media-video-stage">
            <video
              v-if="currentVid"
              ref="vidEl"
              :src="streamUrl('/api/stream?vpath=' + encodeURIComponent(currentVid.path) + '&retry=' + vidRetryTick)"
              autoplay
              playsinline
              @timeupdate="onVidTime"
              @loadedmetadata="onVidTime(); videoExtras.onLoadedMetadata()"
              @canplay="onVidReady"
              @playing="onVidReady"
              @waiting="onVidWaiting"
              @error="onVidError"
              @ended="onVidEnded"
              @play="onVidTime"
              @pause="onVidTime"
              @click="vidToggle"
              @dblclick="vidFull"
              data-testid="media-inline-video"
            >
              <track
                v-for="(t, i) in vidTracks"
                :key="t.url"
                kind="subtitles"
                :label="t.label"
                :srclang="t.lang || 'zh'"
                :src="t.url"
                :default="i === vidActiveTrack"
              >
            </video>
            <div v-else class="med__stage-empty">没有可播放的视频</div>
            <div v-if="vidLoading && !vidError && currentVid" class="med__stagebusy" data-testid="media-video-loading">
              <LnSpinner />
            </div>
            <div v-if="vidError" class="med__stageerror" data-testid="media-video-error">
              <span>{{ vidError }}</span>
              <LnBtn variant="tonal" size="sm" @click="vidRetry">重新加载</LnBtn>
            </div>
            <!-- 悬停简易控制条:不用离开画面即可快退/播放/快进/全屏。 -->
            <div v-if="currentVid" class="med__hoverctl" data-testid="media-hover-controls">
              <button type="button" title="后退 10 秒" @click.stop="vidSkip(-10)"><LnIcon name="prev" :size="14" />10s</button>
              <button type="button" :title="vidPlaying ? '暂停' : '播放'" @click.stop="vidToggle">
                <LnIcon :name="vidPlaying ? 'pause' : 'play'" :size="15" />
              </button>
              <button type="button" title="前进 10 秒" @click.stop="vidSkip(10)">10s<LnIcon name="next" :size="14" /></button>
              <button type="button" title="全屏 (F)" @click.stop="vidFull"><LnIcon name="maximize" :size="14" /></button>
            </div>
          </div>

          <div class="med__track">
            <span class="med__eyebrow">正在播放 · NOW PLAYING</span>
            <span class="med__name" :title="currentVid?.name">{{ currentVid?.name ?? '未选择视频' }}</span>
            <span class="med__meta">{{ currentVid ? `${fmtSize(currentVid.size)} · ${currentVid.path.split('/').slice(0, -1).pop()} · ${fmtTime(currentVid.modTime)}` : '' }}</span>
            <div class="med__tags">
              <span class="med__tag">{{ extOf(currentVid?.name).toUpperCase() }}</span>
              <span v-if="vidDur" class="med__tag">{{ fmtClock(vidDur) }}</span>
              <span class="med__tag">{{ vidRate }}×</span>
              <span v-if="vidLoop" class="med__tag">循环</span>
              <span v-if="vidPipOn" class="med__tag">画中画</span>
              <span v-if="vidFullOn" class="med__tag">全屏</span>
            </div>
          </div>

          <div class="med__progress">
            <span class="med__time">{{ fmtClock(vidCur) }}</span>
            <div class="med__seek-wrap">
              <input
                class="med__seek"
                type="range"
                min="0"
                :max="vidDur || 0"
                step="0.1"
                :value="vidSeek"
                data-testid="media-seek"
                aria-label="播放进度,左右方向键快退快进"
                :aria-valuetext="`${fmtClock(vidCur)} / ${fmtClock(vidDur)}`"
                @input="vidSeekInput"
                @keydown="vidSeekKey"
                @mousemove="vidOnSeekHover($event, vidDur)"
                @mouseleave="vidClearSeekPreview"
              />
              <!-- 悬停预览:默认只显示时间文字;截图成功才叠加画面,失败静默降级。 -->
              <div
                v-if="vidSeekHover"
                class="med__preview"
                :style="{ left: vidPreviewLeft }"
                data-testid="media-seek-preview"
              >
                <img v-if="vidPreviewImg" class="med__preview-img" :src="vidPreviewImg" alt="">
                <span class="med__preview-time">{{ fmtClock(vidPreviewTime) }}</span>
              </div>
            </div>
            <span class="med__time">{{ fmtClock(vidDur) }}</span>
          </div>

          <div v-if="vidNextHint" class="med__nexthint" data-testid="media-next-hint">
            <span>本集已结束,即将播放下一集</span>
            <LnBtn variant="primary" size="sm" @click="vidPlayNext">立即播放</LnBtn>
            <LnBtn variant="ghost" size="sm" @click="cancelVidNextHint">取消</LnBtn>
          </div>

          <!-- 单行控制条:进度条在上,循环/上一个/播放/下一个/倍速/音量/画中画/全屏同排;
               窄屏允许 flex-wrap,宽屏必须一行。原两行分开的 .med__controls / .med__volume 已合并。 -->
          <div class="med__controls" data-testid="media-video-controls">
            <button class="med__ctl" :class="{ on: vidLoop }" type="button" title="循环播放" @click="vidCycleLoop">
              <LnIcon name="repeat" :size="18" />
            </button>
            <button class="med__ctl" type="button" data-testid="media-vid-prev" :disabled="vidIndex === 0" title="上一个 (P)" @click="vidPrev">
              <LnIcon name="prev" :size="20" />
            </button>
            <button class="med__ctl med__ctl--main" type="button" :title="vidPlaying ? '暂停 (空格)' : '播放 (空格)'" @click="vidToggle">
              <LnIcon :name="vidPlaying ? 'pause' : 'play'" :size="26" />
            </button>
            <button class="med__ctl" type="button" data-testid="media-vid-next" :disabled="vidIndex >= vidList.length - 1" title="下一个 (N)" @click="vidPlayNext">
              <LnIcon name="next" :size="20" />
            </button>
            <div class="med__rate">
              <button class="med__ctl med__ctl--text" type="button" title="倍速" @click.stop="vidMenu = vidMenu ? null : 'rate'">{{ vidRate }}×</button>
              <div v-if="vidMenu === 'rate'" class="med__rate-menu" @click.stop>
                <button v-for="r in RATES" :key="r" type="button" :class="{ on: r === vidRate }" @click="vidSetRate(r)">{{ r }}×</button>
              </div>
            </div>
            <div class="med__rate" data-testid="media-vid-sub">
              <button
              class="med__ctl"
              :class="{ on: vidActiveTrack >= 0 }"
              type="button"
              :disabled="!vidTracks.length"
              title="字幕 (B)"
              @click.stop="vidMenu = vidMenu ? null : 'sub'"
            >
              <LnIcon name="cc" :size="17" />
            </button>
              <div v-if="vidMenu === 'sub'" class="med__rate-menu med__sub-menu" @click.stop>
                <button type="button" :class="{ on: vidActiveTrack < 0 }" @click="vidPickTrack(-1); vidMenu = null">关闭字幕</button>
                <button
                  v-for="(tr, i) in vidTracks"
                  :key="tr.url"
                  type="button"
                  :class="{ on: vidActiveTrack === i }"
                  @click="vidPickTrack(i); vidMenu = null"
                >{{ tr.label || `轨道 ${i + 1}` }}</button>
                <div class="med__sub-delay">
                  <span class="med__sub-delay-label">时间偏移 <b>{{ vidDelayLabel }}</b></span>
                  <div class="med__sub-delay-btns">
                    <button type="button" data-testid="media-vid-sub-delay-minus" title="字幕提前 0.5 秒 ([)" @click="vidAdjustDelay(-0.5)">−0.5s</button>
                    <button type="button" data-testid="media-vid-sub-delay-reset" title="复位字幕偏移" @click="vidResetDelay">复位</button>
                    <button type="button" data-testid="media-vid-sub-delay-plus" title="字幕延后 0.5 秒 (])" @click="vidAdjustDelay(0.5)">+0.5s</button>
                  </div>
                </div>
              </div>
            </div>
            <span class="med__ctl-sep" aria-hidden="true"></span>
            <button
              class="med__ctl"
              type="button"
              :title="vidMuted ? '取消静音 (M)' : '静音 (M)'"
              data-testid="media-vid-mute"
              @click="vidToggleMute"
            >
              <LnIcon :name="vidMuted || vidVol === 0 ? 'volume-off' : 'volume'" :size="18" />
            </button>
            <input
              class="med__vol med__ctl-range"
              type="range"
              min="0"
              max="1"
              step="0.05"
              :value="vidMuted ? 0 : vidVol"
              aria-label="音量"
              @input="vidVolume"
            />
            <span class="med__vol-pct">{{ Math.round((vidMuted ? 0 : vidVol) * 100) }}%</span>
            <button
              class="med__ctl"
              :class="{ on: vidPipOn }"
              type="button"
              :title="vidPipOn ? '退出画中画' : '画中画'"
              data-testid="media-vid-pip"
              @click="vidPip"
            >
              <LnIcon name="pip" :size="17" />
            </button>
            <button
              class="med__ctl"
              :class="{ on: vidFullOn }"
              type="button"
              :title="vidFullOn ? '退出全屏 (F)' : '全屏 (F)'"
              data-testid="media-vid-full"
              @click="vidFull"
            >
              <LnIcon :name="vidFullOn ? 'fit' : 'maximize'" :size="17" />
            </button>
          </div>
        </div>

        <aside class="med__side">
          <div class="med__side-head">
            <span class="med__side-title">播放列表 <small>{{ filteredPlayerList.length }} 项</small></span>
            <span class="med__side-headops">
              <button
                type="button"
                class="med__orderbtn"
                data-testid="media-list-order"
                :title="listOrder === 'asc' ? '当前正序,点击切反序' : '当前反序,点击切正序'"
                :aria-label="listOrder === 'asc' ? '选集反序' : '选集正序'"
                @click="toggleListOrder"
              >
                <LnIcon :name="listOrder === 'asc' ? 'sort-asc' : 'sort-desc'" :size="14" />
                {{ listOrder === 'asc' ? '正序' : '反序' }}
              </button>
              <button type="button" class="med__listnew" @click="plNewOpen = true">
                <LnIcon name="plus" :size="13" /> 新建播单
              </button>
            </span>
          </div>
          <LnInput v-model="playerFilter" class="med__side-search" placeholder="搜索名称…" />
          <div class="med__chips">
            <button
              v-for="c in chipOptions"
              :key="c.value"
              type="button"
              class="med__chip"
              :class="{ on: listChip === c.value }"
              @click="listChip = c.value"
            >
              {{ c.label }}
            </button>
          </div>
          <div class="med__listrows" data-testid="media-playlist">
            <button
              v-for="(row, i) in filteredPlayerList"
              :key="row.path"
              type="button"
              class="med__listrow"
              :class="{ on: row.path === currentVid?.path }"
              :aria-current="row.path === currentVid?.path ? 'true' : undefined"
              @click="pickVidRow(row.path)"
            >
              <span class="med__listrow-idx">{{ i + 1 }}</span>
              <span class="med__listrow-main" :title="row.path">
                <span class="med__listrow-name">{{ row.name }}</span>
                <span class="med__listrow-folder">{{ row.path.split('/').slice(0, -1).pop() }}</span>
              </span>
              <span class="med__listrow-size">{{ fmtSize(row.size) }}</span>
            </button>
            <p v-if="!filteredPlayerList.length" class="med__listempty">这个筛选下没有内容。</p>
          </div>
        </aside>
      </div>
    </div>

    <!-- 页内图片查看器:顶部返回条 + 左查看卡 + 右信息/同批列表卡 -->
    <div v-if="imgOpen" class="med__play" data-testid="media-viewer-inline">
      <div class="med__player-bar">
        <button class="media__back" type="button" @click="backToLibrary">
          <LnIcon name="chevron-left" :size="15" /> 返回媒体库
        </button>
        <span class="med__player-hint">图片查看 · {{ lib ? libName(lib) : '全部存储库' }}</span>
        <span class="med__player-count">{{ imgIndex + 1 }} / {{ imgList.length }}</span>
        <span class="med__barspacer" />
        <button v-if="currentImg" class="med__barop" type="button" title="下载" @click="imgDownload">
          <LnIcon name="download" :size="15" /><span>下载</span>
        </button>
        <button v-if="currentImg" class="med__barop" type="button" title="新窗口打开原图" @click="imgFull">
          <LnIcon name="maximize" :size="15" /><span>原图</span>
        </button>
      </div>

      <div class="med__hero med__hero--img">
        <div class="med__player-card med__player-card--img">
          <div class="med__glow" aria-hidden="true"></div>
          <div class="med__imgtools">
            <button type="button" title="缩小 (-)" @click="imgZoomBy(-0.2)"><LnIcon name="minus" :size="16" /></button>
            <span class="med__zoom">{{ Math.round(imgZoom * 100) }}%</span>
            <button type="button" title="放大 (+)" @click="imgZoomBy(0.2)"><LnIcon name="plus" :size="16" /></button>
            <span class="med__toolsep" />
            <button type="button" title="左转" @click="imgRotateBy(-90)"><LnIcon name="rotate" :size="16" class="med__flip" /></button>
            <button type="button" title="右转 (R)" @click="imgRotateBy(90)"><LnIcon name="rotate" :size="16" /></button>
            <button type="button" title="适应窗口 (0)" @click="imgReset"><LnIcon name="fit" :size="16" /></button>
            <button
              type="button"
              data-testid="media-img-fit"
              :class="{ on: imgFit === 'width' }"
              :title="imgFit === 'contain' ? '适应宽度(长图完整查看)' : '恢复适应窗口'"
              :aria-label="imgFit === 'contain' ? '适应宽度' : '适应窗口'"
              @click="toggleImgFit"
            >
              <LnIcon name="maximize" :size="16" />
            </button>
            <button type="button" :class="{ on: imgSlide }" :title="imgSlide ? '停止幻灯片' : '幻灯片播放'" @click="imgToggleSlide">
              <LnIcon :name="imgSlide ? 'pause' : 'play'" :size="16" />
            </button>
          </div>

          <div
            ref="imgStage"
            class="med__stage med__stage--img"
            :class="{ 'med__stage--imgwide': imgFit === 'width' }"
            tabindex="0"
            aria-label="图片查看区,方向键切换,滚轮缩放,拖拽平移,加号减号缩放,R 旋转"
            data-testid="media-image-stage"
            @wheel="imageStage.onWheel"
            @mousedown="imageStage.onDownGuarded"
            @dblclick="imageStage.onDblClickGuarded"
          >
            <template v-if="currentImg && !imgHasFailed">
              <img
                :src="imgSrc"
                alt=""
                :class="{ 'med__img--loaded': imgLoaded }"
                :style="{ transform: imgTransformStyle }"
                data-testid="media-inline-image"
                @load="imageStage.onLoad"
                @error="onImgError"
              >
            </template>
            <div v-else-if="imgHasFailed" class="med__stage-empty" data-testid="media-inline-image-error">
              <span>图片加载失败,可能是原图过大或暂时不可用</span>
              <LnBtn variant="tonal" size="sm" @click="imgRetryLoad">重试</LnBtn>
            </div>
            <div v-else class="med__stage-empty">没有可查看的图片</div>
          </div>

          <div v-if="imgList.length" ref="thumbStrip" class="med__thumbstrip">
            <button
              v-for="(row, i) in imgList"
              :key="row.path"
              type="button"
              class="med__thumbstrip-item"
              :class="{ on: i === imgIndex }"
              :title="row.name"
              @click="imgIndex = i"
            >
              <img :src="thumbUrl(row.path, 120)" loading="lazy" decoding="async" alt="" />
            </button>
          </div>

          <div class="med__track">
            <span class="med__name" :title="currentImg?.name">{{ currentImg?.name ?? '未选择图片' }}</span>
            <span class="med__meta">{{ currentImg ? `${fmtSize(currentImg.size)} · ${currentImg.path.split('/').slice(0, -1).pop()} · ${fmtTime(currentImg.modTime)}` : '' }}</span>
            <div class="med__tags">
              <span class="med__tag">{{ extOf(currentImg?.name).toUpperCase() }}</span>
              <span v-if="imgInfo?.width && imgInfo?.height" class="med__tag">{{ imgInfo.width }} × {{ imgInfo.height }}</span>
              <span v-if="imgSlide" class="med__tag">幻灯片 3s</span>
            </div>
          </div>

          <div class="med__controls">
            <button type="button" class="med__ctl" data-testid="media-img-prev" :disabled="imgIndex === 0" title="上一张 (← / P)" @click="imgStep(-1)">
              <LnIcon name="prev" :size="20" />
            </button>
            <button type="button" class="med__ctl med__ctl--main" :title="imgSlide ? '暂停幻灯片' : '幻灯片播放'" @click="imgToggleSlide">
              <LnIcon :name="imgSlide ? 'pause' : 'play'" :size="26" />
            </button>
            <button type="button" class="med__ctl" data-testid="media-img-next" :disabled="imgIndex >= imgList.length - 1" title="下一张 (→ / N)" @click="imgStep(1)">
              <LnIcon name="next" :size="20" />
            </button>
          </div>
        </div>

        <aside class="med__side">
          <div class="med__side-head">
            <span class="med__side-title">图片信息</span>
            <span class="med__side-sub">{{ imgIndex + 1 }} / {{ imgList.length }}</span>
          </div>
          <div class="med__inforows">
            <div v-if="imgInfoBusy" class="med__infoloading">读取信息…</div>
            <template v-else>
              <div v-if="imgInfo?.width && imgInfo?.height" class="med__inforow"><span>尺寸</span><b>{{ imgInfo.width }} × {{ imgInfo.height }}</b></div>
              <div v-if="currentImg" class="med__inforow"><span>大小</span><b>{{ fmtSize(currentImg.size) }}</b></div>
              <div v-if="currentImg" class="med__inforow"><span>修改时间</span><b>{{ fmtTime(currentImg.modTime) }}</b></div>
              <div v-if="imgInfo?.shotTime" class="med__inforow"><span>拍摄时间</span><b>{{ fmtTime(imgInfo.shotTime) }}</b></div>
              <div v-if="imgInfo?.camera" class="med__inforow"><span>相机</span><b>{{ imgInfo.camera }}</b></div>
              <div v-if="imgInfo?.lens" class="med__inforow"><span>镜头</span><b>{{ imgInfo.lens }}</b></div>
              <div v-if="imgInfo?.iso" class="med__inforow"><span>ISO</span><b>{{ imgInfo.iso }}</b></div>
              <div v-if="imgInfo?.fNumber" class="med__inforow"><span>光圈</span><b>{{ imgInfo.fNumber }}</b></div>
              <div v-if="imgInfo?.exposure" class="med__inforow"><span>曝光</span><b>{{ imgInfo.exposure }}</b></div>
              <div v-if="imgInfo?.focalLength" class="med__inforow"><span>焦距</span><b>{{ imgInfo.focalLength }}</b></div>
              <div v-if="currentImg" class="med__inforow med__inforow--path"><span>路径</span><b :title="currentImg.path">{{ currentImg.path }}</b></div>
            </template>
          </div>
          <div class="med__side-actions">
            <LnBtn size="sm" variant="tonal" icon="download" @click="imgDownload">下载</LnBtn>
            <LnBtn size="sm" variant="ghost" icon="maximize" @click="imgFull">原图</LnBtn>
            <LnBtn size="sm" variant="ghost" icon="copy" @click="copyImgPath">复制路径</LnBtn>
          </div>
          <div class="med__side-head med__side-head--sub">
            <span class="med__side-title">同批图片 <small>{{ filteredPlayerList.length }} 项</small></span>
            <button
              type="button"
              class="med__orderbtn"
              data-testid="media-list-order"
              :title="listOrder === 'asc' ? '当前正序,点击切反序' : '当前反序,点击切正序'"
              :aria-label="listOrder === 'asc' ? '选集反序' : '选集正序'"
              @click="toggleListOrder"
            >
              <LnIcon :name="listOrder === 'asc' ? 'sort-asc' : 'sort-desc'" :size="14" />
              {{ listOrder === 'asc' ? '正序' : '反序' }}
            </button>
          </div>
          <LnInput v-model="playerFilter" class="med__side-search" placeholder="搜索名称…" />
          <div class="med__chips">
            <button
              v-for="c in chipOptions"
              :key="c.value"
              type="button"
              class="med__chip"
              :class="{ on: listChip === c.value }"
              @click="listChip = c.value"
            >
              {{ c.label }}
            </button>
          </div>
          <div class="med__listrows" data-testid="media-image-list">
            <button
              v-for="(row, i) in filteredPlayerList"
              :key="row.path"
              type="button"
              class="med__listrow"
              :class="{ on: row.path === currentImg?.path }"
              :aria-current="row.path === currentImg?.path ? 'true' : undefined"
              @click="pickImgRow(row.path)"
            >
              <span class="med__listrow-idx">{{ i + 1 }}</span>
              <span class="med__listrow-main" :title="row.path">
                <span class="med__listrow-name">{{ row.name }}</span>
                <span class="med__listrow-folder">{{ row.path.split('/').slice(0, -1).pop() }}</span>
              </span>
              <span class="med__listrow-size">{{ fmtSize(row.size) }}</span>
            </button>
            <p v-if="!filteredPlayerList.length" class="med__listempty">这个筛选下没有内容。</p>
          </div>
        </aside>
      </div>
    </div>

<!-- 新建播单(合集):把当前列表一并加入 -->
    <LnModal v-model="plNewOpen" title="新建播单" width="380px">
      <input v-model="plNewName" class="media__input" placeholder="播单名称" @keyup.enter="createPlayerList" />
      <template #footer>
        <LnBtn variant="ghost" @click="plNewOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!plNewName.trim()" @click="createPlayerList">创建</LnBtn>
      </template>
    </LnModal>

    <div v-if="albumPrefix" class="media__crumb">
      <button type="button" class="media__back" @click="exitAlbum">
        <LnIcon name="chevron-left" :size="15" /> 返回相册
      </button>
      <span class="media__crumbname">{{ albumName }} · {{ albumPrefix }}</span>
    </div>

    <div v-if="error" class="media__error">{{ error }}</div>

    <!-- 相册分类 -->
    <div v-if="!playingNow && view === 'albums'">
      <LnEmptyState
        v-if="albums.length === 0"
        icon="image"
        title="还没有相册"
        hint="索引完成后,媒体库根目录下的文件夹会自动成为相册"
      />
      <div v-else class="albums">
        <button v-for="a in albums" :key="a.path" type="button" class="album" @click="openAlbum(a)">
          <div class="album__cover">
            <img v-if="a.cover" :src="thumbUrl(a.cover, 320)" loading="lazy" decoding="async" fetchpriority="high" alt="" @error="thumbFailedOnce(a.cover || '')">
            <LnIcon v-else name="image" :size="34" />
          </div>
          <div class="album__label">
            <span class="album__name" :title="a.path">{{ a.name }}</span>
            <span class="album__count">{{ a.count }} 张</span>
          </div>
        </button>
      </div>
    </div>

    <template v-else-if="!playingNow">
      <LnEmptyState v-if="!loading && hits.length === 0 && !error" icon="film" title="还没有媒体" hint="索引完成后这里会出现视频 / 图片 / 音频" />
      <LnSpinner v-else-if="loading && hits.length === 0" class="media__loading" />

      <!-- 时间轴 -->
      <div v-else-if="view === 'timeline'" class="timeline">
        <section v-for="m in timeline" :key="m.key" class="tmonth">
          <div class="tmonth__head">
            <span class="tmonth__title">{{ m.label }}</span>
            <span class="tmonth__count">{{ m.count }}</span>
          </div>
          <div v-for="d in m.days" :key="d.key" class="tday">
            <div class="tday__label">{{ d.label }}</div>
            <div class="media__grid" :class="{ 'media__grid--virtual': denseGrid }">
              <div v-for="h in d.items" :key="h.path" class="mcard" @click="openItem(h)">
                <div class="mcard__thumb">
                  <img decoding="async" v-if="isThumbable(h)" :src="thumbUrl(h.path, 240)" loading="lazy" alt="" @error="thumbFailedOnce(h.path)">
                  <LnIcon v-else :name="type === 'audio' ? 'music' : fileKind(h.name) === 'video' ? 'video' : 'image'" :size="30" />
                  <button class="mcard__info" type="button" title="媒体信息" @click.stop="showInfo(h)">
                    <LnIcon name="info" :size="15" />
                  </button>
                  <button class="mcard__folder" type="button" title="打开所在文件夹" @click.stop="openFolder(h)">
                    <LnIcon name="folder" :size="15" />
                  </button>
                  <button class="mcard__dl" type="button" title="下载" @click.stop="download(h)">
                    <LnIcon name="download" :size="15" />
                  </button>
                </div>
                <div class="mcard__label">
                  <span class="mcard__name" :title="h.name">{{ h.name }}</span>
                  <span class="mcard__meta">{{ fmtSize(h.size) }} · {{ fmtTime(h.takenTime || h.modTime) }}</span>
                </div>
              </div>
            </div>
          </div>
        </section>
      </div>

      <!-- 普通网格 -->
      <div v-else-if="view === 'grid'" class="media__grid" :class="{ 'media__grid--virtual': denseGrid }">
        <div v-for="h in visibleHits" :key="h.path" class="mcard" @click="openItem(h)">
          <div class="mcard__thumb">
            <img decoding="async" v-if="isThumbable(h)" :src="thumbUrl(h.path, 240)" loading="lazy" alt="" @error="thumbFailedOnce(h.path)">
            <LnIcon v-else :name="type === 'audio' ? 'music' : fileKind(h.name) === 'video' ? 'video' : 'image'" :size="30" />
            <span v-if="type !== 'image'" class="mcard__play"><LnIcon name="play" :size="22" /></span>
            <button class="mcard__info" type="button" title="媒体信息" @click.stop="showInfo(h)">
              <LnIcon name="info" :size="15" />
            </button>
            <button class="mcard__folder" type="button" title="打开所在文件夹" @click.stop="openFolder(h)">
              <LnIcon name="folder" :size="15" />
            </button>
            <button class="mcard__dl" type="button" title="下载" @click.stop="download(h)">
              <LnIcon name="download" :size="15" />
            </button>
          </div>
          <div class="mcard__label">
            <span class="mcard__name" :title="h.name">{{ h.name }}</span>
            <span class="mcard__meta">{{ libName(h.libId) }} · {{ fmtSize(h.size) }} · {{ fmtTime(h.takenTime || h.modTime) }}</span>
          </div>
        </div>
      </div>

      <!-- 按文件夹分组 -->
      <div v-else ref="groupsWrap" class="media__groups">
        <div v-for="g in groups" :key="g.key" class="mgroup" data-testid="media-folder-group">
          <div class="mgroup__head">
            <span class="mgroup__icon"><LnIcon name="folder" :size="14" /></span>
            <span class="mgroup__title">
              <span class="mgroup__name">{{ g.name }}</span>
              <span class="mgroup__count">{{ g.items.length }} 个{{ type === 'video' ? '视频' : type === 'image' ? '图片' : '音乐' }}</span>
            </span>
            <button
              v-if="type === 'audio'"
              class="mgroup__chip mgroup__chip--play"
              type="button"
              @click.stop="playGroup(g)"
            >
              <LnIcon name="play" :size="12" />
              播放
            </button>
            <button
              v-if="groupCollapsible(g)"
              class="mgroup__chip"
              type="button"
              @click="toggleGroup(g.key)"
            >
              {{ collapsed.has(g.key) ? '展开全部' : '收起' }}
            </button>
            <button class="mgroup__open" type="button" title="在文件浏览中打开" @click="router.push({ path: '/browse', query: { lib: g.items[0].h.libId, path: g.key } })">
              <LnIcon name="chevron-right" :size="15" />
            </button>
          </div>
          <!-- 收起:保留一行文件预览,最后一格是展开按钮 -->
          <div v-if="groupCollapsible(g) && collapsed.has(g.key)" class="media__row" data-testid="media-folder-row">
            <div v-for="it in g.items.slice(0, gridCols)" :key="it.h.path" class="mcard" data-testid="media-folder-card" @click="openGroup(g, it.h.path)">
              <div class="mcard__thumb">
                <img decoding="async" v-if="isThumbable(it.h)" :src="thumbUrl(it.h.path, 240)" :loading="it.i < 12 ? 'eager' : 'lazy'" :fetchpriority="it.i < 8 ? 'high' : 'low'" alt="" @error="thumbFailedOnce(it.h.path)">
                <LnIcon v-else :name="type === 'audio' ? 'music' : fileKind(it.h.name) === 'video' ? 'video' : 'image'" :size="30" />
                <span v-if="type !== 'image'" class="mcard__play"><LnIcon name="play" :size="22" /></span>
              </div>
              <div class="mcard__label">
                <span class="mcard__name" :title="it.h.name">{{ it.h.name }}</span>
              </div>
            </div>
          </div>
          <div v-else class="media__grid" :class="{ 'media__grid--virtual': denseGrid }">
            <div v-for="it in g.items" :key="it.h.path" class="mcard" data-testid="media-folder-card" @click="openGroup(g, it.h.path)">
              <div class="mcard__thumb">
                <img decoding="async" v-if="isThumbable(it.h)" :src="thumbUrl(it.h.path, 240)" :loading="it.i < 12 ? 'eager' : 'lazy'" :fetchpriority="it.i < 8 ? 'high' : 'low'" alt="" @error="thumbFailedOnce(it.h.path)">
                <LnIcon v-else :name="type === 'audio' ? 'music' : fileKind(it.h.name) === 'video' ? 'video' : 'image'" :size="30" />
                <span v-if="type !== 'image'" class="mcard__play"><LnIcon name="play" :size="22" /></span>
                <button class="mcard__info" type="button" title="媒体信息" @click.stop="showInfo(it.h)">
                  <LnIcon name="info" :size="15" />
                </button>
                <button class="mcard__folder" type="button" title="打开所在文件夹" @click.stop="openFolder(it.h)">
                  <LnIcon name="folder" :size="15" />
                </button>
                <button class="mcard__dl" type="button" title="下载" @click.stop="download(it.h)">
                  <LnIcon name="download" :size="15" />
                </button>
              </div>
              <div class="mcard__label">
                <span class="mcard__name" :title="it.h.name">{{ it.h.name }}</span>
                <span class="mcard__meta">{{ fmtSize(it.h.size) }} · {{ fmtTime(it.h.takenTime || it.h.modTime) }}</span>
              </div>
            </div>
          </div>
        </div>
      </div>

      <div v-if="hits.length > 0" ref="sentinel" class="media__more">
        <LnBtn v-if="!exhausted" variant="tonal" size="sm" :loading="loading" @click="loadMore">加载更多</LnBtn>
        <span v-else class="media__end">已全部加载</span>
      </div>
    </template>

    <!-- 媒体信息 -->
    <LnModal v-model="infoOpen" title="媒体信息" width="440px">
      <div v-if="infoBusy" class="minfo__loading"><LnSpinner /></div>
      <div v-else-if="infoData" class="minfo">
        <div class="minfo__row"><span>名称</span><b>{{ infoData.name }}</b></div>
        <div class="minfo__row"><span>路径</span><b class="minfo__path">{{ infoData.path }}</b></div>
        <div class="minfo__row"><span>大小</span><b>{{ fmtSize(infoData.size) }}</b></div>
        <div v-if="infoData.shotTime" class="minfo__row"><span>拍摄时间</span><b>{{ fmtTime(infoData.shotTime) }}</b></div>
        <div class="minfo__row"><span>修改时间</span><b>{{ fmtTime(infoData.modTime) }}</b></div>
        <div v-if="infoData.width && infoData.height" class="minfo__row"><span>分辨率</span><b>{{ infoData.width }} × {{ infoData.height }}</b></div>
        <div v-if="infoData.duration" class="minfo__row"><span>时长</span><b>{{ fmtDuration(infoData.duration) }}</b></div>
        <div v-if="infoData.videoCodec" class="minfo__row"><span>视频编码</span><b>{{ infoData.videoCodec }}</b></div>
        <div v-if="infoData.audioCodec" class="minfo__row"><span>音频编码</span><b>{{ infoData.audioCodec }}</b></div>
        <div v-if="infoData.fps" class="minfo__row"><span>帧率</span><b>{{ infoData.fps }} fps</b></div>
        <div v-if="infoData.camera" class="minfo__row"><span>相机</span><b>{{ infoData.camera }}</b></div>
        <div v-if="infoData.lens" class="minfo__row"><span>镜头</span><b>{{ infoData.lens }}</b></div>
        <div v-if="infoData.fNumber || infoData.exposure || infoData.iso" class="minfo__row">
          <span>拍摄参数</span>
          <b>{{ [infoData.fNumber, infoData.exposure, infoData.iso ? `ISO ${infoData.iso}` : '', infoData.focalLength].filter(Boolean).join(' · ') }}</b>
        </div>
      </div>
    </LnModal>

    <!-- 重复照片 -->
    <LnModal v-model="dupOpen" title="重复照片" width="760px">
      <p class="dup__hint">按文件大小与抽样内容识别重复照片;清理请在文件浏览中人工确认后删除(会进回收站)。</p>
      <div v-if="dup?.scanning || dupBusy" class="dup__scan">
        <LnSpinner /> 正在扫描 {{ dupPct }}%
      </div>
      <div v-else-if="dupGroups.length === 0" class="dup__empty">
        <LnEmptyState icon="check" title="没有发现重复照片" hint="照片较多时扫描可能需要一点时间,可稍后重试" />
      </div>
      <div v-else class="dup__list">
        <div class="dup__summary">{{ dupGroups.length }} 组重复 · 可释放约 {{ fmtSize(dupWaste) }}</div>
        <div v-for="(g, gi) in dupGroups" :key="gi" class="dup__group">
          <div class="dup__meta">{{ g.files.length }} 张 · 单张 {{ fmtSize(g.size) }} · 可释放 {{ fmtSize(g.size * (g.files.length - 1)) }}</div>
          <div v-for="f in g.files" :key="f.path" class="dup__file">
            <img decoding="async" :src="thumbUrl(f.path, 96)" loading="lazy" alt="" class="dup__thumb">
            <div class="dup__path">
              <span class="dup__name">{{ f.name }}</span>
              <span class="dup__vpath">{{ f.path }}</span>
            </div>
            <LnBtn variant="ghost" size="sm" @click="openFolder(f)">所在文件夹</LnBtn>
            <LnBtn variant="ghost" size="sm" @click="download(f)">下载</LnBtn>
          </div>
        </div>
      </div>
    </LnModal>
  </div>
</template>

<style scoped>
.media { display: flex; flex-direction: column; gap: var(--sp-3); flex: 1 1 auto; min-height: calc(100dvh - 168px); }
.media__head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3); flex-wrap: wrap; }
.media__filters { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.media__divider { width: 1px; height: 18px; background: var(--l-outline); }
.media__tools { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.media__select { width: 128px; }

.media__crumb { display: flex; align-items: center; gap: var(--sp-2); min-width: 0; }
.media__back { display: inline-flex; align-items: center; gap: 2px; color: var(--l-primary); font-size: var(--fs-sm); }
.media__crumbname { font-size: var(--fs-sm); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.media__error { font-size: var(--fs-sm); color: var(--l-danger); padding: var(--sp-3); background: rgb(220 38 38 / 0.10); background: color-mix(in srgb, var(--l-danger) 10%, transparent); border-radius: var(--radius-md); }
.media__loading { align-self: center; margin: var(--sp-8) 0; }

.media__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: var(--sp-3); }
/* 大列表(>200 项):离屏卡片跳过布局 / 绘制,占位高度避免滚动条跳动 */
.media__grid--virtual { /* 分帧渲染仍生效;content-visibility 已移除(高度估算导致图片加载前后跳变) */ }
/* 收起预览固定一行,但必须与正常网格同列宽:
   旧 flex + flex:1 1 0 会把一行几张卡拉伸成大卡,切到「文件夹」视图时
   图片被放大(文字截图看着像文本溢出),与「全部/网格」视图尺寸不一致。 */
.media__row {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(190px, 1fr));
  gap: var(--sp-3);
  overflow: hidden;
}
.media__row > .mcard { min-width: 0; }
.media__row > .mgroup__expand { min-width: 0; align-self: stretch; }
.mcard { position: relative; display: flex; flex-direction: column; background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden; cursor: pointer; transition: border-color var(--dur-fast) var(--ease); }
.mcard:hover { border-color: var(--l-primary); }
.mcard__thumb { position: relative; aspect-ratio: 1 / 1; display: flex; align-items: center; justify-content: center; background: var(--l-surface-high); color: var(--l-text-dim); overflow: hidden; }
.mcard__thumb img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; background: var(--l-surface-high); }
.mcard__play { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; color: rgba(255, 255, 255, 0.85); text-shadow: 0 2px 8px rgba(0, 0, 0, 0.6); }
.mcard__label { padding: var(--sp-2); display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.mcard__name { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mcard__meta { font-size: var(--fs-xs); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mcard__folder, .mcard__dl, .mcard__info {
  position: absolute;
  top: 6px;
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-ink) 50%, transparent);
  color: #eee;
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease);
}
.mcard__info { right: 70px; }
.mcard__folder { right: 38px; }
.mcard__dl { right: 6px; }
.mcard:hover .mcard__folder, .mcard:hover .mcard__dl, .mcard:hover .mcard__info { opacity: 1; }

/* 时间轴 */
.timeline { display: flex; flex-direction: column; gap: var(--sp-5); }
.tmonth { display: flex; flex-direction: column; gap: var(--sp-3); }
.tmonth__head { position: sticky; top: 0; z-index: 2; display: flex; align-items: baseline; gap: var(--sp-2); padding: var(--sp-2) 0; background: var(--l-ink); }
.tmonth__title { font-size: var(--fs-lg); font-weight: 700; }
.tmonth__count { font-size: var(--fs-caption); color: var(--l-text-dim); }
.tday { display: flex; flex-direction: column; gap: var(--sp-2); }
.tday__label { font-size: var(--fs-sm); color: var(--l-text-dim); }

/* 相册分类 */
.albums { display: grid; grid-template-columns: repeat(auto-fill, minmax(200px, 1fr)); gap: var(--sp-3); }
.album { display: flex; flex-direction: column; background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden; text-align: left; transition: border-color var(--dur-fast) var(--ease); }
.album:hover { border-color: var(--l-primary); }
.album__cover { position: relative; aspect-ratio: 4 / 3; display: flex; align-items: center; justify-content: center; background: var(--l-surface-high); color: var(--l-text-dim); overflow: hidden; }
.album__cover img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.album__label { padding: var(--sp-2); display: flex; align-items: baseline; justify-content: space-between; gap: var(--sp-2); }
.album__name { font-size: var(--fs-md); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.album__count { font-size: var(--fs-xs); color: var(--l-text-dim); flex: none; }

/* 分组 */
/* 内嵌音乐播放条:贴在内容底部,替代原来的独立音乐页播放器卡 */
.nowbar { position: sticky; bottom: var(--sp-2); margin-top: auto; z-index: 20; display: flex; align-items: center; gap: var(--sp-3); margin-top: var(--sp-4);
  padding: var(--sp-2) var(--sp-3); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface); box-shadow: 0 -8px 24px -16px rgb(15 23 42 / 45%); box-shadow: 0 -8px 24px -16px color-mix(in srgb, #0f172a 45%, transparent); }
.nowbar__disc { flex: none; display: grid; place-items: center; width: 40px; height: 40px; border-radius: 50%; color: var(--l-primary);
  background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface-high)); }
.nowbar__disc--spin { animation: nowspin 8s linear infinite; }
@keyframes nowspin { to { transform: rotate(360deg); } }
.nowbar__txt { display: flex; flex-direction: column; gap: 1px; min-width: 0; max-width: 30%; }
.nowbar__name { font-size: var(--fs-sm); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.nowbar__meta { font-size: var(--fs-xs); color: var(--l-text-dim); }
.nowbar__time { font-size: var(--fs-xs); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.nowbar__seek { flex: 1 1 auto; min-width: 60px; accent-color: var(--l-primary); }
.nowbar__ops { display: flex; align-items: center; gap: 2px; }
.nowbar__btn { display: grid; place-items: center; width: 30px; height: 30px; border-radius: 50%; color: var(--l-text-dim); }
.nowbar__btn:hover { color: var(--l-text); background: var(--l-surface-high); }
.nowbar__btn--main { width: 36px; height: 36px; color: #fff; background: var(--l-primary); }
.nowbar__btn--main:hover { background: var(--l-primary); filter: brightness(1.05); }
@media (max-width: 720px) { .nowbar__txt { max-width: 40%; } .nowbar__meta { display: none; } }

.media__groups { display: flex; flex-direction: column; gap: var(--sp-4); }
.mgroup { display: flex; flex-direction: column; gap: var(--sp-2); }
.mgroup__head { display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-1) var(--sp-2); border-radius: var(--radius-md); background: var(--l-surface-high); }
.mgroup__title { display: flex; align-items: center; gap: var(--sp-2); flex: 1; min-width: 0; text-align: left; color: var(--l-text); font-size: var(--fs-md); font-weight: 600; }
.mgroup__title:hover { color: var(--l-primary); }
.mgroup__name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mgroup__count { font-size: var(--fs-caption); color: var(--l-text-dim); flex: none; }
.mgroup__open { display: inline-flex; padding: 4px; border-radius: var(--radius-sm); color: var(--l-text-dim); flex: none; }
.mgroup__open:hover { color: var(--l-primary); background: var(--l-surface); }
/* 收起/展开按钮统一放右侧 */
.mgroup__toggle { display: inline-flex; align-items: center; justify-content: center; width: 28px; height: 28px; border-radius: var(--radius-sm); color: var(--l-text-dim); flex: none; }
.mgroup__toggle:hover { color: var(--l-primary); background: var(--l-surface); }
.mgroup__expand { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: var(--sp-2); min-height: 0; border: var(--stroke) dashed var(--l-outline); border-radius: var(--radius-md); color: var(--l-text-dim); font-size: var(--fs-sm); }
.mgroup__expand:hover { color: var(--l-primary); border-color: var(--l-primary); }

.media__more { display: flex; justify-content: center; padding: var(--sp-2) 0 var(--sp-4); }
.media__end { font-size: var(--fs-caption); color: var(--l-text-dim); }

/* 媒体信息 */
.minfo { display: flex; flex-direction: column; gap: var(--sp-2); }
.minfo__loading { display: flex; justify-content: center; padding: var(--sp-6); }
.minfo__row { display: flex; gap: var(--sp-3); font-size: var(--fs-sm); }
.minfo__row > span { flex: 0 0 76px; color: var(--l-text-dim); }
.minfo__row > b { flex: 1; min-width: 0; font-weight: 500; overflow-wrap: anywhere; }
.minfo__path { word-break: break-all; }

/* 重复照片 */
.dup__hint { font-size: var(--fs-xs); color: var(--l-text-dim); margin-bottom: var(--sp-3); }
.dup__scan { display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-6); justify-content: center; color: var(--l-text-dim); }
.dup__list { display: flex; flex-direction: column; gap: var(--sp-3); max-height: 60vh; overflow: auto; }
.dup__summary { font-size: var(--fs-sm); color: var(--l-text-dim); }
.dup__group { border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); padding: var(--sp-2); display: flex; flex-direction: column; gap: var(--sp-2); }
.dup__meta { font-size: var(--fs-xs); color: var(--l-text-dim); }
.dup__file { display: flex; align-items: center; gap: var(--sp-2); }
.dup__thumb { width: 56px; height: 56px; object-fit: cover; border-radius: var(--radius-sm); background: var(--l-surface-high); flex: none; }
.dup__path { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.dup__name { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dup__vpath { font-size: var(--fs-xs); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

/* ---------- 页头 + 分段控件(对齐 v9 原型 viewMedia) ---------- */
.med__head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--sp-4); margin-bottom: var(--sp-3); }
.med__crumb { display: flex; align-items: center; gap: 6px; font-size: var(--fs-xs); color: var(--l-text-dim); margin-bottom: 6px; }
.med__crumb b { font-weight: 600; }
.med__h1 { font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; }
.med__sub { margin-top: 4px; font-size: var(--fs-sm); color: var(--l-text-dim); }
.med__acts { display: flex; gap: var(--sp-2); flex: none; }
.med__bar { display: flex; flex-wrap: wrap; align-items: center; gap: var(--sp-2); margin-bottom: var(--sp-4); }
/* 两条正交轴(类型 / 视图)之前长得一模一样,加个小标签,一眼能分出哪条管什么 */
.med__axis { font-size: var(--fs-xs); color: var(--l-text-dim); letter-spacing: 0.02em; margin-left: var(--sp-2); }
.med__axis:first-child { margin-left: 0; }
@media (max-width: 720px) {
  .med__bar { flex-wrap: nowrap; overflow-x: auto; padding-bottom: 2px; scrollbar-width: none; }
  .med__bar::-webkit-scrollbar { display: none; }
  .med__axis { flex: none; }
  .med__seg { flex: none; }
}
.med__seg { display: inline-flex; gap: 2px; padding: 2px; border-radius: var(--radius-md); background: var(--l-surface-high); }
.med__seg button {
  height: calc(var(--touch-target) - 12px);
  padding: 0 14px;
  border-radius: calc(var(--radius-md) - 4px);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.med__seg button:hover { color: var(--l-text); }
.med__seg-split { width: 1px; height: 16px; margin: 0 3px; background: var(--l-outline); }
.med__seg button:disabled { opacity: 0.45; cursor: default; }
.med__seg button.on {
  background: var(--l-surface);
  color: var(--l-text);
  font-weight: 600;
  box-shadow: var(--card-shadow);
}
.med__tools { display: flex; flex-wrap: wrap; align-items: center; gap: var(--sp-2); margin-left: auto; }

/* ---------- 文件夹分组的行(对齐 .mrow) ---------- */
.media__groups { display: flex; flex-direction: column; gap: var(--sp-5); }
.mgroup__head { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; }
.mgroup__icon {
  flex: none;
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border-radius: 8px;
  color: var(--l-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
}
.mgroup__title { display: flex; align-items: baseline; gap: 8px; min-width: 0; }
.mgroup__name { font-size: var(--fs-md); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mgroup__count { font-size: var(--fs-xs); color: var(--l-text-dim); font-weight: 400; }
.mgroup__chip--play { display: inline-flex; align-items: center; gap: 4px; color: var(--l-primary); border-color: rgb(37 99 235 / 0.35); border-color: color-mix(in srgb, var(--l-primary) 35%, transparent); }
.mgroup__chip--play:hover { background: rgb(37 99 235 / 0.08); background: color-mix(in srgb, var(--l-primary) 8%, transparent); }
.mgroup__chip {
  margin-left: auto;
  height: calc(var(--touch-target) - 16px);
  padding: 0 10px;
  border-radius: var(--radius-pill, 999px);
  border: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.mgroup__chip:hover { color: var(--l-primary); border-color: var(--l-primary); }
.mgroup__open {
  flex: none;
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.mgroup__open:hover { background: var(--l-surface-high); color: var(--l-text); }

/* ---------- 海报卡(对齐 .poster) ---------- */
.media__grid { grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: var(--sp-4); }
.mcard {
  border-radius: var(--radius-md);
  transition: box-shadow var(--dur) var(--ease), border-color var(--dur-fast) var(--ease), transform var(--dur) var(--ease-out-expo);
}
.mcard:hover {
  transform: translateY(-2px);
  border-color: var(--l-primary);
  border-color: color-mix(in srgb, var(--l-primary) 42%, var(--l-outline));
  box-shadow: var(--sh-2);
}
/* 媒体卡片封面统一方形(1/1 在上方 .mcard__thumb 已声明);相册封面仍是 4/3(.album__cover) */
.mcard__label { padding: var(--sp-2) var(--sp-3) var(--sp-3); gap: 1px; }
.mcard__name { font-size: var(--fs-caption); font-weight: var(--fw-semibold); }
.mcard__meta { font-size: var(--fs-xs); }
.media__row { gap: var(--sp-3); }

/* ===== 媒体库内嵌播放 / 查看界面(视频、图片共用「音乐播放器」版式) =====
   版式:顶部返回条(操作全部收进这一条) + 左观看卡 + 右列表/信息卡。
   颜色一律走设计 token,不再写死 rgba(255,255,255,…) 暗色值。 */

/* 顶部返回条 */
.med__play { display: flex; flex-direction: column; gap: var(--sp-3); padding-bottom: var(--sp-4); }
.med__player { display: flex; flex-direction: column; gap: var(--sp-3); padding-bottom: var(--sp-4); }
.med__player-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--sp-2);
  min-height: 34px;
}
.med__player-hint { font-size: var(--fs-xs); color: var(--l-text-dim); letter-spacing: 0.02em; }
.med__player-count {
  flex: none;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
.med__barspacer { flex: 1 1 auto; }
.med__barop {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 30px;
  padding: 0 var(--sp-3);
  border-radius: var(--radius-pill);
  border: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  transition: color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease),
    border-color var(--dur-fast) var(--ease);
}
.med__barop:hover { color: var(--l-text); background: var(--l-surface-high); border-color: var(--l-text-dim); }

/* 主体:左观看卡 + 右列表卡(与音乐播放器 .music-hero 同构) */
.med__hero {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(280px, 336px);
  grid-template-rows: minmax(0, auto);
  gap: var(--sp-3);
  /* 左右两卡等高:整块高度封顶,观看卡收缩画面,列表卡在自身内部滚动;
     长播单不再把整页拉长,也不会在列表下方留出空壳。 */
  align-items: stretch;
  /* 查看区吃满视口高度,下方空白还给画面:横图竖图都是同一块固定大小的舞台。
     舞台高度固定,不随图片横竖/尺寸变化;加大到吃掉下方留白(用户明确要求)。 */
  min-height: min(78vh, 720px);
  max-height: min(96vh, 980px);
}
/* 图片查看器:hero 固定为视口比例高度。列表行落定 / 信息行到达等异步内容
   不再二次撑高 hero——舞台与图片从第一帧起就是终尺寸,消除「先缩小再放大」。 */
.med__hero--img {
  height: min(78vh, 720px);
}
@media (max-width: 900px) {
  .med__hero { grid-template-columns: 1fr; grid-template-rows: auto; min-height: 0; max-height: none; height: auto; }
  .med__side { height: auto; max-height: none; }
  .med__listrows { flex: 0 1 auto; max-height: min(34vh, 320px); }
  /* 单列时 hero 无固定高度:给舞台一个明确的 vh 高度,max-height:100% 才有解析基准。 */
  .med__stage--img { min-height: 300px; max-height: 64vh; }
  .med__stage--img img { max-height: calc(64vh - 8px); }
  .med__stage--imgwide { max-height: 64vh; }
}

/* 左:观看卡 */
.med__player-card {
  position: relative;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-3);
  min-width: 0;
  min-height: 0;
  padding: var(--sp-4);
  border-radius: var(--radius-xl);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: linear-gradient(165deg, color-mix(in srgb, var(--l-primary) 8%, var(--l-surface)), var(--l-surface) 62%);
}
.med__player-card--img { gap: var(--sp-2); }
.med__glow {
  position: absolute;
  top: -42%;
  left: 50%;
  width: 340px;
  height: 340px;
  transform: translateX(-50%);
  border-radius: 50%;
  background: radial-gradient(circle, var(--l-primary), transparent 70%);
  background: radial-gradient(circle, color-mix(in srgb, var(--l-primary) 22%, transparent), transparent 70%);
  filter: blur(8px);
  pointer-events: none;
  /* 极缓呼吸,给静态卡片一点生命力;prefers-reduced-motion 由 base.css 全局兜底。 */
  animation: med-glow-breathe 9s var(--ease) infinite alternate;
}
@keyframes med-glow-breathe {
  from { opacity: 0.5; transform: translateX(-50%) scale(0.92); }
  to { opacity: 1; transform: translateX(-50%) scale(1.08); }
}
.med__stage {
  position: relative;
  z-index: 1;
  display: grid;
  place-items: center;
  width: 100%;
  min-height: 220px;
  overflow: hidden;
  border-radius: var(--radius-lg);
}
/* 影院舞台:暗色来自 token 派生,不写死色值;静态回退优先。 */
.med__stage--video {
  /* flex 子项里的百分比 max-height 会解析成 0,<video> 高度塌陷后只剩舞台背景。
     改为相对舞台绝对定位铺满,画面完整显示且不随标题/控件行数变化。 */
  position: relative;
  display: block;
  flex: 1 1 auto;
  min-height: 240px;
  /* 银幕描边:1px outline 给画面一块清晰的"银幕"边界,不占布局、不影响几何。
     先给静态回退,旧 WebView 不支持 color-mix 时仍有完整描边(css-compat 门禁)。 */
  outline: var(--stroke) solid var(--l-outline);
  outline: var(--stroke) solid color-mix(in srgb, var(--l-outline) 75%, transparent);
  outline-offset: calc(-1 * var(--stroke));
  background: var(--l-ink);
  background: radial-gradient(circle at 50% 42%, color-mix(in srgb, var(--l-ink) 82%, var(--l-surface)), color-mix(in srgb, var(--l-ink) 96%, var(--l-ink)) 74%);
}
.med__stage--video video {
  position: absolute;
  inset: 0;
  display: block;
  width: 100%;
  height: 100%;
  object-fit: contain;
  border-radius: var(--radius-md);
  background: var(--l-ink);
  cursor: pointer;
}
.med__stage--img {
  /* basis 固定为 0: flex 基准不再来自图片固有尺寸,横图/竖图拿到完全相同的舞台高度。 */
  flex: 1 1 0;
  min-height: 360px;
  /* 不设 max-height:舞台高度由 flex 撑满固定高度的 .med__hero,
     横图竖图都是同一块舞台,查看范围不随图片尺寸/方向变化(用户明确要求)。 */
  display: grid;
  place-items: center;
  /* 网格行必须收缩到舞台高度:否则行被图片固有尺寸撑高,
     img 的 max-height:100% 会解析成被撑高后的行高,图片被裁而不是等比缩放。 */
  grid-template-rows: minmax(0, 1fr);
  padding: var(--sp-2);
  /* 舞台本身用纯色:棋盘格只属于图片透明区,不再让整块容器露出格子。 */
  background: var(--l-surface-high);
  cursor: zoom-in;
}
/* 棋盘格贴在 <img> 自身:透明 PNG 的透明处显示,图片主体完全盖住。
   max-height:100% 相对固定舞台等比缩放:舞台够大时竖图也能完整放大查看。 */
.med__stage--img img {
  display: block;
  max-width: 100%;
  max-height: 100%;
  object-fit: contain;
  border-radius: var(--radius-sm);
  background-color: var(--l-surface-high);
  background-image:
    linear-gradient(45deg, rgb(128 128 128 / 0.10) 25%, transparent 25%, transparent 75%, rgb(128 128 128 / 0.10) 75%),
    linear-gradient(45deg, rgb(128 128 128 / 0.10) 25%, transparent 25%, transparent 75%, rgb(128 128 128 / 0.10) 75%);
  background-size: 18px 18px;
  background-position: 0 0, 9px 9px;
  transform-origin: center center;
  /* 加载前透明,@load 加 .med__img--loaded 后淡入,避免大图瞬间弹出。 */
  opacity: 0;
  transition: transform var(--dur) var(--ease), opacity var(--dur) var(--ease);
  will-change: transform;
}
.med__stage--img img.med__img--loaded { opacity: 1; }
/* 适应宽度:竖长图按舞台宽度铺满,舞台内部纵向滚动即可完整查看,不再缩成中间窄条。
   与默认模式共用同一块固定高度舞台,只在图片自身的铺满方式上不同。 */
.med__stage--imgwide {
  align-content: start;
  justify-items: center;
  overflow: auto;
}
.med__stage--imgwide img {
  width: 100%;
  max-width: 100%;
  max-height: none;
  height: auto;
  object-fit: contain;
}
.med__stage-empty { position: relative; z-index: 1; display: grid; place-items: center; gap: var(--sp-2); min-height: 200px; padding: var(--sp-4); text-align: center; font-size: var(--fs-sm); color: var(--l-text-dim); }
/* 加载 / 失败 / 悬停控制:全部贴在影院舞台上,颜色仍走 token。 */
.med__stagebusy {
  position: absolute; z-index: 3; inset: 0; display: grid; place-items: center;
  background: var(--l-ink);
  background: color-mix(in srgb, var(--l-ink) 62%, transparent);
  pointer-events: none;
}
.med__stagebusy :deep(.ln-spinner) { color: var(--l-primary); }
.med__stageerror {
  position: absolute; z-index: 4; inset: 0; display: flex; flex-direction: column; align-items: center;
  justify-content: center; gap: var(--sp-3); padding: var(--sp-4); text-align: center;
  font-size: var(--fs-sm); color: var(--l-text);
  background: var(--l-ink);
  background: color-mix(in srgb, var(--l-ink) 86%, var(--l-surface));
}
.med__hoverctl {
  position: absolute; z-index: 3; left: 50%; bottom: var(--sp-2); transform: translateX(-50%);
  display: flex; align-items: center; gap: var(--sp-1); padding: 3px;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-pill);
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-surface) 78%, transparent);
  opacity: 0; transition: opacity var(--dur-fast) var(--ease); pointer-events: none;
}
.med__stage:hover .med__hoverctl,
.med__stage:focus-within .med__hoverctl { opacity: 1; pointer-events: auto; }
.med__hoverctl button {
  display: inline-flex; align-items: center; justify-content: center; gap: 2px;
  height: 28px; padding: 0 9px; border-radius: var(--radius-pill);
  font-size: var(--fs-xs); color: var(--l-text-dim);
}
.med__hoverctl button:hover { color: var(--l-primary); background: var(--l-surface-high); }
.med__nexthint {
  position: relative; z-index: 2; display: flex; align-items: center; justify-content: center;
  gap: var(--sp-2); flex-wrap: wrap; width: 100%; padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface));
  font-size: var(--fs-caption); color: var(--l-text);
}
/* 键盘焦点:舞台可聚焦,快捷键打开后可立即操作。 */
.med__stage:focus-visible { outline: 2px solid var(--l-primary); outline-offset: -2px; }

/* 图片工具条:缩放 / 旋转 / 适应 / 幻灯片 */
.med__imgtools {
  position: relative;
  z-index: 2;
  display: flex;
  flex: none; /* 不参与收缩:舞台尺寸才能与图片方向无关 */
  align-items: center;
  gap: 2px;
  padding: 3px;
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
}
.med__imgtools button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 28px;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
  transition: color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.med__imgtools button:hover { color: var(--l-text); background: var(--l-surface); }
.med__imgtools button.on { color: var(--l-on-primary); background: var(--l-primary); }
.med__zoom { min-width: 46px; text-align: center; font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.med__toolsep { flex: none; width: 1px; height: 16px; margin: 0 3px; background: var(--l-outline); }
.med__flip { transform: scaleX(-1); }

/* 曲目 / 图片标题区:标题单行 ellipsis,字号与音乐播放器/design token 一致,
   元信息与 chip 紧邻下方,不再用大字号抢走画面高度。 */
.med__track { position: relative; z-index: 1; display: flex; flex: none; flex-direction: column; align-items: center; gap: 2px; max-width: 100%; }
.med__eyebrow { font-size: var(--fs-caption); letter-spacing: 0.14em; text-transform: uppercase; color: var(--l-primary); font-weight: var(--fw-semibold); }
.med__name { font-size: var(--fs-md); font-weight: var(--fw-semibold); line-height: 1.35; letter-spacing: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 100%; }
.med__meta { font-size: var(--fs-xs); line-height: 1.3; color: var(--l-text-dim); letter-spacing: 0.02em; max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.med__tags { display: flex; align-items: center; gap: var(--sp-1); margin-top: 0; flex-wrap: nowrap; justify-content: center; max-width: 100%; }
.med__tag { font-size: var(--fs-caption); line-height: 1.5; color: var(--l-text-dim); padding: 0 7px; border-radius: var(--radius-pill); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }

/* 进度 / 控制条 */
.med__progress { position: relative; z-index: 2; display: flex; align-items: center; gap: var(--sp-2); width: 100%; }
.med__time { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; min-width: 40px; text-align: center; }
.med__seek-wrap { position: relative; flex: 1; min-width: 0; display: flex; align-items: center; }
.med__seek { width: 100%; min-width: 0; height: 5px; margin: 0; accent-color: var(--l-primary); cursor: pointer; }
/* 悬停预览:扁平无阴影,靠描边区分浮层;截图失败时只剩时间文字。 */
.med__preview {
  position: absolute;
  bottom: calc(100% + 10px);
  z-index: 14;
  width: 140px;
  transform: translateX(-50%);
  display: flex;
  flex-direction: column;
  align-items: center;
  overflow: hidden;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  pointer-events: none;
}
.med__preview-img { width: 100%; height: 79px; object-fit: cover; display: block; }
.med__preview-time { width: 100%; padding: 2px 0; font-size: var(--fs-xs); color: var(--l-text); text-align: center; font-variant-numeric: tabular-nums; }
.med__sub-menu { min-width: 176px; }
/* 字幕时间偏移:放在轨道列表下方,不额外占控制栏(9 个控件已保持单行)。 */
.med__sub-delay {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-top: 4px;
  padding-top: 6px;
  border-top: var(--stroke) solid var(--l-outline);
}
.med__sub-delay-label { font-size: var(--fs-caption); color: var(--l-text-dim); text-align: center; font-variant-numeric: tabular-nums; }
.med__sub-delay-label b { color: var(--l-text); font-weight: var(--fw-semibold); }
.med__sub-delay-btns { display: flex; gap: 2px; }
/* 与 .med__rate-menu button 同为 30px:同一弹层里两段按钮高度不一致会看出来。 */
.med__sub-delay-btns button { flex: 1 1 0; min-height: 30px; padding: 0 4px; }
/* 半透明胶囊控制条:不投影,靠描边与主色高亮表达层次。
   原播放/循环一行 + 音量/画中画/全屏一行已合并为同一行;窄屏才允许换行。 */
.med__controls {
  position: relative;
  z-index: 2;
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  /* 9 个控件(含新增字幕)需在双栏左卡窄宽内保持单行:间距收紧到 4px。 */
  gap: var(--sp-1);
  width: fit-content;
  max-width: 100%;
  margin: 0 auto;
  padding: var(--sp-1) var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-surface) 72%, transparent);
  backdrop-filter: blur(6px);
}
.med__ctl-sep { flex: none; width: 1px; height: 20px; margin: 0 2px; background: var(--l-outline); }
.med__ctl {
  width: 36px;
  height: 36px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  color: var(--l-text-dim);
  transition: color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.med__ctl:hover { color: var(--l-text); background: var(--l-surface-high); }
.med__ctl:active:not(:disabled) { transform: scale(0.92); }
.med__ctl:disabled { opacity: 0.38; cursor: default; background: transparent; color: var(--l-text-dim); }
.med__ctl.on { color: var(--l-primary); background: var(--l-surface-high); }
/* 统一焦点环:用 outline 不用 box-shadow,遵循扁平无阴影硬约束。 */
.med__ctl:focus-visible,
.med__ctl--text:focus-visible,
.med__listrow:focus-visible,
.med__thumbstrip-item:focus-visible,
.med__stage:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 2px; }
.med__ctl--main {
  width: 54px;
  height: 54px;
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: linear-gradient(145deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 76%, var(--l-ink)));
  color: var(--l-on-primary);
  box-shadow: none;
  box-shadow: 0 8px 22px color-mix(in srgb, var(--l-primary) 30%, transparent);
}
.med__ctl--main:hover { color: var(--l-on-primary); background: var(--l-primary); filter: brightness(1.06); transform: scale(1.03); }
.med__ctl--text {
  width: auto;
  min-width: 42px;
  padding: 0 var(--sp-1);
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  font-size: var(--fs-sm);
  font-weight: var(--fw-semibold);
  font-variant-numeric: tabular-nums;
}

/* 倍速菜单 */
.med__rate { position: relative; display: inline-flex; }
.med__rate-menu {
  position: absolute;
  bottom: calc(100% + 6px);
  left: 50%;
  transform: translateX(-50%);
  z-index: 300;
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 76px;
  padding: var(--sp-1);
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  box-shadow: 0 8px 24px rgb(15 23 42 / 0.22);
}
.med__rate-menu button {
  min-height: 30px;
  padding: 0 var(--sp-2);
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  color: var(--l-text);
  text-align: center;
  font-variant-numeric: tabular-nums;
}
.med__rate-menu button:hover { background: var(--l-surface-high); }
.med__rate-menu button.on { color: var(--l-on-primary); background: var(--l-primary); }

/* 音量滑块与画中画/全屏已并入 .med__controls 同一行,这里只保留滑块自身尺寸。 */
.med__vol { flex: 0 1 60px; min-width: 40px; height: 5px; accent-color: var(--l-primary); cursor: pointer; }
.med__vol-pct { font-size: var(--fs-caption); color: var(--l-text-dim); min-width: 34px; font-variant-numeric: tabular-nums; }

/* 右:播放列表 / 图片信息卡 */
.med__side {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  min-width: 0;
  min-height: 0;
  /* 与左侧观看卡等高:列表再长也只在卡片内部滚动,不把整页拉长。 */
  height: 100%;
  max-height: none;
  align-self: stretch;
  padding: var(--sp-4);
  border-radius: var(--radius-xl);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background:
    radial-gradient(120% 120% at 100% 0%, color-mix(in srgb, var(--l-primary) 8%, transparent) 0%, transparent 52%),
    var(--l-surface);
  overflow: hidden;
}
.med__side-head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); }
.med__side-headops { display: inline-flex; align-items: center; gap: var(--sp-2); }
/* 选集升/降序:与「新建播单」同高的轻量描边按钮。 */
.med__orderbtn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 8px;
  border-radius: var(--radius-pill);
  border: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  white-space: nowrap;
  transition: color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.med__orderbtn:hover { color: var(--l-primary); border-color: var(--l-primary); }
.med__side-head--sub { margin-top: var(--sp-2); padding-top: var(--sp-3); border-top: var(--stroke) solid var(--l-outline); }
.med__side-title { font-size: var(--fs-sm); font-weight: var(--fw-semibold); color: var(--l-text); }
.med__side-title small { font-size: var(--fs-caption); font-weight: 400; color: var(--l-text-dim); }
.med__side-sub { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.med__side-search { width: 100%; }
.med__side-actions { display: flex; flex-wrap: wrap; gap: var(--sp-2); }

.med__listnew {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 9px;
  border-radius: var(--radius-pill);
  border: var(--stroke) dashed var(--l-outline);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.med__listnew:hover { color: var(--l-primary); border-color: var(--l-primary); }

.med__chips { display: flex; flex-wrap: wrap; gap: var(--sp-2); }
.med__chip {
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  transition: color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.med__chip:hover { color: var(--l-text); }
.med__chip.on { color: var(--l-on-primary); background: var(--l-primary); border-color: transparent; }

.med__listrows {
  flex: 1 1 auto;
  display: flex;
  flex-direction: column;
  align-content: flex-start;
  gap: 2px;
  min-height: 0;
  /* 明确可用高度上限:60 项时只滚这一块,整页不跟着变长。 */
  max-height: min(68vh, 600px);
  padding: var(--sp-1);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  overflow-y: auto;
  scrollbar-width: thin;
}
.med__listrow {
  display: flex;
  align-items: center;
  flex: 0 0 auto;
  gap: var(--sp-2);
  /* 单行紧凑行:文件名、父目录、大小同排,目录名不再单独占一行。 */
  height: 32px;
  min-height: 32px;
  padding: 0 var(--sp-2);
  border-radius: var(--radius-md);
  border-left: 2px solid transparent;
  text-align: left;
  color: var(--l-text);
  transition: background var(--dur-fast) var(--ease);
  /* P3:长播放队列(可达数百项)只渲染视口附近的行。行高固定 32px,
     用 contain-intrinsic-size 精确占位,滚动条不抖;DOM 节点全部保留,筛选/激活态不受影响。 */
  content-visibility: auto;
  contain-intrinsic-size: 32px;
}
.med__listrow:hover { background: var(--l-surface); }
.med__listrow.on { background: var(--l-surface); border-left-color: var(--l-primary); }
.med__listrow-idx { flex: none; min-width: 18px; text-align: right; font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.med__listrow-main { flex: 1 1 auto; min-width: 0; display: flex; flex-direction: row; align-items: center; gap: 6px; }
.med__listrow-name { flex: 1 1 auto; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); }
.med__listrow-folder { flex: 0 1 auto; max-width: 34%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-caption); color: var(--l-text-dim); }
.med__listrow-size { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.med__listempty { padding: var(--sp-4); text-align: center; font-size: var(--fs-caption); color: var(--l-text-dim); }

/* 图片 EXIF 信息行 */
.med__inforows { display: flex; flex-direction: column; gap: 1px; padding: var(--sp-1); border-radius: var(--radius-md); background: var(--l-surface-high); }
.med__inforow { display: flex; align-items: baseline; justify-content: space-between; gap: var(--sp-3); padding: 6px var(--sp-2); border-radius: var(--radius-sm); font-size: var(--fs-caption); }
.med__inforow > span { flex: none; color: var(--l-text-dim); }
.med__inforow > b { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; text-align: right; font-weight: var(--fw-semibold); color: var(--l-text); font-variant-numeric: tabular-nums; }
.med__inforow--path > b { white-space: normal; word-break: break-all; font-weight: 400; }
.med__infoloading { padding: var(--sp-3); text-align: center; font-size: var(--fs-caption); color: var(--l-text-dim); }

/* 图片胶片条 */
.med__thumbstrip {
  position: relative;
  z-index: 2;
  display: flex;
  flex: none; /* 不参与收缩:否则图片变高时胶片条被压扁,舞台跟着抖动 */
  gap: 6px;
  width: 100%;
  /* 底部留白给横向滚动条,否则滚动条会压住小图下缘(看起来"底部被遮住")。 */
  padding: 4px 4px 10px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  overflow-x: auto;
  overflow-y: hidden;
  scrollbar-width: thin;
}
.med__thumbstrip-item {
  flex: none;
  width: 58px;
  height: 58px;
  padding: 0;
  border-radius: var(--radius-sm);
  border: 2px solid transparent;
  background: var(--l-surface);
  overflow: hidden;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease);
}
/* 胶片条小图:contain 完整显示,不让竖长图被裁成中间一条"被遮蔽"的样子。 */
.med__thumbstrip-item img { display: block; width: 100%; height: 100%; object-fit: contain; }
.med__thumbstrip-item.on { border-color: var(--l-primary); }

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .med__h1 { font-size: var(--fs-xl); }
  .med__player-card { padding: var(--sp-3); }
  .med__side { padding: var(--sp-3); }
  .med__ctl { width: 36px; height: 36px; }
  .med__ctl--main { width: 54px; height: 54px; }
  .med__controls { gap: var(--sp-2); }
  .med__side { height: auto; max-height: none; }
  .med__listrows { flex: 0 1 auto; max-height: min(28vh, 260px); }
  .med__stage--img { min-height: 220px; max-height: 46vh; }
  .med__stage--img img { max-height: calc(46vh - 4px); }
  .med__stage--imgwide { max-height: 46vh; }
  .med__stage--imgwide img { max-height: none; }
  .med__thumbstrip-item { width: 46px; height: 46px; }
}
@media (max-width: 420px) {
  .med__player-hint, .med__vol-pct { display: none; }
  .med__controls { gap: var(--sp-1); padding: var(--sp-1) var(--sp-2); }
  .med__vol { flex: 1 1 56px; }
}

/* 新建播单输入框 */
.media__input {
  width: 100%;
  padding: 9px 12px;
  border-radius: 10px;
  border: 1px solid var(--ln-border, #e5e7eb);
  background: var(--ln-surface, #fff);
  color: var(--ln-text, #111);
  font-size: 13px;
  outline: none;
}
.media__input:focus { border-color: var(--ln-primary, #4f46e5); box-shadow: 0 0 0 3px rgba(79, 70, 229, 0.12); }
</style>
