<script setup lang="ts">
// 文件浏览:列表/网格、面包屑、排序筛选、多选批量操作、内部拖拽移动、
// 整窗拖入上传、分块上传管理器、新建/改名/删除/详情、目标目录选择。
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCheck from '@/components/ui/LnCheck.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import BrowseRowMenu from './BrowseRowMenu.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import { type MenuItem } from '@/components/ui/LnMenu.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import Breadcrumb, { type CrumbDir } from './Breadcrumb.vue'
import DetailPanel from './DetailPanel.vue'
import FileGrid from './FileGrid.vue'
import FileList from './FileList.vue'
import FileToolbar from './FileToolbar.vue'
import KindBrowser from './KindBrowser.vue'
import ScopeRail from './ScopeRail.vue'
import ViewSeg from './ViewSeg.vue'
import { useDetailPanel } from './useDetailPanel'
import { buildRowMenuItems } from './useBrowseRowMenuItems'
import { useBrowseDetailExtras } from './useBrowseDetailExtras'
import { useBrowseHeaderNav } from './useBrowseHeaderNav'
import { useComboDrill } from './useComboDrill'
import { useBrowseBatch } from './useBrowseBatch'
import type { AggAction, AggRow, AggScope } from './agg'
import { aggActionList } from './agg'
import LibraryGrid from './LibraryGrid.vue'
import { overview, type OverviewResp } from '@/api/modules/storage'
import { useAuthStore } from '@/stores/auth'
import { favoritesList, favoritesAdd, favoritesRemove } from '@/api/modules/favorites'
import { collectionCreate, collectionDelete } from '@/api/modules/collection'
import { favFoldersAdd, favFoldersCreate, type FavFolder } from '@/api/modules/favorites'
import { trashDelete } from '@/api/modules/trash'
import SelectionBar from './SelectionBar.vue'
import { batchCopyShareLinks, batchRevokeShares } from './shareBatch'
import { defineAsyncComponent } from 'vue'
const FolderPickModal = defineAsyncComponent(() => import('./FolderPickModal.vue'))
import { useBrowseStore } from '@/stores/browse'
import { useUploadStore } from '@/stores/upload'
import { useTaskStore } from '@/stores/tasks'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { useVaultStore } from '@/stores/vault'
import { useAppStore } from '@/stores/app'
import { toast } from '@/stores/toast'
import { formatAgo } from '@/lib/recentDirs'
import { aggEmptyCopy } from './aggRows'
import { coverUrlOf, resetCollageBudget } from './useCover'
import { TRASH_TIME_OPTIONS } from './trashFilter'
import { selectedVPaths, summarizeBatchResult } from './aggBatch'
import { remainHeader, remainText as trashRemain, remainTier, trashPolicyText as trashPolicy } from './trashPolicy'
import type { SelBarAction } from './selBar'
import { dirQueryOf, normalizeDirPath, sameQuery } from './browseRoute'
import { useRecentDirs } from './useRecentDirs'
import { useAggSelection } from './useAggSelection'
import { useAggScope } from './useAggScope'
import { onRecovered } from '@/api/offline'
import { useBrowseSync } from './useBrowseSync'
import { useBrowseVirtual } from './useBrowseVirtual'
import { useBrowseTypeView } from './useBrowseTypeView'
import { useBrowseAggNav } from './useBrowseAggNav'
import { useBrowseKeyboard } from './useBrowseKeyboard'
import { useBrowseJump } from './useBrowseJump'
import { useBrowseWriteOps } from './useBrowseWriteOps'
import { useBrowseAggOps } from './useBrowseAggOps'
import { useBrowseDragUpload } from './useBrowseDragUpload'
import { useBrowseOpenEntry } from './useBrowseOpenEntry'
import { useBrowseVaultImport } from './useBrowseVaultImport'
import { useBrowseUploadConflict } from './useBrowseUploadConflict'
import { useBrowseRowMenu } from './useBrowseRowMenu'
import { typeIcon, typeLabel } from './typeLabels'
import AggScopeView from './AggScopeView.vue'
import FavFolderShelf from './FavFolderShelf.vue'
import AggCard from './AggCard.vue'
import ShareCard from './ShareCard.vue'
import TrashRow from './TrashRow.vue'
import ComboView from '@/features/combo/ComboView.vue'
import CollectionManageDialog from '@/features/combo/CollectionManageDialog.vue'
import CollectionRenameModal from '@/features/combo/CollectionRenameModal.vue'
import CollectionCoverPicker from '@/features/combo/CollectionCoverPicker.vue'
import { collectionCoverUrls } from './collectionCover'
import type { ComboMediaPayload } from '@/features/combo/ComboView.vue'
import * as filesApi from '@/api/modules/files'
import { askConfirm } from '@/lib/confirm'
const CollectionPickModal = defineAsyncComponent(() => import('@/features/collection/CollectionPickModal.vue'))
const FavFolderPickModal = defineAsyncComponent(() => import('@/features/favorites/FavFolderPickModal.vue'))
const ShareCreateModal = defineAsyncComponent(() => import('@/features/shares/ShareCreateModal.vue'))
const ShareCodeModal = defineAsyncComponent(() => import('@/features/shares/ShareCodeModal.vue'))
import ShareDailyChart from '@/features/shares/ShareDailyChart.vue'
const ShareQrModal = defineAsyncComponent(() => import('@/features/shares/ShareQrModal.vue'))
const ShareBrandModal = defineAsyncComponent(() => import('@/features/shares/ShareBrandModal.vue'))
const ZipPreviewModal = defineAsyncComponent(() => import('./ZipPreviewModal.vue'))
import type { KindHit, LsEntry } from '@/api/modules/files'
import { fileKind, fmtDateTime, fmtSize } from '@/lib/format'
import { isPathMediaHidden } from '@/lib/mediaHide'
import { isArchiveName } from '@/lib/zipPreview'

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


