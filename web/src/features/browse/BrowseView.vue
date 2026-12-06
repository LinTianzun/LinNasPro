<script setup lang="ts">
// 文件浏览:列表/网格、面包屑、排序筛选、多选批量操作、内部拖拽移动、
// 整窗拖入上传、分块上传管理器、新建/改名/删除/详情、目标目录选择。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import { type MenuItem } from '@/components/ui/LnMenu.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnSkeleton from '@/components/ui/LnSkeleton.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import Breadcrumb from './Breadcrumb.vue'
import DetailPanel from './DetailPanel.vue'
import FileGrid from './FileGrid.vue'
import FileList from './FileList.vue'
import FileToolbar from './FileToolbar.vue'
import ScopeRail from './ScopeRail.vue'
import { useDetailPanel } from './useDetailPanel'
import type { AggAction, AggRow, AggScope } from './agg'
import { aggActionList, dirOfRow, pathInLib } from './agg'
import LibraryGrid from './LibraryGrid.vue'
import { overview, type OverviewResp } from '@/api/modules/storage'
import { useAuthStore } from '@/stores/auth'
import { favoritesList, favoritesAdd, favoritesRemove } from '@/api/modules/favorites'
import { collectionCreate, collectionDelete, collectionsList } from '@/api/modules/collection'
import { favFoldersCreate, favFoldersEntries, favFoldersList, type FavFolder } from '@/api/modules/favorites'
import { sharesDelete, sharesList, sharesUpdate } from '@/api/modules/shares'
import { trashDelete, trashEmpty, trashList, trashRestore } from '@/api/modules/trash'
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
import { aggEmptyCopy, sortAggRows } from './aggRows'
import { VIRTUAL_MIN, virtualWindow, nextCursorIndex, cursorRange } from './browseMath'
import { useRecentDirs } from './useRecentDirs'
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
watch(
  () => ({ lib: route.query.lib as string, path: (route.query.path as string) ?? '' }),
  (q) => {
    if (q.lib && q.lib !== store.libId) void store.open(q.lib, '', q.path)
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
// 其它设备 / 客户端改动文件时,本页在可见状态下每 4 秒静默同步一次;
// 本页上传完成后立即刷新,不必手动刷新才能看到新文件。
const SYNC_MS = 4000
let syncTimer: number | undefined
let uploadSyncTimer: number | undefined
const seenUploadDone = new Set<string>()

function silentRefresh() {
  if (!store.path || anyDialogOpen()) return
  void store.refresh({ silent: true })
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
  if (document.visibilityState === 'visible') silentRefresh()
}

onMounted(() => {
  syncNarrow()
  window.addEventListener('resize', syncNarrow)
  syncTimer = window.setInterval(() => {
    if (document.visibilityState === 'visible') silentRefresh()
  }, SYNC_MS)
  document.addEventListener('visibilitychange', onVisibilityChange)
  void loadFavorites()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', syncNarrow)
  if (syncTimer !== undefined) window.clearInterval(syncTimer)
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
      void router.replace({ query: { scope: `lib:${lib.id}`, lib: lib.id } })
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

/** 聚合范围空态文案(规则见 aggRows.aggEmptyCopy)。 */
const aggEmpty = computed(() => aggEmptyCopy(aggScope.value))
const aggEmptyTitle = computed(() => {
  if (aggScope.value === 'favorites' && !favFolders.value.length && !looseFavRows.value.length) return '还没有收藏夹'
  if (aggScope.value === 'collections' && !aggSorted.value.length) return '还没有合集'
  return aggEmpty.value.title
})
const aggEmptyHint = computed(() => aggEmpty.value.hint)

/** 收藏夹覆盖的虚拟路径:散落收藏 = 不在任何收藏夹里的收藏。 */
const favFolderVpaths = computed(() => {
  const set = new Set<string>()
  for (const f of favFolders.value) for (const e of f.entries ?? []) set.add(e.vpath)
  return set
})
const looseFavRows = computed(() => aggSorted.value.filter((r) => !r.vpath || !favFolderVpaths.value.has(r.vpath)))

/** 收藏夹卡片单击:选中(看详情),双击才下钻。 */
function onFavCardClick(f: FavFolder) {
  aggRow.value = { key: 'favfolder:' + f.id, name: f.name, isDir: true, lib: '', vpath: '', time: 0, size: 0, count: f.count }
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
/** 收藏夹(收藏分组):我的收藏范围内的分组条 + 「加入收藏夹」选择器。
 *  必须声明在 loadAgg 之前:聚合视图 immediate watch 会在 setup 期调用 loadAgg → reloadFavFolders。 */
const favFolders = ref<FavFolder[]>([])

/** 聚合行也吃同一套排序偏好(规则见 aggRows.sortAggRows)。 */
const aggSorted = computed(() => sortAggRows(aggRows.value, store.sortKey, store.sortDir))

/** 服务端时间字段统一为 Unix 秒(见 server/collections.go msThreshold),此处仅把 0/缺省归一为 undefined */
function toSec(t?: number) {
  return t || undefined
}

function libNameOf(id?: string) {
  return railLibs.value.find((l) => l.id === (id || ''))?.name || id || ''
}

async function loadAgg() {
  const sc = aggScope.value
  if (!sc) { aggRows.value = []; return }
  aggLoading.value = true
  try {
    if (sc === 'favorites') {
      void reloadFavFolders()
      const items = await favoritesList()
      aggRows.value = items.map((f) => {
        const sp = splitFavVPath(f.vpath)
        return {
          key: f.vpath,
          name: f.name,
          isDir: f.isDir,
          time: toSec(f.addedAt),
          lib: sp.lib,
          libName: libNameOf(sp.lib),
          path: `/${sp.path}`,
          vpath: f.vpath,
        }
      })
    } else if (sc === 'trash') {
      const items = await trashList('')
      aggRows.value = items.map((t) => ({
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
    } else if (sc === 'collections') {
      const r = await collectionsList()
      aggRows.value = (r.items || []).map((c) => {
        const entries = c.entries || []
        return {
          key: c.id,
          name: c.name,
          isDir: true,
          time: toSec(c.updatedAt),
          sub: `${entries.length} 项内容`,
          lines: entries.map((en) => en.vpath),
          collEntries: entries.map((en) => ({ vpath: en.vpath, isDir: !!en.isDir })),
          stats: [
            { label: '条目数', value: `${entries.length} 项` },
            { label: '创建时间', value: fmtTime(toSec(c.createdAt) ?? 0) },
            { label: '更新时间', value: fmtTime(toSec(c.updatedAt) ?? 0) },
          ],
        }
      })
    } else {
      const items = await sharesList()
      aggRows.value = items.map((sh) => {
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
            { label: '保护', value: guard || '无' },
            { label: '来源', value: sh.vpath },
          ],
        }
      })
    }
  } catch (e) {
    toast(e instanceof Error ? e.message : '加载失败', 'err')
    aggRows.value = []
  } finally {
    aggLoading.value = false
  }
}

/** 单击聚合卡片:一律只选中(看详情);进入由双击负责(收藏/合集的统一规则)。 */
function onAggCardClick(r: AggRow) {
  aggRow.value = r
}

/** 在收藏 / 合集里直接看:图片→查看器、视频/音频→播放器,都不离开当前页。 */
function openAggMedia(r: AggRow): boolean {
  if (r.isDir) return false
  const kind = fileKind(r.name)
  if (!['video', 'image', 'audio'].includes(kind)) return false
  const list = aggSorted.value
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
    collDrill.value = { name: r.name, entries: r.collEntries ?? [] }
    collDrillFolder.value = null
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
    await loadAgg()
    scheduleCounts()
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  } finally {
    newCollBusy.value = false
  }
}

/** 合集下钻里点条目:媒体原地打开、目录页内展开、文档跳所在目录。 */
function openCollDrillEntry(vpath: string) {
  const name = vpath.split('/').filter(Boolean).pop() ?? vpath
  const kind = fileKind(name)
  if (['image', 'video', 'audio'].includes(kind)) {
    // 媒体原地打开:从下钻列表里筛出同类项建播放/查看列表,不离开当前页。
    const entries = collDrill.value?.entries ?? []
    const list = entries
      .filter((line) => !line.isDir && fileKind(line.vpath.split('/').filter(Boolean).pop() ?? line.vpath) === kind)
      .map((line) => ({ path: line.vpath, name: line.vpath.split('/').filter(Boolean).pop() ?? line.vpath }))
    const idx = Math.max(0, list.findIndex((x) => x.path === vpath))
    if (list.length) {
      if (kind === 'image') viewer.show(list, idx)
      else player.play(list, idx, kind === 'audio' ? 'audio' : 'video')
    }
    return
  }
  // 文档等:跳到所在目录定位。
  void locateAggRow({ key: vpath, name, isDir: false, lib: vpath.split('/')[1] ?? '', vpath })
}

/** 合集下钻里展开目录:拉子项列表填进下钻区域,可继续逐级展开。 */
async function openCollDrillFolder(vpath: string, name: string) {
  try {
    const res = await filesApi.ls(vpath, { limit: 500 })
    collDrillFolder.value = {
      name,
      path: vpath,
      entries: (res.entries ?? []).map((it) => ({ vpath: vpath + '/' + it.name, isDir: !!it.isDir })),
    }
  } catch {
    toast('目录读取失败', 'err')
  }
}

/** 合集下钻里的目录条目:目录继续展开、媒体/文档走 openCollDrillEntry。 */
function openCollDrillFolderEntry(entry: { vpath: string; isDir: boolean }) {
  if (entry.isDir) {
    void openCollDrillFolder(entry.vpath, entry.vpath.split('/').filter(Boolean).pop() ?? entry.vpath)
    return
  }
  openCollDrillEntry(entry.vpath)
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
  await router.replace({ query: { scope: `lib:${lib.id}`, lib: lib.id } })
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
  await loadRailLibs()
  if (libId && libId === store.libId) void store.refresh({ silent: true })
}

async function restoreAggRow(r: AggRow) {
  try {
    const res = await trashRestore(r.key, r.lib || '')
    toast(`已恢复:${r.name}${res?.restored ? ` → ${res.restored}` : ''}`, 'ok')
    await refreshAggAfterChange(r.lib)
  } catch (e) {
    toast(e instanceof Error ? e.message : '恢复失败', 'err')
  }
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
async function submitShareCode() {
  if (shareCodeBusy.value) return
  shareCodeBusy.value = true
  try {
    const r = await sharesUpdate(shareCodeId.value, shareCodeValue.value.trim())
    shareCodeOpen.value = false
    toast(r.code ? `分享码已改为 ${r.code}` : '已恢复为默认分享码', 'ok')
    await loadAgg()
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

// ---- 回收站多选(表格范式:全选 / 逐项勾选 / 批量恢复) ----
const trashSel = ref<Set<string>>(new Set())
const trashAllSelected = computed(
  () => aggSorted.value.length > 0 && trashSel.value.size === aggSorted.value.length,
)
const trashSomeSelected = computed(() => trashSel.value.size > 0 && !trashAllSelected.value)
/** 回收站保留天数(服务端默认 30 天,到期自动清理)。 */
const TRASH_KEEP_DAYS = 30

function remainText(ts?: number) {
  if (!ts) return '—'
  const days = Math.ceil(TRASH_KEEP_DAYS - (Date.now() / 1000 - ts) / 86400)
  return days > 0 ? `${days} 天` : '即将清理'
}
function toggleTrashSel(key: string) {
  const next = new Set(trashSel.value)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  trashSel.value = next
}
function toggleTrashAll() {
  trashSel.value = trashAllSelected.value ? new Set() : new Set(aggSorted.value.map((r) => r.key))
}
async function restoreSelectedTrash() {
  const rows = aggSorted.value.filter((r) => trashSel.value.has(r.key))
  if (!rows.length) return
  if (
    !(await askConfirm({
      title: '恢复选中项',
      text: `把选中的 ${rows.length} 项恢复到删除前的目录?同名文件会被自动改名。`,
      confirmText: '恢复',
    }))
  ) {
    return
  }
  let ok = 0
  let fail = 0
  for (const r of rows) {
    try {
      await trashRestore(r.key, r.lib || '')
      ok++
    } catch {
      fail++
    }
  }
  trashSel.value = new Set()
  toast(fail ? `已恢复 ${ok} 项,${fail} 项失败` : `已恢复 ${ok} 项`, fail ? 'err' : 'ok')
  await refreshAggAfterChange()
}

watch(() => route.query.scope, () => {
  aggRow.value = null
  trashSel.value = new Set()
  if (aggScope.value) void loadAgg()
}, { immediate: true })

function pickLib(l: RailLib) {
  detailEntry.value = null
  detailLib.value = l
}

function enterLib(l: RailLib) {
  clearLib()
  void store.open(l.id, l.name)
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

// 地址栏 scope=type:xxx 时直接进跨库类型视图(可分享、刷新保持)
// 放在状态声明之后注册,避免 immediate 回调在 const 初始化之前触发(TDZ)。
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
    shareOpen.value || zipOpen.value
  )
}

const navEnabled = computed(
  () =>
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
  if (aggScope.value) return `${aggSorted.value.length} 项`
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

let statsRaf = 0
function onMainScroll() {
  const el = mainRef.value
  if (el) scrollTop.value = el.scrollTop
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

// 切目录 / 换视图 / 条数变化后:回到顶部并重新量行高。
watch(
  () => [store.mode, store.viewEntries.length] as const,
  () => {
    scrollTop.value = 0
    if (mainRef.value) mainRef.value.scrollTop = 0
    void nextTick(measureRows)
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
})
onBeforeUnmount(() => {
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
    'alt+ArrowLeft': () => void store.goUp(),
    space: () => previewCursor(),
    u: () => void store.goUp(),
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

/** 跳到某个库内路径:同库直接换目录,跨库 open 并同步查询串(失败由调用方提示)。 */
async function goToVPath(libId: string, vpath: string, libName?: string) {
  const lib = railLibs.value.find((l) => l.id === libId)
  if (libId === store.libId) {
    await store.jump(vpath)
    return
  }
  await store.open(libId, libName || lib?.name || '', vpath)
  await router.replace({ query: { scope: `lib:${libId}`, lib: libId } })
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
    return `${typeLabel(typeKind.value)} · 全部存储库 · ${typeTotal.value} 项 · 已隐藏「媒体库不可见」`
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
function openMkdir() {
  if (creating.value || !canPageWrite.value) return
  pendingTarget.value = ''
  if (store.libId && !typeKind.value) mkdirOpen.value = true
  else pickMode.value = 'mkdir'
}
const renameOpen = ref(false)
const renameValue = ref('')
const renameVPath = ref('')
const deleteOpen = ref(false)
const deleteList = ref<string[]>([])
const pickMode = ref<'move' | 'copy' | 'mkdir' | 'upload' | 'share' | null>(null)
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
/** 收藏夹下钻(双击收藏夹进入;不跳「我的文件」)。 */
const favDrill = ref<{ folder: FavFolder; rows: AggRow[] } | null>(null)
/** 合集下钻:双击合集在当前界面进入下一层(不弹窗)。 */
const collDrill = ref<{ name: string; entries: { vpath: string; isDir: boolean }[] } | null>(null)
/** 合集下钻里的目录展开层。 */
const collDrillFolder = ref<{ name: string; path: string; entries: { vpath: string; isDir: boolean }[] } | null>(null)

/** 合集下钻:上方文件夹区 / 下方文件区(用户口径:文件夹在上,文件在下)。 */
const collDirEntries = computed(() => (collDrill.value?.entries ?? []).filter((en) => en.isDir))
const collFileEntries = computed(() => (collDrill.value?.entries ?? []).filter((en) => !en.isDir))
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

function openFavPickForSelection() {
  if (store.selectedVPaths.length === 0) return
  favPickVPaths.value = store.selectedVPaths
  favPickOpen.value = true
}

/** 双击收藏夹:页内下钻展开夹内条目(不跳「我的文件」)。 */
async function openFavFolder(f: FavFolder) {
  try {
    const res = await favFoldersEntries(f.id)
    favDrill.value = {
      folder: f,
      rows: (res.entries ?? []).map((en) => ({
        key: en.vpath,
        name: en.name,
        isDir: en.isDir,
        lib: en.lib,
        vpath: en.vpath,
        time: en.modTime,
        size: en.size,
        kind: en.kind,
        missing: en.missing,
      })),
    }
  } catch {
    toast('收藏夹内容读取失败', 'err')
  }
}
// 把「我的收藏」里的条目拖到收藏夹卡片上:归入该夹(不移动磁盘文件)。
function onFavDragStart(r: AggRow, ev: DragEvent) {
  const vp = r.vpath || ''
  if (!vp || !ev.dataTransfer) return
  ev.dataTransfer.effectAllowed = 'copyMove'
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
  const name = renameValue.value.trim()
  if (!name || !renameVPath.value) return
  try {
    await filesApi.rename(renameVPath.value, name)
    renameOpen.value = false
    toast('已重命名', 'ok')
    await store.refresh()
  } catch (e) {
    toast(e instanceof Error ? e.message : '重命名失败', 'err')
  }
}

/** 批量操作进度:条目级循环(删除/移动逐个走)时逐项推进,单个请求时显示不定量进度条。 */
const batch = ref<{ label: string; total: number; done: number; failed: number; indeterminate?: boolean } | null>(null)

/** 单请求的批量操作(移动/复制):只显示「进行中」,结束后收起。 */
async function withBatchRunning<T>(label: string, fn: () => Promise<T>): Promise<T> {
  batch.value = { label, total: 0, done: 0, failed: 0, indeterminate: true }
  try {
    return await fn()
  } finally {
    batch.value = null
  }
}

/** 条目级批量删除/移动:带上真实进度与失败计数。 */
async function runPerItem(
  label: string,
  targets: string[],
  run: (vp: string) => Promise<unknown>,
  onError: (vp: string, err: unknown) => void,
): Promise<void> {
  const state = { label, total: targets.length, done: 0, failed: 0 }
  batch.value = state
  for (const vp of targets) {
    try {
      await run(vp)
    } catch (e) {
      state.failed++
      onError(vp, e)
    }
    state.done++
  }
  batch.value = null
}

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
    const r = await withBatchRunning(`${label} ${vpaths.length} 项`, () =>
      mode === 'move' ? filesApi.move(vpaths, dest) : filesApi.copy(vpaths, dest),
    )
    if (r.errors.length === 0) toast(`${label}完成:${r.count} 项`, 'ok')
    else toast(`${label}:${r.count} 项成功,${r.errors.length} 项失败`, r.count > 0 ? 'info' : 'err')
    store.clearSelection()
    await store.refresh()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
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
    if (aggScope.value === 'favorites') void loadAgg()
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
    <!-- 页头:标题 + 概要 + 主要动作 -->
    <header class="browse__pagehead">
      <div>
        <h1 class="browse__h1">{{ headTitle }}</h1>
        <p class="browse__sub">{{ headSub }}</p>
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

    <!-- 头部:范围标题/面包屑 + 工具栏(聚合视图保留工具栏) -->
    <div class="browse__head">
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
      <div v-if="aggScope" class="browse__scope" data-testid="agg-scope-title">
        <LnIcon :name="aggInfo.ic" :size="15" />
        <span>{{ aggInfo.title }}</span>
        <small>· {{ aggInfo.sub }}</small>
      </div>
      <Breadcrumb
        v-else-if="store.libId && !typeKind"
        :path="store.path"
        :lib-name="store.libName"
        :list-dirs="listCrumbDirs"
        @navigate="(vp) => goToVPath(store.libId, vp, store.libName)"
        @drop-on="(e, vp) => onDropTo(vp, e)"
      />

      <div v-else-if="!typeKind" class="browse__scope">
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
      <button
        v-if="!aggScope"
        class="browse__recent"
        type="button"
        data-testid="recent-btn"
        aria-label="最近访问"
        @click="toggleRecent"
      >
        <LnIcon name="refresh" :size="15" /><span>最近</span>
      </button>
      </div>
      <div class="browse__head-l2">
      <FileToolbar
        :type-filter="store.typeFilter"
        :sort-key="store.sortKey"
        :sort-dir="store.sortDir"
        :mode="store.mode"
        :all-selected="allSelected"
        :some-selected="someSelected"
        :entry-count="aggScope ? aggSorted.length : store.viewEntries.length"
        :full="!!store.libId && !typeKind && !aggScope"
        :show-filters="!aggScope && !!store.libId && !typeKind"
        :show-sort="!!aggScope || (!!store.libId && !typeKind)"
        :show-select-all="!aggScope && !!store.libId && !typeKind"
        :compact="narrowSm"
        @update:type-filter="(v) => store.setPrefs({ typeFilter: v })"
        @update:sort-key="(v) => store.setPrefs({ sortKey: v })"
        @update:sort-dir="(v) => store.setPrefs({ sortDir: v })"
        @update:mode="(v) => store.setPrefs({ mode: v })"
        @toggle-all="store.toggleSelectAll()"
      />
      <button
        v-if="aggScope === 'trash' && aggRows.length"
        class="agg__act agg__act--primary"
        type="button"
        data-testid="trash-restore-selected"
        :disabled="!trashSel.size"
        @click="restoreSelectedTrash"
      >
        恢复选中项{{ trashSel.size ? `(${trashSel.size})` : '' }}
      </button>
      <button
        v-if="aggScope === 'trash' && aggRows.length"
        class="agg__act agg__act--danger"
        type="button"
        data-testid="trash-empty"
        @click="emptyTrash"
      >
        清空回收站
      </button>
      <LnBtn
        v-if="aggScope === 'collections'"
        variant="primary"
        size="sm"
        icon="plus"
        data-testid="collection-create"
        @click="openCollectionCreate"
      >
        新建合集
      </LnBtn>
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
    </div>

    <!-- 内容:左侧列表/网格 + 右侧详情(单击本体时出现) -->
    <div class="browse__body" :class="{ 'browse__body--split': showDetail }">
      <div ref="mainRef" class="browse__main" @scroll.passive="onMainScroll">
    <LnSpinner v-if="store.loading && store.entries.length === 0" class="browse__loading" />
    <template v-else>
      <div v-if="aggScope" class="agg">
        <!-- 我的收藏:收藏夹分组条(文件夹样式卡片;把收藏的文件拖上去即归入) -->
        <!-- 我的收藏:先展示收藏夹(文件夹样式卡片);双击下钻夹内内容 -->
        <div v-if="aggScope === 'favorites' && !favDrill && favFolders.length" class="favmain">
          <div class="favmain__grid" :class="{ 'agg__grid--list': store.mode === 'list' }">
            <div
              v-for="f in favFolders"
              :key="f.id"
              class="favfoldercard"
              :class="{ 'is-cur': aggRow?.key === 'favfolder:' + f.id }"
              @click="onFavCardClick(f)"
              @dblclick="openFavFolder(f)"
            >
              <div class="favfoldercard__thumb"><LnIcon name="folder" :size="26" /></div>
              <div class="favfoldercard__name" :title="f.name">{{ f.name }}</div>
              <div class="favfoldercard__meta">{{ f.count }} 项内容</div>
            </div>
          </div>
          <div v-if="looseFavRows.length" class="favmain__loose-h">散落的收藏</div>
        </div>
        <!-- 收藏夹下钻:夹内条目页内展开(不跳「我的文件」) -->
        <div v-if="aggScope === 'favorites' && favDrill" class="agg__drill">
          <div class="drill__bar">
            <LnBtn variant="ghost" size="sm" icon="back" @click="favDrill = null">返回收藏夹</LnBtn>
            <span class="drill__title">{{ favDrill.folder.name }}</span>
            <small class="drill__count">{{ favDrill.rows.length }} 项</small>
          </div>
          <div v-if="store.mode === 'grid'" class="agg__grid">
            <div
              v-for="r in favDrill.rows"
              :key="r.key"
              class="aggcard"
              :class="{ 'is-cur': aggRow?.key === r.key }"
              :title="r.path || r.name"
              @click="onAggCardClick(r)"
              @dblclick="openAggRow(r)"
              @contextmenu="onAggMenu(r, $event)"
            >
              <button class="aggcard__main" type="button">
                <div class="aggcard__thumb"><LnIcon :name="r.isDir ? 'folder' : fileIcon(r.name, false)" :size="26" /></div>
                <div class="aggcard__name">{{ r.name }}</div>
                <div class="aggcard__meta">{{ r.libName ? r.libName + ' · ' + (r.path || '/') : (r.sub || '') }}</div>
              </button>
            </div>
          </div>
          <div v-else class="drill__list">
            <div
              v-for="r in favDrill.rows"
              :key="r.key"
              class="drill__row"
              :class="{ 'is-cur': aggRow?.key === r.key }"
              @click="onAggCardClick(r)"
              @dblclick="openAggRow(r)"
              @contextmenu="onAggMenu(r, $event)"
            >
              <LnIcon :name="r.isDir ? 'folder' : fileIcon(r.name, false)" :size="16" />
              <span class="drill__row-name" :title="r.name">{{ r.name }}</span>
              <span class="drill__row-sub">{{ r.libName ? r.libName + ' · ' + (r.path || '/') : (r.sub || '') }}</span>
              <span class="drill__row-size">{{ r.isDir ? '—' : fmtSize(r.size ?? 0) }}</span>
              <span class="drill__row-time">{{ fmtTime(r.time ?? 0) }}</span>
            </div>
          </div>
          <LnEmptyState v-if="!favDrill.rows.length" compact icon="star" title="收藏夹是空的" hint="把文件收藏后拖进收藏夹即可归类" />
        </div>
        <!-- 合集下钻:双击合集在当前界面进入下一层(不弹窗) -->
        <div v-if="aggScope === 'collections' && collDrill" class="agg__drill">
          <div class="drill__bar">
            <LnBtn variant="ghost" size="sm" icon="back" @click="collDrill = null; collDrillFolder = null">返回合集</LnBtn>
            <span class="drill__title">{{ collDrill.name }}</span>
            <small class="drill__count">{{ collDrill.entries.length }} 项</small>
          </div>
          <div v-if="collDrillFolder" class="collview">
            <div class="collview__head">
              <LnIcon name="folder" :size="15" />
              <span>{{ collDrillFolder.name }}</span>
              <LnBtn variant="ghost" size="sm" icon="back" @click="collDrillFolder = null">返回合集</LnBtn>
            </div>
            <div v-if="store.mode === 'grid'" class="agg__grid">
              <div
                v-for="en in collDrillFolder.entries"
                :key="en.vpath"
                class="aggcard"
                :class="{ 'is-cur': aggRow?.key === en.vpath }"
                :title="en.vpath"
                @click="openCollDrillFolderEntry(en)"
              >
                <button class="aggcard__main" type="button">
                  <div class="aggcard__thumb"><LnIcon :name="en.isDir ? 'folder' : fileIcon(en.vpath.split('/').filter(Boolean).pop() ?? en.vpath, false)" :size="26" /></div>
                  <div class="aggcard__name">{{ en.vpath.split('/').filter(Boolean).pop() }}</div>
                  <div class="aggcard__meta">{{ en.isDir ? '文件夹' : fileKind(en.vpath.split('/').filter(Boolean).pop() ?? en.vpath) }}</div>
                </button>
              </div>
            </div>
            <div v-else class="drill__list">
              <div
                v-for="en in collDrillFolder.entries"
                :key="en.vpath"
                class="drill__row"
                :class="{ 'is-cur': aggRow?.key === en.vpath }"
                @click="openCollDrillFolderEntry(en)"
              >
                <LnIcon :name="en.isDir ? 'folder' : fileIcon(en.vpath.split('/').filter(Boolean).pop() ?? en.vpath, false)" :size="16" />
                <span class="drill__row-name" :title="en.vpath.split('/').filter(Boolean).pop()">{{ en.vpath.split('/').filter(Boolean).pop() }}</span>
                <span class="drill__row-sub">{{ en.isDir ? '文件夹' : '文件' }}</span>
                <span class="drill__row-size">—</span>
                <span class="drill__row-time">—</span>
              </div>
            </div>
          </div>
          <template v-else>
            <!-- 上方:文件夹区(点击页内展开子项) -->
            <div v-if="collDirEntries.length" class="drill__sect">
              <p class="drill__sect-h">文件夹</p>
              <div v-if="store.mode === 'grid'" class="agg__grid">
                <div
                  v-for="en in collDirEntries"
                  :key="en.vpath"
                  class="aggcard"
                  :class="{ 'is-cur': aggRow?.key === en.vpath }"
                  :title="en.vpath"
                  @click="openCollDrillFolder(en.vpath, en.vpath.split('/').filter(Boolean).pop() ?? en.vpath)"
                >
                  <button class="aggcard__main" type="button">
                    <div class="aggcard__thumb"><LnIcon name="folder" :size="26" /></div>
                    <div class="aggcard__name">{{ en.vpath.split('/').filter(Boolean).pop() }}</div>
                    <div class="aggcard__meta">文件夹 · 点击展开</div>
                  </button>
                </div>
              </div>
              <div v-else class="drill__list">
                <div
                  v-for="en in collDirEntries"
                  :key="en.vpath"
                  class="drill__row"
                  :class="{ 'is-cur': aggRow?.key === en.vpath }"
                  @click="openCollDrillFolder(en.vpath, en.vpath.split('/').filter(Boolean).pop() ?? en.vpath)"
                >
                  <LnIcon name="folder" :size="16" />
                  <span class="drill__row-name" :title="en.vpath.split('/').filter(Boolean).pop()">{{ en.vpath.split('/').filter(Boolean).pop() }}</span>
                  <span class="drill__row-sub">文件夹 · 点击展开</span>
                  <span class="drill__row-size">—</span>
                  <span class="drill__row-time">—</span>
                </div>
              </div>
            </div>
            <!-- 下方:文件区(媒体原地打开,文档跳所在目录) -->
            <div v-if="collFileEntries.length" class="drill__sect">
              <p class="drill__sect-h">文件</p>
              <div v-if="store.mode === 'grid'" class="agg__grid">
                <div
                  v-for="en in collFileEntries"
                  :key="en.vpath"
                  class="aggcard"
                  :class="{ 'is-cur': aggRow?.key === en.vpath }"
                  :title="en.vpath"
                  @click="openCollDrillEntry(en.vpath)"
                >
                  <button class="aggcard__main" type="button">
                    <div class="aggcard__thumb"><LnIcon :name="fileIcon(en.vpath.split('/').filter(Boolean).pop() ?? en.vpath, false)" :size="26" /></div>
                    <div class="aggcard__name">{{ en.vpath.split('/').filter(Boolean).pop() }}</div>
                    <div class="aggcard__meta">{{ fileKind(en.vpath.split('/').filter(Boolean).pop() ?? en.vpath) }}</div>
                  </button>
                </div>
              </div>
              <div v-else class="drill__list">
                <div
                  v-for="en in collFileEntries"
                  :key="en.vpath"
                  class="drill__row"
                  :class="{ 'is-cur': aggRow?.key === en.vpath }"
                  @click="openCollDrillEntry(en.vpath)"
                >
                  <LnIcon :name="fileIcon(en.vpath.split('/').filter(Boolean).pop() ?? en.vpath, false)" :size="16" />
                  <span class="drill__row-name" :title="en.vpath.split('/').filter(Boolean).pop()">{{ en.vpath.split('/').filter(Boolean).pop() }}</span>
                  <span class="drill__row-sub">{{ fileKind(en.vpath.split('/').filter(Boolean).pop() ?? en.vpath) }}</span>
                  <span class="drill__row-size">—</span>
                  <span class="drill__row-time">—</span>
                </div>
              </div>
            </div>
            <LnEmptyState v-if="!collDirEntries.length && !collFileEntries.length" compact icon="folder" title="合集是空的" hint="把文件或文件夹加入合集后在这里浏览" />
          </template>
        </div>
        <!-- 回收站:表格 + 多选(参考设计稿:名称 / 大小 / 原位置 / 删除时间 / 剩余 + 恢复·彻底删除) -->
        <div v-if="aggScope === 'trash' && aggSorted.length && store.mode === 'list'" class="trash" data-testid="trash-table">
          <div class="trash__head">
            <label class="trash__check">
              <input
                type="checkbox"
                data-testid="trash-select-all"
                :checked="trashAllSelected"
                :indeterminate.prop="trashSomeSelected"
                @change="toggleTrashAll"
              >
            </label>
            <span>名称</span>
            <span>大小</span>
            <span>原位置</span>
            <span>删除时间</span>
            <span>剩余</span>
            <span />
          </div>
          <div
            v-for="r in aggSorted"
            :key="r.key"
            class="trash__row"
            :class="{ 'is-sel': trashSel.has(r.key), 'is-cur': aggRow?.key === r.key }"
          >
            <label class="trash__check">
              <input
                type="checkbox"
                data-testid="trash-check"
                :checked="trashSel.has(r.key)"
                @change="toggleTrashSel(r.key)"
              >
            </label>
            <span class="trash__name">
              <span class="trash__ic" :data-kind="r.isDir ? 'dir' : fileKind(r.name)">
                <LnIcon :name="r.isDir ? 'folder' : fileIcon(r.name, false)" :size="16" />
              </span>
              <span class="trash__nm" :title="r.name" @click="aggRow = r">{{ r.name }}</span>
            </span>
            <span class="trash__size">{{ r.size ? fmtSize(r.size) : '—' }}</span>
            <span class="trash__path" :title="r.path">{{ r.path || '—' }}</span>
            <span class="trash__time">{{ fmtTime(r.time ?? 0) }}</span>
            <span class="trash__remain">{{ remainText(r.time) }}</span>
            <span class="trash__ops">
              <LnBtn size="sm" variant="ghost" data-testid="trash-restore" @click="restoreAggRow(r)">恢复</LnBtn>
              <LnBtn size="sm" variant="danger" data-testid="trash-purge" @click="runAggAction(r, 'purge')">彻底删除</LnBtn>
            </span>
          </div>
        </div>
        <div
          v-else-if="aggSorted.length"
          v-if="!(aggScope === 'favorites' && favDrill) && !(aggScope === 'collections' && (collDrill || collDrillFolder))"
          class="agg__grid"
          :class="{ 'agg__grid--list': store.mode === 'list', 'agg__grid--shares': aggScope === 'shares' && store.mode === 'grid' }"
        >
          <div
            v-for="r in (aggScope === 'favorites' ? looseFavRows : aggSorted)"
            :key="r.key"
            class="aggcard"
            :class="{ 'is-cur': aggRow?.key === r.key, 'aggcard--share': aggScope === 'shares', 'aggcard--drag': aggScope === 'favorites' }"
            :draggable="aggScope === 'favorites' && !!r.vpath"
            @dragstart="onFavDragStart(r, $event)"
            :title="r.path || r.name"
          >
            <!-- 分享:卡内直接给链接/有效期/下载/访问 + 复制·统计·撤销(对齐设计稿) -->
            <div v-if="aggScope === 'shares'" class="sharecard" @click="onAggCardClick(r)" @dblclick="openAggRow(r)">
              <div class="sharecard__head">
                <span class="sharecard__ic"><LnIcon name="link" :size="18" /></span>
                <span class="sharecard__name" :title="r.name">{{ r.name }}</span>
                <span
                  v-for="c in r.chips || []"
                  :key="c"
                  class="sharecard__chip"
                  :class="{
                    'sharecard__chip--warn': c === '已失效' || c === '禁下载',
                    'sharecard__chip--ok': c === '公开',
                    'sharecard__chip--info': c === '口令' || c === '一次性',
                  }"
                >{{ c }}</span>
              </div>
              <p class="sharecard__path" :title="r.path">{{ r.libName }} · {{ r.path || '/' }}</p>
              <dl class="sharecard__rows">
                <div v-for="f in r.fields || []" :key="f.label" class="sharecard__row">
                  <dt>{{ f.label }}</dt>
                  <dd :class="{ 'is-link': f.label === '链接' }" :title="f.value">{{ f.value }}</dd>
                </div>
              </dl>
              <div class="sharecard__ops">
                <button type="button" class="sharecard__op" data-testid="share-card-copy" @click.stop="runAggAction(r, 'copy')">复制</button>
                <button type="button" class="sharecard__op" data-testid="share-card-edit" @click.stop="runAggAction(r, 'editlink')">改码</button>
                <button type="button" class="sharecard__op" data-testid="share-card-stats" @click.stop="runAggAction(r, 'stats')">统计</button>
                <button type="button" class="sharecard__op sharecard__op--danger" data-testid="share-card-revoke" @click.stop="runAggAction(r, 'revoke')">撤销</button>
              </div>
            </div>
            <button v-else class="aggcard__main" type="button" @click="onAggCardClick(r)" @dblclick="openAggRow(r)">
              <div class="aggcard__thumb"><LnIcon :name="r.isDir ? 'folder' : fileIcon(r.name, false)" :size="26" /></div>
              <div class="aggcard__name">{{ r.name }}</div>
              <div class="aggcard__meta">{{ r.sub || (r.libName ? r.libName + ' · ' + (r.path || '/') : '') }}</div>
            </button>
            <button
              v-if="aggScope !== 'shares'"
              class="aggcard__more"
              type="button"
              title="更多操作"
              data-testid="agg-more"
              @click="onAggMenu(r, $event)"
            >
              <LnIcon name="more" :size="14" />
            </button>
          </div>
        </div>
        <LnSkeleton v-if="aggLoading" :rows="5" variant="rows" class="agg__skel" />
        <LnEmptyState
          v-else-if="!favDrill && !collDrill && !collDrillFolder && !(aggScope === 'favorites' && favFolders.length)"
          compact
          :icon="aggInfo.ic"
          :title="aggEmptyTitle"
          :hint="aggEmptyHint"
          class="agg__empty"
          data-testid="agg-empty"
        />
      </div>
      <LibraryGrid
        v-else-if="!store.libId && !typeKind"
        class="browse__libs"
        :libs="railLibs"
        :active-id="detailLib?.id"
        @select="pickLib"
        @open="enterLib"
      />
      <div v-else-if="typeKind" class="tv">
        <div class="tv__head">
          <span class="tv__title">{{ typeLabel(typeKind) }} · 全部存储库</span>
          <span class="tv__sub">共 {{ typeTotal }} 项 · 已隐藏「媒体库不可见」的内容</span>
        </div>
        <div class="tv__list" :class="{ 'tv__list--grid': store.mode === 'grid' }">
          <button
            v-for="h in typeItems"
            :key="h.vpath"
            class="tvrow"
            :class="{ 'is-cur': typeRow?.vpath === h.vpath }"
            type="button"
            :title="h.vpath"
            @click="typeRow = h"
            @dblclick="activateTypeRow(h)"
          >
            <span class="tvrow__thumb" :data-kind="typeKind">
              <img
                v-if="typeThumbable && !tvThumbFailed.has(h.vpath)"
                :src="filesApi.thumbUrl(h.vpath, 320)"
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
        v-else-if="!(store.exists && store.viewEntries.length > 0) && store.typeFilter !== 'all' && store.entries.length > 0"
        icon="filter"
        data-testid="filter-empty"
        title="当前筛选下没有文件"
        :hint="`已按「${FILTER_LABELS[store.typeFilter] ?? store.typeFilter}」筛选,隐藏了 ${store.entries.length} 项。`"
      >
        <LnBtn
          variant="tonal"
          size="sm"
          icon="x"
          data-testid="clear-type-filter"
          @click="store.setPrefs({ typeFilter: 'all' })"
        >查看全部</LnBtn>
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
        <!-- 批量操作进度:删除逐项推进,移动/复制单请求为不定量 -->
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
        :favorite="detailFavorite"
        :readonly="store.readonly"
        :agg-actions="aggRowActions"
        :agg-open-label="aggOpenLabel"
        @close="clearDetail(); sheetOpen = false"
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
      v-if="store.hasSelection && store.libId && !typeKind && !aggScope"
      :count="store.selected.size"
      :total="store.viewEntries.length"
      :can-write="!store.readonly"
      @move="pickMode = 'move'"
      @copy="pickMode = 'copy'"
      @collect="openCollectForSelection"
      @fav="openFavPickForSelection"
      @zip="downloadZipSelection"
      @remove="deleteList = store.selectedVPaths; deleteOpen = true"
      @clear="store.clearSelection()"
    />

    <!-- 新建收藏夹 -->
    <LnModal v-model="favNewOpen" title="新建收藏夹" width="380px">
      <LnField label="收藏夹名称">
        <LnInput v-model="favNewName" data-testid="favfolder-new-input" :maxlength="100" @keyup.enter="submitFavCreate" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="favNewOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!favNewName.trim() || favNewBusy" data-testid="favfolder-new-submit" @click="submitFavCreate">创建</LnBtn>
      </template>
    </LnModal>

    <!-- 上传同名冲突 -->
    <LnModal v-model="conflictOpen" title="目标文件夹已有同名文件" width="460px">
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
        <LnBtn variant="primary" :disabled="!renameValue.trim()" @click="doRename">确定</LnBtn>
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
          <dd>{{ row.value }}</dd>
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

    <!-- 加入合集 -->
    <CollectionPickModal v-model:open="collectOpen" :vpaths="collectVPaths" />
    <FavFolderPickModal v-model:open="favPickOpen" :vpaths="favPickVPaths" />

    <!-- 改分享码(分享链接 /s/<code> 可自定义) -->
    <LnModal v-model="shareCodeOpen" title="修改分享链接" width="440px">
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

    <!-- 分享当前条目 -->
    <ShareCreateModal v-model:open="shareOpen" :vpath="shareTarget.vpath" :name="shareTarget.name" />

    <!-- 归档预览 / 安全解压 -->
    <ZipPreviewModal v-model:open="zipOpen" :vpath="zipTarget.vpath" :name="zipTarget.name" @done="store.refresh()" />

    <!-- 详情 -->
    <LnModal :model-value="infoOpen" :title="infoData?.name ?? '详情'" width="420px" @update:model-value="infoOpen = $event">
      <div v-if="infoData" class="browse__info">
        <div class="browse__info-row"><span>类型</span><span>{{ infoData.isDir ? '文件夹' : '文件' }}</span></div>
        <div class="browse__info-row"><span>大小</span><span>{{ fmtSize(infoData.size) }}</span></div>
        <div class="browse__info-row"><span>修改时间</span><span>{{ fmtDateTime(infoData.modTime) }}</span></div>
        <div class="browse__info-row"><span>路径</span><span class="browse__info-path">{{ infoVPath }}</span></div>
      </div>
      <LnSpinner v-else class="browse__loading" />
    </LnModal>

    <!-- 移入保险箱:未解锁时输入密码 -->
    <LnModal v-model="vaultImportOpen" title="移入保险箱" width="400px">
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
.browse__head :deep(.crumbs) { flex: 1 1 auto; min-width: 120px; flex-wrap: nowrap; overflow: hidden; font-size: var(--fs-sm); white-space: nowrap; }

/* 虚拟滚动的上下占位 */
.browse__pad {
  flex: none;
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
.tv__head { display: flex; align-items: baseline; gap: var(--sp-3); }
.tv__title { font-size: var(--fs-md); font-weight: 600; }
.tv__sub { font-size: var(--fs-caption); color: var(--l-text-dim); }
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

@media (max-width: 980px) {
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
@media (max-width: 1180px) {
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
.agg__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(160px, 1fr)); gap: var(--sp-3); }
.aggcard { position: relative; display: flex; flex-direction: column; min-width: 0; padding: 0 0 10px; overflow: hidden; text-align: left;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface); color: var(--l-text); cursor: pointer; }
.aggcard__main { display: flex; flex-direction: column; min-width: 0; padding: 0; border: 0; background: transparent; color: inherit;
  font: inherit; text-align: left; cursor: pointer; }
.aggcard__more {
  position: absolute; top: 6px; right: 6px; display: grid; place-items: center;
  width: 26px; height: 26px; padding: 0; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-sm);
  background: var(--l-surface); background: color-mix(in srgb, var(--l-surface) 88%, transparent);
  color: var(--l-text-dim); cursor: pointer; opacity: 0; transition: opacity 0.12s;
}
.aggcard:hover .aggcard__more,
.aggcard__more:focus-visible { opacity: 1; }
.aggcard__more:hover { color: var(--l-primary); border-color: var(--l-primary); }
.agg__act { margin-left: var(--sp-2); padding: 4px 11px; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-pill);
  background: transparent; color: var(--l-danger); font-size: var(--fs-xs); cursor: pointer;
  transition: border-color 0.15s ease, background-color 0.15s ease, color 0.15s ease; }
.agg__act:hover { border-color: var(--l-danger); }
.agg__act--primary { color: var(--l-primary); }
.agg__act--primary:hover { border-color: var(--l-primary); background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 8%, transparent); }
.agg__act--danger { color: var(--l-danger); }
.agg__act:disabled { opacity: 0.45; cursor: not-allowed; }
.agg__act:disabled:hover { border-color: var(--l-outline); }
.aggcard:hover { border-color: var(--l-outline); border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline)); }
.aggcard.is-cur { border-color: var(--l-primary); box-shadow: 0 0 0 2px rgb(40 91 200 / 0.22); box-shadow: 0 0 0 2px color-mix(in srgb, var(--l-primary) 22%, transparent); }
.aggcard__thumb { aspect-ratio: 16 / 10; display: grid; place-items: center;
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 9%, var(--l-surface-high)); color: var(--l-primary); }
.aggcard__name { margin: 9px 11px 0; font-size: var(--fs-sm); font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.aggcard__meta { margin: 3px 11px 0; color: var(--l-text-dim); font-size: var(--fs-xs); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.agg__empty { padding: var(--sp-4) 0; }
/* 列表模式:聚合卡片变成行(收藏/合集/分享/回收站/按类型都能切列表) */
.agg__grid--list { display: flex; flex-direction: column; gap: 0; padding: 0 var(--sp-3); background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); overflow: hidden; }
.agg__grid--list .aggcard { flex-direction: row; align-items: center; padding: 0; border: 0;
  border-bottom: var(--stroke) solid var(--l-outline); border-radius: 0; background: transparent; min-height: 52px; }
.agg__grid--list .aggcard:last-child { border-bottom: 0; }
.agg__grid--list .aggcard:hover { background: var(--l-surface-high); }
.agg__grid--list .aggcard.is-cur { box-shadow: inset 0 0 0 2px var(--l-primary); }
.agg__grid--list .aggcard__main { flex: 1 1 auto; flex-direction: row; align-items: center; gap: var(--sp-3); padding: 8px 0; }
.agg__grid--list .aggcard__thumb { aspect-ratio: auto; width: 34px; height: 34px; flex: none; border-radius: var(--radius-sm); }
.agg__grid--list .aggcard__name { margin: 0; flex: 0 1 auto; }
.agg__grid--list .aggcard__meta { margin: 0 0 0 auto; padding-left: var(--sp-3); flex: 0 1 auto; max-width: 42%; }
.agg__grid--list .aggcard__more { position: static; margin-left: var(--sp-2); flex: none; opacity: 1; }

/* 内联在「我的收藏 / 我的合集」里的合集详情(不跳转) */
.drill__list {
  display: flex;
  flex-direction: column;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  overflow: hidden;
  background: var(--l-surface);
}
.drill__row {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: 9px var(--sp-4);
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease);
}
.drill__row + .drill__row { border-top: var(--stroke) solid var(--l-divider); }
.drill__row:hover { background: var(--l-surface-high); }
.drill__row.is-cur { background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 9%, var(--l-surface)); }
.drill__row :deep(svg) { flex: none; color: var(--l-text-dim); }
.drill__row.is-cur :deep(svg) { color: var(--l-primary); }
.drill__row-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-sm);
  color: var(--l-text);
}
.drill__row-sub {
  flex: 2;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.drill__row-size,
.drill__row-time {
  flex: none;
  width: 76px;
  text-align: right;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
.agg__drill { padding: var(--sp-4) 0 var(--sp-5); }
.drill__sect + .drill__sect { margin-top: var(--sp-5); }
.drill__sect-h { margin: 0 2px var(--sp-2); font-size: 12px; font-weight: 600; color: var(--l-text-muted); letter-spacing: .04em; }
.drill__bar { display: flex; align-items: center; gap: var(--sp-3); padding: 2px 2px var(--sp-4); }
.drill__title { font-size: 15px; font-weight: 600; color: var(--l-text); }
.drill__count { font-size: 12px; color: var(--l-text-muted); }

/* 我的收藏:收藏夹像文件夹一样展示(单击选中,双击下钻) */
.favmain { padding: var(--sp-4) 0 var(--sp-2); }
.favmain__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: var(--sp-3); }
.favmain__loose-h { margin-top: var(--sp-5); font-size: 12px; font-weight: 600; color: var(--l-text-muted); letter-spacing: .04em; }
.favfoldercard {
  position: relative; display: flex; flex-direction: column; min-width: 0; padding: 0 0 10px; overflow: hidden; text-align: left;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface); color: var(--l-text); cursor: pointer;
  transition: border-color .15s, background .15s;
}
.favfoldercard:hover { border-color: var(--l-outline); border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline)); }
.favfoldercard.is-cur { border-color: var(--l-primary); box-shadow: 0 0 0 2px rgb(40 91 200 / 22%); box-shadow: 0 0 0 2px color-mix(in srgb, var(--l-primary) 22%, transparent); }
.favfoldercard__thumb { aspect-ratio: 16 / 10; display: grid; place-items: center;
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 9%, var(--l-surface-high)); color: var(--l-primary); }
.favfoldercard__name { margin: 9px 11px 0; font-size: var(--fs-sm); font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.favfoldercard__meta { margin: 3px 11px 0; color: var(--l-text-dim); font-size: var(--fs-xs); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
/* 列表模式:收藏夹卡片压成行(与 aggcard 列表行一致) */
.favmain__grid.agg__grid--list { display: flex; flex-direction: column; gap: 0; padding: 0 var(--sp-3); background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); overflow: hidden; }
.favmain__grid.agg__grid--list .favfoldercard { flex-direction: row; align-items: center; padding: 0; border: 0;
  border-bottom: var(--stroke) solid var(--l-outline); border-radius: 0; background: transparent; min-height: 52px; }
.favmain__grid.agg__grid--list .favfoldercard:last-child { border-bottom: 0; }
.favmain__grid.agg__grid--list .favfoldercard:hover { background: var(--l-surface-high); }
.favmain__grid.agg__grid--list .favfoldercard.is-cur { box-shadow: inset 0 0 0 2px var(--l-primary); }
.favmain__grid.agg__grid--list .favfoldercard__thumb { aspect-ratio: auto; width: 34px; height: 34px; flex: none; border-radius: var(--radius-sm); }
.favmain__grid.agg__grid--list .favfoldercard__name { margin: 0; flex: 0 1 auto; }
.favmain__grid.agg__grid--list .favfoldercard__meta { margin: 0 0 0 auto; padding-left: var(--sp-3); flex: 0 1 auto; max-width: 42%; }

/* 合集下钻里的目录展开层 */
.collview { padding: var(--sp-4) 0 var(--sp-2); }
.collview__head { display: flex; align-items: center; gap: var(--sp-2); padding: 2px 2px var(--sp-4); color: var(--l-text-soft); }
.collview__head span { font-size: 14px; font-weight: 600; color: var(--l-text); }

/* 分享卡在列表模式下压成一行(头部 + 字段 + 操作) */
.agg__grid--list .aggcard--share { min-height: 56px; }
.agg__grid--list .sharecard { flex-direction: row; align-items: center; gap: var(--sp-3); padding: 9px var(--sp-3); }
.agg__grid--list .sharecard__head { flex: 0 1 30%; min-width: 0; }
.agg__grid--list .sharecard__path { display: none; }
.agg__grid--list .sharecard__rows { flex: 1 1 auto; min-width: 0; flex-direction: row; flex-wrap: nowrap; gap: var(--sp-3);
  margin: 0; padding: 0; border-top: 0; overflow: hidden; }
.agg__grid--list .sharecard__row { flex: 0 1 auto; min-width: 0; justify-content: flex-start; gap: 6px; }
.agg__grid--list .sharecard__row:first-child { flex: 1 1 auto; min-width: 0; }
.agg__grid--list .sharecard__row dd { flex: 0 1 auto; min-width: 0; }
.agg__grid--list .sharecard__row dt { flex: none; font-size: 11px; }
.agg__grid--list .sharecard__ops { flex: none; margin: 0; gap: 6px; }
.agg__grid--list .sharecard__op { flex: none; padding: 4px 10px; }
@media (max-width: 1180px) {
  .agg__grid--list .sharecard__rows { display: none; }
}

/* 分享卡:卡内直接展示 链接/有效期/下载/访问 + 复制·统计·撤销(对齐设计稿) */
.agg__grid--shares { grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); }
.aggcard--share { padding: 0; }
.sharecard { display: flex; flex-direction: column; min-width: 0; padding: 13px 14px 12px; cursor: pointer; }
.sharecard__head { display: flex; align-items: center; gap: 8px; min-width: 0; }
.sharecard__ic { display: inline-flex; align-items: center; justify-content: center; width: 30px; height: 30px; flex: none;
  border-radius: 9px; color: var(--l-primary);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 11%, var(--l-surface-high)); }
