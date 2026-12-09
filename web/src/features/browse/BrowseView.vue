<script setup lang="ts">
// 文件浏览:列表/网格、面包屑、排序筛选、多选批量操作、内部拖拽移动、
// 整窗拖入上传、分块上传管理器、新建/改名/删除/详情、目标目录选择。
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import { type MenuItem } from '@/components/ui/LnMenu.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import Breadcrumb from './Breadcrumb.vue'
import DetailPanel from './DetailPanel.vue'
import FileGrid from './FileGrid.vue'
import FileList from './FileList.vue'
import FileToolbar from './FileToolbar.vue'
import ScopeRail from './ScopeRail.vue'
import ViewSeg from './ViewSeg.vue'
import { useDetailPanel } from './useDetailPanel'
import { useComboDrill } from './useComboDrill'
import { useBrowseBatch } from './useBrowseBatch'
import type { AggAction, AggRow, AggScope } from './agg'
import { aggActionList, dirOfRow, pathInLib } from './agg'
import LibraryGrid from './LibraryGrid.vue'
import { overview, type OverviewResp } from '@/api/modules/storage'
import { useAuthStore } from '@/stores/auth'
import { favoritesList, favoritesAdd, favoritesRemove, favoritesListPage } from '@/api/modules/favorites'
import { collectionCreate, collectionDelete, collectionsListPage } from '@/api/modules/collection'
import { favFoldersAdd, favFoldersCreate, favFoldersList, type FavFolder } from '@/api/modules/favorites'
import { sharesDelete, sharesListPage, sharesUpdate, shareQrUrl } from '@/api/modules/shares'
import { trashDelete, trashEmpty, trashList, trashListPage, trashRestore } from '@/api/modules/trash'
import { splitVPath as splitFavVPath } from '@/api/modules/favorites'
import SelectionBar from './SelectionBar.vue'
import { defineAsyncComponent } from 'vue'
const FolderPickModal = defineAsyncComponent(() => import('./FolderPickModal.vue'))
import { useBrowseStore, type SortKey } from '@/stores/browse'
import { useUploadStore } from '@/stores/upload'
import { useTaskStore } from '@/stores/tasks'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { useVaultStore } from '@/stores/vault'
import { useAppStore } from '@/stores/app'
import { toast, toastAction } from '@/stores/toast'
import { jumpVPath, parseJumpPath } from '@/lib/vpathJump'
import { conflictNames, resolveUploadConflicts, type ConflictMode } from '@/lib/uploadConflict'
import { formatAgo } from '@/lib/recentDirs'
import { aggEmptyCopy, filterAggRows, sortAggRows, type AggFilterKind } from './aggRows'
import { aggDeleteAction, aggDetailQuery, aggRowIndexById, aggStepCursor } from './aggNav'
import { coverUrlOf, resetCollageBudget } from './useCover'
import { filterTrashRows, TRASH_TIME_OPTIONS, trashLibs, trashTimeSince, type TrashTimeRange } from './trashFilter'
import { selectedVPaths, summarizeBatchResult } from './aggBatch'
import { remainHeader, remainText as trashRemain, remainTier, trashPolicyText as trashPolicy } from './trashPolicy'
import type { SelBarAction } from './selBar'
import { VIRTUAL_MIN, virtualWindow, nextCursorIndex, cursorRange } from './browseMath'
import { dirQueryOf, normalizeDirPath, sameQuery } from './browseRoute'
import { useRecentDirs } from './useRecentDirs'
import { useAggSelection } from './useAggSelection'
import AggScopeView from './AggScopeView.vue'
import AggCard from './AggCard.vue'
import ShareCard from './ShareCard.vue'
import TrashRow from './TrashRow.vue'
import ComboView from '@/features/combo/ComboView.vue'
import type { ComboMediaPayload } from '@/features/combo/ComboView.vue'
import * as filesApi from '@/api/modules/files'
import { shareSpaceFile } from '@/api/modules/space'
import { newClientId } from '@/lib/space'
import { askConfirm } from '@/lib/confirm'
import { vaultImport, vaultImportAsync } from '@/api/modules/vault'
const CollectionPickModal = defineAsyncComponent(() => import('@/features/collection/CollectionPickModal.vue'))
const FavFolderPickModal = defineAsyncComponent(() => import('@/features/favorites/FavFolderPickModal.vue'))
const ShareCreateModal = defineAsyncComponent(() => import('@/features/shares/ShareCreateModal.vue'))
const ZipPreviewModal = defineAsyncComponent(() => import('./ZipPreviewModal.vue'))
import type { KindHit, LsEntry } from '@/api/modules/files'
import { fileIcon, fileKind, fmtDateTime, fmtSize, fmtTime } from '@/lib/format'
import { compareNatural } from '@/lib/naturalSort'
import { isPathMediaHidden } from '@/lib/mediaHide'
import { isArchiveName } from '@/lib/zipPreview'
import { useHotkeys } from '@/lib/hotkeys'

const route = useRoute()
const store = useBrowseStore()
const up = useUploadStore()
const tasks = useTaskStore()
const player = usePlayerStore()
const viewer = useImageViewerStore()
const vaultStore = useVaultStore()
const app = useAppStore()

/** 某虚拟路径当前是否被「不在媒体库展示」隐藏(用于徽标与菜单文案)。 */
function isHidden(vp: string): boolean {
  return isPathMediaHidden(vp, app.libs)
}

// ---------- 路由同步 ----------
// URL → store:支持 ?lib=&path= 直达子目录。库没变但 path 变了(浏览器前进/后退、
// 手动改地址)也要跳,此前只处理「换库」,所以刷新只能回到库根。
watch(
  () => ({ lib: String(route.query.lib ?? ''), path: String(route.query.path ?? '') }),
  (q) => {
    if (!q.lib) return
    const want = normalizeDirPath(q.lib, q.path)
    if (q.lib !== store.libId) {
      void store.open(q.lib, '', want)
      return
    }
    if (want !== store.path) void store.jump(want)
  },
  { immediate: true },
)

// 从总览「继续观看」/ 通知等带 ?play=<vpath> 进来:目录加载后直接打开播放器,
// 进度由 PlayerModal 从 /api/playback 取(跨设备续播)。
let playHandled = ''
watch(
  () => [route.query.play as string, store.entries.length] as const,
  ([vp]) => {
    if (!vp || playHandled === vp) return
    const name = vp.split('/').filter(Boolean).pop() ?? ''
    if (!name) return
    const e = store.viewEntries.find((x) => !x.isDir && x.name === name)
    if (!e) return
    playHandled = vp
    const { play: _drop, ...rest } = route.query
    void router.replace({ query: rest })
    detailEntry.value = e
    activateEntry(e)
  },
)


// ---------- 自动同步 ----------
// 其它设备 / 客户端改动文件时,本页可见状态下静默同步;上传完成后立即刷一次。
// 失败不推翻列表、也不弹整页错误:退避到 8/16/32s,恢复前台立刻重试。
const SYNC_MS = 10000
const SYNC_BACKOFF = [8000, 16000, 32000]
let syncTimer: number | undefined
let uploadSyncTimer: number | undefined
let syncFailures = 0
const seenUploadDone = new Set<string>()

function scheduleSync(delay: number) {
  if (syncTimer !== undefined) window.clearTimeout(syncTimer)
  syncTimer = window.setTimeout(() => {
    syncTimer = undefined
    if (document.visibilityState === 'visible') silentRefresh()
    else scheduleSync(SYNC_MS)
  }, delay)
}

function silentRefresh() {
  if (!store.path || anyDialogOpen()) {
    scheduleSync(SYNC_MS)
    return
  }
  void store.refresh({ silent: true }).then(() => {
    if (store.syncError) {
      const i = Math.min(syncFailures, SYNC_BACKOFF.length - 1)
      syncFailures++
      scheduleSync(SYNC_BACKOFF[i])
    } else {
      syncFailures = 0
      scheduleSync(SYNC_MS)
    }
  })
}

function retrySync() {
  syncFailures = 0
  silentRefresh()
}

function scheduleUploadRefresh() {
  if (uploadSyncTimer !== undefined) return
  uploadSyncTimer = window.setTimeout(() => {
    uploadSyncTimer = undefined
    silentRefresh()
  }, 300)
}

watch(
  () => up.tasks,
  (tasks) => {
    let hit = false
    for (const t of tasks) {
      if (t.status === 'done' && t.dir === store.path && !seenUploadDone.has(t.id)) {
        seenUploadDone.add(t.id)
        hit = true
      }
    }
    if (hit) scheduleUploadRefresh()
  },
)

function onVisibilityChange() {
  if (document.visibilityState !== 'visible') return
  // 后台期间排着的定时器直接作废,回前台立刻刷一次。
  if (syncTimer !== undefined) {
    window.clearTimeout(syncTimer)
    syncTimer = undefined
  }
  silentRefresh()
}

onMounted(() => {
  syncNarrow()
  window.addEventListener('resize', syncNarrow)
  scheduleSync(SYNC_MS)
  document.addEventListener('visibilitychange', onVisibilityChange)
  void loadFavorites()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', syncNarrow)
  if (syncTimer !== undefined) window.clearTimeout(syncTimer)
  if (uploadSyncTimer !== undefined) window.clearTimeout(uploadSyncTimer)
  document.removeEventListener('visibilitychange', onVisibilityChange)
})

// ---------- 全选 / 半选(半选态由 FileToolbar 内部设置) ----------
const allSelected = computed(() => {
  const vps = store.viewEntries
  return vps.length > 0 && vps.every((e) => store.selected.has(store.joinPath(e.name)))
})
const someSelected = computed(() => {
  const vps = store.viewEntries
  return vps.some((e) => store.selected.has(store.joinPath(e.name))) && !allSelected.value
})

// ---------- 键盘导航(↑↓/Home/End/PgUp/PgDn、Shift 扩选、空格预览、u/n/r/v、Alt+←) ----------
const cursor = ref(-1)
// 右侧详情面板:四类详情互斥,统一由 useDetailPanel 收敛成单一状态
const { detailEntry, typeRow, aggRow, detailLib, detailTag, clearDetail } = useDetailPanel<
  LsEntry,
  KindHit,
  AggRow,
  OverviewResp['libs'][number]
>()
/** ≤900px:范围栏以抽屉形式出现 */
const railOpen = ref(false)
/**
 * ≤1180px:详情面板是底部抽屉。此时单击只选中,不自动弹抽屉——
 * 否则抽屉会在双击的两次点击之间盖住目标,双击进目录/进库都点不到。
 * 抽屉由行菜单「详情」或双击后的显式操作打开。
 */
const NARROW_MAX = 1180
const narrow = ref(typeof window !== 'undefined' && window.innerWidth <= NARROW_MAX)
const sheetOpen = ref(false)
/** ≤900px:类型筛选收进「筛选」按钮,工具条只留排序与视图 */
const narrowSm = ref(typeof window !== 'undefined' && window.innerWidth <= 900)
function syncNarrow() {
  narrowSm.value = window.innerWidth <= 900
  void nextTick(syncStatsOffset)
  narrow.value = window.innerWidth <= NARROW_MAX
  if (!narrow.value) sheetOpen.value = false
}

// ---------- 五区布局：左范围栏 / 全部文件聚合 / 右详情 ----------
type RailLib = OverviewResp['libs'][number]
const router = useRouter()
const auth = useAuthStore()
const railLibs = ref<RailLib[]>([])
// 跨库「按类型」视图:数据来自服务端索引(已排除媒体库不可见内容)
const typeKind = ref('')
const typeItems = ref<KindHit[]>([])
const typeTotal = ref(0)
const typeLoading = ref(false)
// 左栏徽标计数(懒加载,失败不打扰)
const counts = ref({
  all: 0,
  libs: {} as Record<string, number>,
  types: {} as Record<string, number>,
  favorites: 0,
  collections: 0,
  shares: 0,
  trash: 0,
})
// 左栏徽标:服务端 /api/counts 一次算完(以前这里是 5 次 by-kind + 4 个列表请求)
let countsSeq = 0
async function loadCounts() {
  const libs: Record<string, number> = {}
  let all = 0
  for (const l of railLibs.value) {
    libs[l.id] = l.files ?? 0
    all += l.files ?? 0
  }
  const seq = ++countsSeq
  try {
    const r = await filesApi.counts()
    // 并发去重:只有最后一次请求的结果落地,避免慢响应把新数字覆盖回旧值
    if (seq !== countsSeq) return
    // 旧服务端不带该字段时按 30 天兜底(与服务端默认值一致);0 必须原样保留。
    trashRetentionDays.value = r.trashRetentionDays ?? 30
    counts.value = {
      all,
      libs,
      types: { ...r.kinds },
      favorites: r.favorites,
      collections: r.collections,
      shares: r.shares,
      trash: r.trash,
    }
  } catch {
    if (seq !== countsSeq) return
    counts.value = { ...counts.value, all, libs }
  }
}
// 写操作后集中刷新:300ms 去抖,连续删除/上传不会各打一次
let countsTimer: ReturnType<typeof setTimeout> | undefined
function scheduleCounts(delay = 300) {
  if (countsTimer) clearTimeout(countsTimer)
  countsTimer = setTimeout(() => {
    countsTimer = undefined
    void loadCounts()
  }, delay)
}
const showDetail = computed(() => !!detailTag.value)
const scopeActive = computed(() => {
  // 聚合范围(收藏/合集/分享/回收站)也要点亮左栏对应项,否则看起来仍停在「全部文件」
  if (aggScope.value) return aggScope.value
  if (typeKind.value) return `type:${typeKind.value}`
  return store.libId ? `lib:${store.libId}` : 'all'
})
const FILTER_LABELS: Record<string, string> = {
  all: '全部', folder: '文件夹', video: '视频', image: '图片', audio: '音乐', doc: '文档', archive: '压缩包', other: '其他',
}
/** 按类型视图:图片/视频直接出缩略图(失败后回退图标)。 */
const typeThumbable = computed(() => typeKind.value === 'image' || typeKind.value === 'video')
const tvThumbFailed = ref<Set<string>>(new Set())
function markTvThumbFailed(vpath: string) {
  const next = new Set(tvThumbFailed.value)
  next.add(vpath)
  tvThumbFailed.value = next
}
const TYPE_LABELS: Record<string, string> = {
  doc: '文档', image: '图片', video: '视频', audio: '音乐', archive: '压缩包', other: '其他文件',
}
function typeLabel(kind: string): string {
  return TYPE_LABELS[kind] ?? '按类型'
}

async function loadRailLibs() {
  try {
    const o = await overview()
    railLibs.value = o.libs ?? []
    scheduleCounts(0)
  } catch {
    railLibs.value = []
  }
  if (aggScope.value) void loadAgg()
}

function clearLib() {
  store.clearSelection()
  store.$patch({ libId: '', libName: '', path: '', entries: [] })
  detailEntry.value = null
  detailLib.value = null
}

function onRailSelect(key: string) {
  railOpen.value = false
  if (key === 'all') {
    typeKind.value = ''
    typeRow.value = null
    clearLib()
    void router.replace({ query: {} })
    return
  }
  if (key.startsWith('lib:')) {
    const lib = railLibs.value.find((x) => x.id === key.slice(4))
    if (lib) {
      store.clearSelection()
      typeKind.value = ''
      typeRow.value = null
      detailLib.value = null
      detailEntry.value = null
      void store.open(lib.id, lib.name)
      void setDirQuery(lib.id, `/${lib.id}`)
    }
    return
  }
  if (key === 'favorites' || key === 'collections' || key === 'shares' || key === 'trash') {
    typeKind.value = ''
    typeRow.value = null
    clearLib()
    aggRow.value = null
    void router.replace({ query: { scope: key } })
    return
  }
  if (key.startsWith('type:')) {
    openTypeScope(key.slice(5))
    void router.replace({ query: { scope: key } })
  }
}

/* ===== 二级范围(我的收藏/我的合集/文件分享/回收站):跨存储库聚合 ===== */
const aggScope = computed<AggScope | ''>(() => {
  const v = String(route.query.scope || '')
  return v === 'favorites' || v === 'collections' || v === 'shares' || v === 'trash' ? v : ''
})
const AGG_META: Record<AggScope, { ic: string; title: string; sub: string }> = {
  favorites: { ic: 'star', title: '我的收藏', sub: '跨存储库聚合' },
  collections: { ic: 'film', title: '我的合集', sub: '跨存储库聚合' },
  shares: { ic: 'link', title: '文件分享', sub: '全部分享链接' },
  trash: { ic: 'trash', title: '回收站', sub: '全部存储库的已删除条目' },
}

/** 聚合范围空态文案(规则见 aggRows.aggEmptyCopy)。
 *  判空必须看「未筛选的全量数据」:收藏可能全在收藏夹里(散落行天然为 0),
 *  也可能被类型/关键词筛成 0 行——这两种都不是「还没有收藏」。 */
const aggEmpty = computed(() => aggEmptyCopy(aggScope.value))
const favHasContent = computed(() => favFolders.value.length > 0 || aggRows.value.length > 0)
const aggHasContent = computed(() =>
  aggScope.value === 'favorites' ? favHasContent.value : aggRows.value.length > 0,
)
const aggEmptyTitle = computed(() => (aggHasContent.value ? '没有匹配的内容' : aggEmpty.value.title))
const aggEmptyHint = computed(() =>
  aggHasContent.value ? '换个类型或关键词试试,当前范围里已经有内容。' : aggEmpty.value.hint,
)
/** 空态出口:每个范围给一个明确的下一步,而不是只有一句「还没有 X」。 */
const aggEmptyCta = computed(() => {
  switch (aggScope.value) {
    case 'favorites': return { label: '去浏览文件', key: 'browse' }
    case 'collections': return { label: '新建合集', key: 'newcoll' }
    case 'shares': return { label: '去创建分享', key: 'browse' }
    case 'trash': return { label: '去我的文件', key: 'browse' }
    default: return null
  }
})
function runAggEmptyCta(): void {
  switch (aggEmptyCta.value?.key) {
    case 'newcoll': openCollectionCreate(); break
    case 'browse': onRailSelect('all'); break
  }
}

/** 收藏范围专属空态:全部收藏都在收藏夹里时,散落区不是「没有内容」——
 *  提示去收藏夹卡片,而不是误导成「没有匹配的内容」。 */
const favEmptyTitle = computed(() => {
  if (!favHasContent.value) return aggEmpty.value.title
  if (looseFavRows.value.length === 0 && aggKind.value === 'all' && !aggKeyword.value) {
    return '收藏都在收藏夹里'
  }
  return '没有匹配的内容'
})
const favEmptyHint = computed(() => {
  if (!favHasContent.value) return aggEmpty.value.hint
  if (looseFavRows.value.length === 0 && aggKind.value === 'all' && !aggKeyword.value) {
    return '点上方收藏夹卡片查看分组内容;散落的收藏会显示在这里。'
  }
  return '换个类型或关键词试试,当前范围里已经有内容。'
})

/** 收藏夹覆盖的虚拟路径:散落收藏 = 不在任何收藏夹里的收藏。 */
const favFolderVpaths = computed(() => {
  const set = new Set<string>()
  for (const f of favFolders.value) for (const e of f.entries ?? []) set.add(e.vpath)
  return set
})
const looseFavRows = computed(() => aggViewRows.value.filter((r) => !r.vpath || !favFolderVpaths.value.has(r.vpath)))

/** 收藏夹封面:取前 4 个图片/视频条目的缩略图做 2×2 拼贴;没有媒体条目就回退文件夹图标。 */
const favFolderCovers = computed(() => {
  const map = new Map<string, string[]>()
  for (const f of favFolders.value) {
    const urls = (f.entries ?? [])
      .filter((e) => !e.isDir && (fileKind(e.name) === 'image' || fileKind(e.name) === 'video'))
      .slice(0, 4)
      .map((e) => filesApi.thumbUrl(e.vpath, 240))
    map.set(f.id, urls)
  }
  return map
})
/** 单张封面失败只隐藏该图,不影响其余拼贴与图标兜底。 */
function hideBrokenImage(e: Event): void {
  const el = e.target as HTMLImageElement | null
  if (el) el.style.display = 'none'
}

/** 收藏夹卡片单击:选中(看详情),双击才下钻。 */
function onFavCardClick(f: FavFolder) {
  aggRow.value = { key: 'favfolder:' + f.id, name: f.name, isDir: true, lib: '', vpath: '', time: 0, size: 0, count: f.count }
}

/** 收藏夹当文件夹用:把内部拖拽的条目直接放进这个收藏夹。 */
const favDropKey = ref('')
function onFavCardDragOver(f: FavFolder, e: DragEvent) {
  if (!isInternalDrag(e)) return
  e.preventDefault()
  if (e.dataTransfer) e.dataTransfer.dropEffect = 'copy'
  favDropKey.value = f.id
}
function onFavCardDragLeave(f: FavFolder) {
  if (favDropKey.value === f.id) favDropKey.value = ''
}
async function onFavCardDrop(f: FavFolder, e: DragEvent) {
  favDropKey.value = ''
  const raw = e.dataTransfer?.getData('application/x-linnaspro-vpaths')
  if (!raw) return
  e.preventDefault()
  let vpaths: string[] = []
  try {
    vpaths = JSON.parse(raw) as string[]
  } catch {
    return
  }
  if (!vpaths.length) return
  try {
    await favFoldersAdd(f.id, vpaths)
    toast(`已把 ${vpaths.length} 项放进「${f.name}」`, 'ok')
    await reloadFavFolders()
    scheduleCounts()
  } catch (err) {
    toast(err instanceof Error ? err.message : '放入收藏夹失败', 'err')
  }
}

/** 详情面板空态:当前范围/目录的摘要 */
const idleSummary = computed(() => {
  if (aggScope.value) {
    // 单次遍历取三个数:原来 filter/filter/reduce 各扫一遍,2000 项就是 6000 次迭代。
    let dirs = 0
    let files = 0
    let bytes = 0
    for (const r of aggRows.value) {
      if (r.isDir) dirs++
      else {
        files++
        bytes += r.size ?? 0
      }
    }
    return { label: aggInfo.value.title, where: aggInfo.value.sub, dirs, files, bytes }
  }
  if (typeKind.value) {
    return {
      label: `${typeLabel(typeKind.value)} · 全部存储库`,
      where: '按类型聚合',
      dirs: 0,
      files: typeItems.value.length,
      bytes: 0,
    }
  }
  if (!store.libId) {
    return { label: '全部文件', where: '全部存储库', dirs: railLibs.value.length, files: 0, bytes: 0 }
  }
  let dirs = 0
  let files = 0
  let bytes = 0
  for (const e of store.entries) {
    if (e.isDir) dirs++
    else {
      files++
      bytes += e.size
    }
  }
  return { label: store.libName, where: store.path || '/', dirs, files, bytes }
})

/** 当前聚合视图的元信息（模板里避免对可空 scope 做索引收窄） */
const aggInfo = computed(() => AGG_META[(aggScope.value ?? 'favorites') as AggScope])
const aggRows = ref<AggRow[]>([])
const aggLoading = ref(false)
/** 聚合列表加载失败文案:空态与失败必须分开,失败要给重试出口。 */
const aggError = ref('')
/** 收藏夹(收藏分组):我的收藏范围内的分组条 + 「加入收藏夹」选择器。
 *  必须声明在 loadAgg 之前:聚合视图 immediate watch 会在 setup 期调用 loadAgg → reloadFavFolders。 */
const favFolders = ref<FavFolder[]>([])
/** 收藏夹小节折叠态(仅视图状态,不持久化——刷新后默认展开,避免用户以为收藏夹丢了)。 */
const favFoldersCollapsed = ref(false)

/** 聚合行也吃同一套排序偏好(规则见 aggRows.sortAggRows)。 */
const aggBaseRows = computed(() => sortAggRows(aggRows.value, store.sortKey, store.sortDir))
/** R03/R04:类型 + 关键词过滤状态。筛选条只改这两个 ref,不改动后端数据。 */
const aggKind = ref<AggFilterKind>('all')
const aggKeyword = ref('')
/** 回收站专属筛选:按库 + 删除时间,与类型/关键词串联(其它 scope 恒为不过滤)。 */
const trashLib = ref('')
const trashTime = ref<TrashTimeRange>('all')
const hasTrashFilter = computed(() => aggScope.value === 'trash' && (!!trashLib.value || trashTime.value !== 'all'))