// 静默同步(轮询退避/上传即时刷新/可见性生命周期)已拆到 useBrowseSync。
const { retrySync } = useBrowseSync(anyDialogOpen)

onMounted(() => {
  syncNarrow()
  window.addEventListener('resize', syncNarrow)
  void loadFavorites()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', syncNarrow)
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
const { onCrumbNav, refreshCurrent } = useBrowseHeaderNav({
  store,
  router,
  typeKind,
  clearLib,
  goToVPath: (libId, vp, libName) => goToVPath(libId, vp, libName),
  loadRailLibs,
  loadType: (kind) => loadType(kind),
})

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
// 聚合数据层(rows/缓存/翻页/筛选)已拆到 useAggScope;渲染与事件转发仍留在本文件。
const {
  aggRows, aggLoading, aggError, favFolders, favFoldersCollapsed,
  aggKind, aggKeyword, aggShareState, trashLib, trashTime, hasTrashFilter,
  aggViewRows, trashLibOptions, aggTotal, aggLoadingMore, aggHasMore,
  loadAgg, loadMoreAgg, reloadFavFolders, onAggKind, onAggFilter, onAggShareState,
  currentAggQuery, hasAggQuery,
} = useAggScope({ scope: aggScope, railLibs, aggRow })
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

/** 收藏夹条目总数(各收藏夹 count 之和)与收藏页总数(收藏夹内 + 散落),统一页头/页脚口径。 */
const favFolderItemTotal = computed(() => favFolders.value.reduce((n, f) => n + (f.count ?? 0), 0))
/** 未筛选的散落收藏数(aggRows 是未过滤的全量;looseFavRows 会随类型/关键词筛选变化)。 */
const looseFavTotal = computed(() => aggRows.value.filter((r) => !r.vpath || !favFolderVpaths.value.has(r.vpath)).length)
const favTotalCount = computed(() => favFolderItemTotal.value + looseFavTotal.value)

/** 收藏夹卡片单击:选中(看详情),双击才下钻。 */
function onFavCardClick(f: FavFolder) {
  aggRow.value = {
    key: 'favfolder:' + f.id,
    name: f.name,
    isDir: true,
    lib: '',
    vpath: '',
    time: f.updatedAt,
    size: 0,
    count: f.count,
    favFolder: true,
  }
}
/** 当前选中的是否收藏夹卡片行(详情面板主按钮走收藏夹下钻,而不是「定位到所在库」)。 */
function openFavFolderById(id: string): void {
  const f = favFolders.value.find((x) => x.id === id)
  if (f) openFavFolder(f)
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
    const where = aggScope.value === 'favorites' && favFolders.value.length
      ? `收藏夹 ${favFolders.value.length} 个 · 散落收藏 ${looseFavTotal.value} 项`
      : aggInfo.value.sub
    return { label: aggInfo.value.title, where, dirs, files, bytes }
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

/** 详情补充状态:文件夹「包含 N 项」异步统计 + 空态「操作」提示。 */
const { detailDirCount, idleHint } = useBrowseDetailExtras({
  detailEntry,
  joinPath: (name) => store.joinPath(name),
  aggScope,
  typeKind,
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
    // 收藏夹卡片行:主按钮/双击统一走收藏夹下钻(此前落入 locateAggRow 报「缺少存储库信息」)。
    if (r.favFolder) { openFavFolderById(r.key.replace(/^favfolder:/, '')); return }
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
    // 空合集同样进入:ComboView 的空态里带「添加内容」CTA,比只弹一句提示更有出路。
    enterComboDrill('collection', r.key)
    return
  }
  // 分享行:双击 / 主按钮 = 新窗口打开分享落地页(访问统计仍走「访问统计」动作)。
  if (aggScope.value === 'shares') { openShareLanding(r); return }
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
const aggRowActions = computed<AggAction[]>(() => {
  if (!aggScope.value || !aggRow.value) return []
  const list = aggActionList(aggScope.value, aggRow.value)
  // 合集 / 分享详情的主按钮已是「打开合集 / 打开分享页」,动作网格里不再重复放一个「打开」。
  return aggScope.value === 'collections' || aggScope.value === 'shares' ? list.filter((a) => a.key !== 'open') : list
})
/** 合集详情的预览拼贴:显式封面或合集内前 4 张图片/视频条目(与列表卡片同一份候选)。 */
const aggPreview = computed(() =>
  aggRow.value && aggScope.value === 'collections' ? collectionCoverUrls(aggRow.value, 4) : [],
)
/** 聚合行主按钮文案;回收站没有「打开」语义,直接为空。 */
const manageOpen = ref(false)
const manageCollId = ref('')
function onCollManaged(c: { id: string; name?: string }) {
  void loadAgg({ force: true })
  scheduleCounts()
  toast(`合集「${c.name ?? ''}」已更新`, 'ok')
}

const aggOpenLabel = computed(() => {
  switch (aggScope.value) {
    case 'favorites': return aggRow.value?.favFolder ? '打开收藏夹' : '打开'
    case 'collections': return '打开合集'
    case 'shares': return aggRow.value?.url ? '打开分享页' : ''
    default: return ''
  }
})

function aggMenuItems(r: AggRow): MenuItem[] {
  if (!aggScope.value) return []
  return aggActionList(aggScope.value, r).map((a) => ({ key: a.key, label: a.label, icon: a.icon, danger: a.danger, group: a.group }))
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
  if (aggScope.value === 'shares') {
    await batchRevokeShares(rows, async () => { aggSel.clear(); await refreshAggAfterChange(); scheduleCounts() })
    return
  }
  const ok = await askConfirm({
    title: `删除 ${rows.length} 个合集`,
    text: `将删除这 ${rows.length} 个合集;其中的文件不会从存储中删除,只解除归类。`,
    confirmText: '全部删除',
  })
  if (!ok) return
  let done = 0
  let fail = 0
  for (const r of rows) {
    try {
      await collectionDelete(r.key)
      done++
    } catch {
      fail++
    }
  }
  aggSel.clear()
  toast(summarizeBatchResult({ ok: done, fail }, '删除合集'), fail ? 'err' : 'ok')
  await refreshAggAfterChange()
  scheduleCounts()
}

/** 批量永久删除回收站条目:trashDelete 一次一个,逐个调用并汇总。 */
async function batchPurgeTrash(): Promise<void> {
  const rows = selectedAggRows()
  if (!rows.length) return
  const ok = await askConfirm({
    title: `彻底删除 ${rows.length} 项`,
    text: '这些内容会从磁盘上删除,无法再恢复;未选中的条目不受影响。',
    confirmText: '彻底删除',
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
  toast(summarizeBatchResult({ ok: done, fail }, '彻底删除'), fail ? 'err' : 'ok')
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
      return [
        { key: 'copy', label: '复制链接', icon: 'copy', testid: 'agg-batch-copy' },
        { key: 'revoke', label: '撤销分享', icon: 'x', variant: 'danger', testid: 'agg-batch-revoke' },
      ]
    case 'trash':
      return [
        { key: 'restore', label: '恢复', icon: 'rotate', testid: 'trash-restore-selected' },
        { key: 'purge', label: '彻底删除', icon: 'trash', variant: 'danger', testid: 'agg-batch-purge' },
      ]
    default:
      return []
  }
})

function onAggSelAction(key: string): void {
  if (key === 'fav-pick') openAggFavPick()
  else if (key === 'unfav') void batchUnfavorite()
  else if (key === 'revoke') void batchRevoke()
  else if (key === 'copy') void batchCopyShareLinks(selectedAggRows(), location.origin)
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
/** 合集/收藏夹里单击文件:只填右侧详情栏,不改选中、不打开(选中只走勾选框)。 */
const comboPreviewDir = ref('')
function onComboPreview(p: { name: string; isDir: boolean; size: number; modTime: number; path: string; lib: string }): void {
  const parts = p.path.split('/').filter(Boolean)
  comboPreviewDir.value = parts.length > 1 ? '/' + parts.slice(0, -1).join('/') : '/'
  detailEntry.value = { name: p.name, isDir: p.isDir, size: p.size, modTime: p.modTime }
  if (narrow.value) sheetOpen.value = true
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
  aggShareState.value = ''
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

function onLibUpdated(upd: { id: string; name: string }) {
  if (detailLib.value?.id === upd.id) detailLib.value = { ...detailLib.value, name: upd.name }
  void loadRailLibs()
  void app.refreshLibs()
}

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

// ---------- 大目录虚拟滚动 ----------
// 目录动辄上千项:只渲染可视窗口内的条目,上下用等高占位撑起滚动高度。
// 小目录(≤ VIRTUAL_MIN)仍全量渲染,行为与之前一致(也便于 E2E 直接按 DOM 断言)。
const mainRef = ref<HTMLElement | null>(null)
const statsRef = ref<HTMLElement | null>(null)
const {
  scrollTop, viewH, selbarOffset,
  windowedEntries, padTop, padBottom,
  typeItemH, typeCols, typeWin, typeWindowed, typeVirtualOn,
  measureRows, ensureRendered, rememberScroll, cancelScrollRestore,
  applyScrollRestore, takeSavedScroll, onMainScroll, syncStatsOffset,
} = useBrowseVirtual(mainRef, store, () => aggScope.value, () => typeKind.value, () => typeItems.value, statsRef)

// 跨库按类型视图:状态/分页/键盘导航拆到 useBrowseTypeView(2026-12-17,纯重构)
const {
  loadType, clearTypeScrollLoad, onMainScrollWithTypeLoad, openTypeScope, onTypeRowSelect,
  activateTypeRow, revealTypeRow,
} = useBrowseTypeView({
  route, store, railLibs,
  typeKind, typeItems, typeTotal, typeLoading, typeRow, detailLib, detailEntry,
  viewer, player, mainRef, scrollTop, viewH, typeVirtualOn, typeCols, typeItemH,
  comboDrill, anyDialogOpen, onMainScroll,
})

// 目录总大小提到 computed:早先写在模板里,每次重渲染(选中、移动光标)都要整目录再算一遍。
const totalBytes = computed(() =>
  store.viewEntries.reduce((a, e) => a + (e.isDir ? 0 : e.size), 0),
)
const dirCount = computed(() => store.viewEntries.filter((e) => e.isDir).length)
const fileCount = computed(() => store.viewEntries.length - dirCount.value)
const contentStats = computed(() => {
  if (aggScope.value) {
    // 收藏页页脚只统计实际渲染的内容:收藏夹 N 个 + 散落收藏(随筛选变化),不再把夹内条目混进「N 项」。
    if (aggScope.value === 'favorites' && favFolders.value.length) {
      return `收藏夹 ${favFolders.value.length} 个 · 散落收藏 ${looseFavRows.value.length} 项`
    }
    return aggScope.value === 'favorites' ? `${looseFavRows.value.length} 项` : `${aggViewRows.value.length} 项`
  }
  if (typeKind.value) return `${typeItems.value.length} / ${typeTotal.value} 项`
  if (!store.libId) return `${railLibs.value.length} 个存储库`
  if (!dirCount.value) return `${fileCount.value} 个文件 · ${fmtSize(totalBytes.value)}`
  return `文件夹 ${dirCount.value} · 文件 ${fileCount.value} · ${fmtSize(totalBytes.value)}`
})

let mainRO: ResizeObserver | null = null
/** 网络恢复(AppLayout 的 online+探测成功)后静默刷新当前页:聚合范围重拉,目录列表同步。 */
const offRecovered = onRecovered(() => {
  if (aggScope.value) loadAgg()
  else if (store.path) void store.refresh({ silent: true })
})
onMounted(() => {
  void nextTick(() => {
    measureRows()
    syncStatsOffset()
  })
  if (typeof ResizeObserver !== 'undefined' && mainRef.value) {
    mainRO = new ResizeObserver(() => measureRows())
    mainRO.observe(mainRef.value)
  }
  const keep = takeSavedScroll()
  if (keep) applyScrollRestore(keep)
  const main = mainRef.value
  main?.addEventListener('wheel', cancelScrollRestore, { passive: true })
  main?.addEventListener('touchstart', cancelScrollRestore, { passive: true })
  main?.addEventListener('keydown', cancelScrollRestore)
})
onBeforeUnmount(() => {
  offRecovered()
  cancelScrollRestore()
  clearTypeScrollLoad()
  const main = mainRef.value
  main?.removeEventListener('wheel', cancelScrollRestore)
  main?.removeEventListener('touchstart', cancelScrollRestore)
  main?.removeEventListener('keydown', cancelScrollRestore)
  mainRO?.disconnect()
  mainRO = null
})

// 目录键盘导航 / Ctrl+L 跳转快捷键 / 列头排序切换已抽到 useBrowseKeyboard(第6批,纯重构)
const { toggleSort } = useBrowseKeyboard({
  store,
  aggScope,
  typeKind,
  cursor,
  anchor,
  player,
  viewer,
  anyDialogOpen,
  ensureRendered,
  activateEntry: (e) => activateEntry(e),
  beginRename: (name, vpath) => beginRename(name, vpath),
  goUp: () => goUpOne(),
  openMkdir: () => openMkdir(),
  openJump: () => openJump(),
})

/** 供 useBrowseKeyboard 的 r 键重命名使用(延迟写入后面声明的重命名弹窗状态)。 */
function beginRename(name: string, vpath: string) {
  renameVPath.value = vpath
  renameValue.value = name
  renameOpen.value = true
}

// 聚合范围键盘导航与深链回填:拆到 useBrowseAggNav(2026-12-21,纯重构)。
const { aggCursor, syncAggDetailQuery } = useBrowseAggNav({
  route, router,
  modalOpen: () => anyDialogOpen() || player.open || viewer.open,
  aggScope, aggViewRows, aggLoading, aggHasMore, aggLoadingMore, aggRow,
  openAggRow,
  runAggAction: (row, key) => runAggAction(row, key),
  selectAllAgg: () => aggSel.selectAll(),
  loadMoreAgg, currentAggQuery, hasAggQuery,
  comboDrill: () => comboDrill.value,
})

/** 跳到某个库内路径:同库直接换目录,跨库 open;两种都把路径写回 URL。 */
async function goToVPath(libId: string, vpath: string, libName?: string) {
  rememberScroll()
  const lib = railLibs.value.find((l) => l.id === libId)
  if (libId === store.libId) await store.jump(vpath)
  else await store.open(libId, libName || lib?.name || '', vpath)
  await setDirQuery(libId, vpath)
}

// ---------- 最近访问(逻辑在 useRecentDirs,存放本机 localStorage) ----------
// ---------- 路径跳转(Ctrl+L):实现拆到 useBrowseJump(2026-12-21,纯重构) ----------
const { pathOpen, jumpValue, openJump, closeJump, submitJump } = useBrowseJump({
  libId: () => store.libId,
  path: () => store.path || '',
  goTo: (libId, vpath) => goToVPath(libId, vpath),
  onJumped: () => {
    cursor.value = -1
    anchor.value = -1
    detailEntry.value = null
  },
})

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
    // 收藏页口径:有收藏夹时把「收藏夹内条目 + 散落收藏」一起算进来,避免收藏夹里有内容却显示 0/1 项。
    if (aggScope.value === 'favorites' && favFolders.value.length) {
      const n = favTotalCount.value
      return `${aggInfo.value.sub} · ${favFolders.value.length} 个收藏夹${n ? ` · ${n} 项` : ''}`
    }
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
// 行内/聚合行浮动菜单已抽到 useBrowseRowMenu:菜单项(rowMenuItems/aggMenuItems)与
// 聚合行动作(runAggAction)仍由本组件提供,弹窗状态沿用同一批 ref。

/** 聚合行的统计弹窗(分享访问量 / 合集条目数)。 */
const aggStats = ref<{ title: string; rows: { label: string; value: string }[]; chart?: { daily: import('@/lib/shareAccess').ShareDailyPoint[]; days: number } | null } | null>(null)
/** 新建合集弹窗 */
const newCollOpen = ref(false)
const newCollName = ref('')
const newCollBusy = ref(false)

/** 加入合集选择器 */
const collectOpen = ref(false)
const collectVPaths = ref<string[]>([])

// 「移入保险箱」(密码框 + 后台导入)已抽到 useBrowseVaultImport;refs 由父模板绑定。
const {
  vaultImportOpen, vaultImportPw, vaultImportBusy, vaultImportList, startVaultImport, doVaultImport,
} =
  useBrowseVaultImport({ store, vaultStore, toast })

// 行内/聚合行浮动菜单:必须在 shareOpen/zipOpen/collectOpen 等弹窗 ref 声明之后再调用
// (dialogs 对象直接引用它们,提前调用会撞 TDZ)。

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


/** 行菜单「分享」:直接为当前文件 / 文件夹创建分享链接。 */
const shareOpen = ref(false)
const shareTarget = ref({ vpath: '', name: '' })

/** 归档预览 / 安全解压(支持 ZIP / TAR / TAR.GZ / TGZ / GZ)。 */
const zipOpen = ref(false)
const zipTarget = ref({ vpath: '', name: '' })
const favSet = ref<Set<string>>(new Set())
const {
  locateAggRow, refreshAggAfterChange,
  restoreOpen, restoreRows, openRestorePicker, restoreOriginal, restoreToChosen, doRestoreTrash,
  restoreAggRow, openAggStats, onStatsDays,
  onShareBrandSaved,
  shareCodeOpen, shareBrandOpen, shareBrandTarget, shareCodeValue, shareCodeBusy, shareUrlPrefix,
  shareQrOpen, shareQrTarget, shareQrSrc, submitShareCode, onShareCreated, openShareLanding,
  runAggAction, runAggRowAction, emptyTrash,
  collRenameOpen, collRenameId, collRenameName, onCollRenamed,
  coverPickOpen, onCoverPicked,
} = useBrowseAggOps({
  aggScope, aggRow, aggRows, railLibs, pendingReveal, store,
  ensureRendered, cursor, anchor, detailEntry, setDirQuery,
  loadAgg, scheduleCounts, loadRailLibs, aggSel, pickMode, favSet, aggStats,
  onEnterCollection: (r) => enterComboDrill('collection', r.key),
  onManageCollection: (r) => { manageCollId.value = r.key; manageOpen.value = true },
})

// 行内/聚合行浮动菜单:必须在 shareOpen/zipOpen/collectOpen 等弹窗 ref 声明之后再调用
// (dialogs 对象直接引用它们,提前调用会撞 TDZ)。
const {
  rowMenu, onRowMenu, onAggMenu, closeRowMenu, onMenuSelect, openCollectForSelection,
} = useBrowseRowMenu({
  tasks,
  narrow,
  sheetOpen,
  detailEntry,
  rowMenuItems,
  aggMenuItems,
  runAggAction,
  openInfo,
  toggleFavorite,
  startVaultImport,
  isHidden,
  app,
  dialogs: {
    renameOpen, renameValue, renameVPath,
    deleteOpen, deleteList,
    pickMode,
    shareOpen, shareTarget,
    zipOpen, zipTarget,
    collectOpen, collectVPaths,
  },
})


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



// 我的收藏:按账号保存的 vpath 集合,列表行 ⋯ 菜单里可加入 / 取消。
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
  return buildRowMenuItems(e, {
    vp,
    hidden: isHidden(vp),
    isArchive: !e.isDir && isArchiveName(e.name),
    readonly: store.readonly,
    faved: favSet.value.has(vp),
  })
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

// 写操作(建目录/重命名/删除/移动/复制/分享目录)与撤销链已抽到 useBrowseWriteOps;
// 弹窗状态仍在这里持有,与「弹窗状态」段共用同一批 ref。
// batch 进度条状态机必须与写操作组合式共享同一实例:进度条绑定这里的 batch,
// 而删除/移动走写组合式——旧拆分时两边各自 useBrowseBatch() 各建一份,
// runPerItem 写的是另一个 ref,模板进度条永远不亮(批量删除/移动 e2e 红的根因)。
const batchApi = useBrowseBatch()
const {
  doMkdir, doRename, doDelete, trashPaths,
  onPickConfirm, onPickOpen,
} = useBrowseWriteOps({
  store,
  railLibs,
  dialogs: {
    mkdirOpen, mkdirName, creating, pendingTarget,
    renameOpen, renameValue, renameVPath, renameBusy,
    deleteOpen, deleteList,
    pickMode,
    shareOpen, shareTarget,
    restoreRows,
  },
  doRestoreTrash,
  loadRailLibs,
  openFilePicker: () => fileInput.value?.click(),
  batchApi,
})

const { batch } = batchApi

/** 面包屑同级下拉:实时拉取「面包屑父目录」的子目录列表(供 Breadcrumb 的 list-dirs)。
 *  不能拿 store.entries 充数——那是当前目录的内容,不是面包屑父级的;
 *  拆分时曾替换成 entries,导致进子目录后同级菜单永远为空(回归)。 */
async function listCrumbDirs(vpath: string): Promise<CrumbDir[]> {
  const res = await filesApi.ls(vpath)
  return res.entries
    .filter((e) => e.isDir)
    .map((e) => ({ name: e.name, active: false, isDir: true }))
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
  const r = aggRow.value
  if (!r) return
  // 合集主按钮是「打开合集」(下钻);改名 / 封面 / 增删 / 排序走旁边的「合集管理」动作。
  openAggRow(r)
}
function detailEnterLib() {
  if (detailLib.value) enterLib(detailLib.value)
}

// 条目打开(单击选中/双击打开/媒体预览)与详情面板动作已抽到 useBrowseOpenEntry;
// 详情面板的 computed(detailFavorite/detailPreviewUrl)仍在这里,模板照常绑定。
const { entryClick, activateEntry, goUpOne, runDetailAction } = useBrowseOpenEntry({
  store,
  cursor,
  anchor,
  detailEntry,
  viewer,
  player,
  rowMenu,
  onMenuSelect,
  rememberScroll,
})

// 上传同名冲突(重名先弹窗:覆盖 / 跳过 / 自动改名,可记住选择)已抽到
// useBrowseUploadConflict;冲突弹窗状态与入口函数都在那里,模板照常绑定。
const {
  CONFLICT_MODES,
  conflictOpen, conflictList, conflictMode, conflictRemember,
  requestUpload, confirmUploadConflict, cancelUploadConflict,
} = useBrowseUploadConflict()
// 内部拖拽移动 + 拖入上传(靠 MIME 区分内外拖拽);requestUpload 由上面的冲突解构提供。
const { onDropTo, onRailDrop, onDragEnter, onDragLeave, onDragOver, onDrop, isInternalDrag } =
  useBrowseDragUpload({
    store,
    railLibs,
    getAggScope: () => aggScope.value,
    onAggChanged: () => loadAgg({ force: true }),
    scheduleCounts,
    trashPaths,
    requestUpload,
})

// ---------- 常驻弹窗按需挂载 ----------
// 这些弹窗此前一直挂在模板里:从不打开也要跟着 BrowseView 创建组件实例、watcher
// 与 slot 内容。改成「首次打开才创建,之后保持挂载」——关闭动画仍由 LnModal 内部的
// Transition 负责,观感不变;flush:'sync' 保证首次打开当帧就能挂上,不会闪一下。
const lazySeen = reactive(new Set<string>())
const LAZY_MODALS = [
  'favNew', 'conflict', 'shareCode', 'shareBrand', 'shareQr', 'info',
  'vaultImport', 'restore', 'collect', 'favPick', 'zip',
] as const
watch(
  [favNewOpen, conflictOpen, shareCodeOpen, shareBrandOpen, shareQrOpen, infoOpen, vaultImportOpen, restoreOpen, collectOpen, favPickOpen, zipOpen],
  (flags) => {
    flags.forEach((open, i) => { if (open) lazySeen.add(LAZY_MODALS[i]) })
  },
  { flush: 'sync' },
)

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

    <!-- 顶部工具条:聚合范围与「我的文件」一样分两行:路径行 + 筛选/搜索/排序行。 -->
    <div v-if="!comboDrill" class="browse__head">
      <template v-if="aggScope">
        <!-- 统一两行:第一行路径 + 最近/视图/全选/刷新,第二行类型胶囊 + 搜索/排序。 -->
        <div class="browse__head-l1 browse__head-l1--agg" data-testid="agg-path">
          <span class="browse__scope">
            <LnIcon name="drive" :size="15" /><span>全部存储库</span>
          </span>
          <span class="browse__crumb-sep" aria-hidden="true">›</span>
          <span class="browse__scope" data-testid="agg-path-current">
            <LnIcon :name="aggInfo.ic" :size="15" /><span>{{ aggInfo.title }}</span>
          </span>
          <div class="browse__head-tools">
            <button
              class="browse__recent browse__recent--tool"
              type="button"
              data-testid="recent-btn"
              aria-label="最近访问"
              @click="toggleRecent"
            >
              <LnIcon name="refresh" :size="15" /><span>最近</span>
            </button>
            <ViewSeg
              :mode="store.mode"
              :show-select-all="true"
              :show-refresh="true"
              select-test-id="select-all"
              :all-selected="trashAllSelected"
              :some-selected="trashSomeSelected"
              @update:mode="(v) => store.setPrefs({ mode: v })"
              @toggle-all="aggSel.toggleAll"
              @refresh="() => loadAgg({ force: true })"
            />
          </div>
        </div>
        <div class="browse__head-l2 browse__head-l2--agg">
          <FileToolbar
            :type-filter="aggKind"
            :share-states="aggScope === 'shares'"
            :share-state="aggShareState || 'all'"
            :sort-key="store.sortKey"
            :sort-dir="store.sortDir"
            :mode="store.mode"
            :all-selected="trashAllSelected"
            :some-selected="trashSomeSelected"
            :entry-count="aggSelectableRows.length"
            :show-filters="true"
            :show-sort="true"
            :show-select-all="false"
            :show-search="true"
            :show-view-toggle="false"
            :search="aggKeyword"
            :compact="narrowSm"
            @update:type-filter="onAggKind"
            @update:share-state="onAggShareState"
            @update:sort-key="(v) => store.setPrefs({ sortKey: v })"
            @update:sort-dir="(v) => store.setPrefs({ sortDir: v })"
            @update:mode="(v) => store.setPrefs({ mode: v })"
            @update:search="onAggFilter"
            @toggle-all="aggSel.toggleAll"
          />
        </div>
      </template>

      <!-- 统一两行:第一行 面包屑/范围标题 + 最近/视图/全选/刷新,第二行 类型胶囊 + 搜索/排序。 -->
      <template v-else>
        <div class="browse__head-l1">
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
            root-label="全部存储库"
            :path="store.path"
            :lib-name="store.libName"
            :list-dirs="listCrumbDirs"
            @navigate="onCrumbNav"
            @drop-on="(e, vp) => onDropTo(vp, e)"
          />
          <div v-else class="browse__scope browse__scope--crumb" data-testid="root-path">
            <span class="browse__scope-root"><LnIcon name="drive" :size="15" /><span>全部存储库</span></span>
            <span class="browse__crumb-sep" aria-hidden="true">›</span>
            <span class="browse__scope-cur">
              <LnIcon :name="typeKind ? typeIcon(typeKind) : 'folder'" :size="15" />
              <span>{{ typeKind ? typeLabel(typeKind) : '全部文件' }}</span>
            </span>
          </div>
          <div class="browse__head-tools">
            <button
              v-if="narrow && (store.libId || typeKind)"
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
            <ViewSeg v-if="store.libId" :mode="store.mode" :show-select-all="true" :show-refresh="true"
              :all-selected="allSelected" :some-selected="someSelected"
              @update:mode="(v) => store.setPrefs({ mode: v })" @toggle-all="store.toggleSelectAll()" @refresh="refreshCurrent" />
            <ViewSeg v-else :mode="store.mode" :show-refresh="true"
              @update:mode="(v) => store.setPrefs({ mode: v })" @refresh="refreshCurrent" />
          </div>
        </div>
        <!-- 根层(全部存储库)不再渲染空工具条,直接进入存储库卡片 -->
        <div v-if="typeKind || store.libId" class="browse__head-l2">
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
            :show-select-all="false"
            :compact="narrowSm"
            :show-view-toggle="false"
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
      <div ref="mainRef" class="browse__main" @scroll.passive="onMainScrollWithTypeLoad">
    <LnSpinner v-if="store.loading && store.entries.length === 0" variant="bars" class="browse__loading" />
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
            @preview-entry="onComboPreview"
            @open-media="onComboOpenMedia"
            @recent="toggleRecent"
          />
        </div>
        <template v-else>
        <!-- 我的收藏:先展示收藏夹卡片区(逻辑留在这里,模板与样式在 FavFolderShelf) -->
        <FavFolderShelf
          v-if="aggScope === 'favorites' && favFolders.length"
          :folders="favFolders"
          :covers="favFolderCovers"
          :collapsed="favFoldersCollapsed"
          :active-key="aggRow?.key"
          :drop-key="favDropKey"
          :mode="store.mode"
          @toggle-collapse="favFoldersCollapsed = !favFoldersCollapsed"
          @select="onFavCardClick"
          @open="openFavFolder"
          @drag-enter="({ folder, event }) => onFavCardDragOver(folder, event)"
          @drag-leave="onFavCardDragLeave"
          @drop="({ folder, event }) => onFavCardDrop(folder, event)"
        />
        <!-- 有收藏夹且散落收藏 > 0 时补一行小节头,层级与「收藏夹」对齐 -->
        <div v-if="aggScope === 'favorites' && favFolders.length && looseFavRows.length" class="favloosehead" data-testid="favloose-section">
          <LnIcon name="star" :size="14" />
          <span class="favloosehead__title">散落的收藏</span>
          <span class="favloosehead__count">{{ looseFavRows.length }} 项</span>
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
            <!-- 有收藏夹但没有散落收藏(且未筛选):用矮提示条代替大号空态,避免整页大片留白。 -->
            <div
              v-if="!aggLoading && !aggError && favFolders.length && aggKind === 'all' && !aggKeyword && looseFavRows.length === 0"
              class="favhint"
              data-testid="agg-empty"
            >
              <span class="favhint__ic"><LnIcon name="star" :size="15" /></span>
              <div class="favhint__txt">
                <b>收藏都在收藏夹里</b>
                <span>双击上方收藏夹卡片查看分组内容;把文件拖到卡片上可归入收藏夹,散落的收藏会显示在这里。</span>
              </div>
              <LnBtn v-if="aggEmptyCta" size="sm" variant="tonal" data-testid="agg-empty-cta" @click="runAggEmptyCta">{{ aggEmptyCta.label }}</LnBtn>
            </div>
            <!-- 有内容时绝不显示「还没有收藏」;只有筛选成 0 行、或全部收藏都在收藏夹里时提示。 -->
            <LnEmptyState
              v-else-if="!aggLoading && (!favHasContent || aggKind !== 'all' || !!aggKeyword || looseFavRows.length === 0)"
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
                  <LnSelect
                    v-model="trashLib"
                    data-testid="trash-lib-filter"
                    title="按存储库筛选"
                    :options="[{ value: '', label: '全部库' }, ...trashLibOptions.map((l) => ({ value: l.id, label: l.name }))]"
                  />
                </label>
                <label class="trash__filter">
                  <span>删除时间</span>
                  <LnSelect
                    v-model="trashTime"
                    data-testid="trash-time-filter"
                    title="按删除时间筛选"
                    :options="TRASH_TIME_OPTIONS.map((o) => ({ value: o.key, label: o.label }))"
                  />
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
          grid-class="agscope__grid--collections"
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
        :can-manage="auth.isAdmin"
        @select="pickLib"
        @open="enterLib"
        @updated="onLibUpdated"
      />
      <div v-else-if="typeKind" class="tv">
        <!-- 虚拟滚动上下占位仍由父组件按滚动位置算(滚动容器在父组件手里)。 -->
        <div v-if="typeWin.padTop" class="browse__pad" :class="{ 'browse__pad--grid': store.mode === 'grid' }" :style="{ height: `${typeWin.padTop}px` }" aria-hidden="true" />
        <KindBrowser
          :kind="typeKind"
          :rows="typeWindowed"
          :item-count="typeItems.length"
          :total="typeTotal"
          :loading="typeLoading"
          :mode="store.mode"
          :selected-vpath="typeRow?.vpath ?? null"
          @select="onTypeRowSelect"
          @activate="activateTypeRow"
          @load-more="loadType(typeKind, true)"
        />
        <div v-if="typeWin.padBottom" class="browse__pad" :class="{ 'browse__pad--grid': store.mode === 'grid' }" :style="{ height: `${typeWin.padBottom}px` }" aria-hidden="true" />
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
        :dir-path="detailTag === 'entry' && comboPreviewDir ? comboPreviewDir : store.path"
        :idle-summary="idleSummary"
        :idle-hint="idleHint"
        :preview-url="detailPreviewUrl"
        :favorite="detailFavorite"
        :readonly="store.readonly"
        :dir-count="detailDirCount"
        :hidden="!!detailEntry?.mediaHidden"
        :show-idle-actions="!!store.libId && !store.readonly && !typeKind && !aggScope"
        :agg-actions="aggRowActions"
        :agg-open-label="aggOpenLabel"
        :agg-covers="aggPreview"
        @close="clearDetail(); syncAggDetailQuery(''); sheetOpen = false"
        @action="runDetailAction"
        @open="detailOpen"
        @reveal-type="detailRevealType"
        @open-agg="detailOpenAgg"
        @agg-action="runAggRowAction"
        @enter-lib="detailEnterLib"
        @mkdir="openMkdir()"
        @upload="pickFiles()"
      />
    </div>

    <!-- 行内浮动菜单 / 窄屏底部动作面板 -->
    <BrowseRowMenu :menu="rowMenu" @select="onMenuSelect" @close="closeRowMenu" />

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

    <!-- 合集管理(详情里「合集管理」打开):改名 / 封面 / 增删 / 排序 -->
    <CollectionManageDialog
      v-model="manageOpen"
      :collection-id="manageCollId"
      @saved="onCollManaged"
      @changed="onCollManaged"
    />
    <!-- 合集快速重命名(卡片 ⋯ 菜单 / 详情「重命名」) -->
    <CollectionRenameModal
      v-model="collRenameOpen"
      :collection-id="collRenameId"
      :name="collRenameName"
      @saved="onCollRenamed"
    />

    <!-- 合集快速换封面(卡片 ⋯ 菜单「更换封面」):图片选择器,选中即写回合集 -->
    <CollectionCoverPicker v-model:open="coverPickOpen" @confirm="onCoverPicked" />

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
        <LnCheck v-model="conflictRemember" class="conflict__remember" input-test-id="conflict-remember">
          记住这次选择,以后按同样方式处理
        </LnCheck>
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
      width="520px"
      @update:model-value="(v: boolean) => { if (!v) aggStats = null }"
    >
      <template #header>
        <div class="browse__delhead browse__delhead--neutral">
          <span class="browse__delhead-icon"><LnIcon name="chart" :size="20" /></span>
          <h2 class="browse__delhead-title browse__delhead-title--neutral" :title="aggStats?.title">{{ aggStats?.title }}</h2>
        </div>
      </template>
      <ShareDailyChart v-if="aggStats?.chart" :daily="aggStats.chart.daily" @update:days="onStatsDays" />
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
    <ShareCodeModal v-if="lazySeen.has('shareCode')" v-model:open="shareCodeOpen" v-model:value="shareCodeValue" :prefix="shareUrlPrefix" :busy="shareCodeBusy" @submit="submitShareCode" />

    <!-- 分享页品牌与封面:标题 / 副标题 / 封面图路径 -->
    <ShareBrandModal v-if="lazySeen.has('shareBrand')" v-model:open="shareBrandOpen" :target="shareBrandTarget" @saved="onShareBrandSaved" />

    <!-- 分享二维码:服务端按 id 出图,URL 不含分享码 -->
    <ShareQrModal v-if="lazySeen.has('shareQr')" v-model:open="shareQrOpen" :src="shareQrSrc" :name="shareQrTarget?.name || ''" :url="shareQrTarget?.url || ''" />

    <!-- 分享当前条目 -->
    <ShareCreateModal v-model:open="shareOpen" :vpath="shareTarget.vpath" :name="shareTarget.name" @created="onShareCreated" />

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
      <LnSpinner v-else variant="bars" class="browse__loading" />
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

<style scoped src="./browseView.css"></style>