.sharecard__name { min-width: 0; flex: 1 1 auto; font-size: var(--fs-sm); font-weight: 600; color: var(--l-text);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sharecard__chip { flex: none; padding: 1px 8px; border-radius: 999px; font-size: 11px; line-height: 17px;
  color: var(--l-text-dim); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }
.sharecard__chip--ok { color: #15803d; border-color: #bbf7d0; background: #f0fdf4; }
.sharecard__chip--warn { color: var(--l-danger); border-color: var(--l-danger); border-color: color-mix(in srgb, var(--l-danger) 30%, transparent); }
.sharecard__chip--info { color: var(--l-primary); border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 28%, transparent); }
.sharecard__path { margin: 7px 0 0 38px; font-size: 11px; color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sharecard__rows { margin: 9px 0 0; padding: 8px 0 0; border-top: var(--stroke) dashed var(--l-outline); display: flex; flex-direction: column; gap: 6px; }
.sharecard__row { display: flex; align-items: baseline; justify-content: space-between; gap: var(--sp-3); min-width: 0; }
.sharecard__row dt { flex: none; font-size: var(--fs-xs); color: var(--l-text-dim); }
.sharecard__row dd { margin: 0; min-width: 0; font-size: var(--fs-xs); font-weight: 600; color: var(--l-text);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-variant-numeric: tabular-nums; }
.sharecard__row dd.is-link { color: var(--l-primary); font-family: var(--font-mono, ui-monospace, monospace); }
.sharecard__ops { display: flex; gap: 8px; margin-top: 11px; }
.sharecard__op { flex: 1 1 0; padding: 5px 0; border-radius: 8px; border: var(--stroke) solid var(--l-outline);
  background: transparent; color: var(--l-text-dim); font-size: var(--fs-xs); cursor: pointer;
  transition: border-color 0.15s ease, color 0.15s ease, background-color 0.15s ease; }
.sharecard__op:hover { border-color: var(--l-primary); color: var(--l-primary);
  background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 6%, transparent); }
.sharecard__op--danger { color: var(--l-danger); }
.sharecard__op--danger:hover { border-color: var(--l-danger); color: var(--l-danger);
  background: var(--l-surface); background: color-mix(in srgb, var(--l-danger) 7%, transparent); }
@media (max-width: 1180px) {
  .agg__grid--shares { grid-template-columns: 1fr; }
}

/* 回收站:表格范式(名称 / 大小 / 原位置 / 删除时间 / 剩余 + 恢复·彻底删除) */
.trash { background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); overflow: hidden; }
.trash__head, .trash__row {
  display: grid; grid-template-columns: 34px minmax(0, 1.6fr) 86px minmax(0, 1.1fr) 132px 76px 168px;
  align-items: center; gap: var(--sp-2); padding: 0 var(--sp-3);
}
.trash__head { height: 38px; border-bottom: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high); font-size: var(--fs-xs); color: var(--l-text-dim); }
.trash__row { min-height: 54px; border-bottom: var(--stroke) solid var(--l-outline);
  transition: background-color 0.15s ease, box-shadow 0.15s ease; }