/** 一次列表请求的筛选快照:缓存、在途合并、深链判定都按它分区,避免旧筛选结果回灌。 */
interface AggQuery { q: string; kind: AggFilterKind; lib: string; from: number }
function currentAggQuery(): AggQuery {
  const trash = aggScope.value === 'trash'
  return {
    q: aggKeyword.value.trim(),
    kind: aggKind.value,
    lib: trash ? trashLib.value : '',
    from: trash ? trashTimeSince(trashTime.value) : 0,
  }
}
function aggQueryKey(sc: AggScope, f: AggQuery): string {
  return [sc, f.kind, f.q.toLowerCase(), f.lib, f.from].join('|')
}
function hasAggQuery(f: AggQuery): boolean {
  return !!(f.q || f.kind !== 'all' || f.lib || f.from)
}

const aggViewRows = computed(() => {
  // 筛选请求失败时保留上一次的结果,并跳过这轮没生效的筛选条件:
  // 否则「关键词没匹配上」的空态会盖住本来还在手上的列表,错误也就无从重试。
  if (aggError.value && aggBaseRows.value.length) return aggBaseRows.value
  const rows = filterAggRows(aggBaseRows.value, aggKind.value, aggKeyword.value)
  return aggScope.value === 'trash'
    ? filterTrashRows(rows, trashLib.value, trashTime.value)
    : rows
})
/** 下拉只列实际有回收站内容的库,避免空选项。 */
const trashLibOptions = computed(() => trashLibs(aggRows.value).map((id) => ({ id, name: libNameOf(id) })))
function onAggKind(k: AggFilterKind): void {
  aggKind.value = k
}
function onAggFilter(v: string): void {
  aggKeyword.value = v
}

/** 服务端时间字段统一为 Unix 秒(见 server/collections.go msThreshold),此处仅把 0/缺省归一为 undefined */
function toSec(t?: number) {
  return t || undefined
}

function libNameOf(id?: string) {
  return railLibs.value.find((l) => l.id === (id || ''))?.name || id || ''
}

/**
 * 聚合范围的行缓存。
 * 以前每次切 scope 都全量重拉:来回切四趟 = 8 个请求 + 4 次 loading 闪烁,
 * 而这段时间列表内容其实没变。现在命中缓存先出内容,超过 TTL 再后台静默刷新。
 */
const AGG_CACHE_TTL = 5 * 60 * 1000
// key = scope|筛选快照:同一范围换筛选不能复用另一组结果。
const aggCache = new Map<string, { rows: AggRow[]; total: number; at: number }>()
const aggTotal = ref(0)
const aggLoadingMore = ref(false)
const aggHasMore = computed(() => !!aggScope.value && aggRows.value.length < aggTotal.value)

function writeAggCache(key: string, rows: AggRow[], total: number): void {
  aggCache.set(key, { rows, total, at: Date.now() })
}

/** 聚合列表每页条数:与「我的收藏 / 回收站」首屏体感对齐,再靠「继续加载」翻页。 */
const AGG_PAGE_SIZE = 50

interface AggPageResult { rows: AggRow[]; total: number }

/** 拉取某个 scope 的一页原始行(不做缓存与 loading 管理)。 */
async function fetchAggRows(sc: AggScope, offset: number, f: AggQuery): Promise<AggPageResult> {
  const page = {
    limit: AGG_PAGE_SIZE,
    offset,
    q: f.q || undefined,
    kind: f.kind === 'all' ? undefined : f.kind,
    lib: f.lib || undefined,
    from: f.from || undefined,
  }
  let rows: AggRow[] = []
  let total = 0
  if (sc === 'favorites') {
    // 收藏夹与散落收藏必须等齐再落地,否则 aggLoading=false 时收藏夹还没回来,
    // 内容区会先闪一帧「还没有收藏」。收藏夹不分页,只在首页等它。
    const [p] = await Promise.all([favoritesListPage(page), offset === 0 ? reloadFavFolders() : Promise.resolve()])
    rows = (p.items ?? []).map((f) => {
      const sp = splitFavVPath(f.vpath)
      return {
        key: f.vpath,
        name: f.name,
        isDir: f.isDir,
        time: toSec(f.addedAt),
        // Q3:列表接口 enrich 的 missing/size 直接透传,角标与封面降级共用。
        size: f.size,
        missing: !!f.missing,
        lib: sp.lib,
        libName: libNameOf(sp.lib),
        path: `/${sp.path}`,
        vpath: f.vpath,
      }
    })
    total = p.total ?? rows.length
  } else if (sc === 'trash') {
    const p = await trashListPage('', page)
    rows = (p.items ?? []).map((t) => ({
      key: t.id,
      name: t.name,
      isDir: t.isDir,
      size: t.size,
      time: toSec(t.trashedAt),
      lib: t.libId,
      libName: libNameOf(t.libId),
      path: t.origPath,
      vpath: t.origPath,
    }))
    total = p.total ?? rows.length
  } else if (sc === 'collections') {
    const p = await collectionsListPage(page)
    rows = (p.items || []).map((c) => {
      const entries = c.entries || []
      // Q3:列表接口已给每个条目补 missing/size;合集行不整卡灰阶,只显示失效计数。
      const missingCount = entries.filter((en) => !!en.missing).length
      return {
        key: c.id,
        name: c.name,
        isDir: true,
        time: toSec(c.updatedAt),
        sub: `${entries.length} 项内容${missingCount ? ` · ${missingCount} 项失效` : ''}`,
        missingCount,
        lines: entries.map((en) => en.vpath),
        collEntries: entries.map((en) => ({ vpath: en.vpath, isDir: !!en.isDir })),
        stats: [
          { label: '条目数', value: `${entries.length} 项` },
          { label: '创建时间', value: fmtTime(toSec(c.createdAt) ?? 0) },
          { label: '更新时间', value: fmtTime(toSec(c.updatedAt) ?? 0) },
        ],
      }
    })
    total = p.total ?? rows.length
  } else {
    const p = await sharesListPage(page)
    rows = (p.items ?? []).map((sh) => {
      const sp = splitFavVPath(sh.vpath)
      const remain = sh.remaining < 0 ? '不限' : `${sh.remaining} 次`
      const guard = [sh.hasPassword ? '密码' : '', sh.oneTime ? '一次性' : '', sh.allowDownload ? '' : '禁下载']
        .filter(Boolean)
        .join(' / ')
      return {
        key: sh.id,
        name: sh.name,
        isDir: sh.isDir,
        time: toSec(sh.createdAt),
        lib: sp.lib,
        libName: libNameOf(sp.lib),
        url: sh.url,
        sub: sh.expired ? '已失效' : `访问 ${sh.visits} · 下载 ${sh.downloads}`,
        chips: [
          sh.expired ? '已失效' : sh.disabled ? '已停用' : sh.hasPassword ? '口令' : '公开',
          ...(sh.oneTime ? ['一次性'] : []),
          ...(sh.allowDownload ? [] : ['禁下载']),
        ],
        fields: [
          { label: '链接', value: sh.url || '—' },
          { label: '有效期', value: sh.expiresAt ? fmtTime(toSec(sh.expiresAt) ?? 0) : '长期有效' },
          {
            label: '下载',
            value: `${sh.downloads} / ${sh.remaining < 0 ? '∞' : sh.remaining}`,
          },
          {
            label: '访问',
            value: sh.lastVisitAt
              ? `${sh.visits} 次 · ${fmtTime(toSec(sh.lastVisitAt) ?? 0)}`
              : `${sh.visits} 次`,
          },
        ],
        stats: [
          { label: '状态', value: sh.expired ? '已失效' : sh.disabled ? '已停用' : '有效' },
          { label: '访问次数', value: `${sh.visits} 次` },
          { label: '下载次数', value: `${sh.downloads} 次` },
          { label: '剩余下载', value: remain },
          { label: '有效期', value: sh.expiresAt ? fmtTime(toSec(sh.expiresAt) ?? 0) : '永久' },
          { label: '最近访问', value: sh.lastVisitAt ? `${fmtTime(toSec(sh.lastVisitAt) ?? 0)} · ${sh.lastVisitIp || '-'}` : '暂无' },
          { label: '访问设备', value: sh.lastVisitUa || '—' },
          { label: '保护', value: guard || '无' },
          { label: '来源', value: sh.vpath },
        ],
      }
    })
    total = p.total ?? rows.length
  }
  return { rows, total }
}

/**
 * 在途请求去重:开页时 scope watch 与 loadRailLibs 都会调 loadAgg,
 * 缓存还没写入就各发一次,同一个 scope 同一页会并发拉两遍。合并成同一个 Promise。
 */
const aggInflight = new Map<string, Promise<AggPageResult>>()
let aggLoadSeq = 0

function fetchAggPageOnce(sc: AggScope, offset: number, f: AggQuery, key: string): Promise<AggPageResult> {
  const ik = `${key}:${offset}`
  const running = aggInflight.get(ik)
  if (running) return running
  const p = fetchAggRows(sc, offset, f).finally(() => aggInflight.delete(ik))
  aggInflight.set(ik, p)
  return p
}

/**
 * 加载当前 scope 的第一页(或命中当前筛选的缓存)。
 * @param opts.force 写操作之后必须传 true:否则会命中旧缓存,删掉的条目还在。
 */
async function loadAgg(opts: { force?: boolean } = {}): Promise<void> {
  const sc = aggScope.value
  if (!sc) { aggRows.value = []; aggTotal.value = 0; aggError.value = ''; return }
  const f = currentAggQuery()
  const key = aggQueryKey(sc, f)
  const seq = ++aggLoadSeq
  const current = () => aggScope.value === sc && aggQueryKey(sc, currentAggQuery()) === key
  const hit = aggCache.get(key)
  if (hit && !opts.force) {
    aggError.value = ''
    aggRows.value = hit.rows
    aggTotal.value = hit.total
    if (Date.now() - hit.at < AGG_CACHE_TTL) return
    // 过期:先让用户看到旧内容,后台静默换新;失败就保持旧数据,不弹错。
    void fetchAggPageOnce(sc, 0, f, key)
      .then((page) => {
        if (seq !== aggLoadSeq || !current()) return
        aggRows.value = page.rows
        aggTotal.value = page.total
        writeAggCache(key, page.rows, page.total)
      })
      .catch(() => {})
    return
  }
  aggLoading.value = true
  try {
    // force 时绕开在途合并:写操作要的是最新数据,不能复用可能已过期的在途请求。
    const page = await (opts.force ? fetchAggRows(sc, 0, f) : fetchAggPageOnce(sc, 0, f, key))
    // 请求在途时切走范围或改了筛选,旧结果一律不落地。
    if (seq !== aggLoadSeq || !current()) return
    aggError.value = ''
    aggRows.value = page.rows
    aggTotal.value = page.total
    writeAggCache(key, page.rows, page.total)
  } catch (e) {
    if (seq !== aggLoadSeq || !current()) return
    const message = e instanceof Error ? e.message : '加载失败'
    aggError.value = message
    toast(message, 'err')
    // 已有列表时保留它,由 AggStatePane 给一条内联错误;首次加载失败才是整块错误态。
    // aggViewRows 在这段时间跳过新筛选,避免「没匹配上」的空态盖住旧数据。
    if (!aggRows.value.length) {
      aggRows.value = []
      aggTotal.value = 0
    }
  } finally {
    if (seq === aggLoadSeq) aggLoading.value = false
  }
}

/** 「继续加载」:把下一页并到当前 scope+筛选;缓存与多选/键盘共用同一份 rows。 */
async function loadMoreAgg(): Promise<void> {
  const sc = aggScope.value
  if (!sc || aggLoading.value || aggLoadingMore.value || !aggHasMore.value) return
  const f = currentAggQuery()
  const key = aggQueryKey(sc, f)
  const seq = aggLoadSeq
  aggLoadingMore.value = true
  try {
    const page = await fetchAggPageOnce(sc, aggRows.value.length, f, key)
    if (seq !== aggLoadSeq || aggScope.value !== sc || aggQueryKey(sc, currentAggQuery()) !== key) return
    const seen = new Set(aggRows.value.map((r) => r.key))
    // 写操作后页码可能整体位移,按 key 去重,避免同一条在两侧各出现一次。
    const fresh = page.rows.filter((r) => !seen.has(r.key))
    aggRows.value = [...aggRows.value, ...fresh]
    aggTotal.value = Math.max(page.total, aggRows.value.length)
    writeAggCache(key, aggRows.value, aggTotal.value)
  } catch (e) {
    if (seq === aggLoadSeq) toast(e instanceof Error ? e.message : '加载失败', 'err')
  } finally {
    aggLoadingMore.value = false
  }
}

/** 筛选变化走服务端:关键词防抖,下拉即时;旧筛选的在途结果由 seq 守卫丢弃。 */
watch([aggKind, aggKeyword, trashLib, trashTime], (_next, _prev, onCleanup) => {
  if (!aggScope.value) return
  const timer = window.setTimeout(() => {
    if (!aggScope.value) return
    aggRow.value = null
    void loadAgg()
  }, 220)
  onCleanup(() => window.clearTimeout(timer))
})

/** 单击聚合卡片:一律只选中(看详情);进入由双击负责(收藏/合集的统一规则)。 */
function onAggCardClick(r: AggRow) {
  aggRow.value = r
  const idx = aggViewRows.value.findIndex((x) => x.key === r.key)
  if (idx >= 0) aggCursor.value = idx
  syncAggDetailQuery(r.key)
  // R02:失效收藏项在列表页点击即给出明确反馈,文案与 embedded 详情页一致。
  if (aggScope.value === 'favorites' && r.missing) toast('文件已不存在(可能被移动或删除)', 'err')
}

/** 在收藏 / 合集里直接看:图片→查看器、视频/音频→播放器,都不离开当前页。 */
function openAggMedia(r: AggRow): boolean {
  if (r.isDir) return false
  const kind = fileKind(r.name)
  if (!['video', 'image', 'audio'].includes(kind)) return false
  const list = aggViewRows.value
    .filter((x) => !x.isDir && fileKind(x.name) === kind)
    .map((x) => ({ path: x.vpath || x.key, name: x.name }))
  const idx = Math.max(0, list.findIndex((x) => (x.path === (r.vpath || r.key))))
  if (!list.length) return false
  if (kind === 'image') viewer.show(list, idx)
  else player.play(list, idx, kind === 'audio' ? 'audio' : 'video')
  return true
}

/** 双击聚合行:收藏里的媒体直接看,文件夹跳到所在目录;回收站/合集/分享提示或跳转 */
function openAggRow(r: AggRow) {
  if (aggScope.value === 'favorites') {
    if (r.missing) { toast('文件已不存在(可能被移动或删除)', 'err'); return }
    if (openAggMedia(r)) return
    if (!r.isDir) {
      window.open(filesApi.rawDownloadUrl(r.vpath || r.key), '_blank', 'noopener')
      return
    }
    void locateAggRow(r)
    return
  }
  if (aggScope.value === 'trash') { toast('用行内「⋯」恢复或彻底删除', 'info'); return }
  if (aggScope.value === 'collections') {
    if (!(r.collEntries?.length ?? 0)) { toast('这个合集还没有内容', 'info'); return }
    // 下钻交给 embedded ComboView:它自带筛选/批量/失效计数/空态 CTA。
    enterComboDrill('collection', r.key)
    return
  }
  openAggStats(r)
}

/** 合集内容弹窗里点某条:关掉弹窗并定位到所在目录。 */
function openCollectionCreate() {
  newCollName.value = ''
  newCollOpen.value = true
}

async function submitCollectionCreate() {
  const name = newCollName.value.trim()
  if (!name) return
  newCollBusy.value = true
  try {
    await collectionCreate(name)
    newCollOpen.value = false
    toast(`已创建合集「${name}」`, 'ok')
    await loadAgg({ force: true })
    scheduleCounts()
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  } finally {
    newCollBusy.value = false
  }
}

// ---------- 聚合行动作:收藏定位 / 回收站恢复与彻底删除 / 合集与分享的复制·统计·撤销 ----------

/** 详情面板里当前聚合行可执行的动作(与行菜单共用同一份描述)。 */
const aggRowActions = computed<AggAction[]>(() =>
  aggScope.value && aggRow.value ? aggActionList(aggScope.value, aggRow.value) : [],
)
/** 聚合行主按钮文案;回收站没有「打开」语义,直接为空。 */
const aggOpenLabel = computed(() => {
  switch (aggScope.value) {
    case 'favorites': return '打开'
    case 'collections': return '合集管理'
    case 'shares': return '分享管理'
    default: return ''
  }
})

function aggMenuItems(r: AggRow): MenuItem[] {
  if (!aggScope.value) return []
  return aggActionList(aggScope.value, r).map((a) => ({ key: a.key, label: a.label, icon: a.icon, danger: a.danger }))
}

/** 定位到所在库:打开目标目录并把命中的条目设为当前光标与详情。 */
async function locateAggRow(r: AggRow) {
  if (!r.lib) { toast('缺少存储库信息,无法定位', 'err'); return }
  const lib = railLibs.value.find((l) => l.id === r.lib)
  if (!lib) { toast('目标存储库不在当前列表中', 'err'); return }
  const inLib = r.vpath ? pathInLib(r.vpath, r.lib) : (r.path || '/')
  const dir = dirOfRow({ ...r, path: inLib })
  pendingReveal.value = r.name
  try {
    await store.open(lib.id, lib.name, dir)
  } catch (e) {
    pendingReveal.value = ''
    toast(e instanceof Error ? e.message : '定位失败', 'err')
    return
  }
  // 必须等路由真正落定:scope 的 watch 会在切换时清空聚合行(连带详情),晚一步设置才不会被覆盖。
  // 深链要带目录路径,不能只写 scope/lib,否则回到库根。
  await setDirQuery(lib.id, dir)
  await nextTick()
  const idx = store.viewEntries.findIndex((e) => e.name === r.name)
  const hit = idx >= 0 ? store.viewEntries[idx] : undefined
  if (hit) {
    ensureRendered(idx)
    cursor.value = idx
    anchor.value = idx
    detailEntry.value = hit
  } else {
    toast(`已打开「${lib.name}${dir}」,但没有找到「${r.name}」`, 'info')
  }
  await nextTick()
  pendingReveal.value = ''
}

/** 聚合范围里的一份数据变了:回收站/收藏/分享计数与当前列表都要跟着刷新。 */
async function refreshAggAfterChange(libId?: string) {
  aggRow.value = null
  // 写操作后必须让缓存失效:loadRailLibs 末尾会再调 loadAgg,
  // 不清缓存的话删掉的条目还会从缓存里被画回来。
  const sc = aggScope.value
  // 写操作后该范围所有筛选组合都失效,不能留着旧页把删掉的条目画回来。
  if (sc) for (const k of Array.from(aggCache.keys())) if (k.startsWith(`${sc}|`)) aggCache.delete(k)
  await loadRailLibs()
  if (libId && libId === store.libId) void store.refresh({ silent: true })
}

/** 恢复弹窗:默认回原位置,也可指定库内目录(FolderPickModal 选)。 */
const restoreOpen = ref(false)
const restoreRows = ref<AggRow[]>([])
function openRestorePicker(rows: AggRow[]): void {
  if (!rows.length) return
  restoreRows.value = rows
  restoreOpen.value = true
}
function restoreOriginal(): void {
  const rows = restoreRows.value
  restoreOpen.value = false
  void doRestoreTrash(rows, '')
}
function restoreToChosen(): void {
  restoreOpen.value = false
  pickMode.value = 'restore'
}

/** 真正执行恢复;dest 为空由服务端回原位置,非空为目标目录虚拟路径。 */
async function doRestoreTrash(rows: AggRow[], dest: string): Promise<void> {
  let ok = 0
  let fail = 0
  for (const r of rows) {
    try {
      await trashRestore(r.key, r.lib || '', dest || undefined)
      ok++
    } catch {
      fail++
    }
  }
  aggSel.clear()
  toast(fail ? `已恢复 ${ok} 项,${fail} 项失败` : `已恢复 ${ok} 项`, fail ? 'err' : 'ok')
  await refreshAggAfterChange()
}

async function restoreAggRow(r: AggRow) {
  openRestorePicker([r])
}

async function unfavoriteAggRow(r: AggRow) {
  try {
    await favoritesRemove(r.vpath || '')
    toast(`已取消收藏:${r.name}`, 'ok')
    favSet.value.delete(r.vpath || '')
    scheduleCounts()
    await refreshAggAfterChange(r.lib)
  } catch (e) {
    toast(e instanceof Error ? e.message : '取消收藏失败', 'err')
  }
}

async function copyAggText(r: AggRow) {
  const isShare = aggScope.value === 'shares'
  const text = isShare && r.url ? `${location.origin}${r.url}` : [r.name, ...(r.lines || [])].join('\n')
  try {
    await navigator.clipboard.writeText(text)
    toast(isShare && r.url ? '链接已复制' : '清单已复制', 'ok')
  } catch {
    toast(`复制失败,请手动复制:${text}`, 'err')
  }
}

function openAggStats(r: AggRow) {
  aggStats.value = {
    title: `${r.name} · ${aggScope.value === 'shares' ? '访问统计' : '统计'}`,
    rows: r.stats || [],
  }
}

