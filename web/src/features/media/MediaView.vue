<script setup lang="ts">
// 媒体库:视频/图片/音频三态 + 时间轴 / 网格 / 文件夹 / 相册分类;
// 支持年份/月份/大小筛选、自动相册、媒体信息与重复照片识别。
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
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
const playStart = ref('')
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
const stats = ref<MediaStats | null>(null)
/** 文件夹视图的容器:用于实测每行能放几张卡片(宽度随窗口 / 侧栏变化)。 */
const groupsWrap = ref<HTMLElement | null>(null)
/** 当前网格每行的卡片数;收起时只保留一行预览。 */
const gridCols = ref(5)
let gridObserver: ResizeObserver | null = null

function measureGridCols() {
  const grid = groupsWrap.value?.querySelector<HTMLElement>('.media__grid')
  if (!grid) return
  const cols = getComputedStyle(grid).gridTemplateColumns.split(' ').filter(Boolean).length
  if (cols > 0) gridCols.value = cols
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
    hits.value = reset ? r : [...hits.value, ...r]
    if (reset) resetRender()
    else continueRender()
    if (r.length < pageSize()) exhausted.value = true
    offset.value += r.length
  } catch (e) {
    if (seq === loadSeq) error.value = e instanceof Error ? e.message : '查询失败'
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
  if (!resetting) void load(true)
})
watch(year, () => {
  if (month.value && !monthOptions.value.some((o) => o.value === month.value)) month.value = ''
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

function loadMore() {
  if (loading.value || exhausted.value || hits.value.length === 0) return
  void load(false)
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

onMounted(() => {
  void overview()
    .then((r) => {
      counts.value = { video: r.kinds.video, image: r.kinds.image, audio: r.kinds.audio }
    })
    .catch(() => {})

  // 支持 /media?type=audio 这类深链(旧「音乐」入口重定向到这里,音乐长期并入媒体库)
  const q = route.query.type
  if (q === 'audio' || q === 'video' || q === 'image') type.value = q
  void loadStats()
  void load(true)
})
// 深链切换类型(如 /media?type=video)时退出「播放」界面,避免上一类型的播放页残留。
watch(
  () => route.query.type,
  () => {
    playInline.value = false
    vidOpen.value = false
    imgOpen.value = false
    playStart.value = ''
  },
)

onUnmounted(() => {
  cancelRender()
  observer?.disconnect()
  gridObserver?.disconnect()
  window.clearTimeout(dupTimer)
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
}

function vidSeekInput(e: Event) {
  const v = vidEl.value
  if (!v) return
  v.currentTime = Number((e.target as HTMLInputElement).value)
  vidCur.value = v.currentTime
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

function openIn(list: { path: string; name: string; size: number; modTime: number }[], i: number) {
  if (i < 0) return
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

/** 选择类型:浏览态切换浏览范围;播放选中态下点类型 = 在三个播放界面间切换(视频↔图片↔音乐)。 */
function pickType(t: MediaType) {
  if (playingNow.value && t !== type.value) {
    const list = visibleHits.value.map((h) => ({ path: h.path, name: h.name, size: h.size, modTime: h.modTime }))
    playInline.value = false
    vidOpen.value = false
    imgOpen.value = false
    type.value = t
    if (!list.length) return
    if (t === 'audio') openMusicInline(list[0]?.path)
    else if (t === 'image') { imgList.value = list; imgIndex.value = 0; imgOpen.value = true }
    else { vidList.value = list; vidIndex.value = 0; vidOpen.value = true }
    return
  }
  playInline.value = false
  vidOpen.value = false
  imgOpen.value = false
  type.value = t
}
function pickView(v: ViewMode) {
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
const activePlayerList = computed<{ path: string; name: string }[]>(() =>
  type.value === 'image' ? imgList.value : type.value === 'video' ? vidList.value : [],
)
/** 列表筛选 chip(「全部」+ 各条目父目录名)。 */
const listChip = ref('')
const chipOptions = computed<{ value: string; label: string }[]>(() => {
  const folders = Array.from(
    new Set(activePlayerList.value.map((x) => x.path.split('/').slice(0, -1).join('/')).filter(Boolean)),
  )
  return [{ value: '', label: '全部' }, ...folders.map((f) => ({ value: f, label: f.split('/').pop() ?? f }))]
})
const filteredPlayerList = computed(() => {
  const rows = activePlayerList.value
  if (!listChip.value) return rows
  return rows.filter((x) => x.path.split('/').slice(0, -1).join('/') === listChip.value)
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
  const list = visibleHits.value.map((h) => ({ path: h.path, name: h.name, size: h.size, modTime: h.modTime }))
  if (!list.length) {
    toast('这里还没有可以播放的内容', 'err')
    return
  }
  if (type.value === 'audio') openMusicInline(list[0]?.path)
  else if (type.value === 'image') {
    imgList.value = list
    imgIndex.value = 0
    imgOpen.value = true
  } else {
    vidList.value = list
    vidIndex.value = 0
    vidOpen.value = true
  }
}

/** 在当前页展开播放界面;path 指定时从这首开始播。 */
function openMusicInline(path?: string) {
  playStart.value = path || ''
  playInline.value = true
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
  const list = visibleHits.value.map((h) => ({ path: h.path, name: h.name }))
  if (list.length) openMusicInline(list[0]?.path)
}

function openGroup(g: MediaGroup, path: string) {
  openIn(
    g.items.map((x) => ({ path: x.h.path, name: x.h.name, size: x.h.size, modTime: x.h.modTime })),
    g.items.findIndex((x) => x.h.path === path),
  )
}

/** 卡片 hover:打开所在文件夹(跳转浏览页并定位父目录)。 */
function openFolder(h: { libId: string; path: string }) {
  const idx = h.path.lastIndexOf('/')
  const parent = idx > 0 ? h.path.slice(0, idx) : `/${h.libId}`
  router.push({ path: '/browse', query: { lib: h.libId, path: parent } })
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
  },
  { immediate: true },
)

function toggleGroup(key: string) {
  // 用新 Set 赋值触发更新,避免原地修改 Set 在某些浏览器 / 版本下不刷新视图。
  const next = new Set(collapsed.value)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  collapsed.value = next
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
      <div class="med__tools">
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
      </template>
    </div>

    <div v-if="playInline" class="med__player" data-testid="media-player-inline">
      <div class="med__player-bar">
        <button class="media__back" type="button" @click="playInline = false">
          <LnIcon name="chevron-left" :size="15" /> 返回媒体库
        </button>
        <span class="med__player-hint">音乐播放界面 · {{ lib ? lib : '全部存储库' }}</span>
      </div>
      <MusicView embedded :init-lib="lib" :init-path="playStart" />
    </div>

    <!-- 页内视频播放器:参照音乐播放界面——左观看卡、右播放列表卡 -->
        <!-- 页内视频播放器:参照音乐播放界面——左观看卡、右播放列表卡 -->
    <div v-if="vidOpen" class="med__hero" data-testid="media-player-inline-video">
      <div class="med__player-bar">
        <button class="media__back" type="button" @click="vidOpen = false">
          <LnIcon name="chevron-left" :size="15" /> 返回媒体库
        </button>
        <span class="med__player-hint">视频播放界面 · {{ lib ? lib : '全部存储库' }}</span>
      </div>
      <div class="med__player-card">
        <div class="med__glow" aria-hidden="true"></div>
        <div class="med__stage med__stage--video">
          <video
            v-if="vidList[vidIndex]"
            ref="vidEl"
            :src="streamUrl('/api/stream?vpath=' + encodeURIComponent(vidList[vidIndex]!.path))"
            autoplay
            playsinline
            @timeupdate="onVidTime"
            data-testid="media-inline-video"
          ></video>
        </div>
        <div class="med__track">
          <span class="med__name" :title="vidList[vidIndex]?.name">{{ vidList[vidIndex]?.name ?? '未选择视频' }}</span>
          <span class="med__meta">{{ vidList[vidIndex] ? fmtSize(vidList[vidIndex].size) : '' }} · {{ vidList[vidIndex] ? vidList[vidIndex].path.split('/').slice(0, -1).pop() : '' }}</span>
          <div class="med__tags">
            <span class="med__tag">{{ extOf(vidList[vidIndex]?.name) }}</span>
            <span class="med__tag">{{ fmtTime(vidList[vidIndex]?.modTime) }}</span>
          </div>
        </div>
        <div class="med__progress">
          <span class="med__time">{{ fmtClock(vidCur) }}</span>
          <input class="med__seek" type="range" min="0" :max="vidDur || 0" step="0.5" :value="vidSeek" @input="vidSeekInput" />
          <span class="med__time">{{ fmtClock(vidDur) }}</span>
        </div>
        <div class="med__controls">
          <button type="button" class="med__ctl" :disabled="vidIndex === 0" title="上一部" @click="vidIndex--">
            <LnIcon name="chevron-left" :size="16" />
          </button>
          <button type="button" class="med__ctl med__ctl--main" :title="vidPlaying ? '暂停' : '播放'" @click="vidToggle">
            <LnIcon :name="vidPlaying ? 'pause' : 'play'" :size="18" />
          </button>
          <button type="button" class="med__ctl" :disabled="vidIndex >= vidList.length - 1" title="下一部" @click="vidIndex++">
            <LnIcon name="chevron-right" :size="16" />
          </button>
          <span class="med__ctl-count">{{ vidIndex + 1 }} / {{ vidList.length }}</span>
        </div>
      </div>
      <aside class="med__split-list">
        <div class="med__listcard">
          <div class="med__listcard-head">
            <span class="med__listcard-title">播放列表</span>
            <button type="button" class="med__listnew" @click="plNewOpen = true">
              <LnIcon name="plus" :size="13" /> 新建播单
            </button>
          </div>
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
          <div class="med__listrows">
            <button
              v-for="row in filteredPlayerList"
              :key="row.path"
              type="button"
              class="med__listrow"
              :class="{ on: row.path === vidList[vidIndex]?.path }"
              @click="vidIndex = vidList.findIndex((x) => x.path === row.path)"
            >
              <span class="med__listrow-name">{{ row.name }}</span>
              <span class="med__listrow-folder">{{ row.path.split('/').slice(0, -1).pop() }}</span>
            </button>
            <p v-if="!filteredPlayerList.length" class="med__listempty">这个筛选下没有内容。</p>
          </div>
        </div>
      </aside>
    </div>

<!-- 页内图片查看器:参照音乐播放界面——左查看卡、右查看列表 -->
        <!-- 页内图片查看器:参照音乐播放界面——左查看卡、右查看列表 -->
    <div v-if="imgOpen" class="med__hero" data-testid="media-viewer-inline">
      <div class="med__player-bar">
        <button class="media__back" type="button" @click="imgOpen = false">
          <LnIcon name="chevron-left" :size="15" /> 返回媒体库
        </button>
        <span class="med__player-hint">图片查看界面 · {{ lib ? lib : '全部存储库' }}</span>
      </div>
      <div class="med__player-card">
        <div class="med__glow" aria-hidden="true"></div>
        <div class="med__stage med__stage--img">
          <img
            v-if="imgList[imgIndex]"
            :src="rawUrl(imgList[imgIndex]!.path)"
            alt=""
            data-testid="media-inline-image"
          />
        </div>
        <div v-if="imgList.length" class="med__thumbstrip">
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
          <span class="med__name" :title="imgList[imgIndex]?.name">{{ imgList[imgIndex]?.name ?? '未选择图片' }}</span>
          <span class="med__meta">{{ imgList[imgIndex] ? fmtSize(imgList[imgIndex].size) : '' }} · {{ imgList[imgIndex] ? imgList[imgIndex].path.split('/').slice(0, -1).pop() : '' }}</span>
          <div class="med__tags">
            <span class="med__tag">{{ extOf(imgList[imgIndex]?.name) }}</span>
            <span class="med__tag">{{ fmtTime(imgList[imgIndex]?.modTime) }}</span>
          </div>
        </div>
        <div class="med__controls">
          <button type="button" class="med__ctl" :disabled="imgIndex === 0" title="上一张" @click="imgIndex--">
            <LnIcon name="chevron-left" :size="16" />
          </button>
          <button type="button" class="med__ctl med__ctl--main" title="查看原图" @click="imgFull">
            <LnIcon name="maximize" :size="18" />
          </button>
          <button type="button" class="med__ctl" :disabled="imgIndex >= imgList.length - 1" title="下一张" @click="imgIndex++">
            <LnIcon name="chevron-right" :size="16" />
          </button>
          <span class="med__ctl-count">{{ imgIndex + 1 }} / {{ imgList.length }}</span>
        </div>
      </div>
      <aside class="med__split-list">
        <div class="med__listcard">
          <div class="med__listcard-head">
            <span class="med__listcard-title">查看列表</span>
            <button type="button" class="med__listnew" @click="plNewOpen = true">
              <LnIcon name="plus" :size="13" /> 新建播单
            </button>
          </div>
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
          <div class="med__listrows">
            <button
              v-for="row in filteredPlayerList"
              :key="row.path"
              type="button"
              class="med__listrow"
              :class="{ on: row.path === imgList[imgIndex]?.path }"
              @click="imgIndex = imgList.findIndex((x) => x.path === row.path)"
            >
              <span class="med__listrow-name">{{ row.name }}</span>
              <span class="med__listrow-folder">{{ row.path.split('/').slice(0, -1).pop() }}</span>
            </button>
            <p v-if="!filteredPlayerList.length" class="med__listempty">这个筛选下没有内容。</p>
          </div>
        </div>
      </aside>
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
        <div v-for="g in groups" :key="g.key" class="mgroup">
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
          <div v-if="groupCollapsible(g) && collapsed.has(g.key)" class="media__row">
            <div v-for="it in g.items.slice(0, gridCols)" :key="it.h.path" class="mcard" @click="openGroup(g, it.h.path)">
              <div class="mcard__thumb">
                <img decoding="async" v-if="isThumbable(it.h)" :src="thumbUrl(it.h.path, 240)" loading="lazy" fetchpriority="low" alt="" @error="thumbFailedOnce(it.h.path)">
                <LnIcon v-else :name="type === 'audio' ? 'music' : fileKind(it.h.name) === 'video' ? 'video' : 'image'" :size="30" />
                <span v-if="type !== 'image'" class="mcard__play"><LnIcon name="play" :size="22" /></span>
              </div>
              <div class="mcard__label">
                <span class="mcard__name" :title="it.h.name">{{ it.h.name }}</span>
              </div>
            </div>
          </div>
          <div v-else class="media__grid" :class="{ 'media__grid--virtual': denseGrid }">
            <div v-for="it in g.items" :key="it.h.path" class="mcard" @click="openGroup(g, it.h.path)">
              <div class="mcard__thumb">
                <img decoding="async" v-if="isThumbable(it.h)" :src="thumbUrl(it.h.path, 240)" loading="lazy" fetchpriority="low" alt="" @error="thumbFailedOnce(it.h.path)">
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
            <button class="dup__btn" type="button" @click="openFolder(f)">所在文件夹</button>
            <button class="dup__btn" type="button" @click="download(f)">下载</button>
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
/* 收起预览固定一行:5 个文件 + 展开磁贴,窄屏等比压缩不换行 */
.media__row { display: flex; gap: var(--sp-3); overflow: hidden; }
.media__row > .mcard { flex: 1 1 0; min-width: 0; }
.media__row > .mgroup__expand { flex: 0 0 130px; align-self: stretch; }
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
.dup__btn { flex: none; font-size: var(--fs-xs); padding: 4px 8px; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-sm); color: var(--l-text); }
.dup__btn:hover { border-color: var(--l-primary); color: var(--l-primary); }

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

/* 媒体库内嵌播放 / 查看界面(视频、图片共用一套「影院」版式) */
.med__hero {
  display: grid;
  grid-template-columns: minmax(340px, 5fr) minmax(380px, 7fr);
  gap: var(--sp-3);
  align-items: stretch;
}
@media (max-width: 900px) {
  .med__hero { grid-template-columns: 1fr; }
}
.med__player-card {
  position: relative;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  padding: var(--sp-5);
  border-radius: var(--radius-xl);
  background: var(--l-surface);
  background: linear-gradient(165deg, color-mix(in srgb, var(--l-primary) 9%, var(--l-surface)), var(--l-surface) 58%);
}
.med__glow {
  position: absolute;
  top: -42%;
  left: 50%;
  width: 340px;
  height: 340px;
  transform: translateX(-50%);
  border-radius: 50%;
  background: radial-gradient(circle, rgb(40 91 200 / 0.30), transparent 70%);
  background: radial-gradient(circle, color-mix(in srgb, var(--l-primary) 30%, transparent), transparent 70%);
  filter: blur(8px);
  pointer-events: none;
}
.med__stage {
  position: relative;
  z-index: 1;
  display: grid;
  place-items: center;
  min-height: 240px;
}
.med__stage--video {
  background: radial-gradient(circle at 50% 40%, #1b1b20, #0a0a0c 72%);
  border-radius: var(--radius-lg);
}
.med__stage--video video {
  width: 100%;
  max-height: 56vh;
  border-radius: var(--radius-md);
  box-shadow: 0 18px 42px rgb(0 0 0 / 55%);
  background: #000;
}
.med__stage--img {
  background:
    linear-gradient(45deg, rgb(128 128 128 / 0.08) 25%, transparent 25%, transparent 75%, rgb(128 128 128 / 0.08) 75%) 0 0 / 18px 18px,
    linear-gradient(45deg, rgb(128 128 128 / 0.08) 25%, transparent 25%, transparent 75%, rgb(128 128 128 / 0.08) 75%) 9px 9px / 18px 18px,
    var(--l-surface-high);
  border-radius: var(--radius-lg);
}
.med__stage--img img {
  max-width: 100%;
  max-height: 56vh;
  border-radius: var(--radius-md);
  box-shadow: 0 14px 34px rgb(15 23 42 / 0.28);
  box-shadow: 0 14px 34px color-mix(in srgb, var(--l-ink) 28%, transparent);
}
.med__track { position: relative; z-index: 1; display: flex; flex-direction: column; align-items: center; gap: 4px; max-width: 100%; }
.med__name { font-size: var(--fs-title); font-weight: var(--fw-bold); letter-spacing: -0.01em; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 100%; }
.med__meta { font-size: var(--fs-sm); color: var(--l-text-dim); letter-spacing: 0.02em; }
.med__tags { display: flex; align-items: center; gap: var(--sp-2); margin-top: var(--sp-1); flex-wrap: wrap; justify-content: center; }
.med__tag { font-size: var(--fs-xs); color: var(--l-text-dim); padding: 1px 8px; border-radius: var(--radius-pill); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }
.med__progress { position: relative; z-index: 1; display: flex; align-items: center; gap: var(--sp-2); width: 100%; }
.med__time { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; min-width: 40px; text-align: center; }
.med__seek { flex: 1; height: 5px; accent-color: var(--l-primary); cursor: pointer; }
.med__controls { position: relative; z-index: 1; display: flex; align-items: center; gap: var(--sp-4); }
.med__ctl { width: 40px; height: 40px; display: inline-flex; align-items: center; justify-content: center; border-radius: 50%; color: var(--l-text-dim); transition: color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease); }
.med__ctl:hover { color: var(--l-text); background: var(--l-surface-high); }
.med__ctl--main {
  width: 62px;
  height: 62px;
  background: var(--l-primary);
  background: linear-gradient(145deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 68%, #000));
  color: var(--l-on-primary);
  box-shadow: 0 10px 26px rgb(40 91 200 / 0.42);
  box-shadow: 0 10px 26px color-mix(in srgb, var(--l-primary) 42%, transparent);
}
.med__ctl--main:hover { color: var(--l-on-primary); background: var(--l-primary); filter: brightness(1.06); transform: scale(1.03); }
.med__ctl-count { font-size: var(--fs-sm); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.med__player { display: flex; flex-direction: column; gap: var(--sp-3); padding-bottom: var(--sp-4); }
.med__player-bar { display: flex; align-items: center; gap: var(--sp-3); }
.med__player-hint { font-size: var(--fs-xs); color: var(--l-text-dim); }
.med__player-title {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  overflow: hidden;
  font-size: var(--fs-sm);
  font-weight: var(--fw-semibold);
  color: var(--l-text);
  white-space: nowrap;
}
.med__player-title > span, .med__player-title { white-space: nowrap; }
.med__player-title :deep(svg) { flex: none; color: var(--l-primary); }
.med__player-count-pill {
  flex: none;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  background: var(--l-surface-high);
  padding: 2px 10px;
  border-radius: 999px;
}
.med__player-stage {
  display: flex;
  border-radius: var(--radius-lg);
  overflow: hidden;
}
/* 视频:暗色影院底,画面居中投影 */
.med__player-stage--video {
  padding: var(--sp-3);
  background: radial-gradient(120% 100% at 50% 0%, rgb(26 34 48) 0%, rgb(8 11 17) 72%);
}
.med__player-stage--video video {
  display: block;
  width: 100%;
  max-height: 62vh;
  object-fit: contain;
  border-radius: var(--radius-md);
  box-shadow: 0 14px 34px rgb(0 0 0 / 0.5);
}
/* 图片:棋盘底衬出透明区域,画面带轻投影 */
.med__player-stage--img {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 240px;
  padding: var(--sp-3);
  background-color: var(--l-surface-2, var(--l-surface));
  background-image:
    linear-gradient(45deg, rgb(0 0 0 / 0.04) 25%, transparent 25%, transparent 75%, rgb(0 0 0 / 0.04) 75%),
    linear-gradient(45deg, rgb(0 0 0 / 0.04) 25%, transparent 25%, transparent 75%, rgb(0 0 0 / 0.04) 75%);
  background-size: 18px 18px;
  background-position: 0 0, 9px 9px;
}
.med__player-stage--img img {
  display: block;
  max-width: 100%;
  max-height: 68vh;
  object-fit: contain;
  border-radius: var(--radius-md);
  box-shadow: var(--sh-3);
}
/* 上一部 / 下一部:与顶栏同款的分段胶囊 */
.med__player-nav--seg {
  display: flex;
  gap: var(--sp-2);
  padding: 3px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
}
.med__navbtn {
  flex: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: calc(var(--touch-target) - 12px);
  border: 0;
  border-radius: calc(var(--radius-md) - 4px);
  background: transparent;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.med__navbtn:hover:not(:disabled) { background: var(--l-surface); color: var(--l-text); }
.med__navbtn:disabled { opacity: 0.4; cursor: default; }
.med__navcount {
  flex: none;
  min-width: 64px;
  text-align: center;
  font-size: var(--fs-sm);
  font-weight: var(--fw-semibold);
  color: var(--l-text);
  font-variant-numeric: tabular-nums;
}

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .med__h1 { font-size: var(--fs-xl); }
}


.media__input {
  width: 100%;
  padding: 9px 12px;
  border-radius: 10px;
  border: 1px solid var(--ln-border, #e5e7eb);
  background: var(--ln-surface, #fff);
  color: var(--ln-text, #111);
  font-size: 13.5px;
  outline: none;
}
.media__input:focus { border-color: var(--ln-primary, #4f46e5); box-shadow: 0 0 0 3px rgba(79, 70, 229, 0.12); }
/* ===== 播放器 / 查看器:左右分栏(左观看、右列表)+ 高级感 ===== */
.med__player--split { min-height: 480px; }
.med__split {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(300px, 380px);
  gap: var(--sp-4);
  align-items: stretch;
  min-height: 0;
}
.med__split-stage { display: flex; flex-direction: column; gap: var(--sp-2); min-width: 0; }
.med__split-list { display: flex; min-width: 0; }
.med__listcard {
  flex: 1;
  display: flex; flex-direction: column; gap: var(--sp-2);
  padding: var(--sp-3);
  border-radius: 14px;
  border: 1px solid rgba(255, 255, 255, 0.08);
  background: rgba(255, 255, 255, 0.04);
  backdrop-filter: blur(10px);
  min-height: 0;
  overflow: hidden;
}
.med__listcard-head { display: flex; align-items: center; justify-content: space-between; }
.med__listcard-title { font-size: 13px; font-weight: 650; color: rgba(255, 255, 255, 0.9); letter-spacing: 0.02em; }
.med__listnew {
  display: inline-flex; align-items: center; gap: 4px;
  padding: 4px 10px; border-radius: 8px;
  border: 1px dashed rgba(255, 255, 255, 0.25);
  background: transparent; color: #a5b4fc;
  font-size: 12px; cursor: pointer;
}
.med__listnew:hover { background: rgba(255, 255, 255, 0.08); }
.med__chips { display: flex; flex-wrap: wrap; gap: 6px; }
.med__chip {
  padding: 4px 10px; border-radius: 999px;
  border: 1px solid rgba(255, 255, 255, 0.14);
  background: rgba(255, 255, 255, 0.05);
  color: rgba(255, 255, 255, 0.75);
  font-size: 11.5px; cursor: pointer;
  transition: background 0.15s, color 0.15s, box-shadow 0.15s;
}
.med__chip:hover { background: rgba(255, 255, 255, 0.1); }
.med__chip.on {
  background: var(--ln-primary, #4f46e5);
  border-color: transparent; color: #fff;
  box-shadow: 0 2px 10px rgba(79, 70, 229, 0.45);
}
.med__listrows { flex: 1; overflow-y: auto; display: flex; flex-direction: column; gap: 2px; min-height: 0; }
.med__listrow {
  display: flex; align-items: center; justify-content: space-between; gap: 8px;
  padding: 7px 10px; border-radius: 9px;
  border: 1px solid transparent; background: transparent;
  color: rgba(255, 255, 255, 0.85); font-size: 12.5px;
  cursor: pointer; text-align: left;
}
.med__listrow:hover { background: rgba(255, 255, 255, 0.07); }
.med__listrow.on {
  background: rgba(255, 255, 255, 0.12);
  border-color: rgba(255, 255, 255, 0.18);
  color: #fff;
  box-shadow: inset 3px 0 0 var(--ln-primary, #4f46e5);
}
.med__listrow-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.med__listrow-folder { flex-shrink: 0; font-size: 11px; color: rgba(255, 255, 255, 0.45); }
.med__listempty { padding: 14px; text-align: center; font-size: 12px; color: rgba(255, 255, 255, 0.5); }
.med__thumbstrip {
  display: flex; gap: 6px; overflow-x: auto;
  padding: 4px; border-radius: 10px;
  background: rgba(255, 255, 255, 0.04);
}
.med__thumbstrip-item {
  flex-shrink: 0; width: 64px; height: 64px;
  border-radius: 8px; overflow: hidden;
  border: 2px solid transparent; padding: 0;
  cursor: pointer; background: rgba(255, 255, 255, 0.06);
}
.med__thumbstrip-item img { width: 100%; height: 100%; object-fit: cover; display: block; }
.med__thumbstrip-item.on {
  border-color: var(--ln-primary, #4f46e5);
  box-shadow: 0 0 0 2px rgba(79, 70, 229, 0.25);
}
@media (max-width: 900px) {
  .med__split { grid-template-columns: 1fr; }
}
</style>