.trash__row:last-child { border-bottom: 0; }
.trash__row:hover { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 4%, transparent);
  box-shadow: inset 2px 0 0 var(--l-primary); }
.trash__row.is-sel { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 8%, transparent); }
.trash__row.is-cur { box-shadow: inset 0 0 0 2px var(--l-primary); }
.trash__check { display: inline-flex; align-items: center; justify-content: center; }
.trash__check input { width: 15px; height: 15px; accent-color: var(--l-primary); cursor: pointer; }
.trash__name { display: flex; align-items: center; gap: 9px; min-width: 0; }
.trash__ic { display: inline-flex; align-items: center; justify-content: center; width: 28px; height: 28px; flex: none;
  border-radius: 8px; background: var(--l-surface-high); color: var(--l-primary); }
.trash__ic[data-kind='video'] { color: #7c3aed; }
.trash__ic[data-kind='image'] { color: #3b5bdb; }
.trash__ic[data-kind='doc'] { color: #16a34a; }
.trash__ic[data-kind='archive'] { color: #b45309; }
.trash__nm { min-width: 0; font-size: var(--fs-sm); font-weight: 500; color: var(--l-text); cursor: pointer;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trash__nm:hover { color: var(--l-primary); }
.trash__size, .trash__time, .trash__remain { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.trash__path { font-size: var(--fs-caption); color: var(--l-text-dim); font-family: var(--font-mono, ui-monospace, monospace);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trash__ops { display: flex; gap: 6px; justify-content: flex-end; }
@media (max-width: 1180px) {
  .trash__head, .trash__row { grid-template-columns: 30px minmax(0, 1.6fr) 74px 120px 70px 150px; }
  .trash__head > span:nth-child(4), .trash__row > .trash__path { display: none; }
}
@media (max-width: 760px) {
  .trash__head, .trash__row { grid-template-columns: 28px minmax(0, 1fr) 60px 140px; }
  .trash__head > span:nth-child(3), .trash__head > span:nth-child(4), .trash__head > span:nth-child(5),
  .trash__row > .trash__size, .trash__row > .trash__path, .trash__row > .trash__time { display: none; }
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