/** 改分享码弹窗:把 /s/<code> 的 code 换成自定义值(留空恢复默认 id)。 */
const shareCodeOpen = ref(false)
const shareCodeId = ref('')
const shareCodeValue = ref('')
const shareCodeBusy = ref(false)
/** 分享链接前半段(展示用;真实地址由服务端 /s/<code> 提供)。 */
const shareUrlPrefix = computed(() => (typeof location === 'undefined' ? '/s/' : `${location.origin}/s/`))
function openShareCodeEditor(r: AggRow) {
  shareCodeId.value = r.key
  shareCodeValue.value = (r.url || '').replace(/^\/s\//, '')
  shareCodeOpen.value = true
}
/** 分享二维码:URL 只带 id,由服务端查记录后编码完整链接,分享码不进访问日志。 */
const shareQrOpen = ref(false)
const shareQrTarget = ref<AggRow | null>(null)
const shareQrSrc = computed(() => (shareQrTarget.value ? shareQrUrl(shareQrTarget.value.key) : ''))

async function submitShareCode() {
  if (shareCodeBusy.value) return
  shareCodeBusy.value = true
  try {
    const r = await sharesUpdate(shareCodeId.value, shareCodeValue.value.trim())
    shareCodeOpen.value = false
    toast(r.code ? `分享码已改为 ${r.code}` : '已恢复为默认分享码', 'ok')
    await loadAgg({ force: true })
  } catch (e) {
    toast(e instanceof Error ? e.message : '改分享码失败', 'err')
  } finally {
    shareCodeBusy.value = false
  }
}

async function runAggAction(r: AggRow, key: string) {
  switch (key) {
    case 'locate': await locateAggRow(r); break
    case 'unfav': await unfavoriteAggRow(r); break
    case 'restore': await restoreAggRow(r); break
    case 'copy': await copyAggText(r); break
    case 'editlink': openShareCodeEditor(r); break
    case 'qr': shareQrTarget.value = r; shareQrOpen.value = true; break
    case 'stats': openAggStats(r); break
    case 'purge':
      if (!(await askConfirm({ title: '彻底删除', text: `将永久删除「${r.name}」,无法恢复。`, confirmText: '彻底删除' }))) return
      try {
        await trashDelete(r.key, r.lib || '')
        toast(`已彻底删除:${r.name}`, 'ok')
        await refreshAggAfterChange(r.lib)
      } catch (e) {
        toast(e instanceof Error ? e.message : '彻底删除失败', 'err')
      }
      break
    case 'revoke': {
      const isShare = aggScope.value === 'shares'
      const ok = await askConfirm({
        title: isShare ? '撤销分享' : '撤销合集',
        text: isShare
          ? `撤销后「${r.name}」的链接立即失效。`
          : `将删除合集「${r.name}」;其中的文件不会从存储中删除,只解除归类。`,
        confirmText: isShare ? '撤销' : '删除合集',
      })
      if (!ok) return
      try {
        if (isShare) await sharesDelete(r.key)
        else await collectionDelete(r.key)
        toast(isShare ? `已撤销:${r.name}` : `已删除合集:${r.name}`, 'ok')
        await refreshAggAfterChange()
      } catch (e) {
        toast(e instanceof Error ? e.message : isShare ? '撤销失败' : '删除合集失败', 'err')
      }
      break
    }
  }
}

/** 详情面板里的聚合行动作(当前选中的那一行)。 */
function runAggRowAction(key: string) {
  if (aggRow.value) void runAggAction(aggRow.value, key)
}

/** 清空回收站(全部存储库),走统一确认框。 */
async function emptyTrash() {
  const total = aggRows.value.length
  if (!(await askConfirm({ title: '清空回收站', text: `将永久删除回收站里的 ${total} 项,无法恢复。`, confirmText: '清空' }))) return
  try {
    const res = await trashEmpty('')
    toast(`已清空回收站(${res?.count ?? total} 项)`, 'ok')
    await refreshAggAfterChange()
  } catch (e) {
    toast(e instanceof Error ? e.message : '清空回收站失败', 'err')
  }
}

// ---- 聚合多选:回收站是第一个使用者,与 AggScopeView 共用同一份 Set ----
// 之前 trashSel 是本地 ref、聚合卡片又是单 aggRow,批 2 接批量时会出现两套全选;
// 这里统一收敛到 useAggSelection,模板里的 trashSel 仍是同一个 ref(保持既有写法)。
/** 可批量选择的行:收藏页只选「散落条目」,不把已归入收藏夹的条目算进全选。 */
const aggSelectableRows = computed(() => (aggScope.value === 'favorites' ? looseFavRows.value : aggViewRows.value))
const aggSel = useAggSelection(() => aggSelectableRows.value.map((r) => r.key))
const trashSel = aggSel.selected
const trashAllSelected = aggSel.allSelected
const trashSomeSelected = aggSel.someSelected
/** 供模板读取多选数量(aggSel 是普通对象,模板不会自动解包内部 ref)。 */
const aggSelCount = aggSel.count

/** 过滤后列表变化时丢弃幽灵选中(例如切到「视频」后,之前勾中的文档不应再计入批量)。 */
watch(aggViewRows, () => aggSel.prune())

/** R05:散落收藏批量 vpath 汇总(纯函数见 aggBatch.ts);收藏夹行没有 vpath,自然不会混入。 */
const selectedFavVPaths = computed(() => selectedVPaths(aggViewRows.value, aggSel.selected.value))

/** 批量「加入收藏夹」:复用既有 FavFolderPickModal(它内部走 favFoldersAdd)。 */
function openAggFavPick(): void {
  const vpaths = selectedFavVPaths.value
  if (!vpaths.length) return
  favPickVPaths.value = vpaths.slice()
  favPickOpen.value = true
}

/** 批量「取消收藏」:favoritesRemove 一次一个 vpath,逐个调用并汇总错误。 */
async function batchUnfavorite(): Promise<void> {
  const vpaths = selectedFavVPaths.value
  if (!vpaths.length) return
  const ok = await askConfirm({
    title: '取消收藏',
    text: `将取消收藏选中的 ${vpaths.length} 项,此操作不影响原文件。`,
    confirmText: '取消收藏',
  })
  if (!ok) return
  let done = 0
  let fail = 0
  for (const vp of vpaths) {
    try {
      await favoritesRemove(vp)
      done++
    } catch {
      fail++
    }
  }
  aggSel.clear()
  toast(summarizeBatchResult({ ok: done, fail }, '取消收藏'), fail ? 'err' : 'ok')
  scheduleCounts()
  await loadAgg({ force: true })
}

/** 选中行(按当前过滤后的可见行取,过滤掉的幽灵选中不参与批量)。 */
function selectedAggRows(): AggRow[] {
  return aggViewRows.value.filter((r) => aggSel.selected.value.has(r.key))
}

/**
 * 批量撤销分享 / 删除合集。
 * 两个 scope 语义不同但流程一样(确认 → 逐条调用 → 汇总),共用一套避免再写第三份循环。
 */
async function batchRevoke(): Promise<void> {
  const rows = selectedAggRows()
  if (!rows.length) return
  const isShare = aggScope.value === 'shares'
  const ok = await askConfirm({
    title: isShare ? `撤销 ${rows.length} 个分享` : `删除 ${rows.length} 个合集`,
    text: isShare
      ? `撤销后这 ${rows.length} 个链接立即失效,已发出的二维码与口令一并作废。`
      : `将删除这 ${rows.length} 个合集;其中的文件不会从存储中删除,只解除归类。`,
    confirmText: isShare ? '全部撤销' : '全部删除',
  })
  if (!ok) return
  let done = 0
  let fail = 0
  for (const r of rows) {
    try {
      if (isShare) await sharesDelete(r.key)
      else await collectionDelete(r.key)
      done++
    } catch {
      fail++
    }
  }
  aggSel.clear()
  toast(summarizeBatchResult({ ok: done, fail }, isShare ? '撤销' : '删除合集'), fail ? 'err' : 'ok')
  await refreshAggAfterChange()
  scheduleCounts()
}

/** 批量永久删除回收站条目:trashDelete 一次一个,逐个调用并汇总。 */
async function batchPurgeTrash(): Promise<void> {
  const rows = selectedAggRows()
  if (!rows.length) return
  const ok = await askConfirm({
    title: `永久删除 ${rows.length} 项`,
    text: '这些内容会从磁盘上删除,无法再恢复;未选中的条目不受影响。',
    confirmText: '永久删除',
  })
  if (!ok) return
  let done = 0
  let fail = 0
  for (const r of rows) {
    try {
      await trashDelete(r.key, r.lib || '')
      done++
    } catch {
      fail++
    }
  }
  aggSel.clear()
  toast(summarizeBatchResult({ ok: done, fail }, '永久删除'), fail ? 'err' : 'ok')
  await refreshAggAfterChange()
  scheduleCounts()
}

/** 批量恢复回收站条目(浮条入口;页头不再放选中态按钮)。 */
async function batchRestoreTrash(): Promise<void> {
  await restoreSelectedTrash()
}

/**
 * 四个 scope 的多选动作。以前收藏/回收站各自在页头插按钮、合集和分享干脆没有,
 * 现在统一由这一处按 scope 生成,交给 SelectionBar 渲染。
 */
const aggSelActions = computed<SelBarAction[]>(() => {
  switch (aggScope.value) {
    case 'favorites':
      return [
        { key: 'fav-pick', label: '加入收藏夹', icon: 'star', testid: 'agg-batch-fav-pick' },
        { key: 'unfav', label: '取消收藏', icon: 'x', variant: 'danger', testid: 'agg-batch-unfav' },
      ]
    case 'collections':
      return [{ key: 'revoke', label: '删除合集', icon: 'trash', variant: 'danger', testid: 'agg-batch-revoke' }]
    case 'shares':
      return [{ key: 'revoke', label: '撤销分享', icon: 'x', variant: 'danger', testid: 'agg-batch-revoke' }]
    case 'trash':
      return [
        { key: 'restore', label: '恢复', icon: 'rotate', testid: 'trash-restore-selected' },
        { key: 'purge', label: '永久删除', icon: 'trash', variant: 'danger', testid: 'agg-batch-purge' },
      ]
    default:
      return []
  }
})

function onAggSelAction(key: string): void {
  if (key === 'fav-pick') openAggFavPick()
  else if (key === 'unfav') void batchUnfavorite()
  else if (key === 'revoke') void batchRevoke()
  else if (key === 'restore') void batchRestoreTrash()
  else if (key === 'purge') void batchPurgeTrash()
}

/** 页内下钻:收藏夹 / 合集统一交给 ComboView 的 embedded 模式(方案 §12.3)。
 *  状态与跳转细节在 useComboDrill.ts(URL 是唯一真相,刷新与后退都能对上),
 *  这里只把「容器名从哪来」告诉它。 */
const {
  drill: comboDrill,
  drillName: comboDrillName,
  enter: enterComboDrill,
  close: closeComboDrill,
} = useComboDrill({
  getQuery: () => route.query,
  router,
  nameOf: (kind, id) => (kind === 'favfolder'
    ? favFolders.value.find((f) => f.id === id)?.name ?? ''
    : aggRows.value.find((r) => r.key === id)?.name ?? ''),
})

// store → URL:进入子目录 / 返回上一级 / 面包屑跳转都写回地址栏,刷新与分享链接
// 才能停在同一层。这里用 push 留下历史,浏览器后退由上面的 watch 把目录带回去;
// 若目标与当前 query 相同(说明这次变化就是后退造成的),则什么都不做,避免回环。
// 聚合范围、类型页与合集下钻各有自己的 query 语义,这里一律不接管。
let dirNavSync = false
/** 显式跳转(面包屑/定位/左栏)自己写 query,避免与上面的自动 push 重复留历史。 */
async function setDirQuery(libId: string, path: string): Promise<void> {
  dirNavSync = true
  try {
    await router.replace({ query: dirQueryOf(route.query, libId, path) })
  } finally {
    await nextTick()
    dirNavSync = false
  }
}
watch(
  () => [store.libId, store.path, aggScope.value, typeKind.value, comboDrill.value] as const,
  () => {
    if (dirNavSync || aggScope.value || typeKind.value || comboDrill.value || !store.libId) return
    const next = dirQueryOf(route.query, store.libId, store.path)
    if (sameQuery(next, route.query)) return
    void router.push({ query: next })
  },
)

async function onComboChanged(): Promise<void> {
  await loadAgg({ force: true })
  scheduleCounts()
}
/** 合集/收藏夹里双击媒体:切到媒体库,用 play/list 深链直接进页内播放/查看态。 */
function onComboOpenMedia(p: ComboMediaPayload): void {
  void router.push({
    path: '/media',
    query: { type: p.kind, play: p.path, list: JSON.stringify(p.list) },
  })
}
/** AggScopeView / AggCard 的「更多」事件转发到既有的浮动菜单(不改菜单行为)。 */
function onAggCardMore(payload: { row: AggRow; event: MouseEvent }): void {
  onAggMenu(payload.row, payload.event)
}

/**
 * 回收站保留天数:由 /api/counts 的 trashRetentionDays 下发(0 = 不自动清理)。
 * 曾经写死 30,管理员在设置里改成 7 天后倒计时仍按 30 天算,填 0 时还会显示
 * 一个永远不会到的倒计时——策略只在设置里可见,回收站页面必须读同一份配置。
 */
const trashRetentionDays = ref(0)

function remainText(ts?: number): string {
  return trashRemain(ts, trashRetentionDays.value)
}
/** 回收站策略说明文案:0 时说明不会自动清理,否则给出天数并指到设置页。 */
const trashPolicyText = computed(() => trashPolicy(trashRetentionDays.value))
function toggleTrashSel(key: string): void {
  aggSel.toggle(key)
}
async function restoreSelectedTrash() {
  openRestorePicker(aggViewRows.value.filter((r) => trashSel.value.has(r.key)))
}

watch(() => route.query.scope, () => {
  resetCollageBudget()
  aggRow.value = null
  aggSel.clear()
  // 下钻不用在这里清:scope 换掉时 drill 参数随之消失,comboDrill 是派生值,自己就空了。
  // 筛选条件不跨 scope 携带(收藏的类型筛选不应带到回收站);shell 重组后重建。
  aggKind.value = 'all'
  aggKeyword.value = ''
  trashLib.value = ''
  trashTime.value = 'all'
  if (aggScope.value) void loadAgg()
}, { immediate: true })

function pickLib(l: RailLib) {
  detailEntry.value = null
  detailLib.value = l
}

function enterLib(l: RailLib) {
  clearLib()
  void store.open(l.id, l.name)
  void setDirQuery(l.id, `/${l.id}`)
}

// ---------- 跨库按类型 ----------
async function loadType(kind: string, append = false) {
  typeLoading.value = true
  try {
    const res = await filesApi.filesByKind(kind, {
      limit: 80,
      offset: append ? typeItems.value.length : 0,
    })
    typeItems.value = append ? [...typeItems.value, ...res.items] : res.items
    typeTotal.value = res.total
  } catch (e) {
    if (!append) {
      typeItems.value = []
      typeTotal.value = 0
    }
    toast((e as Error).message || '跨库类型查询失败', 'err')
  } finally {
    typeLoading.value = false
  }
}

function openTypeScope(kind: string) {
  store.clearSelection()
  typeKind.value = kind
  typeRow.value = null
  detailLib.value = null
  detailEntry.value = null
  typeItems.value = []
  typeTotal.value = 0
  void loadType(kind)
}

function activateTypeRow(h: KindHit) {
  const kind = fileKind(h.name)
  const list = [{ path: h.vpath, name: h.name }]
  if (kind === 'image') {
    viewer.show(list, 0)
  } else if (kind === 'video' || kind === 'audio') {
    player.play(list, 0, kind === 'audio' ? 'audio' : 'video')
  } else {
    toast('该类型暂不支持在线预览，可在所在存储库中下载', 'info')
  }
}

// 跳到该文件所在的存储库目录,继续用普通浏览/下载
function revealTypeRow(h: KindHit) {
  const lib = railLibs.value.find((x) => x.id === h.libId)
  if (!lib) return
  typeKind.value = ''
  typeRow.value = null
  const dir = h.dir.replace(new RegExp('^/' + h.libId), '') || '/'
  void store.open(lib.id, lib.name, dir)
}

// ---------- 按类型页键盘导航(与聚合范围同一套手感) ----------
// 类型页此前只能鼠标点:上下键/回车在这里是空操作,而它和聚合范围长得几乎一样。
const typeNavEnabled = computed(
  () =>
    !!typeKind.value && typeItems.value.length > 0 && !typeLoading.value &&
    !anyDialogOpen() && !player.open && !viewer.open && !comboDrill.value,
)
/** 让类型页第 i 项进入可视区:虚拟化后目标行可能还没渲染,先按行高把它滚进窗口。 */
function ensureTypeRendered(i: number): void {
  const el = mainRef.value
  if (!el || !typeVirtualOn.value || i < 0) return
  const row = store.mode === 'grid' ? Math.floor(i / typeCols.value) : i
  const top = row * typeItemH.value
  const view = el.clientHeight || viewH.value
  if (top < el.scrollTop) el.scrollTop = Math.max(0, top - typeItemH.value)
  else if (top + typeItemH.value > el.scrollTop + view) el.scrollTop = top + typeItemH.value - view + typeItemH.value
  scrollTop.value = el.scrollTop
}
function scrollTypeCursorIntoView(vpath: string): void {
  void nextTick(() => {
    const cell = Array.from(document.querySelectorAll<HTMLElement>('[data-type-vpath]')).find(
      (el) => el.dataset.typeVpath === vpath,
    )
    cell?.scrollIntoView({ block: 'nearest' })
  })
}
function setTypeCursor(index: number): void {
  const rows = typeItems.value
  if (!rows.length) return
  const next = Math.max(0, Math.min(index, rows.length - 1))
  typeRow.value = rows[next]
  ensureTypeRendered(next)
  scrollTypeCursorIntoView(rows[next].vpath)
}
function moveTypeCursor(delta: number): void {
  const rows = typeItems.value
  if (!rows.length) return
  const cur = typeRow.value ? rows.findIndex((h) => h.vpath === typeRow.value?.vpath) : -1
  if (cur < 0) {
    setTypeCursor(delta > 0 ? 0 : rows.length - 1)
    return
  }
  const next = cur + delta
  if (next < 0 || next >= rows.length) return
  setTypeCursor(next)
}
useHotkeys(
  () => ({
    ArrowDown: () => moveTypeCursor(1),
    ArrowUp: () => moveTypeCursor(-1),
    Home: () => setTypeCursor(0),
    End: () => setTypeCursor(typeItems.value.length - 1),
    Enter: () => { if (typeRow.value) activateTypeRow(typeRow.value) },
  }),
  { enabled: () => typeNavEnabled.value },
)

// 地址栏 scope=type:xxx 时直接进跨库类型视图(可分享、刷新保持)
watch(
  () => route.query.scope as string,
  (scope) => {
    const s2 = scope ?? ''
    const kind = s2.replace(/^type:/, '')
    if (s2.startsWith('type:') && kind && kind !== typeKind.value) {
      openTypeScope(kind)
    } else if (!s2.startsWith('type:') && typeKind.value) {
      typeKind.value = ''
      typeRow.value = null
    }
  },
  { immediate: true },
)

watch(
  () => auth.token,
  (t) => {
    if (t) void loadRailLibs()
  },
  { immediate: true },
)
// 「定位到所在库」期间不要因为目录切换清空详情(定位完成后由 locateAggRow 负责恢复)。
const pendingReveal = ref('')
watch(() => store.path, () => { if (!pendingReveal.value) detailEntry.value = null })
const anchor = ref(-1)

function anyDialogOpen(): boolean {
  return (
    mkdirOpen.value || renameOpen.value || deleteOpen.value || infoOpen.value ||
    conflictOpen.value || recentOpen.value || collectOpen.value || vaultImportOpen.value ||
    pickMode.value !== null ||
    rowMenu.value !== null ||
    shareOpen.value || zipOpen.value || restoreOpen.value || shareQrOpen.value
  )
}

const navEnabled = computed(
  () =>
    !aggScope.value && !typeKind.value &&
    !store.loading && store.viewEntries.length > 0 && !anyDialogOpen() &&
    !player.open && !viewer.open,
)

// ---------- 大目录虚拟滚动 ----------
// 目录动辄上千项:只渲染可视窗口内的条目,上下用等高占位撑起滚动高度。
// 小目录(≤ VIRTUAL_MIN)仍全量渲染,行为与之前一致(也便于 E2E 直接按 DOM 断言)。
const mainRef = ref<HTMLElement | null>(null)
const scrollTop = ref(0)
const viewH = ref(560)
const itemH = ref(54) // 列表:行高;网格:一行(卡片 + 行间距)的高度
const cols = ref(1)

const virtualOn = computed(() => store.viewEntries.length > VIRTUAL_MIN && !aggScope.value)
// 窗口数学在 browseMath.ts(有单测);这里只把响应式状态喂进去。
const win = computed(() => virtualWindow({
  count: store.viewEntries.length,
  mode: store.mode,
  cols: cols.value,
  scrollTop: scrollTop.value,
  viewH: viewH.value,
  itemH: itemH.value,
  virtualOn: virtualOn.value,
}))
const startIndex = computed(() => win.value.startIndex)
const endIndex = computed(() => win.value.endIndex)
const windowedEntries = computed(() => store.viewEntries.slice(startIndex.value, endIndex.value))
const padTop = computed(() => win.value.padTop)
const padBottom = computed(() => win.value.padBottom)

// ---------- 按类型页虚拟滚动 ----------
// 类型页最多能翻到几千项(每次 80,「加载更多」追加),全量渲染时每行都挂一个
// 320px 缩略图,滚起来既掉帧又打满缩略图接口。这里复用同一套窗口数学:
// 只渲染可视区 ± overscan,缩略图请求量随之被自然限流(不再需要额外的并发闸门)。
const typeItemH = ref(54)
const typeCols = ref(1)
const typeVirtualOn = computed(() => !!typeKind.value && typeItems.value.length > VIRTUAL_MIN)
const typeWin = computed(() => virtualWindow({
  count: typeItems.value.length,
  mode: store.mode,
  cols: typeCols.value,
  scrollTop: scrollTop.value,
  viewH: viewH.value,
  itemH: typeItemH.value,
  virtualOn: typeVirtualOn.value,
}))
const typeWindowed = computed(() => typeItems.value.slice(typeWin.value.startIndex, typeWin.value.endIndex))
/** 列表行只显示 34px 小图,没必要拉 320px;网格卡才需要大图。 */
const typeThumbW = computed(() => (store.mode === 'grid' ? 320 : 96))

// 目录总大小提到 computed:早先写在模板里,每次重渲染(选中、移动光标)都要整目录再算一遍。
const totalBytes = computed(() =>
  store.viewEntries.reduce((a, e) => a + (e.isDir ? 0 : e.size), 0),
)
const statsRef = ref<HTMLElement | null>(null)
/** 多选栏的底部偏移:贴着统计行上沿,统计行是 sticky 在滚动区底部,所以要按实测位置算。 */
const selbarOffset = ref(58)
function syncStatsOffset() {
  const el = statsRef.value
  if (!el) return
  const r = el.getBoundingClientRect()
  if (r.height <= 0) return
  selbarOffset.value = Math.max(28, Math.round(window.innerHeight - r.top) + 6)
}

const dirCount = computed(() => store.viewEntries.filter((e) => e.isDir).length)
const fileCount = computed(() => store.viewEntries.length - dirCount.value)
const contentStats = computed(() => {
  if (aggScope.value) return `${aggViewRows.value.length} 项`
  if (typeKind.value) return `${typeItems.value.length} / ${typeTotal.value} 项`
  if (!store.libId) return `${railLibs.value.length} 个存储库`
  if (!dirCount.value) return `${fileCount.value} 个文件 · ${fmtSize(totalBytes.value)}`
  return `文件夹 ${dirCount.value} · 文件 ${fileCount.value} · ${fmtSize(totalBytes.value)}`
})

/** 量行高与列数:行高取自真实渲染的条目,列数取自网格的 grid-template-columns。 */
function measureRows() {
  const el = mainRef.value
  if (!el) return
  if (el.clientHeight > 0) viewH.value = el.clientHeight
  if (typeKind.value) {
    measureTypeRows(el)
    return
  }
  const rowEl = el.querySelector<HTMLElement>(store.mode === 'grid' ? '.feg' : '.fe')
  if (!rowEl) return
  const h = rowEl.offsetHeight
  if (h <= 0) return
  if (store.mode === 'grid') {
    const grid = rowEl.parentElement
    const gap = grid ? parseFloat(getComputedStyle(grid).rowGap || '0') || 0 : 0
    const tracks = grid
      ? getComputedStyle(grid).gridTemplateColumns.split(' ').filter(Boolean).length
      : 1
    cols.value = Math.max(1, tracks)
    itemH.value = h + gap
  } else {
    itemH.value = h + 2 /* .flist 的行间距 */
  }
}

/** 类型页的行高:列表行自带下边框(算在 offsetHeight 里),网格卡要加行间距。 */
function measureTypeRows(el: HTMLElement) {
  const rowEl = el.querySelector<HTMLElement>('.tvrow')
  if (!rowEl) return
  const h = rowEl.offsetHeight
  if (h <= 0) return
  if (store.mode === 'grid') {
    const grid = rowEl.parentElement
    const gap = grid ? parseFloat(getComputedStyle(grid).rowGap || '0') || 0 : 0
    const tracks = grid
      ? getComputedStyle(grid).gridTemplateColumns.split(' ').filter(Boolean).length
      : 1
    typeCols.value = Math.max(1, tracks)
    typeItemH.value = h + gap
  } else {
    typeItemH.value = h
  }
}

let statsRaf = 0
/**
 * 本次渲染处理的目录变化:只在**真正换了目录 / 切了视图**时记滚动位置、回顶部。
 * 定时静默同步 / 删除 / 合并分页只改条数,记下来会把用户往下翻的位置冲掉
 * (表现为「滚条自己跳回上面」),所以那些情况一律不碰滚动。
 */
let dirSwitchPending = false
let restoreTarget: number | null = null
const savedScroll = new Map<string, number>()

let restoreTimer = 0
/**
 * 恢复滚动位置:换目录后列表要等接口返回才渲染,期间浏览器会把 scrollTop 夹回 0。
 * 所以目标位置先挂着(1.5s),被冲掉就再拉回去;用户自己滚轮 / 触摸 / 按键时立刻放弃。
 */
function applyScrollRestore(keep: number) {
  restoreTarget = keep
  const el = mainRef.value
  if (el) {
    el.scrollTop = keep
    scrollTop.value = el.scrollTop
  }
  window.clearTimeout(restoreTimer)
  restoreTimer = window.setTimeout(() => { restoreTarget = null }, 1500)
}
function cancelScrollRestore() {
  restoreTarget = null
  window.clearTimeout(restoreTimer)
}
/** 记下当前目录的滚动位置(在跳转「之前」调用:跳转后列表会被清空,位置就没了)。 */
function rememberScroll() {
  const el = mainRef.value
  if (el) savedScroll.set(scrollKey(), el.scrollTop)
}
function scrollKey(): string {
  return `${store.mode}|${store.typeFilter}|${store.path}`
}

function onMainScroll() {
  const el = mainRef.value
  if (el) {
    // 恢复期内被浏览器夹回 0(列表还在加载)就拉回目标位置
    if (restoreTarget !== null && Math.abs(el.scrollTop - restoreTarget) > 2) {
      el.scrollTop = restoreTarget
      scrollTop.value = el.scrollTop
      return
    }
    scrollTop.value = el.scrollTop
  }
  // 滚动事件里读 getBoundingClientRect 会强制同步布局;合并到下一帧。
  if (!statsRaf) {
    statsRaf = requestAnimationFrame(() => {
      statsRaf = 0
      void nextTick(syncStatsOffset)
    })
  }
}

/** 让第 i 项进入可视区(键盘移动 / 「定位到所在库」使用)。 */
function ensureRendered(i: number) {
  const el = mainRef.value
  if (!el || !virtualOn.value || i < 0) return
  const row = store.mode === 'grid' ? Math.floor(i / cols.value) : i
  const top = row * itemH.value
  const view = el.clientHeight || viewH.value
  if (top < el.scrollTop) el.scrollTop = Math.max(0, top - itemH.value)
  else if (top + itemH.value > el.scrollTop + view) el.scrollTop = top + itemH.value - view + itemH.value
  scrollTop.value = el.scrollTop
}

// 换目录 / 换视图:记住旧位置、回到新目录上次的位置。
// flush:'sync' 很关键:必须在 DOM 重渲染(列表被清空、scrollTop 被浏览器夹到 0)之前读旧 scrollTop。
watch(
  () => [store.mode, store.typeFilter, store.path] as const,
  ([mode, tf, path]) => {
    dirSwitchPending = true
    window.setTimeout(() => { dirSwitchPending = false }, 800)
    const keep = savedScroll.get(`${mode}|${tf}|${path}`) ?? 0
    scrollTop.value = keep
    applyScrollRestore(keep)
  },
  { flush: 'sync' },
)

// 条数变化(静默同步 / 删除 / 合并分页):只重新量行高,绝不碰滚动位置。
watch(
  () => store.viewEntries.length,
  () => {
    void nextTick(() => {
      measureRows()
      if (dirSwitchPending) {
        dirSwitchPending = false
        applyScrollRestore(savedScroll.get(scrollKey()) ?? 0)
      }
    })
  },
)

// 类型页:首批到货 / 切视图 / 「加载更多」都要重新量行高与列数,否则窗口按旧行高算会跳。
watch(
  () => [typeItems.value.length, typeKind.value, store.mode] as const,
  () => { void nextTick(() => measureRows()) },
)
// 换类型 / 换视图:类型页的滚动位置不跨类型沿用,回到顶部(收藏/回收站同理)。
watch(
  () => [typeKind.value, store.mode] as const,
  () => {
    if (!typeKind.value) return
    const el = mainRef.value
    if (el) el.scrollTop = 0
    scrollTop.value = 0
  },
)

let mainRO: ResizeObserver | null = null
onMounted(() => {
  void nextTick(() => {
    measureRows()
    syncStatsOffset()
  })
  if (typeof ResizeObserver !== 'undefined' && mainRef.value) {
    mainRO = new ResizeObserver(() => measureRows())
    mainRO.observe(mainRef.value)
  }
  const keep = savedScroll.get(scrollKey())
  if (keep) applyScrollRestore(keep)
  const main = mainRef.value
  main?.addEventListener('wheel', cancelScrollRestore, { passive: true })
  main?.addEventListener('touchstart', cancelScrollRestore, { passive: true })
  main?.addEventListener('keydown', cancelScrollRestore)
})
onBeforeUnmount(() => {
  cancelScrollRestore()
  const main = mainRef.value
  main?.removeEventListener('wheel', cancelScrollRestore)
  main?.removeEventListener('touchstart', cancelScrollRestore)
  main?.removeEventListener('keydown', cancelScrollRestore)
  mainRO?.disconnect()
  mainRO = null
  if (statsRaf) cancelAnimationFrame(statsRaf)
})

function moveCursor(delta: number, extend = false) {
  const list = store.viewEntries
  if (list.length === 0) return
  const next = nextCursorIndex({ cursor: cursor.value, delta, count: list.length })
  ensureRendered(next)
  cursor.value = next
  if (!extend) {
    anchor.value = next
    return
  }
  if (anchor.value < 0) anchor.value = next
  store.clearSelection()
  const { from, to } = cursorRange(anchor.value, next)
  for (let k = from; k <= to; k++) store.selected.add(store.joinPath(list[k].name))
}

function setCursorAt(i: number, extend = false) {
  const list = store.viewEntries
  if (list.length === 0) return
  const next = Math.max(0, Math.min(i, list.length - 1))
  ensureRendered(next)
  if (extend) {
    moveCursor(next - cursor.value, true)
    return
  }
  cursor.value = next
  anchor.value = next
}

function cursorEntry(): LsEntry | null {
  return store.viewEntries[cursor.value] ?? null
}

function previewCursor() {
  const e = cursorEntry()
  if (e) activateEntry(e)
}

function renameCursor() {
  if (store.readonly) return
  const e = cursorEntry()
  if (!e) return
  renameVPath.value = store.joinPath(e.name)
  renameValue.value = e.name
  renameOpen.value = true
}

useHotkeys(
  () => ({
    ArrowDown: (e) => moveCursor(1, e.shiftKey),
    ArrowUp: (e) => moveCursor(-1, e.shiftKey),
    Home: (e) => setCursorAt(0, e.shiftKey),
    End: (e) => setCursorAt(store.viewEntries.length - 1, e.shiftKey),
    PageDown: (e) => moveCursor(10, e.shiftKey),
    PageUp: (e) => moveCursor(-10, e.shiftKey),
    'alt+ArrowLeft': goUpOne,
    space: () => previewCursor(),
    u: goUpOne,
    n: () => openMkdir(),
    r: () => renameCursor(),
    v: () => store.setPrefs({ mode: store.mode === 'list' ? 'grid' : 'list' }),
    'ctrl+a': () => store.toggleSelectAll(),
  }),
  { enabled: () => navEnabled.value },
)

// Ctrl+L 在空目录 / 聚合范围里也要可用,所以不跟着 navEnabled 走。
useHotkeys(
  () => ({
    'ctrl+l': () => openJump(),
  }),
  { enabled: () => !anyDialogOpen() && !player.open && !viewer.open },
)

// ---------- 聚合范围键盘导航(↑↓ 移动选中 / Enter 打开 / Delete 删除或恢复 / Ctrl+A 全选) ----------
// 与文件浏览共用 useHotkeys 与同一套手感,但作用域互斥:aggNavEnabled 只在四个聚合范围里为真,
// 上面的文件导航已加 !aggScope 条件,两套不会同时抢按键。
const aggCursor = ref(-1)
const aggNavEnabled = computed(
  () =>
    !!aggScope.value && aggViewRows.value.length > 0 && !aggLoading.value &&
    !anyDialogOpen() && !player.open && !viewer.open && !comboDrill.value,
)

function scrollAggCursorIntoView(key: string): void {
  void nextTick(() => {
    const cell = Array.from(document.querySelectorAll<HTMLElement>('[data-agg-key]')).find(
      (el) => el.dataset.aggKey === key,
    )
    cell?.scrollIntoView({ block: 'nearest' })
  })
}

/** 聚合光标落位:同时更新详情选中、深链 id 与滚动位置。 */
function setAggCursor(index: number): void {
  const rows = aggViewRows.value
  if (!rows.length) return
  const next = Math.max(0, Math.min(index, rows.length - 1))
  aggCursor.value = next
  const row = rows[next]
  aggRow.value = row
  syncAggDetailQuery(row.key)
  scrollAggCursorIntoView(row.key)
}

function moveAggCursor(delta: number): void {
  const next = aggStepCursor(aggCursor.value, delta, aggViewRows.value.length)
  if (next < 0) return
  setAggCursor(next)
}

/** 详情深链:?scope=trash&id=xxx 刷新后仍能还原选中行。 */
function syncAggDetailQuery(id: string): void {
  void router.replace({ query: aggDetailQuery(route.query, id) })
}

useHotkeys(
  () => ({
    ArrowDown: () => moveAggCursor(1),
    ArrowUp: () => moveAggCursor(-1),
    Home: () => setAggCursor(0),
    End: () => setAggCursor(aggViewRows.value.length - 1),
    Enter: () => { if (aggRow.value) openAggRow(aggRow.value) },
    Delete: () => {
      if (!aggRow.value || !aggScope.value) return
      void runAggAction(aggRow.value, aggDeleteAction(aggScope.value))
    },
    'ctrl+a': () => aggSel.selectAll(),
  }),
  { enabled: () => aggNavEnabled.value },
)

/** 深链回填:行数据到达后按 id 还原选中;id 无效时清掉参数,不留僵尸链接。 */
watch(
  [() => route.query.id, aggViewRows, aggLoading, aggLoadingMore, aggHasMore],
  ([idRaw, rows, loading, loadingMore, hasMore]) => {
    if (!aggScope.value || loading || loadingMore) return
    const id = String(idRaw ?? '')
    if (!id) return
    const idx = aggRowIndexById(rows, id)
    if (idx < 0) {
      // 深链指向还没翻到的行:未筛选时继续翻页;筛选后的结果集里没有就是没有。
      if (hasMore && !hasAggQuery(currentAggQuery())) { void loadMoreAgg(); return }
      syncAggDetailQuery('')
      return
    }
    if (aggRow.value?.key === id) return
    setAggCursor(idx)
  },
)

// ---------- 排序(列头与工具栏共用同一份状态) ----------
/**
 * 点击列头:同一列切方向,换列时给默认方向
 *(名称按 A→Z,大小/时间按「大/新在前」,符合文件管理器习惯)。
 */
function toggleSort(key: SortKey) {
  if (store.sortKey === key) {
    store.setPrefs({ sortDir: store.sortDir === 'asc' ? 'desc' : 'asc' })
    return
  }
  store.setPrefs({ sortKey: key, sortDir: key === 'name' ? 'asc' : 'desc' })
}

/** 跳到某个库内路径:同库直接换目录,跨库 open;两种都把路径写回 URL。 */
async function goToVPath(libId: string, vpath: string, libName?: string) {
  rememberScroll()
  const lib = railLibs.value.find((l) => l.id === libId)
  if (libId === store.libId) await store.jump(vpath)
  else await store.open(libId, libName || lib?.name || '', vpath)
  await setDirQuery(libId, vpath)
}

// ---------- 最近访问(逻辑在 useRecentDirs,存放本机 localStorage) ----------
const {
  recent,
  recentOpen,
  recentPos,
  recentText,
  toggleRecent,
  openRecent,
  clearRecent,
} = useRecentDirs({
  libId: () => store.libId || '',
  libName: () => store.libName || '',
  path: () => store.path || '',
  libs: railLibs,
  goTo: goToVPath,
  onError: (msg) => toast(msg, 'err'),
})

// ---------- 路径跳转(Ctrl+L) ----------
const pathOpen = ref(false)
const jumpValue = ref('')
const jumpInput = ref<HTMLInputElement | null>(null)

function openJump() {
  jumpValue.value = store.path || ''
  pathOpen.value = true
  void nextTick(() => jumpInput.value?.select())
}

function closeJump() {
  pathOpen.value = false
}

/** 跳到输入的库内路径:同库直接换目录,跨库走 open() 并同步查询串。 */
async function submitJump() {
  const target = parseJumpPath(jumpValue.value, store.libId ?? undefined)
  if (!target) {
    toast('路径不对,例:/lib1/家庭影音', 'err')
    return
  }
  const vpath = jumpVPath(target)
  pathOpen.value = false
  try {
    await goToVPath(target.libId, vpath)
  } catch (e) {
    toast(e instanceof Error ? e.message : '跳转失败', 'err')
    return
  }
  cursor.value = -1
  anchor.value = -1
  detailEntry.value = null
}

// ---------- 弹窗状态 ----------
const mkdirOpen = ref(false)
const mkdirName = ref('')
const creating = ref(false)
const uploading = computed(() => up.hasActivity)
/** 页头写操作:库内使用当前目录,全部文件/类型视图先选择可写目标。 */
const canPageWrite = computed(() => {
  if (aggScope.value || auth.isViewer) return false
  if (store.libId && !typeKind.value) return !store.readonly
  return railLibs.value.some((l) => !l.readOnly && !l.offline)
})
/** 页头标题:聚合范围显示范围名(文件分享 / 回收站…),其余固定「我的文件」。 */
const headTitle = computed(() => (aggScope.value ? aggInfo.value.title : '我的文件'))
/** 页头概要:全部文件 · 存储库根目录汇总 · N 项 · 共 X */
const headSub = computed(() => {
  if (aggScope.value) {
    const n = aggRows.value.length
    return n ? `${aggInfo.value.sub} · ${n} 项` : aggInfo.value.sub
  }
  if (typeKind.value) {
    // 标题已移到工具栏,计数在底部统计行;这里只留一句范围说明,不再重复标题/小字。
    return '按类型聚合 · 全部存储库'
  }
  const libs = railLibs.value
  const sumFiles = libs.reduce((a, l) => a + (l.files || 0), 0)
  const sumUsed = libs.reduce((a, l) => a + (l.totalMB - l.freeMB) * 1024 * 1024, 0)
  if (!store.libId) {
    return `全部文件 · 存储库根目录汇总 · ${sumFiles} 项 · 已用 ${fmtSize(sumUsed)}`
  }
  const lib = libs.find((l) => l.id === store.libId)
  const used = lib ? (lib.totalMB - lib.freeMB) * 1024 * 1024 : 0
  const where = store.path && store.path !== '/' ? store.path : '/'
  return `${store.libName || '存储库'} · ${where} · ${store.entries.length} 项 · 已用 ${fmtSize(used)}`
})

/** 目录内「什么都没匹配到」的说明:把搜索词与类型筛选都说清楚,别让人以为目录真的空了。 */
const dirFilterHint = computed(() => {
  const kw = store.keyword.trim()
  const typeLabel =
    store.typeFilter !== 'all' ? (FILTER_LABELS[store.typeFilter] ?? store.typeFilter) : ''
  const total = store.entries.length
  if (kw && typeLabel) return `已按「${typeLabel}」筛选并搜索「${kw}」,当前目录 ${total} 项里没有匹配的。`
  if (kw) return `已搜索「${kw}」,当前目录 ${total} 项里没有匹配的。`
  return `已按「${typeLabel}」筛选,隐藏了 ${total} 项。`
})
function clearDirFilter() {
  store.setPrefs({ typeFilter: 'all' })
  store.setKeyword('')
}
function openMkdir() {
  if (creating.value || !canPageWrite.value) return
  pendingTarget.value = ''
  if (store.libId && !typeKind.value) mkdirOpen.value = true
  else pickMode.value = 'mkdir'
}
const renameOpen = ref(false)
const renameValue = ref('')
const renameVPath = ref('')
const renameBusy = ref(false)
const deleteOpen = ref(false)
const deleteList = ref<string[]>([])
const pickMode = ref<'move' | 'copy' | 'mkdir' | 'upload' | 'share' | 'restore' | null>(null)
/** 全部文件/类型视图新建或上传时暂存所选目标目录。 */
const pendingTarget = ref('')
watch(mkdirOpen, (open) => {
  if (!open) pendingTarget.value = ''
})
const infoVPath = ref('')
const infoOpen = ref(false)
const infoData = ref<filesApi.InfoResult | null>(null)
/** 行内浮动菜单(定位到点击处) */
// 统一的行内/聚合行浮动菜单:entry 与 agg 二选一,items 在打开时算好(菜单键位与宽度依赖它)。
const rowMenu = ref<{ items: MenuItem[]; x: number; y: number; entry?: LsEntry; agg?: AggRow } | null>(null)

/** 聚合行的统计弹窗(分享访问量 / 合集条目数)。 */
const aggStats = ref<{ title: string; rows: { label: string; value: string }[] } | null>(null)
/** 新建合集弹窗 */
const newCollOpen = ref(false)
const newCollName = ref('')
const newCollBusy = ref(false)

/** 加入合集选择器 */
const collectOpen = ref(false)
const collectVPaths = ref<string[]>([])

/** 收藏夹(收藏分组):我的收藏范围内的分组条 + 「加入收藏夹」选择器 */
const favPickOpen = ref(false)
const favPickVPaths = ref<string[]>([])
const favNewOpen = ref(false)
const favNewName = ref('')
const favNewBusy = ref(false)

/**
 * 收藏夹选择器关闭后统一刷新:无论来自文件列表多选还是聚合批量,列表与左栏计数都跟上。
 * 选择器本身只发 update:open(没有 changed 事件),所以刷新挂在这里。
 */
watch(favPickOpen, (open, wasOpen) => {
  if (wasOpen && !open) {
    aggSel.clear()
    scheduleCounts()
    if (aggScope.value) void loadAgg({ force: true })
  }
})

function openFavPickForSelection() {
  if (store.selectedVPaths.length === 0) return
  favPickVPaths.value = store.selectedVPaths
  favPickOpen.value = true
}

/** 双击收藏夹(或触屏点「打开」):进下钻态,条目加载交给 embedded ComboView。 */
function openFavFolder(f: FavFolder): void {
  enterComboDrill('favfolder', f.id)
}
// 把「我的收藏」里的条目拖到左栏收藏/回收站落点:归入该夹 / 移入回收站(不移动磁盘文件到别处)。
// 必须同时给 ScopeRail 认的 application/x-linnaspro-vpaths(JSON 数组),否则 hasInternalDrag
// 会拒绝投放(方案 §12.5 第 3 条);保留旧 MIME 供其它落点兼容。
function onFavDragStart(r: AggRow, ev: DragEvent) {
  const vp = r.vpath || ''
  if (!vp || !ev.dataTransfer) return
  ev.dataTransfer.effectAllowed = 'copyMove'
  ev.dataTransfer.setData('application/x-linnaspro-vpaths', JSON.stringify([vp]))
  ev.dataTransfer.setData('text/linnas-vpaths', vp)
  ev.dataTransfer.setData('text/plain', vp)
}

function openFavCreate() {
  favNewName.value = ''
  favNewOpen.value = true
}

async function submitFavCreate() {
  const name = favNewName.value.trim()
  if (!name || favNewBusy.value) return
  favNewBusy.value = true
  try {
    const f = await favFoldersCreate(name)
    favNewName.value = ''
    favNewOpen.value = false
    toast(`已创建收藏夹「${f.name}」`, 'ok')
    await reloadFavFolders()
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  } finally {
    favNewBusy.value = false
  }
}

async function reloadFavFolders() {
  try {
    favFolders.value = await favFoldersList()
  } catch {
    favFolders.value = []
  }
}

/** 行菜单「分享」:直接为当前文件 / 文件夹创建分享链接。 */
const shareOpen = ref(false)
const shareTarget = ref({ vpath: '', name: '' })

/** 归档预览 / 安全解压(支持 ZIP / TAR / TAR.GZ / TGZ / GZ)。 */
const zipOpen = ref(false)
const zipTarget = ref({ vpath: '', name: '' })

function onRowMenu(e: LsEntry, ev: MouseEvent) {
  const items = rowMenuItems(e)
  const x = Math.min(ev.clientX, window.innerWidth - 170)
  const y = Math.min(ev.clientY, window.innerHeight - 40 * items.length - 16)
  rowMenu.value = { items, entry: e, x, y }
}

/** 聚合卡片右上角「⋯」:菜单项按当前范围生成,并顺手把该行选进右侧详情。 */
function onAggMenu(r: AggRow, ev: MouseEvent) {
  ev.stopPropagation()
  if (!aggScope.value) return
  const items = aggMenuItems(r)
  if (items.length === 0) return
  aggRow.value = r
  const x = Math.min(ev.clientX, window.innerWidth - 170)
  const y = Math.min(ev.clientY, window.innerHeight - 40 * items.length - 16)
  rowMenu.value = { items, agg: r, x, y }
}

function closeRowMenu() {
  rowMenu.value = null
}

function onMenuSelect(key: string) {
  const menu = rowMenu.value
  closeRowMenu()
  if (menu?.agg) {
    void runAggAction(menu.agg, key)
    return
  }
  const e = menu?.entry
  if (!e) return
  const vp = store.joinPath(e.name)
  switch (key) {
    case 'download':
      void tasks.downloadRaw(vp, e.name, filesApi.rawDownloadUrl(vp))
      break
    case 'zip':
      void tasks.downloadZip([vp], e.isDir ? e.name : '下载')
      break
    case 'fav':
      void toggleFavorite(vp)
      break
    case 'rename':
      renameVPath.value = vp
      renameValue.value = e.name
      renameOpen.value = true
      break
    case 'move':
      pickMode.value = 'move'
      if (!store.selected.has(vp)) store.clearSelection()
      store.selected.add(vp)
      break
    case 'copy':
      pickMode.value = 'copy'
      if (!store.selected.has(vp)) store.clearSelection()
      store.selected.add(vp)
      break
    case 'delete':
      deleteList.value = [vp]
      deleteOpen.value = true
      break
    case 'info':
      // 窄屏没有常驻右栏,「详情」直接拉起底部抽屉(不自动弹,避免盖住双击目标)
      if (narrow.value) {
        detailEntry.value = e
        sheetOpen.value = true
      } else {
        openInfo(vp)
      }
      break
    case 'share':
      shareTarget.value = { vpath: vp, name: e.name }
      shareOpen.value = true
      break
    case 'spaceshare':
      void shareToSpace(vp)
      break
    case 'unzip':
      zipTarget.value = { vpath: vp, name: e.name }
      zipOpen.value = true
      break
    case 'collect':
      collectVPaths.value = [vp]
      collectOpen.value = true
      break
    case 'mediahide':
      void toggleMediaHide(vp)
      break
    case 'vault':
      void startVaultImport([vp])
      break
  }
}

/** 行菜单「分享到对话空间」:把文件作为链接附件发送,不复制、不占空间配额。 */
async function shareToSpace(vp: string) {
  try {
    await shareSpaceFile(vp, newClientId())
    toast('已分享到对话空间', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '分享到对话空间失败', 'err')
  }
}

/** 切换「不在媒体库展示」:成功后刷新库列表以更新徽标与菜单文案。 */
async function toggleMediaHide(vp: string) {
  const hidden = isHidden(vp)
  try {
    const r = await filesApi.mediaHide(vp, !hidden)
    await app.refreshLibs()
    toast(r.hidden ? '已从媒体库隐藏(仍可在搜索 / 浏览访问)' : '已恢复媒体库展示', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

/** 多选批量加入合集。 */
function openCollectForSelection() {
  if (store.selectedVPaths.length === 0) return
  collectVPaths.value = store.selectedVPaths
  collectOpen.value = true
}

// ---------- 移入保险箱 ----------
const vaultImportOpen = ref(false)
const vaultImportPw = ref('')
const vaultImportBusy = ref(false)
const vaultImportList = ref<string[]>([])

async function startVaultImport(vpaths: string[]) {
  if (vpaths.length === 0) return
  vaultImportList.value = vpaths
  await vaultStore.refreshStatus()
  if (!vaultStore.exists) {
    toast('还没有创建保险箱,请先到「保险箱」页创建', 'err')
    return
  }
  if (vaultStore.unlocked) {
    await doVaultImport()
    return
  }
  vaultImportPw.value = ''
  vaultImportOpen.value = true
}

async function doVaultImport() {
  vaultImportBusy.value = true
  try {
    if (!vaultStore.unlocked) await vaultStore.unlock(vaultImportPw.value)
    // 大目录导入改为后台任务:立即返回 taskId,进度在保险箱页底部进度条显示,
    // 不再卡住浏览页;页面切到保险箱即可看到实时进度。
    let count = 0
    let errors: string[] = []
    const r = await vaultImportAsync(vaultStore.vt, vaultImportList.value, '')
    if (r.async && r.taskId) {
      const t = await vaultStore.startImportPoll(r.taskId, `移入保险箱(${vaultImportList.value.length} 项)`)
      count = t?.items?.length ?? r.count
      errors = t?.errors ?? []
    } else {
      const res = await vaultImport(vaultStore.vt, vaultImportList.value, '')
      count = res.count
      errors = res.errors
    }
    if (errors.length) toast(errors[0], 'err')
    else toast(`已移入保险箱:${count} 项`, 'ok')
    vaultImportOpen.value = false
    vaultImportPw.value = ''
    store.clearSelection()
    await store.refresh()
  } catch (e) {
    toast(e instanceof Error ? e.message : '移入保险箱失败', 'err')
  } finally {
    vaultImportBusy.value = false
  }
}

// 我的收藏:按账号保存的 vpath 集合,列表行 ⋯ 菜单里可加入 / 取消。
const favSet = ref<Set<string>>(new Set())
async function loadFavorites() {
  try {
    const items = await favoritesList()
    favSet.value = new Set(items.map((i) => i.vpath))
  } catch {
    // 收藏是增强功能,读失败不影响文件浏览
  }
}
async function toggleFavorite(vp: string) {
  const had = favSet.value.has(vp)
  try {
    const items = had ? await favoritesRemove(vp) : await favoritesAdd(vp)
    favSet.value = new Set(items.map((i) => i.vpath))
    scheduleCounts()
    toast(had ? '已取消收藏' : '已加入收藏', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

function rowMenuItems(e: LsEntry): MenuItem[] {
  const vp = store.joinPath(e.name)
  const hidden = isHidden(vp)
  const isArchive = !e.isDir && isArchiveName(e.name)
  return [
    ...(e.isDir ? [] : [{ key: 'download', label: '下载', icon: 'download' }]),
    ...(isArchive ? [{ key: 'unzip', label: '预览 / 解压', icon: 'archive' }] : []),
    { key: 'zip', label: e.isDir ? '打包下载' : 'Zip 下载', icon: 'archive' },
    { key: 'share', label: '分享', icon: 'link' },
    ...(e.isDir ? [] : [{ key: 'spaceshare', label: '分享到对话空间', icon: 'chat' }]),
    { key: 'collect', label: '加入合集', icon: 'film' },
    { key: 'fav', label: favSet.value.has(vp) ? '取消收藏' : '加入收藏', icon: 'star' },
    ...(store.readonly
      ? []
      : [
          { key: 'mediahide', label: hidden ? '在媒体库展示' : '不在媒体库展示', icon: hidden ? 'eye' : 'eye-off' },
          { key: 'rename', label: '重命名', icon: 'edit' },
          { key: 'move', label: '移动到…', icon: 'move' },
          { key: 'copy', label: '复制到…', icon: 'copy' },
          { key: 'vault', label: '移入保险箱', icon: 'lock' },
          { key: 'delete', label: '删除', icon: 'trash', danger: true },
        ]),
    { key: 'info', label: '详情', icon: 'info' },
  ]
}

function onDragStart(e: LsEntry, ev: DragEvent) {
  // FileEntry 默认只写入被拖拽的那一项;若它已在多选里,改为携带整批选中项。
  const vp = store.joinPath(e.name)
  if (!store.selected.has(vp)) return
  const list = store.selectedVPaths
  if (list.length <= 1) return
  ev.dataTransfer?.setData('application/x-linnaspro-vpaths', JSON.stringify(list))
}

async function openInfo(vp: string) {
  infoVPath.value = vp
  infoData.value = null
  infoOpen.value = true
  try {
    infoData.value = await filesApi.info(vp)
  } catch {
    infoData.value = null
  }
}

// ---------- 写操作 ----------
async function doMkdir() {
  const name = mkdirName.value.trim()
  if (!name || creating.value) return
  const target = pendingTarget.value
  creating.value = true
  try {
    await filesApi.mkdir(target ? `${target.replace(/\/+$/, '')}/${name}` : store.joinPath(name))
    mkdirOpen.value = false
    mkdirName.value = ''
    pendingTarget.value = ''
    toast('已创建文件夹', 'ok')
    await Promise.all([store.refresh(), loadRailLibs()])
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  } finally {
    creating.value = false
  }
}

async function doRename() {
  // 防重入:Enter 与「确定」几乎同时触发时,两次并发 rename 会打到
  // 已改名的旧路径(404)或把同一名字写两遍。
  if (renameBusy.value) return
  const name = renameValue.value.trim()
  if (!name || !renameVPath.value) return
  renameBusy.value = true
  try {
    await filesApi.rename(renameVPath.value, name)
    renameOpen.value = false
    toast('已重命名', 'ok')
    await store.refresh()
  } catch (e) {
    toast(e instanceof Error ? e.message : '重命名失败', 'err')
  } finally {
    renameBusy.value = false
  }
}

// 批量进度与「逐项重试」的状态机在 useBrowseBatch.ts(有单测):
// 单请求操作用 withBatchRunning,条目级用 runPerItem,失败时进度条不收起。
const { batch, withBatchRunning, runPerItem } = useBrowseBatch()

/** 删除后的「撤销」:按原路径去回收站里找回,恢复到原位置。 */
async function undoDelete(vpaths: string[]) {
  const norm = (p: string) => p.replace(/\\/g, '/').replace(/\/{2,}/g, '/').replace(/\/$/, '')
  try {
    const items = await trashList('')
    const byPath = new Map(items.map((t) => [norm(t.origPath), t]))
    const byName = new Map<string, (typeof items)[number]>()
    for (const t of items) if (!byName.has(t.name)) byName.set(t.name, t)
    let matched = 0
    let ok = 0
    for (const vp of vpaths) {
      const hit = byPath.get(norm(vp)) ?? byName.get(vp.split('/').pop() || '')
      if (!hit) continue
      matched++
      try {
        await trashRestore(hit.id, hit.libId)
        ok++
      } catch {
        /* 单项失败不影响其余撤销 */
      }
    }
    if (matched === 0) {
      toast('撤销失败:回收站里已经找不到这些条目', 'err')
      return
    }
    if (ok === 0) {
      toast('撤销失败:恢复被服务端拒绝,原目录可能已不存在', 'err')
      return
    }
    toast(ok === vpaths.length ? `已撤销删除:恢复 ${ok} 项` : `已恢复 ${ok}/${vpaths.length} 项`, 'ok')
    await store.refresh()
  } catch (e) {
    toast(e instanceof Error ? e.message : '撤销失败', 'err')
  }
}

/** 把一组路径移进回收站(可撤销);批量进度条由 runPerItem 提供。 */
async function trashPaths(vpaths: string[]) {
  const errs: string[] = []
  await runPerItem('删除', vpaths, (vp) => filesApi.remove(vp), (vp, e) => {
    errs.push(`${vp.split('/').pop()}: ${e instanceof Error ? e.message : '失败'}`)
  })
  await store.refresh()
  if (errs.length === 0) {
    // 已进回收站,给一次撤销机会(撤销 = 从回收站恢复到原位置)。
    toastAction(`已删除 ${vpaths.length} 项(进回收站)`, '撤销', () => undoDelete(vpaths))
  } else {
    toast(errs.slice(0, 3).join(';'), 'err')
  }
}

async function doDelete() {
  const list = [...deleteList.value]
  deleteOpen.value = false
  if (list.length === 0) return
  store.clearSelection()
  deleteList.value = []
  await trashPaths(list)
}

/**
 * 面包屑同级下拉用:列出某个目录下的子目录。
 * 只返回目录,文件对跳转没有意义;失败时向下抛,由面包屑自己兜底。
 */
async function listCrumbDirs(vpath: string): Promise<{ name: string; isDir: boolean }[]> {
  const r = await filesApi.ls(vpath || '/')
  return r.entries.filter((e) => e.isDir).map((e) => ({ name: e.name, isDir: true }))
}

async function onPickConfirm(dest: string) {
  const mode = pickMode.value
  pickMode.value = null
  if (!mode || !dest) return
  if (mode === 'mkdir' || mode === 'upload') {
    pendingTarget.value = dest
    if (mode === 'mkdir') mkdirOpen.value = true
    else fileInput.value?.click()
    return
  }
  if (mode === 'restore') {
    await doRestoreTrash(restoreRows.value.slice(), dest)
    restoreRows.value = []
    return
  }
  if (mode === 'share') {
    // 分享目录:直接拿所选目录生成链接(文件分享走行菜单「分享」)。
    const segs = dest.split('/').filter(Boolean)
    const libId = segs[0] || ''
    const libName = railLibs.value.find((l) => l.id === libId)?.name || libId
    shareTarget.value = { vpath: dest, name: segs.length > 1 ? segs[segs.length - 1] : libName }
    shareOpen.value = true
    return
  }
  const vpaths = store.selectedVPaths
  if (vpaths.length === 0) return
  const label = mode === 'move' ? '移动' : '复制'
  const destLibId = dest.split('/')[1] ?? ''
  const destLib = railLibs.value.find((l) => l.id === destLibId)
  if (destLib && destLib.readOnly) {
    toast(`「${destLib.name}」是只读存储库,不能写入`, 'err')
    return
  }
  // 同库内移动不改变占用,其余情况先估算目标库空间
  const needSpace = mode === 'copy' || destLibId !== store.libId
  if (needSpace && destLib) {
    let bytes = 0
    let hasDir = false
    for (const e of store.entries) {
      if (!store.selected.has(store.joinPath(e.name))) continue
      if (e.isDir) hasDir = true
      else bytes += e.size
    }
    const free = Math.max(0, (destLib.freeMB ?? 0) * 1024 * 1024)
    if (bytes > 0 && bytes > free) {
      const ok = await askConfirm({
        title: '目标空间可能不足',
        text: `「${destLib.name}」剩余 ${fmtSize(free)},本次至少需要 ${fmtSize(bytes)}${hasDir ? '(未含文件夹)' : ''}。继续可能中途失败。`,
        confirmText: '仍然继续',
        danger: true,
      })
      if (!ok) return
    }
  }
  try {
    const srcDir = store.path
    const newPaths = vpaths.map((vp) => `${dest.replace(/\/+$/, '')}/${vp.split('/').pop() || ''}`)
    const r = await withBatchRunning(`${label} ${vpaths.length} 项`, () =>
      mode === 'move' ? filesApi.move(vpaths, dest) : filesApi.copy(vpaths, dest),
    )
    if (r.errors.length === 0) {
      // 移动/复制此前只有一句 toast,做错了只能手动搬回去;给一步撤销。
      toastAction(`${label}完成:${r.count} 项`, '撤销', () =>
        mode === 'move' ? undoMove(newPaths, srcDir) : undoCopy(newPaths),
      )
    } else toast(`${label}:${r.count} 项成功,${r.errors.length} 项失败`, r.count > 0 ? 'info' : 'err')
    store.clearSelection()
    await store.refresh()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

/** 撤销移动:把目标目录里的这批条目搬回原目录。 */
async function undoMove(newPaths: string[], srcDir: string) {
  if (!srcDir) return
  try {
    const r = await filesApi.move(newPaths, srcDir)
    if (r.errors.length) toast(`撤销未完全成功:${r.errors.length} 项仍在原目标目录`, 'err')
    else toast(`已撤销移动:${r.count} 项回到原处`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '撤销失败', 'err')
  }
  await store.refresh()
}

/** 撤销复制:复制出来的副本删掉(进回收站,想找回还能恢复)。 */
async function undoCopy(newPaths: string[]) {
  let ok = 0
  let failed = 0
  for (const vp of newPaths) {
    try {
      await filesApi.remove(vp)
      ok++
    } catch {
      failed++
    }
  }
  if (failed) toast(`撤销未完全成功:${ok} 项已删除,${failed} 项失败`, 'err')
  else toast(`已撤销复制:删除了 ${ok} 个副本(在回收站)`, 'ok')
  await store.refresh()
}

function onPickOpen(open: boolean) {
  if (open) return
  if (pickMode.value === 'mkdir' || pickMode.value === 'upload') pendingTarget.value = ''
  pickMode.value = null
}

// ---------- 打开条目 ----------
// 单击 = 选中该条目(单选),双击 = 打开(文件夹进入 / 媒体预览)。
// Ctrl/Cmd+单击与勾选框等价(切换多选),Shift+单击范围选中。
// 双击判断自己做:单击会触发列表重渲染,浏览器原生 dblclick 不可靠。
let lastClick = { vp: '', t: 0 }
const DBL_MS = 500

function entryClick(e: LsEntry, ev?: MouseEvent) {
  const idx = store.viewEntries.findIndex((x) => x.name === e.name)
  if (idx >= 0) cursor.value = idx
  const vp = store.joinPath(e.name)
  if (ev && (ev.ctrlKey || ev.metaKey)) {
    store.toggleSelect(vp)
    anchor.value = idx
    return
  }
  if (ev && ev.shiftKey && anchor.value >= 0 && idx >= 0) {
    store.clearSelection()
    const a = Math.min(anchor.value, idx)
    const b = Math.max(anchor.value, idx)
    for (let k = a; k <= b; k++) store.selected.add(store.joinPath(store.viewEntries[k].name))
    return
  }
  const now = Date.now()
  if (lastClick.vp === vp && now - lastClick.t < DBL_MS) {
    lastClick = { vp: '', t: 0 }
    anchor.value = idx
    detailEntry.value = e
    activateEntry(e)
    return
  }
  lastClick = { vp, t: now }
  anchor.value = idx
  // 三分工:勾选框负责选中,单击本体只更新右侧详情,双击才进入/打开。
  detailEntry.value = e
}

/** 详情面板的「类型」文案:文件夹 / 扩展名大写 / 未知。 */
// 详情面板:打开当前条目 / 类型行,以及收藏态(面板只管展示,动作都回抛到这里)。
const detailFavorite = computed(() => (detailEntry.value ? favSet.value.has(store.joinPath(detailEntry.value.name)) : false))
/** 详情预览:复用聚合封面的可缩略图判定,只有图片/视频拼 URL;目录/文档直接回退图标。 */
const detailPreviewUrl = computed(() => {
  if (detailEntry.value && !detailEntry.value.isDir) return coverUrlOf(store.joinPath(detailEntry.value.name), 480)
  if (typeRow.value) return coverUrlOf(typeRow.value.vpath, 480)
  return ''
})
function detailOpen() {
  if (typeRow.value) activateTypeRow(typeRow.value)
  else if (detailEntry.value) void activateEntry(detailEntry.value)
}
function detailRevealType() {
  if (typeRow.value) revealTypeRow(typeRow.value)
}
function detailOpenAgg() {
  if (aggRow.value) openAggRow(aggRow.value)
}
function detailEnterLib() {
  if (detailLib.value) enterLib(detailLib.value)
}

/** 右侧详情面板里的按钮:复用行内菜单的处理分支,避免两套逻辑漂移。 */
/** 返回上一级:先记住当前目录位置再跳。 */
function goUpOne() {
  rememberScroll()
  void store.goUp()
}

function runDetailAction(key: string) {
  const e = detailEntry.value
  if (!e) return
  rowMenu.value = { items: [], entry: e, x: -9999, y: -9999 }
  onMenuSelect(key)
}

// 打开条目(文件夹进入下一层,媒体进播放器 / 看图,其它提示下载)。
function activateEntry(e: LsEntry) {
  const idx = store.viewEntries.findIndex((x) => x.name === e.name)
  if (idx >= 0) cursor.value = idx
  if (e.isDir) {
    rememberScroll()
    void store.enter(e.name)
    return
  }
  const kind = fileKind(e.name)
  const mediaList = store.viewEntries
    .filter((x) => !x.isDir && ['video', 'image', 'audio'].includes(fileKind(x.name)))
    .map((x) => ({ path: store.joinPath(x.name), name: x.name }))
    // 播放器「选集」固定按名称自然排序,不受列表当前排序方式影响。
    .sort((a, b) => compareNatural(a.name, b.name))
  const mediaIdx = mediaList.findIndex((x) => x.name === e.name)
  if (kind === 'image') {
    viewer.show(mediaList, Math.max(0, mediaIdx))
  } else if (kind === 'video' || kind === 'audio') {
    player.play(mediaList, Math.max(0, mediaIdx), kind === 'audio' ? 'audio' : 'video')
  } else {
    toast('该类型暂不支持预览,可通过菜单下载', 'info')
  }
}

// ---------- 内部拖拽移动 ----------
function onDropTo(vpath: string, e: DragEvent) {
  const raw = e.dataTransfer?.getData('application/x-linnaspro-vpaths')
  if (!raw) return // 外部文件拖入由整窗处理
  try {
    const vpaths = JSON.parse(raw) as string[]
    const self = vpaths.some((v) => vpath.startsWith(v + '/') || v === vpath)
    if (self) return
    void filesApi
      .move(vpaths, vpath)
      .then((r) => {
        if (r.errors.length === 0) toast(`已移动 ${r.count} 项`, 'ok')
        else toast(`移动:${r.count} 成功 / ${r.errors.length} 失败`, r.count > 0 ? 'info' : 'err')
        void store.refresh()
      })
      .catch((err) => toast(err instanceof Error ? err.message : '移动失败', 'err'))
  } catch {
    /* 忽略非法数据 */
  }
}

/** 左栏拖拽落点:库 → 移到该库根,收藏 → 加入收藏,回收站 → 确认后进回收站。 */
async function onRailDrop({ key, event }: { key: string; event: DragEvent }) {
  const raw = event.dataTransfer?.getData('application/x-linnaspro-vpaths')
  if (!raw) return
  let vpaths: string[] = []
  try {
    const parsed = JSON.parse(raw) as unknown
    if (Array.isArray(parsed)) vpaths = parsed.filter((v): v is string => typeof v === 'string' && !!v)
  } catch {
    return
  }
  if (!vpaths.length) return

  if (key.startsWith('lib:')) {
    const libId = key.slice(4)
    const lib = railLibs.value.find((l) => l.id === libId)
    const libName = lib?.name || libId
    if (lib?.offline) {
      toast(`「${libName}」当前离线,不能移入`, 'err')
      return
    }
    const dest = `/${libId}`
    if (store.libId === libId && store.path === dest) {
      toast(`已经在「${libName}」根目录`, 'info')
      return
    }
    if (vpaths.some((v) => dest === v || dest.startsWith(v + '/'))) {
      toast('不能移动到自身的子目录', 'err')
      return
    }
    try {
      const r = await filesApi.move(vpaths, dest)
      if (r.errors.length === 0) toast(`已移动 ${r.count} 项到「${libName}」`, 'ok')
      else toast(`移动:${r.count} 项成功,${r.errors.length} 项失败`, r.count > 0 ? 'info' : 'err')
      await store.refresh()
      scheduleCounts()
    } catch (e) {
      toast(e instanceof Error ? e.message : '移动失败', 'err')
    }
    return
  }

  if (key === 'favorites') {
    let ok = 0
    for (const vp of vpaths) {
      try {
        await favoritesAdd(vp)
        ok++
      } catch {
        /* 单条失败不影响其它 */
      }
    }
    toast(ok ? `已收藏 ${ok} 项` : '收藏失败', ok ? 'ok' : 'err')
    if (aggScope.value === 'favorites') void loadAgg({ force: true })
    scheduleCounts()
    return
  }

  if (key === 'trash') {
    const yes = await askConfirm({
      title: `把 ${vpaths.length} 项移到回收站?`,
      text: '可以在回收站里恢复,也可以彻底删除。',
      confirmText: '移入回收站',
      danger: true,
    })
    if (!yes) return
    await trashPaths(vpaths)
    scheduleCounts()
  }
}

// ---------- 拖入上传(仅限文件浏览区域,内部拖拽移动不触发) ----------
let dragDepth = 0
function isInternalDrag(e: DragEvent): boolean {
  return Array.from(e.dataTransfer?.types ?? []).includes('application/x-linnaspro-vpaths')
}
function hasFiles(e: DragEvent): boolean {
  return Array.from(e.dataTransfer?.types ?? []).includes('Files')
}
function onDragEnter(e: DragEvent) {
  if (!hasFiles(e) || isInternalDrag(e)) return
  dragDepth++
  up.setDrop(true)
}
function onDragLeave() {
  dragDepth = Math.max(0, dragDepth - 1)
  if (dragDepth === 0) up.setDrop(false)
}
function onDragOver(e: DragEvent) {
  if (!hasFiles(e) || isInternalDrag(e)) return
  e.preventDefault()
}
function onDrop(e: DragEvent) {
  if (isInternalDrag(e)) return // 内部拖拽移动由 FileEntry 的 drop-on 处理
  e.preventDefault()
  dragDepth = 0
  up.setDrop(false)
  const fs = e.dataTransfer?.files
  if (fs && fs.length > 0 && store.path && !store.readonly) {
    requestUpload(Array.from(fs), store.path)
  }
}
onBeforeUnmount(() => up.setDrop(false))

// ---------- 上传同名冲突 ----------
// 服务端上传完成是 .part 直接 rename 到目标名,同名会被静默覆盖;
// 所以进队列之前先比对当前目录,重名时让用户选 覆盖 / 跳过 / 自动改名。
const CONFLICT_KEY = 'linnas_upload_conflict'
const CONFLICT_MODES: { value: ConflictMode; label: string; desc: string }[] = [
  { value: 'rename', label: '自动改名', desc: '两个都保留,新文件存为「名称 (1).ext」' },
  { value: 'overwrite', label: '覆盖', desc: '替换同名文件,原文件内容会丢失' },
  { value: 'skip', label: '跳过', desc: '同名文件不上传,其余照常' },
]
const conflictOpen = ref(false)
const conflictFiles = ref<File[]>([])
const conflictTarget = ref('')
const conflictList = ref<string[]>([])
const conflictMode = ref<ConflictMode>('rename')
const conflictRemember = ref(false)

// ---------- 常驻弹窗按需挂载 ----------
// 这些弹窗此前一直挂在模板里:从不打开也要跟着 BrowseView 创建组件实例、watcher
// 与 slot 内容。改成「首次打开才创建,之后保持挂载」——关闭动画仍由 LnModal 内部的
// Transition 负责,观感不变;flush:'sync' 保证首次打开当帧就能挂上,不会闪一下。
const lazySeen = reactive(new Set<string>())
const LAZY_MODALS = [
  'favNew', 'conflict', 'shareCode', 'shareQr', 'info',
  'vaultImport', 'restore', 'collect', 'favPick', 'zip',
] as const
watch(
  [favNewOpen, conflictOpen, shareCodeOpen, shareQrOpen, infoOpen, vaultImportOpen, restoreOpen, collectOpen, favPickOpen, zipOpen],
  (flags) => {
    flags.forEach((open, i) => { if (open) lazySeen.add(LAZY_MODALS[i]) })
  },
  { flush: 'sync' },
)

function readRememberedConflictMode(): ConflictMode | null {
  try {
    const v = localStorage.getItem(CONFLICT_KEY)
    return v === 'rename' || v === 'skip' || v === 'overwrite' ? v : null
  } catch {
    return null
  }
}

/** 加入上传队列的唯一入口:有同名文件时先弹窗,没有就直接开始。 */
function requestUpload(files: File[], dir: string) {
  if (!files.length) return
  const clashes = conflictNames(
    files.map((f) => f.name),
    store.entries.map((e) => e.name),
  )
  if (!clashes.length) {
    up.addFiles(files, dir)
    return
  }
  const remembered = readRememberedConflictMode()
  if (remembered) {
    applyUploadPlan(files, dir, remembered)
    return
  }
  conflictFiles.value = files
  conflictTarget.value = dir
  conflictList.value = clashes
  conflictMode.value = 'rename'
  conflictRemember.value = false
  conflictOpen.value = true
}

function applyUploadPlan(files: File[], dir: string, mode: ConflictMode) {
  const plan = resolveUploadConflicts(
    files.map((f) => ({ file: f, name: f.name })),
    store.entries.map((e) => e.name),
    mode,
  )
  if (plan.kept.length) up.addFiles(plan.kept.map((k) => k.file), dir, plan.kept.map((k) => k.name))
  if (plan.skipped.length) {
    toast(`已跳过 ${plan.skipped.length} 个同名文件`, 'info')
  } else if (plan.renamed.length) {
    const first = plan.renamed[0]
    const more = plan.renamed.length > 1 ? ` 等 ${plan.renamed.length} 个` : ''
    toast(`同名文件已改名上传:${first.from} → ${first.to}${more}`, 'ok')
  }
}

function confirmUploadConflict() {
  const files = conflictFiles.value
  const dir = conflictTarget.value
  const mode = conflictMode.value
  if (conflictRemember.value) {
    try {
      localStorage.setItem(CONFLICT_KEY, mode)
    } catch {
      // 隐私模式下写不了,忽略即可
    }
  }
  conflictOpen.value = false
  conflictFiles.value = []
  applyUploadPlan(files, dir, mode)
}

function cancelUploadConflict() {
  conflictOpen.value = false
  conflictFiles.value = []
}

// ---------- 上传按钮 ----------
const fileInput = ref<HTMLInputElement | null>(null)
function pickFiles() {
  if (!canPageWrite.value) return
  pendingTarget.value = ''
  if (store.libId && !typeKind.value) fileInput.value?.click()
  else pickMode.value = 'upload'
}
function onFilesChosen(ev: Event) {
  const input = ev.target as HTMLInputElement
  const target = pendingTarget.value || store.path
  if (input.files && input.files.length > 0 && target) requestUpload(Array.from(input.files), target)
  pendingTarget.value = ''
  input.value = ''
}

/** 多选 Zip 打包下载 */
function downloadZipSelection() {
  void tasks.downloadZip(store.selectedVPaths, store.libName || '下载')
}

/** 分页提示只在「目录列表」里出现:聚合视图、按类型视图、库入口页都不该出现。 */
const showLoadMore = computed(
  () => !aggScope.value && !typeKind.value && !!store.libId && store.entries.length < store.total,
)
</script>

<template>
  <div
    class="browse"
    @dragenter="onDragEnter"
    @dragleave="onDragLeave"
    @dragover="onDragOver"
    @drop="onDrop"
  >
    <!-- 页头:标题 + 概要 + 范围级动作。下钻收藏夹/合集时**标题不变**——上方永远是
         「我的收藏 / 我的合集」,容器名与操作在下面那一行的工具条里,用户始终知道
         自己在哪个范围、进到了哪个容器。 -->
    <header class="browse__pagehead">
      <div>
        <h1 class="browse__h1" :data-testid="aggScope ? 'agg-scope-title' : undefined">{{ headTitle }}</h1>
        <p class="browse__sub">{{ headSub }}</p>
        <span v-if="store.syncError" class="browse__syncwarn" data-testid="browse-sync-warning">
          同步失败，仍显示上次列表
          <LnBtn size="sm" variant="ghost" data-testid="browse-sync-retry" @click="retrySync">重试同步</LnBtn>
        </span>
      </div>
      <div v-if="canPageWrite" class="browse__acts">
        <LnBtn variant="tonal" size="sm" icon="folder-plus" data-testid="new-folder" :disabled="creating" @click="openMkdir">新建文件夹</LnBtn>
        <LnBtn variant="primary" size="sm" icon="upload" data-testid="upload" :disabled="uploading" @click="pickFiles">{{ uploading ? '上传中…' : '上传' }}</LnBtn>
      </div>
      <div v-else-if="aggScope === 'shares'" class="browse__acts">
        <LnBtn variant="primary" size="sm" icon="link" data-testid="share-create" @click="pickMode = 'share'">新建分享</LnBtn>
      </div>
      <div v-else-if="aggScope === 'favorites'" class="browse__acts">
        <LnBtn variant="primary" size="sm" icon="plus" data-testid="favfolder-create" @click="openFavCreate">新建收藏夹</LnBtn>
      </div>
      <div v-else-if="aggScope === 'collections'" class="browse__acts">
        <LnBtn variant="primary" size="sm" icon="plus" data-testid="collection-create" @click="openCollectionCreate">新建合集</LnBtn>
      </div>
      <div v-else-if="aggScope === 'trash'" class="browse__acts">
        <!-- 恢复/永久删除是「选中后」的动作,统一走底部多选条;页头只留作用于整个范围的动作。 -->
        <LnBtn
          v-if="aggRows.length"
          variant="danger"
          size="sm"
          icon="trash"
          data-testid="trash-empty"
          @click="emptyTrash"
        >
          清空回收站
        </LnBtn>
      </div>
      <input ref="fileInput" type="file" multiple hidden @change="onFilesChosen">
    </header>

    <div class="browse__wrap" :data-detail="detailTag ?? ''">
      <div v-if="railOpen" class="browse__railov" @click.self="railOpen = false" />
      <ScopeRail
        class="browse__rail"
        :class="{ 'browse__rail--open': railOpen }"
        :active="scopeActive"
        :counts="counts"
        :libs="railLibs"
        @select="onRailSelect($event)"
        @drop="onRailDrop"
      />

    <!-- 下钻工具条:ComboView 把「返回 + 容器名 + 计数 + 操作」投到这一行。
         占的是工具条那一格(不是页头),所以上方标题永远是「我的收藏 / 我的合集」。 -->
    <div v-if="comboDrill" id="browse-combo-slot" class="browse__comboslot" />

    <!-- 顶部工具条:聚合范围一条搞定(类型/搜索/全选/排序/视图/批量)。
         下钻收藏夹/合集时整行让位给上面的容器工具条,不再多叠一条空条。 -->
    <div v-if="!comboDrill" class="browse__head">
      <div v-if="aggScope" class="browse__head-l2 browse__head-l2--agg">
        <FileToolbar
          :type-filter="aggKind"
          :sort-key="store.sortKey"
          :sort-dir="store.sortDir"
          :mode="store.mode"
          :all-selected="trashAllSelected"
          :some-selected="trashSomeSelected"
          :entry-count="aggSelectableRows.length"
          :show-filters="true"
          :show-sort="true"
          :show-select-all="true"
          :show-search="true"
          :search="aggKeyword"
          :compact="narrowSm"
          @update:type-filter="onAggKind"
          @update:sort-key="(v) => store.setPrefs({ sortKey: v })"
          @update:sort-dir="(v) => store.setPrefs({ sortDir: v })"
          @update:mode="(v) => store.setPrefs({ mode: v })"
          @update:search="onAggFilter"
          @toggle-all="aggSel.toggleAll"
        />
      </div>

      <!-- 普通文件浏览:面包屑 + 工具栏(保持原样) -->
      <template v-else>
        <!-- 按类型页没有面包屑:整行不渲染,工具条紧贴页头,不再空出一行。 -->
        <div v-if="!typeKind" class="browse__head-l1">
          <button
            class="browse__railbtn"
            type="button"
            data-testid="scope-toggle"
            aria-label="打开范围与类型"
            @click="railOpen = true"
          >
            <LnIcon name="list" :size="15" /><span>范围</span>
          </button>
          <Breadcrumb
            v-if="store.libId"
            :path="store.path"
            :lib-name="store.libName"
            :list-dirs="listCrumbDirs"
            @navigate="(vp) => goToVPath(store.libId, vp, store.libName)"
            @drop-on="(e, vp) => onDropTo(vp, e)"
          />
          <div v-else class="browse__scope">
            <LnIcon name="folder" :size="15" />
            <span>全部文件</span>
          </div>
          <button
            v-if="narrow"
            class="browse__recent browse__detailbtn"
            type="button"
            data-testid="detail-open"
            aria-label="查看详情"
            @click="sheetOpen = true"
          >
            <LnIcon name="info" :size="15" /><span>详情</span>
          </button>
        </div>
        <div class="browse__head-l2">
          <span v-if="typeKind" class="browse__l2title">{{ typeLabel(typeKind) }} · 全部存储库</span>
          <FileToolbar
            :type-filter="store.typeFilter"
            :sort-key="store.sortKey"
            :sort-dir="store.sortDir"
            :mode="store.mode"
            :all-selected="allSelected"
            :some-selected="someSelected"
            :entry-count="store.viewEntries.length"
            :full="!!store.libId && !typeKind"
            :show-filters="!!store.libId && !typeKind"
            :show-sort="!!store.libId && !typeKind"
            :show-select-all="!!store.libId && !typeKind"
            :compact="narrowSm"
            :show-view-toggle="!typeKind && !!store.libId"
            :show-search="!!store.libId && !typeKind"
            :search="store.keyword"
            search-test-id="dir-search"
            search-placeholder="在本目录内搜索…"
            @update:type-filter="(v) => store.setPrefs({ typeFilter: v })"
            @update:sort-key="(v) => store.setPrefs({ sortKey: v })"
            @update:sort-dir="(v) => store.setPrefs({ sortDir: v })"
            @update:mode="(v) => store.setPrefs({ mode: v })"
            @update:search="(v) => store.setKeyword(v)"
            @toggle-all="store.toggleSelectAll()"
          />
          <!-- 按类型页:视图段与「最近」同处工具栏同一行,且紧挨在「最近」左侧。 -->
          <ViewSeg
            v-if="typeKind"
            :mode="store.mode"
            @update:mode="(v) => store.setPrefs({ mode: v })"
          />
          <button
            v-if="typeKind && narrow"
            class="browse__recent browse__detailbtn"
            type="button"
            data-testid="detail-open"
            aria-label="查看详情"
            @click="sheetOpen = true"
          >
            <LnIcon name="info" :size="15" /><span>详情</span>
          </button>
          <button
            class="browse__recent browse__recent--tool"
            type="button"
            data-testid="recent-btn"
            aria-label="最近访问"
            @click="toggleRecent"
          >
            <LnIcon name="refresh" :size="15" /><span>最近</span>
          </button>
          <!-- 全部文件根:工具条只有视图段一个控件,放在工具栏左端会孤零零悬着,
               统一贴到最右侧(库内目录的视图段仍由 FileToolbar 负责)。 -->
          <ViewSeg
            v-if="!store.libId && !typeKind"
            :mode="store.mode"
            @update:mode="(v) => store.setPrefs({ mode: v })"
          />
        </div>
        <form
          v-if="pathOpen"
          class="browse__jump"
          data-testid="path-jump"
          @submit.prevent="submitJump"
        >
          <LnIcon name="move" :size="15" />
          <input
            ref="jumpInput"
            v-model="jumpValue"
            class="browse__jump-in"
            data-testid="path-jump-input"
            placeholder="/lib1/家庭影音 —— 输入后回车跳转,支持 /libN 或当前库内路径"
            spellcheck="false"
            autocomplete="off"
            @keydown.esc.stop="closeJump"
          >
          <span class="browse__jump-hint">Enter 跳转 · Esc 取消</span>
        </form>
      </template>
    </div>

    <!-- 内容:左侧列表/网格 + 右侧详情(单击本体时出现) -->
    <div class="browse__body" :class="{ 'browse__body--split': showDetail }">
      <div ref="mainRef" class="browse__main" @scroll.passive="onMainScroll">
    <LnSpinner v-if="store.loading && store.entries.length === 0" class="browse__loading" />
    <template v-else>
      <div v-if="aggScope" class="agg">
        <!-- 下钻:收藏夹 / 合集统一由 embedded ComboView 承载(状态在 ?drill=kind:id) -->
        <div v-if="comboDrill" class="agg__combo" data-testid="agg-combo">
          <ComboView
            embedded
            :kindProp="comboDrill.kind"
            :idProp="comboDrill.id"
            :nameProp="comboDrillName"
            @back="closeComboDrill"
            @changed="onComboChanged"
            @open-media="onComboOpenMedia"
          />
        </div>
        <template v-else>
        <!-- 我的收藏:先展示收藏夹(文件夹样式卡片;双击下钻,触屏用「打开」按钮兜底) -->
        <div v-if="aggScope === 'favorites' && favFolders.length" class="favmain">
          <!-- 收藏夹独立小节头:与散落收藏拉开层级,可折叠(折叠态不留空网格)。 -->
          <div class="favmain__head" data-testid="favfolder-section">
            <LnBtn
              size="sm"
              variant="ghost"
              :icon="favFoldersCollapsed ? 'chevron-right' : 'chevron-down'"
              data-testid="favfolder-collapse"
              @click="favFoldersCollapsed = !favFoldersCollapsed"
            >收藏夹</LnBtn>
            <span class="favmain__count">{{ favFolders.length }} 个</span>
          </div>
          <div v-if="!favFoldersCollapsed" class="favmain__grid" :class="{ 'agg__grid--list': store.mode === 'list' }">
            <div
              v-for="f in favFolders"
              :key="f.id"
              class="favfoldercard"
              :class="{ 'is-cur': aggRow?.key === 'favfolder:' + f.id, 'is-drop': favDropKey === f.id }"
              :data-testid="'favfolder-' + f.id"
              @click="onFavCardClick(f)"
              @dblclick="openFavFolder(f)"
              @dragenter="onFavCardDragOver(f, $event)"
              @dragover="onFavCardDragOver(f, $event)"
              @dragleave="onFavCardDragLeave(f)"
              @drop="onFavCardDrop(f, $event)"
            >
              <div
                class="favfoldercard__thumb"
                :class="{ 'favfoldercard__thumb--collage': (favFolderCovers.get(f.id)?.length ?? 0) > 0 }"
              >
                <LnIcon class="favfoldercard__ficon" name="folder" :size="26" />
                <img
                  v-for="(u, i) in favFolderCovers.get(f.id) ?? []"
                  :key="`${f.id}-${i}`"
                  class="favfoldercard__tile"
                  :src="u"
                  alt=""
                  loading="lazy"
                  decoding="async"
                  @error="hideBrokenImage"
                >
              </div>
              <div class="favfoldercard__name" :title="f.name">{{ f.name }}</div>
              <div class="favfoldercard__meta">{{ f.count }} 项内容</div>
              <button
                class="favfoldercard__open"
                type="button"
                title="打开收藏夹"
                data-testid="favfolder-open"
                @click.stop="openFavFolder(f)"
              >
                <LnIcon name="chevron-right" :size="14" />
              </button>
            </div>
          </div>
        </div>
        <!-- 我的收藏·散落条目:AggScopeView + AggCard,与合集共用真实封面/角标/扁平样式。
             批 2 开启类型筛选/搜索/多选;收藏夹卡片仍保留原模板(双击下钻 + 显式「打开」按钮)。 -->
        <AggScopeView
          v-if="aggScope === 'favorites'"
          scope="favorites"
          :label="favFolders.length ? '散落的收藏' : '我的收藏'"
          :rows="looseFavRows"
          :loading="aggLoading"
          :error="aggError"
          @retry="loadAgg({ force: true })"
          :mode="store.mode"
          :selected="trashSel"
          :empty-title="aggEmptyTitle"
          :empty-hint="aggEmptyHint"
          @select="onAggCardClick"
          @open="openAggRow"
          @more="onAggCardMore"
          @filter="onAggFilter"
          @kind="onAggKind"
          @select-all="aggSel.toggleAll"
        >
          <template #card="{ row }">
            <AggCard
              :row="row"
              scope="favorites"
              :mode="store.mode"
              :selected="aggSel.isSelected(row.key)"
              :current="aggRow?.key === row.key"
              :show-filters="true"
              :draggable="!!row.vpath"
              @select="onAggCardClick(row)"
              @open="openAggRow(row)"
              @more="onAggCardMore"
              @dragstart="onFavDragStart(row, $event.event)"
              @toggle-select="aggSel.toggle(row.key)"
            />
          </template>
          <template #empty>
            <!-- 有内容时绝不显示「还没有收藏」;只有筛选成 0 行、或全部收藏都在收藏夹里时提示。 -->
            <LnEmptyState
              v-if="!aggLoading && (!favHasContent || aggKind !== 'all' || !!aggKeyword || looseFavRows.length === 0)"
              compact
              :icon="aggInfo.ic"
              :title="favEmptyTitle"
              :hint="favEmptyHint"
              class="agg__empty"
              data-testid="agg-empty"
            >
              <LnBtn v-if="aggEmptyCta" size="sm" variant="tonal" data-testid="agg-empty-cta" @click="runAggEmptyCta">{{ aggEmptyCta.label }}</LnBtn>
            </LnEmptyState>
          </template>
        </AggScopeView>
        <!-- 回收站:共用外壳 + 专属 #before 表头 / #card 行槽。批量恢复沿用页头既有按钮,
             不重复造 AggFilterBar 的 select-all;行勾选仍走同一个 aggSel。 -->
        <div v-if="aggScope === 'trash'" class="trash" data-testid="trash-table">
          <!-- 保留策略必须可见:倒计时按设置里的天数算,不写死;管理员可点进设置改。 -->
          <p class="trash__policy" data-testid="trash-policy">
            <LnIcon name="info" :size="13" />
            <span>{{ trashPolicyText }}</span>
            <RouterLink v-if="auth.isAdmin" class="trash__policy-link" :to="{ path: '/settings', query: { section: 'trash' } }">去设置修改</RouterLink>
          </p>
          <AggScopeView
            scope="trash"
            :rows="aggViewRows"
            :loading="aggLoading"
            :error="aggError"
            @retry="loadAgg({ force: true })"
            :mode="store.mode"
            :selected="trashSel"
            grid-class="agscope__grid--trash"
            :empty-title="aggEmptyTitle"
            :empty-hint="aggEmptyHint"
            @select="onAggCardClick"
            @filter="onAggFilter"
            @kind="onAggKind"
          >
            <template #before>
              <!-- 回收站专属筛选:库 + 删除时间。用原生 select,与 AggFilterBar 的排序 select 同一套视觉。 -->
              <div class="trash__filters" data-testid="trash-filters">
                <label class="trash__filter">
                  <span>存储库</span>
                  <select v-model="trashLib" data-testid="trash-lib-filter">
                    <option value="">全部库</option>
                    <option v-for="l in trashLibOptions" :key="l.id" :value="l.id">{{ l.name }}</option>
                  </select>
                </label>
                <label class="trash__filter">
                  <span>删除时间</span>
                  <select v-model="trashTime" data-testid="trash-time-filter">
                    <option v-for="o in TRASH_TIME_OPTIONS" :key="o.key" :value="o.key">{{ o.label }}</option>
                  </select>
                </label>
                <LnBtn
                  v-if="hasTrashFilter"
                  size="sm"
                  variant="ghost"
                  data-testid="trash-filter-reset"
                  @click="trashLib = ''; trashTime = 'all'"
                >清除筛选</LnBtn>
                <span class="trash__filter-count">{{ aggViewRows.length }} 项</span>
              </div>
              <!-- 表头只放列名,且只在列表模式出现;网格模式是卡片,没有表头。 -->
              <div v-if="store.mode === 'list'" class="trash__head">
                <span />
                <span>名称</span>
                <span>大小</span>
                <span>原位置</span>
                <span>删除时间</span>
                <span>{{ remainHeader(trashRetentionDays) }}</span>
                <span />
              </div>
            </template>
            <template #card="{ row }">
              <TrashRow
                :row="row"
                :mode="store.mode"
                :selected="trashSel.has(row.key)"
                :current="aggRow?.key === row.key"
                :remain="remainText(row.time)"
                :tier="remainTier(row.time, trashRetentionDays)"
                @toggle="toggleTrashSel"
                @select="onAggCardClick"
                @restore="restoreAggRow"
                @purge="runAggAction($event, 'purge')"
              />
            </template>
            <template #empty>
              <LnEmptyState compact :icon="aggInfo.ic" :title="aggEmptyTitle" :hint="aggEmptyHint" class="agg__empty" data-testid="agg-empty">
                <LnBtn v-if="aggEmptyCta" size="sm" variant="tonal" data-testid="agg-empty-cta" @click="runAggEmptyCta">{{ aggEmptyCta.label }}</LnBtn>
              </LnEmptyState>
            </template>
          </AggScopeView>
        </div>
        <!-- 分享:共用外壳 + ShareCard 专属槽。封面策略=禁用(vpath 可能失效,零缩略图请求);
             复制链接 / 改分享码 / 访问统计 / 撤销与双击语义逐条保留。 -->
        <AggScopeView
          v-else-if="aggScope === 'shares'"
          scope="shares"
          :rows="aggViewRows"
          :loading="aggLoading"
          :error="aggError"
          @retry="loadAgg({ force: true })"
          :mode="store.mode"
          :selected="trashSel"
          grid-class="agscope__grid--shares"
          :empty-title="aggEmptyTitle"
          :empty-hint="aggEmptyHint"
          @select="onAggCardClick"
          @open="openAggRow"
          @filter="onAggFilter"
          @kind="onAggKind"
          @select-all="aggSel.toggleAll"
        >
          <template #card="{ row }">
            <ShareCard
              :row="row"
              :mode="store.mode"
              :selected="aggSel.isSelected(row.key)"
              :current="aggRow?.key === row.key"
              :show-filters="true"
              @select="onAggCardClick"
              @open="openAggRow"
              @action="runAggAction($event.row, $event.key)"
              @dragstart="onFavDragStart($event.row, $event.event)"
              @toggle-select="aggSel.toggle(row.key)"
            />
          </template>
          <template #empty>
            <LnEmptyState compact :icon="aggInfo.ic" :title="aggEmptyTitle" :hint="aggEmptyHint" class="agg__empty" data-testid="agg-empty">
              <LnBtn v-if="aggEmptyCta" size="sm" variant="tonal" data-testid="agg-empty-cta" @click="runAggEmptyCta">{{ aggEmptyCta.label }}</LnBtn>
            </LnEmptyState>
          </template>
        </AggScopeView>
        <!-- 合集 scope 用 AggScopeView 共用外壳 + 专属 card slot。 -->
        <AggScopeView
          v-else-if="aggScope === 'collections'"
          scope="collections"
          :rows="aggViewRows"
          :loading="aggLoading"
          :error="aggError"
          @retry="loadAgg({ force: true })"
          :mode="store.mode"
          :selected="trashSel"
          :empty-title="aggEmptyTitle"
          :empty-hint="aggEmptyHint"
          @select="onAggCardClick"
          @open="openAggRow"
          @more="onAggCardMore"
          @filter="onAggFilter"
          @kind="onAggKind"
          @select-all="aggSel.toggleAll"
        >
          <template #card="{ row }">
            <AggCard
              :row="row"
              scope="collections"
              :mode="store.mode"
              :selected="aggSel.isSelected(row.key)"
              :current="aggRow?.key === row.key"
              :show-filters="true"
              @select="onAggCardClick(row)"
              @open="openAggRow(row)"
              @more="onAggCardMore"
              @toggle-select="aggSel.toggle(row.key)"
            />
          </template>
          <template #empty>
            <LnEmptyState compact :icon="aggInfo.ic" :title="aggEmptyTitle" :hint="aggEmptyHint" class="agg__empty" data-testid="agg-empty">
              <LnBtn v-if="aggEmptyCta" size="sm" variant="tonal" data-testid="agg-empty-cta" @click="runAggEmptyCta">{{ aggEmptyCta.label }}</LnBtn>
            </LnEmptyState>
          </template>
        </AggScopeView>
        <!-- 聚合页分页条:只在服务端声明还有数据时出现。关键词/类型/库/时间筛选已下沉服务端,
             排序仍只作用于已加载的页;文案与文件列表的「继续加载」保持一致。 -->
        <div v-if="aggHasMore" class="browse__more browse__more--agg" data-testid="agg-load-more">
          <span class="browse__more-text">
            大列表已分页:已加载 {{ aggRows.length }} / {{ aggTotal }} 项,筛选在服务端完成,排序仅对已加载部分生效。
          </span>
          <LnBtn variant="tonal" size="sm" :loading="aggLoadingMore" data-testid="agg-load-more-btn" @click="loadMoreAgg">继续加载</LnBtn>
        </div>
        </template>
      </div>
      <LibraryGrid
        v-else-if="!store.libId && !typeKind"
        class="browse__libs"
        :libs="railLibs"
        :active-id="detailLib?.id"
        :mode="store.mode"
        @select="pickLib"
        @open="enterLib"
      />
      <div v-else-if="typeKind" class="tv">
        <!-- 标题与计数已上移到工具栏 / 底部统计行,内容区不再多一行。 -->
        <div class="tv__list" :class="{ 'tv__list--grid': store.mode === 'grid' }">
          <div
            v-if="typeWin.padTop"
            class="browse__pad"
            :class="{ 'browse__pad--grid': store.mode === 'grid' }"
            :style="{ height: `${typeWin.padTop}px` }"
            aria-hidden="true"
          />
          <button
            v-for="h in typeWindowed"
            :key="h.vpath"
            class="tvrow"
            :class="{ 'is-cur': typeRow?.vpath === h.vpath }"
            type="button"
            :data-type-vpath="h.vpath"
            :title="h.vpath"
            @click="typeRow = h"
            @dblclick="activateTypeRow(h)"
          >
            <span class="tvrow__thumb" :data-kind="typeKind">
              <img
                v-if="typeThumbable && !tvThumbFailed.has(h.vpath)"
                :src="filesApi.thumbUrl(h.vpath, typeThumbW)"
                alt=""
                loading="lazy"
                decoding="async"
                @error="markTvThumbFailed(h.vpath)"
              >
              <LnIcon v-else :name="fileIcon(h.name, false)" :size="30" />
              <span v-if="typeKind === 'video'" class="tvrow__play"><LnIcon name="play" :size="20" /></span>
              <span class="tvrow__kbd">{{ typeLabel(typeKind) }}</span>
            </span>
            <span class="tvrow__main">
              <span class="tvrow__name" :title="h.name">{{ h.name }}</span>
              <span class="tvrow__dir">{{ h.libName }} · {{ h.dir }}</span>
            </span>
            <span class="tvrow__size">{{ fmtSize(h.size) }}</span>
            <span class="tvrow__time">{{ fmtTime(h.modTime) }}</span>
          </button>
          <div
            v-if="typeWin.padBottom"
            class="browse__pad"
            :class="{ 'browse__pad--grid': store.mode === 'grid' }"
            :style="{ height: `${typeWin.padBottom}px` }"
            aria-hidden="true"
          />
        </div>
        <div v-if="typeLoading" class="tv__more"><LnSpinner /></div>
        <div v-else-if="typeItems.length && typeItems.length < typeTotal" class="tv__more">
          <LnBtn variant="tonal" size="sm" @click="loadType(typeKind, true)">
            加载更多 · 还有 {{ typeTotal - typeItems.length }} 项
          </LnBtn>
        </div>
        <LnEmptyState
          v-else-if="!typeItems.length"
          icon="info"
          title="这个类型下还没有文件"
          hint="换个类型看看,或者先把文件上传到存储库"
        />
      </div>
      <LnErrorState
        v-else-if="!store.exists"
        :title="store.errorMsg ? '目录读取失败' : '目录不存在'"
        :hint="store.errorMsg || '它可能已被删除或移动;返回上一级或重新加载看看'"
        :busy="store.loading"
        @retry="store.refresh()"
      />
      <LnEmptyState
        v-else-if="
          !(store.exists && store.viewEntries.length > 0) &&
          store.entries.length > 0 &&
          (store.typeFilter !== 'all' || !!store.keyword.trim())
        "
        :icon="store.keyword.trim() ? 'search' : 'filter'"
        data-testid="filter-empty"
        :title="store.keyword.trim() ? '没有匹配的条目' : '当前筛选下没有文件'"
        :hint="dirFilterHint"
      >
        <LnBtn
          variant="tonal"
          size="sm"
          icon="x"
          data-testid="clear-type-filter"
          @click="clearDirFilter"
        >{{ store.keyword.trim() ? '清除搜索' : '查看全部' }}</LnBtn>
      </LnEmptyState>
      <LnEmptyState
        v-else-if="!(store.exists && store.viewEntries.length > 0)"
        icon="folder"
        :title="'这里是空的'"
        hint="把文件拖进页面即可上传"
      >
        <LnBtn v-if="!store.readonly" variant="primary" size="sm" icon="upload" data-testid="upload-empty" @click="pickFiles">上传文件</LnBtn>
      </LnEmptyState>

      <template v-else>
        <!-- 批量操作进度:删除逐项推进,移动/复制单请求为不定量;有失败时留住清单可重试 -->
        <div v-if="batch" class="browse__batch" data-testid="batch-progress" role="status">
          <span class="browse__batch-label">
            {{ batch.label }}<template v-if="!batch.indeterminate"> {{ batch.done }}/{{ batch.total }}</template>
            <template v-if="batch.failed"> · {{ batch.failed }} 项失败</template>
          </span>
          <div class="browse__batch-track" :class="{ 'is-indeterminate': batch.indeterminate }">
            <div
              v-if="!batch.indeterminate"
              class="browse__batch-fill"
              :style="{ width: `${Math.round(((batch.done || 0) / Math.max(1, batch.total)) * 100)}%` }"
            />
          </div>
          <template v-if="batch.failed">
            <LnBtn
              v-if="batch.retry"
              variant="tonal"
              size="sm"
              data-testid="batch-retry"
              @click="batch.retry()"
            >重试失败项</LnBtn>
            <LnBtn variant="ghost" size="sm" data-testid="batch-dismiss" @click="batch = null">关闭</LnBtn>
          </template>
        </div>
        <div v-if="padTop" class="browse__pad" :style="{ height: `${padTop}px` }" aria-hidden="true" />
        <FileList
          v-if="store.mode === 'list'"
          :entries="windowedEntries"
          :dir-path="store.path"
          :selected="store.selected"
          :active-name="detailEntry?.name"
          :cursor="cursor"
          :is-hidden="isHidden"
          :sort-key="store.sortKey"
          :sort-dir="store.sortDir"
          @open="entryClick"
          @toggle="(vp) => store.toggleSelect(vp)"
          @menu="onRowMenu"
          @drag-start="onDragStart"
          @drop-on="onDropTo"
          @sort="toggleSort"
        />
        <FileGrid
          v-else
          :entries="windowedEntries"
          :dir-path="store.path"
          :selected="store.selected"
          :active-name="detailEntry?.name"
          :cursor="cursor"
          :is-hidden="isHidden"
          @open="entryClick"
          @toggle="(vp) => store.toggleSelect(vp)"
          @menu="onRowMenu"
          @drag-start="onDragStart"
          @drop-on="onDropTo"
        />

        <div v-if="padBottom" class="browse__pad" :style="{ height: `${padBottom}px` }" aria-hidden="true" />

      </template>
    </template>
        <div v-if="showLoadMore" class="browse__more" data-testid="load-more">
          <span class="browse__more-text">
            大目录已分页:已加载 {{ store.entries.length }} / {{ store.total }} 项,排序与筛选仅对已加载部分生效。
          </span>
          <LnBtn variant="tonal" size="sm" :loading="store.loading" @click="store.loadMore()">继续加载</LnBtn>
        </div>
        <p ref="statsRef" class="browse__stats">{{ contentStats }}</p>
      </div>

      <div v-if="narrow && sheetOpen" class="browse__sheetmask" @click.self="sheetOpen = false" />
      <DetailPanel
        v-if="!narrow || sheetOpen"
        class="browse__detail"
        :class="{ 'is-open': sheetOpen }"
        :tag="detailTag"
        :entry="detailEntry"
        :type-row="typeRow"
        :agg-row="aggRow"
        :lib="detailLib"
        :dir-path="store.path"
        :idle-summary="idleSummary"
        :preview-url="detailPreviewUrl"
        :favorite="detailFavorite"
        :readonly="store.readonly"
        :agg-actions="aggRowActions"
        :agg-open-label="aggOpenLabel"
        @close="clearDetail(); syncAggDetailQuery(''); sheetOpen = false"
        @action="runDetailAction"
        @open="detailOpen"
        @reveal-type="detailRevealType"
        @open-agg="detailOpenAgg"
        @agg-action="runAggRowAction"
        @enter-lib="detailEnterLib"
      />
    </div>

    <!-- 行内浮动菜单(定位到点击处) -->
    <Teleport to="body">
      <div v-if="rowMenu" class="rowmenu-mask" @click="closeRowMenu" @contextmenu.prevent="closeRowMenu">
        <div class="rowmenu ln-pop" :style="{ left: `${rowMenu.x}px`, top: `${rowMenu.y}px` }">
          <button
            v-for="it in rowMenu.items"
            :key="it.key"
            class="rowmenu__item ln-pop__item"
            :class="{ 'ln-pop__item--danger': it.danger, 'ln-pop__item--disabled': it.disabled }"
            type="button"
            @click.stop="onMenuSelect(it.key)"
          >
            <LnIcon v-if="it.icon" :name="it.icon" :size="15" class="ln-pop__icon" />
            <span class="ln-pop__label">{{ it.label }}</span>
          </button>
        </div>
      </div>
    </Teleport>

    <!-- 最近访问(锚定按钮下方) -->
    <Teleport to="body">
      <div v-if="recentOpen" class="recentmask" @click="recentOpen = false">
        <div
          class="recentpop ln-pop"
          data-testid="recent-pop"
          :style="{ left: `${recentPos.x}px`, top: `${recentPos.y}px` }"
        >
          <div class="recentpop__head">
            <span>最近访问</span>
            <button
              v-if="recent.length"
              class="recentpop__clear"
              type="button"
              data-testid="recent-clear"
              @click.stop="clearRecent"
            >
              清空
            </button>
          </div>
          <button
            v-for="r in recent"
            :key="r.vpath"
            class="recentpop__item ln-pop__item"
            type="button"
            data-testid="recent-item"
            :title="r.vpath"
            @click.stop="openRecent(r)"
          >
            <LnIcon name="folder" :size="15" class="ln-pop__icon" />
            <span class="recentpop__name ln-pop__label">{{ recentText(r) }}</span>
            <span class="recentpop__ago ln-pop__hint">{{ formatAgo(r.at, Date.now()) }}</span>
          </button>
          <div v-if="!recent.length" class="recentpop__empty">还没有访问记录</div>
        </div>
      </div>
    </Teleport>

    <!-- 多选操作栏 -->
    </div>

    <SelectionBar
      :offset-bottom="selbarOffset"
      v-if="aggScope ? aggSelCount > 0 : (store.hasSelection && !!store.libId && !typeKind)"
      :count="aggScope ? aggSelCount : store.selected.size"
      :total="aggScope ? aggSelectableRows.length : store.viewEntries.length"
      :can-write="!store.readonly"
      :actions="aggScope ? aggSelActions : undefined"
      @action="onAggSelAction"
      @move="pickMode = 'move'"
      @copy="pickMode = 'copy'"
      @collect="openCollectForSelection"
      @fav="openFavPickForSelection"
      @zip="downloadZipSelection"
      @remove="deleteList = store.selectedVPaths; deleteOpen = true"
      @clear="aggScope ? aggSel.clear() : store.clearSelection()"
    />

    <!-- 新建收藏夹 -->
    <LnModal v-if="lazySeen.has('favNew')" v-model="favNewOpen" title="新建收藏夹" width="380px">
      <LnField label="收藏夹名称">
        <LnInput v-model="favNewName" data-testid="favfolder-new-input" :maxlength="100" @keyup.enter="submitFavCreate" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="favNewOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!favNewName.trim() || favNewBusy" data-testid="favfolder-new-submit" @click="submitFavCreate">创建</LnBtn>
      </template>
    </LnModal>

    <!-- 上传同名冲突 -->
    <LnModal v-if="lazySeen.has('conflict')" v-model="conflictOpen" title="目标文件夹已有同名文件" width="460px">
      <div class="conflict" data-testid="upload-conflict">
        <p class="conflict__lead">
          {{ conflictList.length }} 个待上传文件与当前目录重名:
        </p>
        <ul class="conflict__list">
          <li v-for="n in conflictList.slice(0, 5)" :key="n">{{ n }}</li>
          <li v-if="conflictList.length > 5" class="conflict__more">
            …等 {{ conflictList.length }} 个
          </li>
        </ul>
        <div class="conflict__modes" role="radiogroup" aria-label="同名文件处理方式">
          <label
            v-for="m in CONFLICT_MODES"
            :key="m.value"
            class="conflict__mode"
            :class="{ 'is-on': conflictMode === m.value }"
          >
            <input
              v-model="conflictMode"
              type="radio"
              :value="m.value"
              :data-testid="`conflict-mode-${m.value}`"
            />
            <span class="conflict__mode-main">{{ m.label }}</span>
            <span class="conflict__mode-desc">{{ m.desc }}</span>
          </label>
        </div>
        <label class="conflict__remember">
          <input v-model="conflictRemember" type="checkbox" data-testid="conflict-remember" />
          记住这次选择,以后按同样方式处理
        </label>
      </div>
      <template #footer>
        <LnBtn variant="ghost" data-testid="conflict-cancel" @click="cancelUploadConflict">取消</LnBtn>
        <LnBtn variant="primary" data-testid="conflict-go" @click="confirmUploadConflict">
          开始上传
        </LnBtn>
      </template>
    </LnModal>

    <!-- 新建文件夹 -->
    <LnModal v-model="mkdirOpen" title="新建文件夹" width="380px">
      <LnField label="名称">
        <LnInput v-model="mkdirName" placeholder="输入文件夹名称" @enter="doMkdir" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="mkdirOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!mkdirName.trim()" @click="doMkdir">创建</LnBtn>
      </template>
    </LnModal>

    <!-- 重命名 -->
    <LnModal v-model="renameOpen" title="重命名" width="380px">
      <LnField label="新名称">
        <LnInput v-model="renameValue" placeholder="输入新名称" @enter="doRename" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="renameOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!renameValue.trim() || renameBusy" :loading="renameBusy" @click="doRename">确定</LnBtn>
      </template>
    </LnModal>

    <!-- 聚合行统计(分享访问量 / 合集条目数) -->
    <LnModal
      :model-value="!!aggStats"
      width="420px"
      @update:model-value="(v: boolean) => { if (!v) aggStats = null }"
    >
      <template #header>
        <div class="browse__delhead">
          <span class="browse__delhead-icon"><LnIcon name="chart" :size="20" /></span>
          <h2 class="browse__delhead-title">{{ aggStats?.title }}</h2>
        </div>
      </template>
      <dl class="browse__statrows" data-testid="agg-stats">
        <div v-for="row in aggStats?.rows || []" :key="row.label">
          <dt>{{ row.label }}</dt>
          <dd :title="row.value">{{ row.value }}</dd>
        </div>
      </dl>
      <template #footer>
        <LnBtn variant="ghost" @click="aggStats = null">关闭</LnBtn>
      </template>
    </LnModal>

    <!-- 新建合集 -->
    <LnModal
      v-model="newCollOpen"
      title="新建合集"
      width="420px"
    >
      <p class="collview__hint">合集把不同目录里的文件聚在一起,不会移动或复制原文件。</p>
      <LnField label="合集名称">
        <LnInput v-model="newCollName" placeholder="例如:春节留影" @enter="submitCollectionCreate" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="newCollOpen = false">取消</LnBtn>
        <LnBtn
          variant="primary"
          :loading="newCollBusy"
          :disabled="!newCollName.trim()"
          data-testid="collection-create-ok"
          @click="submitCollectionCreate"
        >
          创建
        </LnBtn>
      </template>
    </LnModal>

    <!-- 删除确认 -->
    <LnModal v-model="deleteOpen" width="420px">
      <template #header>
        <div class="browse__delhead">
          <span class="browse__delhead-icon"><LnIcon name="trash" :size="20" /></span>
          <h2 class="browse__delhead-title">确认删除</h2>
        </div>
      </template>
      <p class="browse__deltext">
        将把以下 {{ deleteList.length }} 项移入<b>回收站</b>，之后仍可从回收站恢复：
      </p>
      <ul class="browse__dellist">
        <li v-for="vp in deleteList.slice(0, 8)" :key="vp">{{ vp.split('/').pop() }}</li>
        <li v-if="deleteList.length > 8" class="browse__delmore">…等 {{ deleteList.length }} 项</li>
      </ul>
      <template #footer>
        <LnBtn variant="ghost" @click="deleteOpen = false">取消</LnBtn>
        <LnBtn variant="danger" data-testid="delete-confirm" @click="doDelete">删除</LnBtn>
      </template>
    </LnModal>

    <!-- 目标目录选择(移动/复制) -->
    <FolderPickModal :open="pickMode !== null" @update:open="onPickOpen" @confirm="onPickConfirm" />

    <!-- 恢复位置:选回原位置或指定库内目录(单条与批量同一入口) -->
    <LnModal v-if="lazySeen.has('restore')" v-model="restoreOpen" title="恢复位置" width="400px">
      <div class="restorepick">
        <p class="restorepick__hint">
          {{ restoreRows.length === 1 ? `「${restoreRows[0]?.name || ''}」` : `选中的 ${restoreRows.length} 项` }}恢复到哪里?
          同名文件会自动改名,不会覆盖。
        </p>
        <div class="restorepick__opts">
          <LnBtn block class="restorepick__opt" data-testid="restore-original" @click="restoreOriginal">回原位置</LnBtn>
          <LnBtn block class="restorepick__opt" data-testid="restore-choose-dir" @click="restoreToChosen">指定目录</LnBtn>
        </div>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="restoreOpen = false">取消</LnBtn>
      </template>
    </LnModal>

    <!-- 加入合集 -->
    <CollectionPickModal v-if="lazySeen.has('collect')" v-model:open="collectOpen" :vpaths="collectVPaths" />
    <FavFolderPickModal v-if="lazySeen.has('favPick')" v-model:open="favPickOpen" :vpaths="favPickVPaths" />

    <!-- 改分享码(分享链接 /s/<code> 可自定义) -->
    <LnModal v-if="lazySeen.has('shareCode')" v-model="shareCodeOpen" title="修改分享链接" width="440px">
      <div class="sharecode">
        <p class="sharecode__hint">
          分享链接由自己定,便于记忆与分发。只能用 4~32 位字母、数字、<code>-</code> 或 <code>_</code>;留空恢复为系统生成的分享码。
        </p>
        <label class="sharecode__row">
          <span class="sharecode__pre">{{ shareUrlPrefix }}</span>
          <input v-model="shareCodeValue" class="sharecode__in" data-testid="share-code-input" spellcheck="false" maxlength="32" placeholder="例如 spring-2024">
        </label>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="shareCodeOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="shareCodeBusy" data-testid="share-code-ok" @click="submitShareCode">保存</LnBtn>
      </template>
    </LnModal>

    <!-- 分享二维码:服务端按 id 出图,URL 不含分享码 -->
    <LnModal v-if="lazySeen.has('shareQr')" v-model="shareQrOpen" title="分享二维码" width="360px">
      <div class="shareqr">
        <img v-if="shareQrSrc" class="shareqr__img" data-testid="share-qr-img" :src="shareQrSrc" alt="分享二维码">
        <p class="shareqr__hint">扫码直接打开分享链接 · {{ shareQrTarget?.name || '' }}</p>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="shareQrOpen = false">关闭</LnBtn>
      </template>
    </LnModal>

    <!-- 分享当前条目 -->
    <ShareCreateModal v-model:open="shareOpen" :vpath="shareTarget.vpath" :name="shareTarget.name" />

    <!-- 归档预览 / 安全解压 -->
    <ZipPreviewModal v-if="lazySeen.has('zip')" v-model:open="zipOpen" :vpath="zipTarget.vpath" :name="zipTarget.name" @done="store.refresh()" />

    <!-- 详情 -->
    <LnModal v-if="lazySeen.has('info')" :model-value="infoOpen" :title="infoData?.name ?? '详情'" width="420px" @update:model-value="infoOpen = $event">
      <div v-if="infoData" class="browse__info">
        <div class="browse__info-row"><span>类型</span><span>{{ infoData.isDir ? '文件夹' : '文件' }}</span></div>
        <div class="browse__info-row"><span>大小</span><span>{{ fmtSize(infoData.size) }}</span></div>
        <div class="browse__info-row"><span>修改时间</span><span>{{ fmtDateTime(infoData.modTime) }}</span></div>
        <div class="browse__info-row"><span>路径</span><span class="browse__info-path">{{ infoVPath }}</span></div>
      </div>
      <LnSpinner v-else class="browse__loading" />
    </LnModal>

    <!-- 移入保险箱:未解锁时输入密码 -->
    <LnModal v-if="lazySeen.has('vaultImport')" v-model="vaultImportOpen" title="移入保险箱" width="400px">
      <p class="browse__deltext">
        将把 {{ vaultImportList.length }} 项移动进保险箱并加密保存,原位置不再保留。请输入保险箱密码以解锁:
      </p>
      <LnField label="保险箱密码">
        <LnInput v-model="vaultImportPw" type="password" placeholder="输入密码" @enter="doVaultImport" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="vaultImportOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="vaultImportBusy || !vaultImportPw" @click="doVaultImport">移入</LnBtn>
      </template>
    </LnModal>

    <!-- 外部文件拖入遮罩 -->
    <Teleport to="body">
      <div v-if="up.dropActive" class="dropmask">
        <div class="dropmask__card">
          <LnIcon name="upload" :size="40" />
          <p>松开以上传到当前目录</p>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
/* 键盘光标与详情选中分离,避免单击详情被误认为批量选中。 */
.browse__batch {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: 6px var(--sp-3);
  margin-bottom: var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.browse__batch-label {
  flex: none;
  font-variant-numeric: tabular-nums;
}
.browse__batch-track {
  flex: 1;
  height: 4px;
  border-radius: var(--radius-pill);
  background: var(--l-outline);
  overflow: hidden;
}
.browse__batch-fill {
  height: 100%;
  background: var(--l-primary);
  transition: width 120ms linear;
}
.browse__batch-track.is-indeterminate::after {
  content: '';
  display: block;
  width: 40%;
  height: 100%;
  background: var(--l-primary);
  animation: browse-batch-slide 1.1s var(--ease, ease-in-out) infinite;
}
@keyframes browse-batch-slide {
  from { transform: translateX(-100%); }
  to { transform: translateX(250%); }
}

/* Ctrl+L 路径跳转条:贴在工具栏下方一行 */
.browse__jump {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: 0 var(--sp-3) var(--sp-2);
  color: var(--l-text-dim);
}
.browse__jump-in {
  flex: 1;
  min-width: 0;
  padding: 6px 10px;
  border: 1px solid var(--l-primary);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text);
  font-size: var(--fs-sm);
}
.browse__jump-hint {
  flex: none;
  font-size: var(--fs-caption);
}

/* 最近访问按钮(宽屏也显示,区别于只在窄屏出现的 .browse__railbtn) */
.browse__recent {
  display: inline-flex;
  flex: none;
  align-items: center;
  gap: 4px;
  height: calc(var(--touch-target) - 8px);
  padding: 0 var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.browse__recent:hover {
  color: var(--l-primary);
  border-color: var(--l-primary);
}

/* 最近访问下拉 */
.recentmask {
  position: fixed;
  inset: 0;
  z-index: 1100;
}
.recentpop {
  position: fixed;
  min-width: 264px;
  max-width: 380px;
  z-index: 1101;
}.recentpop__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 4px var(--sp-2) 6px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.recentpop__clear {
  border: 0;
  background: none;
  color: var(--l-primary);
  font-size: inherit;
  cursor: pointer;
}
.recentpop__item { width: 100%; }
.recentpop__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.recentpop__ago {
  flex: none;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.recentpop__empty {
  padding: var(--sp-3);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}

/* 上传同名冲突弹窗 */
.conflict__lead {
  margin: 0 0 var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.conflict__list {
  margin: 0 0 var(--sp-3);
  padding-left: 18px;
  font-size: var(--fs-sm);
  max-height: 120px;
  overflow: auto;
}
.conflict__more {
  color: var(--l-text-dim);
}
.conflict__modes {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.conflict__mode {
  display: grid;
  grid-template-columns: auto 1fr;
  column-gap: var(--sp-2);
  align-items: baseline;
  padding: 8px 10px;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  cursor: pointer;
}
.conflict__mode.is-on {
  border-color: var(--l-primary);
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 8%, transparent);
}
.conflict__mode-main {
  font-size: var(--fs-sm);
  font-weight: 600;
}
.conflict__mode-desc {
  grid-column: 2;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.conflict__remember {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-top: var(--sp-3);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  cursor: pointer;
}

/* 键盘光标落在 FileList / FileGrid 渲染的行上,需穿透组件 scoped 样式。 */
.browse__main :deep(.is-cursor) {
  outline: 2px solid var(--l-primary);
  outline-offset: -2px;
  border-radius: var(--radius-md);
}
.browse__head {
  grid-column: 2;
  grid-row: 1;
  display: flex;
  flex-direction: column;
  gap: 0;
  min-width: 0;
  padding: 0;
  overflow: hidden;
  border-bottom: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
}
.browse__head-l1 { display: flex; align-items: center; gap: var(--sp-3); min-width: 0; min-height: 38px; padding: 4px var(--sp-3) 0; }
/* 第二行:类型筛选 + 排序 + 视图 + 全选;单列一行后 1440 下不再互相挤压 */
.browse__head-l2 { display: flex; align-items: center; gap: var(--sp-2); min-width: 0; padding: 2px var(--sp-3) 6px; flex-wrap: nowrap; }
/* 按类型页:标题进工具栏,不占内容区一行。 */
.browse__l2title { flex: none; font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); white-space: nowrap; }
.browse__recent--tool { height: 32px; flex: none; margin-left: auto; }
/* 按类型页首行被移除:工具条自带上下留白,不再叠出空行。 */
.browse__head-l2:first-child { padding-top: 4px; }
/* 聚合范围:类型/搜索/全选/排序/视图/批量都在这一行;窄屏允许换行,不再溢出。 */
.browse__head-l2--agg { flex-wrap: wrap; row-gap: var(--sp-2); min-height: 44px; }
/* 下钻容器工具条:占工具条那一格(grid col 2 / row 1),与普通工具条同内边距,
   这样返回键和上面的标题左对齐,不会比内容区多缩进一截。
   底色与下边框必须和 .browse__head 一致——少了这条线,工具条与内容区就糊成一片。 */
.browse__comboslot {
  grid-column: 2;
  grid-row: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 6px var(--sp-3) 2px;
  border-bottom: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
}
.browse__head :deep(.crumbs) { flex: 1 1 auto; min-width: 120px; flex-wrap: nowrap; overflow: hidden; font-size: var(--fs-sm); white-space: nowrap; }

/* 虚拟滚动的上下占位 */
.browse__pad {
  flex: none;
}
/* 类型页网格态:占位要横跨整行,否则会占掉一个卡片格子。 */
.browse__pad--grid {
  grid-column: 1 / -1;
}

.browse__more {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-3);
  border-top: 1px dashed var(--l-outline);
  flex-wrap: wrap;
}
.browse__more-text {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}

/* 行内浮动菜单 */
.rowmenu-mask {
  position: fixed;
  inset: 0;
  z-index: 1100;
}
.rowmenu {
  position: fixed;
  min-width: 168px;
  z-index: 1101;
  max-height: min(70vh, 520px);
  overflow-y: auto;
}
.rowmenu__item--disabled { opacity: 0.45; }

.browse__loading {
  align-self: center;
  margin: var(--sp-8) 0;
}
.browse__delhead {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  width: 100%;
}
.browse__delhead-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: var(--radius-md);
  color: var(--l-danger);
  background: var(--l-danger); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-danger) 14%, transparent);
  border: 1px solid var(--l-danger); /* fallback: color-mix 不支持时 */
  border: var(--stroke) solid color-mix(in srgb, var(--l-danger) 32%, transparent);
}
.browse__delhead-title {
  font-size: var(--fs-lg);
  font-weight: 600;
  color: var(--l-danger);
}
/* 聚合行统计弹窗 */
.browse__statrows { margin: 0; padding: 0 2px; }
.browse__statrows > div { display: flex; justify-content: space-between; gap: var(--sp-3); padding: 7px 0;
  border-bottom: var(--stroke) dashed var(--l-outline); font-size: var(--fs-caption); }
.browse__statrows > div:last-child { border-bottom: 0; }
.browse__statrows dt { flex: none; color: var(--l-text-dim); }
.browse__statrows dd { margin: 0; min-width: 0; overflow: hidden; text-align: right; color: var(--l-text);
  text-overflow: ellipsis; white-space: nowrap; }

.browse__deltext {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.browse__dellist {
  margin-top: var(--sp-2);
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  font-size: var(--fs-sm);
  max-height: 200px;
  overflow-y: auto;
}
.browse__delmore { color: var(--l-text-dim); }

.browse__info {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.browse__info-row {
  display: flex;
  justify-content: space-between;
  gap: var(--sp-3);
  font-size: var(--fs-sm);
}
.browse__info-row > span:first-child { color: var(--l-text-dim); flex: none; }
.browse__info-row > span:last-child { text-align: right; word-break: break-all; }
.browse__info-path { font-size: var(--fs-xs); color: var(--l-text-dim); }

.dropmask {
  position: fixed;
  inset: 0;
  z-index: 1400;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-ink) 72%, transparent);
  pointer-events: none;
}
.dropmask__card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-8) var(--sp-8);
  border: 2px dashed var(--l-primary);
  border-radius: var(--radius-xl);
  background: var(--l-surface);
  color: var(--l-primary);
  font-size: var(--fs-lg);
}
/* 跨库按类型视图 */
.tv { display: flex; flex-direction: column; gap: var(--sp-3); }
.tv__list {
  display: flex; flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
}
.tvrow {
  display: grid;
  grid-template-columns: 34px minmax(0, 1fr) 84px 104px;
  align-items: center; gap: var(--sp-3);
  padding: 9px var(--sp-4);
  border: 0; border-bottom: var(--stroke) solid var(--l-outline);
  background: transparent; text-align: left;
  font-size: var(--fs-sm); color: var(--l-text); cursor: pointer;
}
.tvrow:last-child { border-bottom: 0; }
.tvrow:hover { background: rgb(40 91 200 / 0.05); background: color-mix(in srgb, var(--l-primary) 5%, transparent); }
.tvrow.is-cur { background: rgb(40 91 200 / 0.10); background: color-mix(in srgb, var(--l-primary) 10%, transparent); }
/* 缩略图/图标底板:列表态是小方块,网格态是 16:10 封面 */
.tvrow__thumb {
  position: relative; overflow: hidden; flex: none;
  display: flex; align-items: center; justify-content: center;
  width: 34px; height: 34px; border-radius: 9px;
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 9%, var(--l-surface-high));
  color: var(--l-primary);
}
.tvrow__thumb img { display: block; width: 100%; height: 100%; object-fit: cover; }
.tvrow__thumb[data-kind='video'] { background: var(--l-surface-high); background: color-mix(in srgb, #8b5cf6 12%, var(--l-surface-high)); color: #7c3aed; }
.tvrow__thumb[data-kind='audio'] { background: var(--l-surface-high); background: color-mix(in srgb, #ec4899 12%, var(--l-surface-high)); color: #db2777; }
.tvrow__thumb[data-kind='doc'] { background: var(--l-surface-high); background: color-mix(in srgb, #22c55e 12%, var(--l-surface-high)); color: #16a34a; }
.tvrow__thumb[data-kind='archive'] { background: var(--l-surface-high); background: color-mix(in srgb, #f59e0b 14%, var(--l-surface-high)); color: #b45309; }
.tvrow__play, .tvrow__kbd { display: none; }
.tvrow__name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-weight: 500; line-height: 1.35; }
.tvrow__main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.tvrow__dir, .tvrow__time { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tvrow__size { font-size: var(--fs-caption); color: var(--l-text-dim); text-align: right; font-variant-numeric: tabular-nums; }
.tv__more { display: flex; justify-content: center; padding: var(--sp-2) 0; }

/* 网格模式:按类型聚合的卡片(参考「媒体库」质感:封面 + 悬浮态 + 类型角标) */
.tv__list--grid {
  display: grid; grid-template-columns: repeat(auto-fill, minmax(184px, 1fr)); gap: var(--sp-3);
  background: transparent; border: 0; border-radius: 0; overflow: visible;
}
.tv__list--grid .tvrow {
  display: flex; flex-direction: column; align-items: stretch; gap: 0;
  padding: 0; overflow: hidden;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg);
  background: var(--l-surface); min-height: 0;
  box-shadow: 0 1px 2px rgb(15 23 42 / 5%);
  transition: border-color 0.18s ease, box-shadow 0.18s ease, transform 0.18s ease;
}
.tv__list--grid .tvrow:last-child { border-bottom: var(--stroke) solid var(--l-outline); }
.tv__list--grid .tvrow:hover {
  border-color: var(--l-outline);
  border-color: color-mix(in srgb, var(--l-primary) 42%, var(--l-outline));
  box-shadow: 0 12px 26px -16px rgb(15 23 42 / 42%);
  transform: translateY(-1px);
}
.tv__list--grid .tvrow.is-cur {
  border-color: var(--l-outline);
  border-color: color-mix(in srgb, var(--l-primary) 58%, var(--l-outline));
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 5%, var(--l-surface));
}
.tv__list--grid .tvrow__thumb {
  width: 100%; height: auto; aspect-ratio: 16 / 10; border-radius: 0;
  background: var(--l-surface-high);
}
.tv__list--grid .tvrow__thumb[data-kind='image'] { background: var(--l-surface-high); background: color-mix(in srgb, #4f6ef7 14%, var(--l-surface-high)); color: #3b5bdb; }
.tv__list--grid .tvrow__thumb[data-kind='video'] { background: var(--l-surface-high); background: color-mix(in srgb, #8b5cf6 16%, var(--l-surface-high)); color: #7c3aed; }
.tv__list--grid .tvrow__thumb[data-kind='audio'] { background: var(--l-surface-high); background: color-mix(in srgb, #ec4899 14%, var(--l-surface-high)); color: #db2777; }
.tv__list--grid .tvrow__thumb[data-kind='doc'] { background: var(--l-surface-high); background: color-mix(in srgb, #22c55e 14%, var(--l-surface-high)); color: #16a34a; }
.tv__list--grid .tvrow__thumb[data-kind='archive'] { background: var(--l-surface-high); background: color-mix(in srgb, #f59e0b 16%, var(--l-surface-high)); color: #b45309; }
.tv__list--grid .tvrow__thumb img { width: 100%; height: 100%; object-fit: cover; }
.tv__list--grid .tvrow__play {
  display: flex; position: absolute; inset: 0; align-items: center; justify-content: center;
  color: #fff; background: rgb(15 23 42 / 18%); background: radial-gradient(circle at center, rgb(15 23 42 / 42%), rgb(15 23 42 / 8%) 70%);
  opacity: 0; transition: opacity 0.18s ease;
}
.tv__list--grid .tvrow:hover .tvrow__play, .tv__list--grid .tvrow.is-cur .tvrow__play { opacity: 1; }
.tv__list--grid .tvrow__kbd {
  display: inline-flex; position: absolute; left: 8px; bottom: 8px; padding: 1px 8px;
  border-radius: 999px; font-size: 11px; line-height: 18px; color: #fff;
  background: rgb(15 23 42 / 55%);
}
.tv__list--grid .tvrow__main { width: auto; padding: 10px 12px 0; gap: 3px; }
.tv__list--grid .tvrow__name { font-size: var(--fs-sm); font-weight: 600; }
.tv__list--grid .tvrow__dir { font-size: 11px; }
.tv__list--grid .tvrow__size,
.tv__list--grid .tvrow__time { display: none; }

@media (max-width: 900px) {
  .tvrow { grid-template-columns: 18px minmax(0, 1fr) 84px; }
  .tvrow__time { display: none; }
}

.browse__scope { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }

.browse__main :deep(.feg__thumb) { border-radius: var(--radius-md) var(--radius-md) 0 0; }
.browse__main :deep(.feg--img .feg__thumb) { background: var(--l-surface-high); background: color-mix(in srgb, #4f6ef7 12%, var(--l-surface-high)); color: #4f6ef7; }
.browse__main :deep(.feg--vid .feg__thumb) { background: var(--l-surface-high); background: color-mix(in srgb, #8b5cf6 14%, var(--l-surface-high)); color: #8b5cf6; }
.browse__main :deep(.feg--aud .feg__thumb) { background: var(--l-surface-high); background: color-mix(in srgb, #ec4899 12%, var(--l-surface-high)); color: #ec4899; }
.browse__main :deep(.feg--doc .feg__thumb) { background: var(--l-surface-high); background: color-mix(in srgb, #22c55e 12%, var(--l-surface-high)); color: #22c55e; }
.browse__main :deep(.feg--zip .feg__thumb) { background: var(--l-surface-high); background: color-mix(in srgb, #f59e0b 14%, var(--l-surface-high)); color: #b45309; }
.browse__main :deep(.feg--dir .feg__thumb) { background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface-high)); color: var(--l-primary); }
.browse__main :deep(.feg) { border-radius: var(--radius-md); }

/* ===== 统一三栏容器(对齐原型:一张卡内的 左范围栏 / 中内容 / 右详情) ===== */
.browse { display: flex; flex-direction: column; gap: var(--sp-3); min-height: 0; align-items: stretch; flex: 1 1 auto; }
.browse > :not(.browse__rail) { grid-column: auto; min-width: 0; }
.browse__pagehead { display: flex; align-items: flex-end; justify-content: space-between; gap: var(--sp-4); flex-wrap: wrap; }
.browse__h1 { margin: 0; font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; }
.browse__sub { margin: 4px 0 0; font-size: var(--fs-sm); color: var(--l-text-dim); }
.browse__syncwarn { display: flex; align-items: center; gap: var(--sp-2); margin-top: 2px; font-size: var(--fs-sm); color: var(--l-danger); }
.browse__acts { display: flex; align-items: center; gap: var(--sp-2); }
/* 范围栏抽屉的开关按钮:仅窄屏出现 */
.browse__railbtn {
  display: none;
  flex: none;
  align-items: center;
  gap: 4px;
  white-space: nowrap;
  height: calc(var(--touch-target) - 8px);
  padding: 0 var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.browse__railbtn:hover { color: var(--l-primary); border-color: var(--l-primary); }
.browse__wrap {
  display: grid;
  grid-template-columns: 190px minmax(0, 1fr) 280px;
  grid-template-rows: auto minmax(0, 1fr);
  /* 撑满主区剩余高度(主区是纵向 flex),不再写死 720px 上限 */
  flex: 1 1 auto;
  height: auto;
  min-height: 460px;
  overflow: hidden;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  box-shadow: var(--card-shadow);
}
.browse__rail {
  grid-column: 1;
  grid-row: 1 / -1;
  min-width: 0;
  min-height: 0;
  overflow: auto;
  padding: var(--sp-2);
  border-right: var(--stroke) solid var(--l-outline);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 96%, var(--l-ink));
}
.browse__foot {
  margin-top: auto;
  padding-top: var(--sp-3);
  border-top: var(--stroke) dashed var(--l-outline);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}

</style>

<style scoped>
/* ===== 五区直线布局(参照 v9 files-layout:左 | 中上 | 中间 | 中下 | 右) ===== */
.browse__body { display: contents; }
.browse__main {
  grid-column: 2;
  grid-row: 2;
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow: auto;
  padding: var(--sp-3);
  overscroll-behavior: contain;
}
.browse__detail {
  grid-column: 3;
  grid-row: 1 / -1;
  width: auto;
  border-left: var(--stroke) solid var(--l-outline);
}
/* 窄屏底部抽屉的蒙层:只在抽屉打开时渲染 */
.browse__sheetmask { position: fixed; inset: 0; z-index: 619; background: rgb(15 23 42 / 24%); }
.browse__stats {
  position: sticky;
  bottom: calc(var(--sp-3) * -1);
  z-index: 2;
  margin: auto calc(var(--sp-3) * -1) 0;
  padding: var(--sp-2) var(--sp-3);
  border-top: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
}
@media (max-width: 1200px) {
  .browse__wrap { grid-template-columns: 170px minmax(0, 1fr); }
  /* 窄屏把详情变成底部抽屉:选中条目即可看,点 × 关闭。
     未选中任何条目时不渲染抽屉,避免一块空面板长期盖住左栏下半部分。 */
  .browse__wrap[data-detail=''] .browse__detail:not(.is-open) { display: none; }
  .browse__detail {
    position: fixed;
    /* 让开左侧范围栏,抽屉不挡左栏点击 */
    left: calc(170px + var(--sp-3));
    right: var(--sp-2);
    bottom: var(--sp-2);
    z-index: 620;
    max-height: 62vh;
    overflow: auto;
    box-shadow: 0 18px 44px rgb(15 23 42 / 22%);
  }
  /* 抽屉里预览图别按 16:9 撑满整屏,否则下面的元信息与操作全被挤出可视区 */
  .browse__detail :deep(.dpanel__prev) { aspect-ratio: auto; height: 84px; margin: var(--sp-2) var(--sp-3); }
}
@media (max-width: 900px) {
  .browse__wrap { grid-template-columns: minmax(0, 1fr); }
  .browse__rail { display: none; }
  .browse__rail--open {
    display: flex;
    position: fixed;
    left: 0;
    top: 0;
    bottom: 0;
    width: min(280px, 82vw);
    z-index: 640;
    border-radius: 0;
    box-shadow: 0 18px 44px rgb(15 23 42 / 28%);
  }
  .browse__railov {
    position: fixed;
    inset: 0;
    z-index: 639;
    background: rgb(15 23 42 / 32%);
    background: color-mix(in srgb, var(--l-ink) 48%, transparent);
  }
  .browse__head, .browse__main { grid-column: 1; }
  .browse__railbtn { display: inline-flex; }
  /* 左栏已隐藏,抽屉回到整宽 */
  .browse__detail { left: var(--sp-2); }
  .browse__strip-note { width: 100%; margin-left: 0; }
  /* 触控目标不小于 44px */
  .browse__op { min-height: 44px; }
}
@media (max-width: 720px) {
  .browse__h1 { font-size: var(--fs-xl); }
  .browse__detail { max-height: 70vh; }
}
</style>

<style scoped>
/* 二级范围聚合视图(我的收藏 / 合集 / 分享 / 回收站) */
.agg { display: flex; flex-direction: column; gap: var(--sp-3); }
.agg__head { display: flex; align-items: center; gap: 6px; font-size: var(--fs-sm); }
.agg__ic { width: 24px; height: 24px; border-radius: var(--radius-sm); display: grid; place-items: center;
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface-high)); color: var(--l-primary); }
.agg__head b { font-weight: 600; }
.agg__dot, .agg__sub { color: var(--l-text-dim); }
.agg__count { margin-left: auto; font-size: var(--fs-caption); color: var(--l-text-dim); }
/* 批 2:四个 scope 全部迁入 AggScopeView,旧 .aggcard/.sharecard/.trash 样式副本
   已随模板删除——卡片样式分别由 AggCard.vue / ShareCard.vue / TrashRow.vue 提供。 */
.agg__act { margin-left: var(--sp-2); padding: 4px 11px; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-pill);
  background: transparent; color: var(--l-danger); font-size: var(--fs-xs); cursor: pointer;
  transition: border-color 0.15s ease, background-color 0.15s ease, color 0.15s ease; }
.agg__act:hover { border-color: var(--l-danger); }
.agg__act--primary { color: var(--l-primary); }
.agg__act--primary:hover { border-color: var(--l-primary); background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 8%, transparent); }
.agg__act--danger { color: var(--l-danger); }
.agg__act:disabled { opacity: 0.45; cursor: not-allowed; }
.agg__act:disabled:hover { border-color: var(--l-outline); }
.agg__empty { padding: var(--sp-4) 0; }
/* 收藏夹区仍在用的列表容器(卡片本体样式在 AggCard / ShareCard / TrashRow 内)。
   容器自己负责圆角与描边:选中态通栏到边缘,不能在两侧留内缩线条。 */
.agg__grid--list { display: flex; flex-direction: column; gap: 0; padding: 0; background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); overflow: hidden; }

/* 我的收藏:收藏夹像文件夹一样展示(单击选中,双击下钻) */
.favmain { padding: var(--sp-4) 0 var(--sp-2); }
.favmain__head { display: flex; align-items: center; gap: var(--sp-2); margin-bottom: var(--sp-2); }
.favmain__count { font-size: var(--fs-xs); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.favmain__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(180px, 1fr)); gap: var(--sp-3); }
.favfoldercard {
  position: relative; display: flex; flex-direction: column; min-width: 0; padding: 0 0 10px; overflow: hidden; text-align: left;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface); color: var(--l-text); cursor: pointer;
  transition: border-color .15s, background .15s;
}
.favfoldercard:hover { border-color: var(--l-outline); border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline)); }
.favfoldercard.is-cur { border-color: var(--l-primary); outline: 1px solid var(--l-primary); outline-offset: -1px; }
/* 拖入态:整卡描边高亮,明确「松手就放进这个收藏夹」 */
.favfoldercard.is-drop {
  border-color: var(--l-primary);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface));
  outline: 2px dashed var(--l-primary);
  outline-offset: -2px;
}
.favfoldercard__thumb {
  position: relative;
  aspect-ratio: 16 / 10;
  display: grid;
  place-items: center;
  overflow: hidden;
  background: var(--l-surface-high);
  color: var(--l-primary);
}
.favfoldercard__ficon { grid-area: 1 / 1; z-index: 0; opacity: 0.55; }
.favfoldercard__thumb--collage {
  grid-template-columns: repeat(2, 1fr);
  grid-template-rows: repeat(2, 1fr);
  gap: 1px;
  place-items: stretch;
}
.favfoldercard__thumb--collage .favfoldercard__ficon { display: none; }
.favfoldercard__tile { width: 100%; height: 100%; object-fit: cover; display: block; }
.favfoldercard__name { margin: 9px 11px 0; font-size: var(--fs-sm); font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.favfoldercard__meta { margin: 3px 11px 0; color: var(--l-text-dim); font-size: var(--fs-xs); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
/* Q1 兜底:双击下钻仍是主语义,触屏用显式「打开」按钮(不引入 UI 框架、不投影)。 */
.favfoldercard__open {
  position: absolute;
  top: 6px;
  right: 6px;
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  padding: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  color: var(--l-primary);
  cursor: pointer;
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.favfoldercard:hover .favfoldercard__open,
.favfoldercard.is-cur .favfoldercard__open,
.favfoldercard__open:focus-visible { opacity: 1; }
@media (hover: none) { .favfoldercard__open { opacity: 1; } }
.favfoldercard__open:hover { border-color: var(--l-primary); }
/* 列表模式:收藏夹卡片压成行(与 aggcard 列表行一致) */
.favmain__grid.agg__grid--list { display: flex; flex-direction: column; gap: 0; padding: 0; background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); overflow: hidden; }
.favmain__grid.agg__grid--list .favfoldercard { flex-direction: row; align-items: center; padding: 0 var(--sp-3); border: 0;
  border-bottom: var(--stroke) solid var(--l-outline); border-radius: 0; background: transparent; min-height: 52px; }
.favmain__grid.agg__grid--list .favfoldercard:last-child { border-bottom: 0; }
.favmain__grid.agg__grid--list .favfoldercard:hover { background: var(--l-surface-high); }
/* 选中态:整行通栏底色,与容器圆角对齐;卡片自身不再画一圈内缩 outline。 */
.favmain__grid.agg__grid--list .favfoldercard.is-cur {
  outline: 0;
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface));
}
.favmain__grid.agg__grid--list .favfoldercard.is-drop { outline: 2px dashed var(--l-primary); outline-offset: -3px; }
.favmain__grid.agg__grid--list .favfoldercard__thumb { aspect-ratio: auto; width: 34px; height: 34px; flex: none; border-radius: var(--radius-sm); }
.favmain__grid.agg__grid--list .favfoldercard__tile:nth-child(n+2) { display: none; }
.favmain__grid.agg__grid--list .favfoldercard__name { margin: 0; flex: 0 1 auto; }
.favmain__grid.agg__grid--list .favfoldercard__meta { margin: 0 0 0 auto; padding-left: var(--sp-3); flex: 0 1 auto; max-width: 42%; }

/* 分享栅格列宽已收进 AggScopeView:信息型卡用 260px,窄屏降到 220px,
   与收藏/合集的 180→132px 同一套密度规则。 */

/* 回收站外壳:表头与 TrashRow 行槽共用 --trash-cols,避免两处列宽漂移。 */
.trash {
  --trash-cols: 34px minmax(0, 1.6fr) 86px minmax(0, 1.1fr) 132px 96px 168px;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
}
.trash :deep(.agscope__bar) { padding: var(--sp-2) var(--sp-3); }
/* 保留策略提示条:回收站顶部一行,说明实际保留天数(来自设置),管理员可直接跳过去改。 */
.trash__policy {
  display: flex; align-items: center; gap: var(--sp-2);
  margin: 0; padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-xs); color: var(--l-text-dim);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.trash__policy-link { margin-left: auto; flex: none; color: var(--l-primary); text-decoration: none; }
.trash__policy-link:hover { text-decoration: underline; }
.trash__filters {
  display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap;
  padding: var(--sp-2) var(--sp-3); border-bottom: var(--stroke) solid var(--l-outline);
}
.trash__filter { display: inline-flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-xs); color: var(--l-text-dim); }
.trash__filter select { min-height: 28px; padding: 0 var(--sp-2); border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline); background: var(--l-surface); color: var(--l-text); }
.trash__filter-count { margin-left: auto; font-size: var(--fs-xs); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.trash :deep(.agscope__grid),
.trash :deep(.agscope__grid--list) {
  display: flex; flex-direction: column; gap: 0; padding: 0;
  border: 0; border-radius: 0; background: transparent;
}
/* 网格模式:真·紧凑卡片栅格(列表模式仍走上面的表格行)。 */
.trash :deep(.agscope__grid:not(.agscope__grid--list)) {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
  gap: var(--sp-3);
  padding: var(--sp-3);
}
.trash :deep(.agscope__cell) { min-width: 0; }
.trash__head {
  display: grid; grid-template-columns: var(--trash-cols);
  align-items: center; gap: var(--sp-2);
  height: 38px; padding: 0 var(--sp-3);
  border-bottom: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high); font-size: var(--fs-xs); color: var(--l-text-dim);
}
.trash__check { display: inline-flex; align-items: center; justify-content: center; }
.trash__check input { width: 15px; height: 15px; accent-color: var(--l-primary); cursor: pointer; }
@media (max-width: 1200px) {
  .trash { --trash-cols: 30px minmax(0, 1.6fr) 74px 120px 86px 150px; }
  .trash__head > span:nth-child(4) { display: none; }
}
@media (max-width: 720px) {
  .trash { --trash-cols: 28px minmax(0, 1fr) 84px 140px; }
  .trash__head > span:nth-child(3), .trash__head > span:nth-child(4), .trash__head > span:nth-child(5) { display: none; }
}

/* 合集内容弹窗 */
.collview {
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-height: 320px;
  overflow: auto;
  margin-top: var(--sp-2);
}
.collview__hint {
  margin: 0;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.collview__item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: 36px;
  padding: 0 var(--sp-2);
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-text);
  text-align: left;
}
.collview__item:hover { background: var(--l-surface-high); }
.collview__name {
  flex: none;
  max-width: 180px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.collview__path {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
}

/* 改分享码弹窗 */
.restorepick { display: flex; flex-direction: column; gap: var(--sp-3); }
.restorepick__hint { margin: 0; font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.6; }
.restorepick__opts { display: flex; flex-direction: column; gap: var(--sp-2); }
.restorepick__opt { justify-content: flex-start !important; min-height: 44px !important; }
.shareqr { display: flex; flex-direction: column; align-items: center; gap: var(--sp-3); }
.shareqr__img { width: 256px; height: 256px; image-rendering: pixelated; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); }
.shareqr__hint { margin: 0; color: var(--l-text-dim); font-size: var(--fs-caption); text-align: center; }
.sharecode { display: flex; flex-direction: column; gap: var(--sp-3); }
.sharecode__hint { margin: 0; color: var(--l-text-dim); font-size: var(--fs-caption); line-height: 1.6; }
.sharecode__hint code { padding: 0 4px; border-radius: 4px; background: var(--l-surface-high); font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
.sharecode__row {
  display: flex; align-items: center; gap: 0; height: 40px; padding: 0 var(--sp-3);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface); overflow: hidden;
}
.sharecode__row:focus-within { border-color: var(--l-primary); box-shadow: 0 0 0 3px rgb(40 91 200 / 0.12); }
.sharecode__pre { flex: none; color: var(--l-text-dim); font-size: var(--fs-caption); font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
.sharecode__in {
  flex: 1 1 auto; min-width: 0; height: 100%; border: 0; outline: none;
  background: transparent; color: var(--l-text); font-size: var(--fs-body);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
</style>
