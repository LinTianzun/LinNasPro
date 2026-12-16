<script setup lang="ts">
// 隐私保险箱:未初始化 → 设置密码;已锁 → 解锁;已解锁 → 浏览 / 上传 / 新建 / 预览 / 移动 / 复制 / 重命名 / 删除 / 导入导出 / 改密 / 上锁。
// 媒体预览复用站内播放器与看图组件(不再新开标签页)。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import Breadcrumb from '@/features/browse/Breadcrumb.vue'
import FolderPickModal from '@/features/browse/FolderPickModal.vue'
import SelectionBar from '@/features/browse/SelectionBar.vue'
import type { SelBarAction } from '@/features/browse/selBar'
import SeriesCover from '@/components/vault/SeriesCover.vue'
import VaultDetail from './VaultDetail.vue'
import VaultRootDetail from './VaultRootDetail.vue'
import VaultDupScan from './VaultDupScan.vue'
// 系列的权威数据在服务端;这里只保留「旧版本地数据迁移」用到的解析函数
import { parseSeries, planSeriesMigration, SERIES_KEY } from '@/lib/vaultSeries'
import {
  SERIES_COLORS,
  coverCandidates,
  filterSeriesEntries,
  type SeriesCoverInput,
} from '@/lib/vaultSeriesPick'
import { useVaultStore } from '@/stores/vault'
import { useAppStore } from '@/stores/app'
import { useSeriesBrowser } from './useSeriesBrowser'
import { useSeriesCover } from './useSeriesCover'
import { useSeriesEntries } from './useSeriesEntries'
import { useSeriesCrud } from './useSeriesCrud'
import { useVaultEntryMenu } from './useVaultEntryMenu'
import { useVaultSelection } from './useVaultSelection'
import { useAuthStore } from '@/stores/auth'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import {
  vaultLs,
  vaultSetup,
  vaultMkdir,
  vaultDelete,
  vaultDeletePaths,
  vaultUpload,
  vaultExportAsync,
  vaultMigrate,
  vaultRawUrl,
  vaultThumbUrl,
  vaultFlat,
  vaultZipUrl,
  vaultChangePassword,
    vaultMoveAsync,
        vaultSeriesList,
  vaultSeriesCreate,
  vaultSeriesDelete,
  vaultSeriesAdd,
  vaultSeriesRemove,
  vaultRoots,
  type VaultEntry,
  type VaultRootStat,
  type VaultMigratePlan,
  type VaultSeriesItem,
} from '@/api/modules/vault'
import { vaultImportAsync } from '@/api/modules/vault'
import { settingsInfo } from '@/api/modules/admin'
import * as filesApi from '@/api/modules/files'
import { fileIcon, fileKind, fmtSize, fmtTime } from '@/lib/format'
import { useHotkeys } from '@/lib/hotkeys'
import { vaultCrumbPath, vaultRelFromCrumb } from '@/lib/vaultPath'
import { VAULT_ADMIN_NOTICE, vaultAdminSurfaceAllowed } from '@/lib/vaultAdminGates'
import { shouldOpenOnClick } from './vaultClick'
import { flatFallbackMessage } from './vaultErrorState'
import {
  dirMapOf,
  findRootByKey,
  isRootSelected,
  moveRootCursor,
  rootCapacityText,
  rootKey,
  rootUsedPct,
} from './vaultRootSelect'

const vault = useVaultStore()
const auth = useAuthStore()
const player = usePlayerStore()
const viewer = useImageViewerStore()

// 保险箱的三个「全局配置类」入口(创建 / 改密 / 迁移旧容器)服务端已收紧为仅管理员:
// 普通 user / viewer 调用会拿到 403,这里在可见与可执行两层同时收口。
const isAdmin = computed(() => auth.isAdmin)
const canSetup = computed(() => vaultAdminSurfaceAllowed(auth.isAdmin, 'setup'))
const canChpw = computed(() => vaultAdminSurfaceAllowed(auth.isAdmin, 'chpw'))
const canMigrate = computed(() => vaultAdminSurfaceAllowed(auth.isAdmin, 'migrate'))

type ViewMode = 'list' | 'grid'
const LS_VIEW = 'linnas_vault_view'
function loadView(): ViewMode {
  try {
    return localStorage.getItem(LS_VIEW) === 'grid' ? 'grid' : 'list'
  } catch {
    return 'list'
  }
}

const path = ref('') // 相对保险箱根(""=根)
const entries = ref<VaultEntry[]>([])
/** 最近一次成功列目录的路径:失败时据此区分「换目录失败」(整块错误态)与「原地刷新失败」(保留列表 + 内联提示)。 */
const loadedPath = ref('')
// 保险箱最外层「存储库总览」：根层先列出参与保险箱的存储库卡片，
// 点卡片才进入该库的保险箱；主根卡进入后用 rootFocus='primary' 区分（逻辑路径仍是 ""）。
const roots = ref<VaultRootStat[]>([])
const rootsLoading = ref(false)
const rootFocus = ref<'all' | 'primary'>('all')
// 根卡选中态:单击选中某存储库并在右侧详情显示;rootCursor 供方向键在根卡间移动。
const selectedRoot = ref<VaultRootStat | null>(null)
const rootCursor = ref(-1)
// 库目录绝对路径映射(id/primary → dir),由 /api/settings 的 vaultRoots 补齐。
const rootDirMap = ref<Record<string, string>>({})
// 只有服务端确认有多根信息时才显示总览;老服务端 / 不含该接口的 mock 回落到传统根列表,
// 这样旧数据、旧客户端与既有 e2e 都不受影响。
const isRootOverview = computed(
  () =>
    scope.value === 'dir' &&
    path.value === '' &&
    rootFocus.value === 'all' &&
    roots.value.length > 0 &&
    !vaultQuery.value.trim(),
)
const loading = ref(false)
const error = ref('')
/** 平铺清单(全部 / 分类)的失败原因:服务端 flat 挂掉时会被 walkVault 兜底,兜底也空才算真失败。 */
const flatError = ref('')
/** 系列列表的失败原因:拿不到列表时不能拿空数组冒充「还没有系列」。 */
const seriesError = ref('')
const view = ref<ViewMode>(loadView())
const thumbFailed = ref(new Set<string>())

function setView(v: ViewMode) {
  view.value = v
  try {
    localStorage.setItem(LS_VIEW, v)
  } catch {
    /* 忽略存储失败 */
  }
}

const entriesSizeText = computed(() => fmtSize(entries.value.reduce((sum, e) => sum + (e.size || 0), 0)))

// ---------------- 系列视图（范围 / 按类型） ----------------
type VScope = 'dir' | 'all' | 'series' | `s:${string}` | `k:${string}`
const scope = ref<VScope>('dir') // 默认目录浏览:进来就是当前目录,与「我的文件」一致
/** 兼容旧服务端 / E2E mock:flat 接口报告空库时回落到本地 ls 递归。 */
const flat = ref<VaultEntry[]>([])
const serverFlat = ref<VaultEntry[]>([])
const flatLoading = ref(false)
const flatLoadingMore = ref(false)
const flatTotal = ref(0)
const flatOffset = ref(0)
const flatPageSize = 120
const flatCounts = ref<{ dirs: number; files: number; bytes: number; kinds: Record<string, number> } | null>(null)
const sel = ref('')

const KIND_TABS: { k: string; label: string; icon: string }[] = [
  { k: 'video', label: '视频', icon: 'video' },
  { k: 'image', label: '图片', icon: 'image' },
  { k: 'doc', label: '文档', icon: 'file' },
  { k: 'archive', label: '压缩包', icon: 'archive' },
  { k: 'other', label: '其他', icon: 'file' },
]

/** 深度 ≤5、最多 2000 项;仅作旧服务端兜底,新服务端走 /api/vault/flat。
 *  返回 failed(有目录读失败)以便区分「保险箱本来就是空的」与「根本没读到」。 */
async function walkVault(from = ''): Promise<{ list: VaultEntry[]; failed: number }> {
  const out: VaultEntry[] = []
  let failed = 0
  const queue: { path: string; depth: number }[] = [{ path: from, depth: 0 }]
  while (queue.length && out.length < 2000) {
    const batch = queue.splice(0, 4)
    const got = await Promise.all(
      batch.map(async (job) => {
        try {
          return { job, list: await vaultLs(vault.vt, job.path) }
        } catch {
          failed += 1
          return { job, list: [] as VaultEntry[] }
        }
      }),
    )
    for (const { job, list } of got) {
      for (const e of list) {
        out.push(e)
        if (e.isDir && job.depth + 1 <= 5) queue.push({ path: e.path, depth: job.depth + 1 })
        if (out.length >= 2000) break
      }
    }
  }
  return { list: out, failed }
}

/** reset=true 重拉首页与统计;false 为滚动到底追加下一页。 */
let flatSeq = 0
async function loadFlat(reset = true) {
  if (!vault.unlocked || !vault.vt) return
  if (flatLoading.value || (flatLoadingMore.value && !reset)) return
  // N2-W-3:load-more 在飞时 reset 会被上面的守卫放行,两路响应会串台。
  // 用请求代号只认最后一次请求,旧响应直接丢弃(含兜底 walkVault 的等待段)。
  const seq = ++flatSeq
  if (reset) {
    flatLoading.value = true
    flatOffset.value = 0
  } else {
    flatLoadingMore.value = true
  }
  try {
    const kind = String(scope.value).startsWith('k:') ? String(scope.value).slice(2) : ''
    const r = await vaultFlat(vault.vt, {
      q: vaultQuery.value.trim(),
      kind,
      offset: flatOffset.value,
      limit: flatPageSize,
      sort: 'name',
      order: 'asc',
    })
    if (seq !== flatSeq) return
    flatCounts.value = r.counts
    flatTotal.value = r.total
    serverFlat.value = reset ? [...r.items] : [...serverFlat.value, ...r.items]
    flatOffset.value = serverFlat.value.length
    if (r.counts.dirs + r.counts.files === 0) {
      const fb = await walkVault('')
      if (seq !== flatSeq) return
      flat.value = fb.list
      flatCounts.value = null
      flatTotal.value = flat.value.length
      flatOffset.value = flat.value.length
      // 一条都读不到才算失败(整块错误态);读了一部分只做提示(清单可能不完整)。
      flatError.value = flatFallbackMessage(fb.failed, fb.list.length)
    } else {
      flat.value = serverFlat.value
      flatError.value = ''
    }
  } catch (e) {
    if (seq !== flatSeq) return
    if (reset) {
      const fb = await walkVault('')
      if (seq !== flatSeq) return
      flat.value = fb.list
      flatCounts.value = null
      flatTotal.value = flat.value.length
      flatOffset.value = flat.value.length
      // 兜底读到了部分文件:走内联提示而不是整块错误态,列表照样能看。
      flatError.value = flatFallbackMessage(fb.failed, fb.list.length, errText(e, '未知错误'))
    } else {
      flatError.value = `加载更多失败：${errText(e, '未知错误')}`
    }
  } finally {
    if (seq === flatSeq) {
      flatLoading.value = false
      flatLoadingMore.value = false
    }
  }
}

/** 内容区触底加载:只有服务端 flat 模式且有下一页才拉。 */
function onFlatScroll(ev: Event) {
  if (scope.value === 'dir' || inSeries.value || !flatCounts.value) return
  const el = ev.currentTarget as HTMLElement
  if (el.scrollTop + el.clientHeight < el.scrollHeight - 160) return
  if (serverFlat.value.length < flatTotal.value) void loadFlat(false)
}

const kindCounts = computed<Record<string, number>>(() => {
  if (flatCounts.value) return flatCounts.value.kinds
  const m: Record<string, number> = {}
  for (const e of flat.value) {
    if (e.isDir) continue
    const k = fileKind(e.name)
    const key = ['video', 'image', 'doc', 'archive'].includes(k) ? k : 'other'
    m[key] = (m[key] || 0) + 1
  }
  return m
})

const dirCount = computed(() => flatCounts.value?.dirs ?? flat.value.filter((e) => e.isDir).length)

function relDir(pth: string): string {
  const i = pth.lastIndexOf('/')
  return i <= 0 ? '根目录' : pth.slice(0, i)
}

/** 保险箱内搜索(在当前范围里按文件名过滤) */
const vaultQuery = ref('')

const displayEntries = computed<VaultEntry[]>(() => {
  const q = vaultQuery.value.trim().toLowerCase()
  const byName = (a: VaultEntry, b: VaultEntry) =>
    a.isDir === b.isDir ? a.name.localeCompare(b.name) : a.isDir ? -1 : 1
  if (scope.value === 'dir') {
    // 主根视图只显示主根条目：服务端 ls("") 会把所有存储库的保险箱汇总在一起,
    // 按 lib 字段过滤后才是「默认保险箱」自己的内容。
    const base = rootFocus.value === 'primary' && path.value === '' ? entries.value.filter((e) => !e.lib) : entries.value
    if (!q) return base
    return base.filter((e) => e.name.toLowerCase().includes(q)).sort(byName)
  }
  if (scope.value === 'series') return []
  if (String(scope.value).startsWith('s:')) return seriesEntries.value
  const list = flat.value
  // 服务端 flat 已按 q/kind 过滤;只有回落模式才在前端再筛一遍。
  if (q && !flatCounts.value) return list.filter((e) => e.name.toLowerCase().includes(q)).sort(byName)
  let out: VaultEntry[]
  if (scope.value === 'all') out = list.slice()
  else {
    const k = String(scope.value).slice(2)
    if (flatCounts.value) out = list.slice()
    else {
      out = list.filter((e) => {
        if (e.isDir) return false
        const kk = fileKind(e.name)
        if (k === 'other') return !['video', 'image', 'doc', 'archive'].includes(kk)
        return kk === k
      })
    }
  }
  return out.sort(byName)
})

/**
 * 当前范围的失败原因:目录浏览=目录读取,系列=系列列表,平铺清单(全部/按类型)=清单读取。
 * 系列内下钻(s:*)的失败由 seriesDrillError / seriesFlatError 就地提示,不进这里。
 */
const scopeError = computed(() => {
  if (scope.value === 'dir') return error.value
  if (scope.value === 'series') return seriesError.value
  if (scope.value === 'all' || String(scope.value).startsWith('k:')) return flatError.value
  return ''
})

/** 当前范围是否已有内容:有内容时失败只给内联提示,不整块替换已经渲染出来的列表。 */
const scopeHasContent = computed(() => {
  // 根层总览显示的是存储库卡片(由 loadRoots 驱动),就算目录读取挂了也算「有内容」。
  if (scope.value === 'dir') return entries.value.length > 0 || isRootOverview.value
  if (scope.value === 'series') return series.value.length > 0
  return displayEntries.value.length > 0
})

/** 错误块标题:按范围说清楚是哪一块没读出来。 */
const scopeErrorTitle = computed(() => {
  if (scope.value === 'series') return '系列列表没加载出来'
  if (scope.value === 'all' || String(scope.value).startsWith('k:')) return '保险箱清单没加载出来'
  return '保险箱内容没加载出来'
})

/** 错误态的「重试」:按当前范围重新拉对应数据源。 */
function retryScope() {
  if (scope.value === 'series') void loadSeries()
  else if (scope.value === 'dir') void load()
  else void loadFlat(true)
}


const selection = useVaultSelection(() => displayEntries.value)
const selectionCount = computed(() => selection.selected.value.length)

let flatSearchTimer: number | undefined
watch(vaultQuery, () => {
  if (!vault.unlocked || scope.value === 'dir' || inSeries.value) return
  if (flatSearchTimer !== undefined) window.clearTimeout(flatSearchTimer)
  flatSearchTimer = window.setTimeout(() => void loadFlat(true), 220)
})

function setScope(v: VScope) {
  scope.value = v
  sel.value = ''
  selection.clear()
  clearSeriesSel()
  if (v === 'all' || String(v).startsWith('k:')) void loadFlat(true)
  else if (v !== 'dir' && !flat.value.length) void loadFlat(true)
}

/** 触摸屏判定:PointerEvent.pointerType 取不到时退回 (pointer: coarse) 媒体查询。 */
function isCoarsePointer(): boolean {
  return typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia('(pointer: coarse)').matches
    : false
}

/**
 * 行点击:Ctrl/⌘/Shift 走多选,普通单击只定位(右侧详情 + 行高亮)。
 * 单击不再自动把该行塞进多选集 —— 否则「点一下」就会弹出批量条,用户明确反馈这是缺陷。
 * 触摸屏无双击手势,单击直接打开(鼠标/触控板仍是单击选中、双击打开)。
 */
function pickRow(e: VaultEntry, ev?: MouseEvent) {
  if (ev?.ctrlKey || ev?.metaKey || ev?.shiftKey) selection.pick(e, ev)
  sel.value = e.path
  if (!ev) return
  const pointerType = (ev as PointerEvent).pointerType
  if (shouldOpenOnClick(pointerType, isCoarsePointer())) enter(e)
}
/** 勾选框点击与「我的文件」一致:直接切换该项,不需要按住 Ctrl。 */
function togglePick(e: VaultEntry) {
  selection.toggle(e)
  sel.value = e.path
}
function clearVaultSelection() {
  selection.clear()
  sel.value = ''
}

const vaultSelActions = computed<SelBarAction[]>(() => [
  { key: 'move', label: '移动', icon: 'folder' },
  { key: 'copy', label: '复制', icon: 'copy', testid: 'vault-selbar-copy' },
  { key: 'export', label: '导出', icon: 'download', testid: 'vault-selbar-export' },
  { key: 'zip', label: '打包', icon: 'archive' },
  { key: 'series', label: '加入系列', icon: 'film' },
  { key: 'delete', label: '删除', icon: 'trash', variant: 'danger' },
])
function onVaultSelAction(key: string) {
  if (key === 'move') batchMove()
  else if (key === 'copy') batchCopy()
  else if (key === 'export') batchExport()
  else if (key === 'zip') batchZip()
  else if (key === 'series') batchSeries()
  else if (key === 'delete') void batchDelete()
}

const batchItems = () => selection.entries()
const batchPaths = () => batchItems().map((e) => e.path)

function batchMove() {
  const paths = batchPaths()
  if (paths.length) void openPickerPaths('move', paths)
}
function batchCopy() {
  const paths = batchPaths()
  if (paths.length) void openPickerPaths('copy', paths)
}
function batchZip() {
  const paths = batchPaths()
  if (paths.length) location.href = vaultZipUrl(vault.vt, paths, `保险箱-${paths.length}项.zip`)
}
function batchExport() {
  const items = batchItems()
  if (!items.length) return
  exportBatch.value = items
  pickOpen.value = true
}
function batchSeries() {
  const items = batchItems()
  if (items.length) openAddSeries(items)
}
async function batchDelete() {
  const items = batchItems()
  if (!items.length) return
  const ok = await askConfirm({
    title: `删除选中的 ${items.length} 项`,
    text: '保险箱删除不进回收站,无法恢复。请确认这些副本不再需要。',
    confirmText: '删除',
    danger: true,
  })
  if (!ok) return
  try {
    const r = await vaultDeletePaths(vault.vt, batchPaths())
    toast(r.count < items.length ? `已删除 ${r.count} 项,${items.length - r.count} 项失败` : `已删除 ${items.length} 项`, r.count < items.length ? 'err' : 'ok')
    selection.clear()
    sel.value = ''
    await load()
    await loadFlat(true)
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

/** 导入进度百分比:总量未知时走不确定量动画,完成后满格。 */
const importPct = computed(() => {
  const t = vault.importTask
  if (!t) return 0
  if (t.total > 0) return Math.min(100, Math.round((t.done / t.total) * 100))
  return t.state === 'done' ? 100 : 8
})

/** 详情面板当前条目:随范围/目录变化自动失效为 null */
const selEntry = computed(() => displayEntries.value.find((e) => e.path === sel.value) ?? null)
const selThumb = computed(() => {
  const e = selEntry.value
  return e && thumbable(e) ? vaultThumbUrl(vault.vt, e.path) : ''
})

/** 常驻面板:未选中时展示当前范围的摘要 */
const detailSummary = computed(() => {
  const rows = displayEntries.value
  const dirs = rows.filter((e) => e.isDir).length
  const files = rows.length - dirs
  const bytes = rows.reduce((a, e) => a + (e.isDir ? 0 : e.size), 0)
  const where =
    scope.value === 'dir'
      ? path.value
        ? `/${path.value}`
        : '/'
      : scope.value === 'all'
        ? '全部文件'
        : scope.value === 'series'
          ? '我的系列'
          : String(scope.value).startsWith('s:')
            ? series.value.find((it) => it.id === String(scope.value).slice(2))?.name ?? '系列'
            : `${KIND_TABS.find((t) => t.k === String(scope.value).slice(2))?.label ?? '按类型'}`
  return { label: where, where, dirs, files, bytes }
})

/** 内容区底部统计行:与「我的文件」browse__stats 同一口径,常驻在列表下方。 */
const contentStats = computed(() => {
  const s = detailSummary.value
  if (s.dirs && s.files) return `文件夹 ${s.dirs} · 文件 ${s.files} · ${fmtSize(s.bytes)}`
  if (s.files) return `${s.files} 项 · ${fmtSize(s.bytes)}`
  return s.where || '保险箱'
})

/** 会话倒计时:与 store.expiresAt 同源,页面可见时每秒刷新,过期立即失效。 */
const nowSec = ref(Math.floor(Date.now() / 1000))
let sessionTimer: number | undefined
const sessionLeftText = computed(() => {
  const s = Math.max(0, (vault.expiresAt || 0) - nowSec.value)
  const h = Math.floor(s / 3600)
  const m = Math.floor((s % 3600) / 60)
  const sec = s % 60
  return h > 0
    ? `${h}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}`
    : `${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}`
})
const sessionSoon = computed(
  () => vault.unlocked && vault.expiresAt > 0 && vault.expiresAt - nowSec.value <= 300,
)
// 保险箱「B 档」:除服务端 20 分钟滑动票据外,前端再加一道 15 分钟无操作自动上锁。
// 只看真实交互(指针/键盘/触摸),不把后台请求当活跃,避免挂着的页面永远不解锁。
const IDLE_LOCK_MS = 15 * 60 * 1000
let lastActivity = Date.now()
function markActivity() {
  if (vault.unlocked) lastActivity = Date.now()
}
function tickSession() {
  if (document.hidden) return
  nowSec.value = Math.floor(Date.now() / 1000)
  if (!vault.unlocked) return
  if (Date.now() - lastActivity > IDLE_LOCK_MS) {
    void vault.lock()
    toast('保险箱闲置 15 分钟,已自动上锁', 'info')
    lastActivity = Date.now()
    return
  }
  vault.checkExpiry()
}
onMounted(() => {
  sessionTimer = window.setInterval(tickSession, 1000)
  window.addEventListener('pointerdown', markActivity, { passive: true })
  window.addEventListener('keydown', markActivity)
  window.addEventListener('touchstart', markActivity, { passive: true })
})
onBeforeUnmount(() => {
  if (sessionTimer !== undefined) window.clearInterval(sessionTimer)
  if (flatSearchTimer !== undefined) window.clearTimeout(flatSearchTimer)
  window.removeEventListener('pointerdown', markActivity)
  window.removeEventListener('keydown', markActivity)
  window.removeEventListener('touchstart', markActivity)
})

/** 解锁后后台检查一次旧文件,只有确有旧数据才在页头显示「加密旧文件」。 */
async function checkLegacy() {
  // 迁移旧容器是管理员专属接口,普通账号不扫描(服务端会直接 403)。
  if (!vaultAdminSurfaceAllowed(auth.isAdmin, 'migrate')) {
    vault.legacyFiles = 0
    return
  }
  if (!vault.vt) {
    vault.legacyFiles = 0
    return
  }
  try {
    const r = (await vaultMigrate(vault.vt, false)) as VaultMigratePlan
    vault.legacyFiles = r.files || 0
  } catch {
    vault.legacyFiles = 0
  }
}

/** 面板额外动作:普通视图「加入系列」,系列视图「从系列移除」 */
const detailExtra = computed(() => {
  if (String(scope.value).startsWith('s:')) return [{ key: 'unseries', label: '从系列移除', icon: 'x' }]
  return [{ key: 'series', label: '加入系列', icon: 'film' }]
})

// ---------------- 我的系列(服务端保存,按账号同步;旧的本地数据自动迁移一次) ----------------
const series = ref<VaultSeriesItem[]>([])
const seriesOpen = ref(false)
const seriesMode = ref<'create' | 'add' | 'rename'>('create')
const seriesName = ref('')
const seriesEditId = ref('')
const seriesTarget = ref<VaultEntry | VaultEntry[] | null>(null)
const seriesId = ref('')
const seriesBusy = ref(false)

// 「加到系列」文件浏览器与封面管理已分别抽到 useSeriesBrowser / useSeriesCover;
// refs 与函数解构到顶层,模板照常绑定。errText 留在父组件(系列内操作也要用)。
const {
  addBrowseOpen, addBrowseDir, addBrowseRows, addBrowseLoading, addBrowsePicked,
  openSeriesBrowser, addBrowseEnter, addBrowseUp, addBrowseToggle, addBrowseKey, submitAddBrowse,
} = useSeriesBrowser({ vault, seriesId, replaceSeries, errText })

const currentSeries = computed(() => series.value.find((s) => s.id === seriesId.value))
const inSeries = computed(() => String(scope.value).startsWith('s:'))
const seriesFilter = ref('')

// ---------------- 系列列表的多选 ----------------
// 独立于文件多选集 selection(那个存的是 VaultEntry 的 path,这里存系列 id),
// 两者在 UI 上互斥:系列 scope 下列表里没有文件条目,文件 scope 下没有系列卡片。
const seriesSel = ref<Set<string>>(new Set())

function toggleSeriesPick(id: string) {
  const next = new Set(seriesSel.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  seriesSel.value = next
}

function clearSeriesSel() {
  seriesSel.value = new Set()
}

/** 系列卡片上的勾选框点击:只切换选择,不进入系列(卡片本体的 click 仍负责进入)。 */
const seriesSelActions = computed<SelBarAction[]>(() => [
  { key: 'delete', label: '删除系列', icon: 'trash', variant: 'danger', testid: 'series-selbar-delete' },
])

/**
 * 批量删除系列:一次确认,再逐个调接口(逐个确认会弹 N 次对话框)。
 * 失败的系列保留在列表里,最后统一汇报。
 */
async function deletePickedSeries() {
  if (!vault.vt) return
  const items = [...seriesSel.value]
    .map((id) => series.value.find((it) => it.id === id))
    .filter((it): it is VaultSeriesItem => !!it)
  if (!items.length) {
    clearSeriesSel()
    return
  }
  const ok = await askConfirm({
    title: items.length === 1 ? `删除系列「${items[0].name}」?` : `删除选中的 ${items.length} 个系列?`,
    text: '只删除系列本身,保险箱里的文件不会受影响。',
    confirmText: '删除',
    danger: true,
  })
  if (!ok) return
  let done = 0
  let failed = 0
  for (const it of items) {
    try {
      await vaultSeriesDelete(vault.vt, it.id)
      series.value = series.value.filter((x) => x.id !== it.id)
      if (seriesId.value === it.id) backToSeries()
      done += 1
    } catch {
      failed += 1
    }
  }
  clearSeriesSel()
  if (failed) toast(`已删除 ${done} 个系列,${failed} 个失败`, 'err')
  else toast(done === 1 ? '已删除系列' : `已删除 ${done} 个系列`, 'ok')
}

function onSeriesSelAction(key: string) {
  if (key === 'delete') void deletePickedSeries()
}

/** 换范围就丢掉系列选择,避免「看不见的选中项」跟着下一次删除走。 */
watch(scope, () => clearSeriesSel())
/** 系列内分类(与「我的合集」一致:全部 / 文件夹 / 视频 / 图片 / 音乐)。 */
const seriesKind = ref<'all' | 'dir' | 'video' | 'image' | 'audio'>('all')
const SERIES_KINDS = [
  { key: 'all', label: '全部', icon: 'grid' },
  { key: 'dir', label: '文件夹', icon: 'folder' },
  { key: 'video', label: '视频', icon: 'video' },
  { key: 'image', label: '图片', icon: 'image' },
  { key: 'audio', label: '音乐', icon: 'music' },
] as const
/** 扁平清单的 path → 条目(用于封面候选与缩略图判定) */
const knownByPath = computed(() => new Map(flat.value.map((e) => [e.path, e.name] as const)))
const {
  coverSource, coverBrowseDir, coverBrowseRows, coverBrowseLoading,
  coverPickOpen, coverPickLoading, coverPickList, coverPickMark, coverUrl, coverFileInput,
  openCoverFromVault, coverBrowseEnter, coverBrowseUp, pickVaultCover, onCoverFileChosen, setSeriesCover,
  pickSeriesCover, applyCoverUrl, openCoverPick, resetSeriesCover,
} = useSeriesCover({
  vault, currentSeriesFor, replaceSeries, knownByPath, load, loadFlat,
  path, scope, flatLoaded: () => flat.value.length > 0,
})

/** 每行的缩略图地址:失败过的返回空串(交给图标) */
function entryThumb(e: VaultEntry): string {
  return thumbable(e) ? vaultThumbUrl(vault.vt, e.path) : ''
}

/** 系列封面输入:自动封面 = 系列内按排列顺序的第一张媒体 */
function seriesCoverInput(it: VaultSeriesItem): SeriesCoverInput {
  const known = knownByPath.value
  const first = coverCandidates(it.paths, known, 1)[0]
  const autoThumb = first && known.has(first.path) && !thumbFailed.value.has(first.path) ? vaultThumbUrl(vault.vt, first.path) : ''
  return {
    name: it.name,
    cover: it.cover,
    color: it.color,
    autoThumb,
    thumbOf: (rel: string) => vaultThumbUrl(vault.vt, rel),
  }
}

/** 按 id 找系列(封面弹窗用;系列可能被删) */
function currentSeriesFor(id: string): VaultSeriesItem | undefined {
  return series.value.find((it) => it.id === id)
}

/** 系列内的原始条目:按 series.paths 的排列顺序(拖拽/上移下移的结果),不存在的条目跳过。 */
const seriesRawEntries = computed<VaultEntry[]>(() => {
  const kind = String(scope.value)
  if (!kind.startsWith('s:')) return []
  const cur = series.value.find((it) => it.id === kind.slice(2))
  if (!cur) return []
  // 不依赖「扁平清单是否已加载」:清单没到之前先用路径合成条目,到了再换成真实条目(缩略图/大小)。
  const drill = seriesDrill.value
  // 系列内下钻:显示这个文件夹的直接子项(子文件夹以 isDir 出现,可以继续点开)。
  if (drill) {
    // 加载中 / 失败时不要拿上一次的 [] 或 flat 推导的旧内容冒充当前目录,
    // 交给模板显示 spinner / 错误 + 重试。
    if (seriesDrillLoading.value || seriesDrillError.value) return []
    // 真实目录清单优先:walkVault 有 2000 项/深度上限,大库里系列内的文件夹会显示成空。
    if (seriesDrillEntries.value.length) {
      return seriesDrillEntries.value
        .slice()
        .sort((a, b) => (a.isDir === b.isDir ? a.name.localeCompare(b.name, 'zh') : a.isDir ? -1 : 1))
    }
    const prefix = drill.path.endsWith('/') ? drill.path : drill.path + '/'
    const out: VaultEntry[] = []
    const seen = new Set<string>()
    const byRel = new Map<string, VaultEntry>()
    for (const f of flat.value) {
      if (!f.path.startsWith(prefix)) continue
      const rest = f.path.slice(prefix.length)
      if (!rest) continue
      const slash = rest.indexOf('/')
      if (slash < 0) {
        if (!seen.has(f.path)) {
          seen.add(f.path)
          out.push(f)
        }
        continue
      }
      const dirPath = prefix + rest.slice(0, slash) + '/'
      if (byRel.has(dirPath)) continue
      const child: VaultEntry = byRel.get(dirPath) ?? { name: rest.slice(0, slash), path: dirPath, size: 0, modTime: 0, isDir: true }
      byRel.set(dirPath, child)
      out.push(child)
    }
    return out.sort((a, b) => (a.isDir === b.isDir ? a.name.localeCompare(b.name, 'zh') : a.isDir ? -1 : 1))
  }
  const byPath = new Map(flat.value.map((e) => [e.path, e] as const))
  const out: VaultEntry[] = []
  const seen = new Set<string>()
  for (const p of cur.paths) {
    if (p.endsWith('/')) {
      // 加入时记录的是文件夹:系列里显示成文件夹本身,点开在系列内下钻看其中的文件。
      // (以前展开成一层文件,导致「文件夹打不开」,也无法单独把这个文件夹移出系列。)
      if (seen.has(p)) continue
      seen.add(p)
      out.push(byPath.get(p) ?? { name: p.slice(0, -1).split('/').pop() || p, path: p, size: 0, modTime: 0, isDir: true })
      continue
    }
    if (seen.has(p)) continue
    seen.add(p)
    out.push(byPath.get(p) ?? synthEntry(p))
  }
  return out
})

/** 清单里还没有的路径:按路径拼一个只读条目(名字取最后一段),等清单加载后自然换成真实条目。 */
function synthEntry(p: string): VaultEntry {
  const name = p.slice(p.lastIndexOf('/') + 1) || p
  return { name, path: p, size: 0, modTime: 0, isDir: false }
}

/** 系列内搜索:只看名字与所在目录,保持排列顺序。 */
const seriesEntries = computed(() => {
  const q = seriesFilter.value.trim().toLocaleLowerCase()
  let out = q ? filterSeriesEntries(seriesRawEntries.value, seriesFilter.value) : seriesRawEntries.value
  const k = seriesKind.value
  if (k !== 'all') {
    out = out.filter((e) => (k === 'dir' ? e.isDir : !e.isDir && fileKind(e.name) === k))
  }
  return out
})

/** 分类 chip 上的计数:跟随系列内搜索,但不被当前分类二次过滤。 */
const seriesKindCounts = computed<Record<string, number>>(() => {
  const q = seriesFilter.value.trim().toLocaleLowerCase()
  const rows = q ? filterSeriesEntries(seriesRawEntries.value, seriesFilter.value) : seriesRawEntries.value
  const counts: Record<string, number> = { all: rows.length, dir: 0, video: 0, image: 0, audio: 0 }
  for (const e of rows) {
    if (e.isDir) counts.dir += 1
    else {
      const k = fileKind(e.name)
      if (k in counts) counts[k] += 1
    }
  }
  return counts
})

// ---------------- 系列内所有文件(平铺区) ----------------
// 与「合集内所有文件」对齐:把系列记录的目录递归 ls 展平成文件列表。
// 并发与总量都设上限,避免大库里一次发几百个 /api/vault/ls。
const seriesFlat = ref<VaultEntry[]>([])
const seriesFlatLoading = ref(false)
const seriesFlatError = ref('')
let seriesFlatSeq = 0
const SERIES_FLAT_MAX = 2000
const SERIES_FLAT_MAX_DEPTH = 5
const SERIES_FLAT_CONCURRENCY = 4

/** 递归展平一个目录;seen 去重,failed 只记录「有目录读失败」,不把部分结果丢掉。 */
async function lsSeriesDir(
  vt: string,
  dir: string,
  depth: number,
  out: VaultEntry[],
  seen: Set<string>,
  failed: { value: boolean },
): Promise<void> {
  if (depth > SERIES_FLAT_MAX_DEPTH || out.length >= SERIES_FLAT_MAX) return
  let rows: VaultEntry[]
  try {
    rows = await vaultLs(vt, dir)
  } catch {
    failed.value = true
    return
  }
  const children: string[] = []
  for (const e of rows) {
    if (out.length >= SERIES_FLAT_MAX) break
    if (e.isDir) {
      children.push(e.path)
      continue
    }
    const key = e.path.replace(/^\/+/, '')
    if (seen.has(key)) continue
    seen.add(key)
    out.push(e)
  }
  for (let i = 0; i < children.length; i += SERIES_FLAT_CONCURRENCY) {
    await Promise.all(
      children.slice(i, i + SERIES_FLAT_CONCURRENCY)
        .map((p) => lsSeriesDir(vt, p, depth + 1, out, seen, failed)),
    )
  }
}

/** 加载系列内所有文件;序号防竞态(来回切系列只认最后一次)。 */
async function loadSeriesFlat(): Promise<void> {
  const seq = ++seriesFlatSeq
  const id = String(scope.value).startsWith('s:') ? String(scope.value).slice(2) : ''
  const cur = series.value.find((s) => s.id === id)
  const vt = vault.vt
  if (!cur || !vt) {
    seriesFlat.value = []
    seriesFlatError.value = ''
    seriesFlatLoading.value = false
    return
  }
  seriesFlatLoading.value = true
  seriesFlatError.value = ''
  const out: VaultEntry[] = []
  const seen = new Set<string>()
  const failed = { value: false }
  try {
    const dirs = cur.paths.filter((p) => p.endsWith('/'))
    for (let i = 0; i < dirs.length; i += SERIES_FLAT_CONCURRENCY) {
      await Promise.all(
        dirs.slice(i, i + SERIES_FLAT_CONCURRENCY)
          .map((p) => lsSeriesDir(vt, p, 0, out, seen, failed)),
      )
    }
    if (seq !== seriesFlatSeq) return
    // 直接加入的文件(非目录记录)也纳入平铺区。
    for (const p of cur.paths.filter((x) => !x.endsWith('/'))) {
      const key = p.replace(/^\/+/, '')
      if (seen.has(key)) continue
      seen.add(key)
      out.push(
        flat.value.find((x) => x.path.replace(/^\/+/, '') === key)
          ?? { name: key.slice(key.lastIndexOf('/') + 1), path: key, size: 0, modTime: 0, isDir: false },
      )
    }
    seriesFlat.value = out
    if (!out.length && failed.value) seriesFlatError.value = '读取系列文件失败'
  } finally {
    if (seq === seriesFlatSeq) seriesFlatLoading.value = false
  }
}

/** 平铺区与合集一致:分类胶囊「文件夹」时隐藏(那个分类只展示目录卡片);搜索同样生效。 */
const shownSeriesFlat = computed<VaultEntry[]>(() => {
  if (seriesKind.value === 'dir') return []
  const q = seriesFilter.value.trim().toLocaleLowerCase()
  return seriesFlat.value.filter((e) => {
    if (q && !e.name.toLocaleLowerCase().includes(q) && !e.path.toLocaleLowerCase().includes(q)) return false
    if (seriesKind.value === 'all') return true
    return fileKind(e.name) === seriesKind.value
  })
})

/** 拖拽重排只在系列内、且没有搜索过滤时开放(过滤后的下标和真实顺序对不上)。 */
const reorderable = computed(() => inSeries.value && !seriesFilter.value.trim() && seriesKind.value === 'all')

function seriesIndexOf(pth: string): number {
  return seriesEntries.value.findIndex((e) => e.path === pth)
}
watch(
  () => scope.value,
  () => {
    seriesFilter.value = ''
    seriesKind.value = 'all'
    // 进系列(根视图或下钻中)都要拉平铺区;离开系列就清掉,避免残留闪现。
    if (inSeries.value) void loadSeriesFlat()
    else {
      seriesFlatSeq++
      seriesFlat.value = []
      seriesFlatError.value = ''
      seriesFlatLoading.value = false
    }
  },
)
/** 「添加保险箱里的文件」浏览器:当前目录 + 条目 + 勾选(目录带结尾 /) */
/** 封面来源:系列内 / 保险箱里选 */
/** 封面外链输入(设置封面弹窗) */
const seriesTitle = computed(() =>
  seriesMode.value === 'rename' ? '重命名系列' : seriesMode.value === 'add' ? '加入系列' : '新建系列',
)

async function loadSeries() {
  if (!vault.vt) {
    series.value = []
    seriesError.value = ''
    return
  }
  try {
    const r = await vaultSeriesList(vault.vt)
    series.value = r.items ?? []
    seriesError.value = ''
    await migrateLocalSeries()
  } catch (e) {
    series.value = []
    seriesError.value = `读取系列失败：${errText(e, '未知错误')}`
  }
}

/**
 * 老版本把系列存在 localStorage。这里做一次性迁移:
 * 按名称与服务端已有系列合并(同名只补缺失路径),全部步骤成功后才清本地副本。
 * 任何一步失败都保留 localStorage,下次解锁再重试 —— 避免旧数据静默丢失。
 */
async function migrateLocalSeries() {
  if (!vault.vt) return
  let local: ReturnType<typeof parseSeries> = []
  try {
    local = parseSeries(localStorage.getItem(SERIES_KEY))
  } catch {
    return
  }
  if (!local.length) return

  let remote: VaultSeriesItem[] = []
  try {
    remote = (await vaultSeriesList(vault.vt)).items ?? []
  } catch {
    return // 拉取失败时也不动本地数据
  }

  const steps = planSeriesMigration(local, remote)
  let failed = 0
  for (const step of steps) {
    if (step.kind === 'skip') continue
    try {
      if (step.kind === 'create') {
        const created = await vaultSeriesCreate(vault.vt, step.name)
        if (step.paths.length) await vaultSeriesAdd(vault.vt, created.id, step.paths)
      } else if (step.id) {
        await vaultSeriesAdd(vault.vt, step.id, step.paths)
      }
    } catch {
      failed++
    }
  }

  // 只有全部迁移成功才刷新列表并清本地副本。
  if (failed) return
  try {
    series.value = ((await vaultSeriesList(vault.vt)).items) ?? []
  } catch {
    return
  }
  try {
    localStorage.removeItem(SERIES_KEY)
  } catch {
    /* 忽略存储失败 */
  }
}

/** 系列里记录的路径:文件夹带结尾 /,表示「展开其中的文件」;文件就是它自己。 */
function seriesRecordPath(e: VaultEntry): string {
  if (!e.isDir) return e.path
  return e.path.endsWith('/') ? e.path : e.path + '/'
}




function errText(e: unknown, fallback: string): string {
  return e instanceof Error ? e.message : fallback
}

/** 进入保险箱目录前的来源,返回键据此回到原处。 */
const dirReturn = ref<{ scope: string; path: string } | null>(null)

function backFromDir() {
  if (rootFocus.value === 'primary' && path.value === '') {
    backToRoots()
    return
  }
  const back = dirReturn.value
  dirReturn.value = null
  scope.value = 'dir'
  path.value = back ? back.path : ''
  sel.value = ''
  cursor.value = -1
  if (!path.value) void load()
}



async function removeSeries(it: VaultSeriesItem) {
  if (!vault.vt) return
  const ok = await askConfirm({
    title: `删除系列「${it.name}」?`,
    text: '只删除这个系列,保险箱里的文件不会受影响。',
    confirmText: '删除',
    danger: true,
  })
  if (!ok) return
  try {
    await vaultSeriesDelete(vault.vt, it.id)
    series.value = series.value.filter((x) => x.id !== it.id)
    // 单个删除也要把它从批量选择里摘掉,否则计数还挂着一条已经不存在的系列。
    if (seriesSel.value.has(it.id)) {
      const next = new Set(seriesSel.value)
      next.delete(it.id)
      seriesSel.value = next
    }
    if (seriesId.value === it.id) backToSeries()
    toast('已删除系列', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

/** 面板动作直接复用行菜单:设好 menuFor 再走一次 menuSelect。 */
function onDetailAction(key: string) {
  const e = selEntry.value
  if (!e) return
  if (key === 'series') {
    openAddSeries(e)
    return
  }
  if (key === 'unseries') {
    void removeSelectedFromSeries([e])
    return
  }
  menuFor.value = e
  menuSelect(key)
}

// 解锁状态只在这里响应一次:解锁后同时载入目录与扁平清单,锁定/失效时清空全部状态。
watch(
  () => vault.unlocked,
  (on) => {
    if (on) {
      void load()
      // 系列是服务端元数据,解锁后必须拉一次,否则「我的系列」永远是空的(切换网格/列表看着像没反应)
      void loadSeries()
      // 全量清单后台扫(不阻塞解锁),侧边「按类型」数字统计解锁后即可见;
      // 切到「全部文件 / 系列 / 按类型」时若还没扫完会直接 await 同一份结果。
      void loadFlat()
      // 后台只统计一次旧文件数量,页头据此决定是否显示「加密旧文件」。
      void checkLegacy()
    } else {
      vault.legacyFiles = 0
      entries.value = []
      flat.value = []
      serverFlat.value = []
      flatCounts.value = null
      sel.value = ''
      selection.clear()
      path.value = ''
      seriesId.value = ''
      if (String(scope.value).startsWith('s:')) scope.value = 'series'
    }
  },
  { immediate: true },
)

const THUMB_FAIL_CAP = 300
/** 失败缩略图做 LRU 上限,避免长期浏览后 Set 无界增长。 */
function markThumbFailed(path: string) {
  const s = thumbFailed.value
  if (s.has(path)) return
  if (s.size >= THUMB_FAIL_CAP) {
    const oldest = s.values().next().value
    if (oldest) s.delete(oldest)
  }
  s.add(path)
}

const thumbable = (e: VaultEntry) => !e.isDir && ['video', 'image'].includes(fileKind(e.name)) && !thumbFailed.value.has(e.path)

/** 行首类型色块:与「我的文件」KIND_META 同一组语义,不新增主题色。 */
function kindKey(e: VaultEntry): string {
  if (e.isDir) return 'dir'
  const k = fileKind(e.name)
  return ['video', 'image', 'doc', 'archive'].includes(k) ? k : 'other'
}

// 初始化 / 解锁 / 改密表单
const pw = ref('')
const pw2 = ref('')
const busy = ref(false)
const pwErr = ref('')
const showPw = ref(false)
const chpwOpen = ref(false)
const oldPw = ref('')
const newPw = ref('')

// 操作
const mkdirOpen = ref(false)
const mkdirName = ref('')
const delConfirm = ref<VaultEntry | null>(null)
const pickOpen = ref(false)
const exportItem = ref<VaultEntry | null>(null)
const exportBatch = ref<VaultEntry[] | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const migrateOpen = ref(false)
const migratePlan = ref<VaultMigratePlan | null>(null)
const migrating = ref(false)

onMounted(async () => {
  loadSeries()
  await vault.refreshStatus()
  if (vault.unlocked) {
    await load()
    vault.attachImportTask()
  }
})

// 注意:一级文件夹的相对路径是 "a"(无前导斜杠),必须拼成 /v/a;
// 之前写成 `/v${path}`,会得到 /va,面包屑因此识别不到保险箱里的文件夹。
const crumbPath = computed(() => vaultCrumbPath(path.value))
// 多根:根层条目路径带 "lib:<库ID>" 前缀,面包屑显示成存储库名字。
const app = useAppStore()
const crumbLabels = computed<Record<string, string>>(() => {
  const out: Record<string, string> = {}
  for (const l of app.enabledLibs) out[`lib:${l.id}`] = l.name
  // 根层接口返回的存储库名优先(可能与文件库显示名不同),保证「保险箱 › 库名」准确。
  for (const r of roots.value) if (r.id) out[`lib:${r.id}`] = r.name
  return out
})

/** 系列视图的面包屑虚拟层级:保险箱 › 系列 › 系列名,都可点回。 */
const seriesTrail = computed<{ label: string; vpath: string }[]>(() => {
  if (scope.value === 'series') return [{ label: '系列', vpath: '/v/__series' }]
  if (inSeries.value) {
    const name = currentSeries.value?.name ?? '系列'
    return [
      { label: '系列', vpath: '/v/__series' },
      { label: name, vpath: `/v/__series/${seriesId.value}` },
    ]
  }
  return []
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    entries.value = await vaultLs(vault.vt, path.value)
    loadedPath.value = path.value
    if (path.value === '') void loadRoots()
  } catch (e) {
    const msg = e instanceof Error ? e.message : '读取失败'
    if ((e as { status?: number }).status === 401) {
      vault.invalidate()
      toast('保险箱会话已过期,请重新解锁', 'err')
    } else {
      error.value = msg
    }
    // 原地刷新失败:保留已渲染的列表(内联提示);换目录失败:清掉旧目录的内容(整块错误态)。
    if (loadedPath.value !== path.value) entries.value = []
  } finally {
    loading.value = false
  }
}

async function loadRoots() {
  if (!vault.vt) return
  rootsLoading.value = true
  try {
    const r = await vaultRoots(vault.vt)
    roots.value = r.roots ?? []
    // /api/vault/roots 只给用量,不含物理路径;库目录绝对路径从 /api/settings 的 vaultRoots 补齐。
    // 旧服务端 / 接口不可用时就留空,不影响总览与进入。
    try {
      const s = await settingsInfo()
      rootDirMap.value = dirMapOf(s.vaultRoots)
    } catch {
      rootDirMap.value = {}
    }
    // 刷新后按 key 把选中对象换成最新一条(用量/可用状态跟着更新)。
    if (selectedRoot.value) {
      selectedRoot.value = findRootByKey(roots.value, rootKey(selectedRoot.value))
      if (!selectedRoot.value) rootCursor.value = -1
    }
  } catch {
    roots.value = []
  } finally {
    rootsLoading.value = false
  }
}

/** 该存储库保险箱目录的绝对路径(拿不到时为空串)。 */
function rootDir(r: VaultRootStat): string {
  return rootDirMap.value[rootKey(r)] ?? ''
}

/** 选中一张根卡(单击 / 空格 / 方向键都走这里),右侧详情随之切换。 */
function selectRoot(r: VaultRootStat) {
  selectedRoot.value = r
  rootCursor.value = roots.value.findIndex((x) => rootKey(x) === rootKey(r))
}

/**
 * 根卡点击:单击 = 选中并显示右侧详情;触摸屏无双击手势,单击直接进入(与内部条目同口径)。
 */
function pickRoot(r: VaultRootStat, ev?: MouseEvent) {
  selectRoot(r)
  if (!ev) return
  const pointerType = (ev as PointerEvent).pointerType
  if (shouldOpenOnClick(pointerType, isCoarsePointer())) enterRoot(r)
}

/** 键盘方向键移动根卡光标 = 选中,方向键不会再落到内部文件列表上。 */
function moveRootSelection(delta: number) {
  const list = roots.value
  if (!list.length) return
  rootCursor.value = moveRootCursor(rootCursor.value, delta, list.length)
  const cur = list[rootCursor.value]
  if (cur) selectedRoot.value = cur
  void nextTick(() => {
    document.querySelector('.vroot.is-cursor')?.scrollIntoView({ block: 'nearest' })
  })
}

function rootCursorObj(): VaultRootStat | null {
  return roots.value[rootCursor.value] ?? null
}

/** 该根卡是否是当前键盘光标(方向键移动的高亮)。 */
function rootIsCursor(r: VaultRootStat): boolean {
  const c = rootCursorObj()
  return !!c && rootKey(c) === rootKey(r)
}

/** 从总览进入某个存储库的保险箱根。 */
function enterRoot(r: VaultRootStat) {
  if (!r.available) return
  rootFocus.value = r.id ? 'all' : 'primary'
  path.value = r.id ? `lib:${r.id}` : ''
  scope.value = 'dir'
  sel.value = ''
  cursor.value = -1
  selection.clear()
  vaultQuery.value = ''
  selectedRoot.value = null
  rootCursor.value = -1
  void load()
}

/** 回到存储库总览。 */
function backToRoots() {
  rootFocus.value = 'all'
  path.value = ''
  scope.value = 'dir'
  sel.value = ''
  cursor.value = -1
  selection.clear()
  selectedRoot.value = null
  rootCursor.value = -1
  void load()
}

/** 总览卡片的容量文案:保险箱已占用 X / 共 Y(纯逻辑见 vaultRootSelect.rootCapacityText)。 */
function rootUsageText(r: VaultRootStat): string {
  return rootCapacityText(r, fmtSize)
}
function rootPct(r: VaultRootStat): number {
  return rootUsedPct(r)
}

function joinRel(name: string): string {
  return path.value ? `${path.value.replace(/\/$/, '')}/${name}` : name
}

/** 拖拽移动:拖动中的条目路径 + 当前悬停的目标文件夹 */
const dragPath = ref('')
const dropTarget = ref('')

function vItem(e: VaultEntry) {
  return {
    path: e.path,
    name: e.name,
    src: vaultRawUrl(vault.vt, e.path),
    download: vaultRawUrl(vault.vt, e.path, true),
    thumb: vaultThumbUrl(vault.vt, e.path, 160),
  }
}

/** 系列内连续播放 / 图片幻灯片:按当前系列顺序取媒体,不受目录 entries 影响。 */
function playSeries(kind: 'video' | 'image') {
  const list = seriesEntries.value
    .filter((e) => !e.isDir && fileKind(e.name) === kind)
    .map(vItem)
  if (!list.length) {
    toast(kind === 'video' ? '这个系列还没有视频' : '这个系列还没有图片', 'err')
    return
  }
  if (kind === 'video') player.play(list, 0, 'video')
  else viewer.show(list, 0)
}

function enter(e: VaultEntry) {
  if (e.isDir) {
    // 系列里展开出来的文件夹:在系列内下钻(不算保险箱目录,返回键照常回系列)。
    if (inSeries.value) {
      seriesDrillStack.value = [...seriesDrillStack.value, e]
      sel.value = ''
      cursor.value = -1
      // 必须显式重拉:重复进入同一个文件夹时 push 的可能是同一个 VaultEntry 对象,
      // computed 引用不变 → watch 不触发 → 上一次失败留下的 [] 会被当成「空文件夹」。
      void loadSeriesDrill(e.path)
      return
    }
    // 保险箱目录:记住当前所在的库目录,返回键沿原路退。
    dirReturn.value = { scope: scope.value, path: path.value }
    scope.value = 'dir'
    path.value = e.path
    sel.value = ''
    void load()
    return
  }
  const kind = fileKind(e.name)
  if (kind === 'video') {
    const list = displayEntries.value.filter((x) => !x.isDir && fileKind(x.name) === 'video').map(vItem)
    const idx = list.findIndex((x) => x.path === e.path)
    player.play(list, Math.max(0, idx), 'video')
    return
  }
  if (kind === 'image') {
    const list = displayEntries.value.filter((x) => !x.isDir && fileKind(x.name) === 'image').map(vItem)
    const idx = list.findIndex((x) => x.path === e.path)
    viewer.show(list, Math.max(0, idx))
    return
  }
  // 其他类型(含音频):直接下载
  location.href = vaultRawUrl(vault.vt, e.path, true)
}

function onDragStart(e: VaultEntry, ev: DragEvent) {
  dragPath.value = e.path
  ev.dataTransfer?.setData('text/plain', e.path)
  if (ev.dataTransfer) ev.dataTransfer.effectAllowed = 'move'
}

function onDragEnd() {
  dragPath.value = ''
  dropTarget.value = ''
}

async function onDropFolder(target: VaultEntry, ev: DragEvent) {
  ev.preventDefault()
  const src = dragPath.value || ev.dataTransfer?.getData('text/plain') || ''
  dropTarget.value = ''
  dragPath.value = ''
  if (!src || src === target.path) return
  if (src.startsWith(target.path + '/')) {
    toast('不能移动到自身内部', 'err')
    return
  }
  try {
    const r = await vaultMoveAsync(vault.vt, [src], target.path)
    if (r.async && r.taskId) {
      const last = await vault.startImportPoll(r.taskId, `移动保险箱(1 项)`)
      if (last?.state === 'failed' || last?.state === 'canceled') toast(`移动失败:${last.errors?.[0] ?? ''}`, 'err')
    } else if (r.errors?.length) toast(r.errors[0], 'err')
    else toast('已移动', 'ok')
    await load()
  } catch (err) {
    toast(err instanceof Error ? err.message : '移动失败', 'err')
  }
}

function goSeg(seg: string) {
  // 系列层虚拟面包屑:不进目录,回到系列列表 / 打开对应系列。
  if (seg.startsWith('/v/__series')) {
    const rest = seg.slice('/v/__series'.length).replace(/^\//, '')
    setScope('series')
    if (rest) openSeries(rest)
    return
  }
  // 面包屑给的是 /v/... 虚拟路径;保险箱接口要的是相对根路径。
  path.value = vaultRelFromCrumb(seg)
  // 面包屑是「回到目录浏览」的动作:必须同时退出系列 / 聚合 scope。
  // 只换 path 不换 scope 时,列表渲染的仍是 displayEntries(系列条目或扁平清单),点了看着毫无反应。
  seriesId.value = ''
  seriesFilter.value = ''
  clearDrill()
  scope.value = 'dir'
  sel.value = ''
  cursor.value = -1
  selection.clear()
  void load()
}

// ---------- 初始化 / 解锁 ----------
async function doSetup() {
  // 创建保险箱仅管理员可执行;非管理员看不到表单,这里再兜一层早退。
  if (!vaultAdminSurfaceAllowed(auth.isAdmin, 'setup')) {
    pwErr.value = `创建保险箱是管理员专属操作,${VAULT_ADMIN_NOTICE}`
    return
  }
  if (pw.value.length < 4) {
    pwErr.value = '密码至少 4 位'
    return
  }
  if (pw.value !== pw2.value) {
    pwErr.value = '两次输入的密码不一致'
    return
  }
  busy.value = true
  pwErr.value = ''
  try {
    await vaultSetup(pw.value)
    toast('保险箱已创建,请解锁', 'ok')
    pw.value = ''
    pw2.value = ''
    await vault.refreshStatus()
  } catch (e) {
    pwErr.value = e instanceof Error ? e.message : '创建失败'
  } finally {
    busy.value = false
  }
}

async function doUnlock() {
  busy.value = true
  pwErr.value = ''
  try {
    await vault.unlock(pw.value)
    pw.value = ''
  } catch (e) {
    pwErr.value = e instanceof Error ? e.message : '解锁失败'
  } finally {
    busy.value = false
  }
}

async function doChpw() {
  // 修改保险箱密码仅管理员可执行;非管理员既看不到入口,也点不动。
  if (!vaultAdminSurfaceAllowed(auth.isAdmin, 'chpw')) {
    pwErr.value = `修改保险箱密码是管理员专属操作,${VAULT_ADMIN_NOTICE}`
    return
  }
  if (newPw.value.length < 4) {
    pwErr.value = '新密码至少 4 位'
    return
  }
  busy.value = true
  pwErr.value = ''
  try {
    await vaultChangePassword(oldPw.value, newPw.value)
    toast('密码已修改,请重新解锁', 'ok')
    chpwOpen.value = false
    oldPw.value = ''
    newPw.value = ''
    await vault.lock()
  } catch (e) {
    pwErr.value = e instanceof Error ? e.message : '修改失败'
  } finally {
    busy.value = false
  }
}

// ---------- 操作 ----------
async function startMigrate() {
  // 迁移旧容器仅管理员可执行;非管理员看不到入口,这里再兜一层早退。
  if (!vaultAdminSurfaceAllowed(auth.isAdmin, 'migrate')) {
    toast(`加密旧文件是管理员专属操作,${VAULT_ADMIN_NOTICE}`, 'err')
    return
  }
  try {
    const r = (await vaultMigrate(vault.vt, false)) as VaultMigratePlan
    if (!r.files) {
      toast('没有需要加密的文件', 'ok')
      return
    }
    migratePlan.value = r
    migrateOpen.value = true
  } catch (e) {
    toast(e instanceof Error ? e.message : '扫描失败', 'err')
  }
}

async function doMigrate() {
  if (!vaultAdminSurfaceAllowed(auth.isAdmin, 'migrate')) {
    toast(`加密旧文件是管理员专属操作,${VAULT_ADMIN_NOTICE}`, 'err')
    return
  }
  migrating.value = true
  try {
    const r = (await vaultMigrate(vault.vt, true)) as { migrated: number; failed: number; errors: string[] }
    if (r.failed) toast(`已加密 ${r.migrated} 个,失败 ${r.failed} 个:${r.errors[0] ?? ''}`, 'err')
    else toast(`已加密 ${r.migrated} 个文件`, 'ok')
    migrateOpen.value = false
    migratePlan.value = null
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '加密失败', 'err')
  } finally {
    migrating.value = false
  }
}

async function doMkdir() {
  const name = mkdirName.value.trim()
  if (!name) return
  try {
    await vaultMkdir(vault.vt, joinRel(name))
    mkdirOpen.value = false
    mkdirName.value = ''
    toast('已创建文件夹', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  }
}

async function doDelete() {
  const e = delConfirm.value
  delConfirm.value = null
  if (!e) return
  try {
    await vaultDelete(vault.vt, e.path)
    toast('已删除', 'ok')
    // 保险箱里删掉的东西要从「我的系列」的记录里一起摘掉:系列条目是按路径渲染的,
    // 记录还在就会合成一条指向已删文件的空条目,看起来像「删了没刷新」。
    const key = `/${e.path.replace(/^\/+/, '')}`
    for (const it of [...series.value]) {
      const hit = it.paths.filter((p) => {
        const q = `/${p.replace(/^\/+/, '')}`
        return q === key || q === `${key}/` || q.startsWith(`${key}/`) || q === key.replace(/\/+$/, '')
      })
      if (!hit.length) continue
      try {
        replaceSeries(await vaultSeriesRemove(vault.vt, it.id, hit))
      } catch {
        /* 系列同步失败不影响删除本身 */
      }
    }
    // 系列视图的条目来自扁平清单(flat),目录视图来自 load();两边都刷,系列元数据顺带回读,
    // 否则删完这一行还在,只有整页刷新才生效。
    await Promise.all([load(), loadFlat(), loadSeries()])
  } catch (err) {
    toast(err instanceof Error ? err.message : '删除失败', 'err')
  }
}

// ---------- 重复文件扫描 ----------
const dupOpen = ref(false)

/** 定位到重复文件所在目录并选中不了(仅跳目录,足够找到文件) */
async function revealDup(pth: string) {
  const i = pth.lastIndexOf('/')
  const dir = i > 0 ? pth.slice(0, i) : ''
  dupOpen.value = false
  dirReturn.value = { scope: scope.value, path: path.value }
  scope.value = 'dir'
  path.value = dir
  sel.value = pth
  await load()
}

/** 删除一组里多余的副本:先二次确认,再批量提交;保险箱删除不进回收站。 */
async function dedupePaths(paths: string[]) {
  if (!paths.length) return
  const ok = await askConfirm({
    title: '删除重复副本',
    text: `将永久删除 ${paths.length} 个多余副本，每组保留第一份。保险箱删除不进回收站，无法恢复。`,
    confirmText: '删除副本',
    danger: true,
  })
  if (!ok) return
  try {
    const r = await vaultDeletePaths(vault.vt, paths)
    if (r.count < paths.length) {
      toast(`已删除 ${r.count} 个，${paths.length - r.count} 个失败`, 'err')
    } else {
      toast(`已删除 ${paths.length} 个多余副本`, 'ok')
    }
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
  await load()
  if (scope.value !== 'dir' && !flat.value.length) void loadFlat()
}

// ---------- 从存储库导入加密 ----------
const importOpen = ref(false)
const importPickOpen = ref(false)
const importSrc = ref('')
const importDest = ref('')
const importEntries = ref<{ name: string; isDir: boolean; size: number }[]>([])
const importChosen = ref<string[]>([])
const importLoading = ref(false)
const importBusy = ref(false)
const importAll = computed(() => importEntries.value.length > 0 && importChosen.value.length === importEntries.value.length)

function openImportFromLib() {
  importSrc.value = ''
  // 默认导入到「当前所在的保险箱目录」,而不是永远落到最外层根目录。
  syncImportDestToCurrent()
  importEntries.value = []
  importChosen.value = []
  importOpen.value = true
}

async function onImportSrcChosen(vpath: string) {
  importPickOpen.value = false
  importSrc.value = vpath
  importLoading.value = true
  try {
    const r = await filesApi.ls(vpath)
    importEntries.value = r.entries.map((e) => ({ name: e.name, isDir: e.isDir, size: e.size }))
    importChosen.value = importEntries.value.filter((e) => !e.isDir).map((e) => e.name)
  } catch {
    importEntries.value = []
    toast('目录读取失败', 'err')
  } finally {
    importLoading.value = false
  }
}

function toggleImportAll() {
  importChosen.value = importAll.value ? [] : importEntries.value.map((e) => e.name)
}

/** 随手把导入目标同步成当前目录;用户手动改过(输入框编辑)就不再覆盖。 */
function syncImportDestToCurrent() {
  importDest.value = path.value
}
const importDestEdited = ref(false)
watch(importDest, (v) => {
  if (v !== path.value) importDestEdited.value = true
})

async function startImportFromLib() {
  if (!importChosen.value.length) return
  importBusy.value = true
  try {
    const chosen = importEntries.value.filter((e) => importChosen.value.includes(e.name))
    const vpaths = chosen.map((e) => `${importSrc.value}/${e.name}`)
    const r = await vaultImportAsync(vault.vt, vpaths, importDest.value.trim().replace(/^\/+/, ''))
    if (r.async && r.taskId) {
      importOpen.value = false
      await vault.startImportPoll(r.taskId, `导入加密(${vpaths.length} 项)`)
      toast(`已提交导入 ${vpaths.length} 项`, 'ok')
    } else {
      toast(`已导入 ${r.count} 项`, 'ok')
      importOpen.value = false
      await load()
    }
  } catch (e) {
    toast(e instanceof Error ? e.message : '导入失败', 'err')
  } finally {
    importBusy.value = false
  }
}

function pickFiles() {
  fileInput.value?.click()
}
async function onFilesChosen(ev: Event) {
  const input = ev.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  if (files.length === 0) return
  let ok = 0
  for (const f of files) {
    try {
      await vaultUpload(vault.vt, path.value, f.name, f)
      ok++
    } catch (e) {
      toast(`${f.name}:${e instanceof Error ? e.message : '上传失败'}`, 'err')
    }
  }
  if (ok > 0) toast(`已上传 ${ok} 个文件`, 'ok')
  await load()
}

async function exportEntry(e: VaultEntry) {
  // 导出:选目标库目录(FolderPickModal 复用)
  exportItem.value = e
  pickOpen.value = true
}

async function onExportConfirm(dest: string) {
  const one = exportItem.value
  const many = exportBatch.value
  pickOpen.value = false
  const items = many ?? (one ? [one] : [])
  exportBatch.value = null
  if (!items.length) return
  try {
    const r = await vaultExportAsync(vault.vt, items.map((e) => e.path), items.map((e) => e.name), dest)
    if (r.async && r.taskId) {
      const last = await vault.startImportPoll(r.taskId, `导出保险箱(${items.length} 项)`)
      if (last?.state === 'done') toast(`已导出 ${items.length} 项到 ${dest}`, 'ok')
      else if (last?.state === 'failed' || last?.state === 'canceled')
        toast(`导出 ${items.length} 项失败:${last.errors?.[0] ?? ''}`, 'err')
      await load()
    } else if (!r.errors?.length) toast(`已导出 ${items.length} 项到 ${dest}`, 'ok')
    else toast(`导出 ${items.length} 项:${r.errors.length} 项失败 · ${r.errors[0] ?? ''}`, 'err')
  } catch (err) {
    toast(err instanceof Error ? err.message : '导出失败', 'err')
  }
}

// ---------- 行菜单 / 重命名 / 详情 / 移动复制 ----------

// ---------- 键盘导航(↑↓/Enter/空格/Delete/Backspace/u/n/m/l/e/d) ----------
const cursor = ref(-1)

/** 用一个服务端返回的系列替换列表里的同 id 项(没有就插入到最前面)。 */
function replaceSeries(next: VaultSeriesItem) {
  const idx = series.value.findIndex((it) => it.id === next.id)
  if (idx >= 0) series.value.splice(idx, 1, next)
  else series.value.unshift(next)
}


// 系列条目管理(上移下移/拖拽重排/多选移除/加入/下钻)已抽到 useSeriesEntries;
// dragPath 与保险箱目录拖拽共用(父组件持有),其余 refs 解构到顶层。
const {
  dragOverSeriesPath, seriesDrillStack, seriesDrill, seriesDrillEntries,
  seriesDrillLoading, seriesDrillError, loadSeriesDrill, clearDrill,
  moveSeriesEntry, dropSeriesOn, onSeriesDragStart, onSeriesDragOver, onSeriesDragEnd,
  addToSeries, removeFromSeries, removeSelectedFromSeries,
  openSeries, backToSeries,
} = useSeriesEntries({
  vault, series, seriesId, seriesEntries, seriesIndexOf, seriesTarget, seriesOpen,
  seriesFilter, sel, cursor, scope, flat, loadFlat, loadSeries, replaceSeries,
  seriesRecordPath, errText, dragPath, clearDirReturn: () => { dirReturn.value = null },
  onDragStart, onDragEnd,
})

// 系列创建/加入/重命名弹窗已抽到 useSeriesCrud;refs 与函数解构到顶层,模板照常绑定。
// seriesRecordPath 是纯助手(系列条目管理与浏览器也要用),留在父组件。
const {
  openCreateSeries, openAddSeries, openRenameSeries, submitSeries,
} = useSeriesCrud({
  vault, series, seriesOpen, seriesMode, seriesName, seriesEditId, seriesTarget, seriesBusy,
  seriesRecordPath, replaceSeries, openSeries,
})

// 条目操作菜单(定位/重命名/信息/移入复制选择器/动作分发)已抽到 useVaultEntryMenu;
// 菜单 refs 与函数解构到顶层,模板照常绑定。
const {
  menuFor, menuOpen, menuPos, openMenu,
  renameOpen, renameValue, renameBusy, doRename,
  infoOpen, infoData, openInfo,
  pickMode, pickDir, pickDirs, pickRoots, pickLoading, pickOpenVault,
  openPicker, openPickerPaths, pickEnter, pickRootTarget, pickUp, confirmPick,
  menuSelect,
} = useVaultEntryMenu({
  vault, enter, exportEntry, openAddSeries, removeFromSeries, moveSeriesEntry,
  delConfirm, load, rawUrl: vaultRawUrl,
})

/** 移动/复制弹窗当前目标路径的可读标签(跨存储库时显示库名,而不是 lib:<id>)。 */
const pickDirLabel = computed(() => {
  if (!pickDir.value) return '/ (保险箱根目录)'
  if (/^lib:[^/]+$/.test(pickDir.value)) {
    const id = pickDir.value.slice(4)
    const r = pickRoots.value.find((x) => x.id === id)
    return `/${r?.name ?? id}（存储库根目录）`
  }
  return `/${pickDir.value}`
})


/** 键盘导航的作用集合:目录浏览用 entries,其它范围用 displayEntries。
 *  注意:开关判定也必须看 navEntries,否则在「全部文件 / 系列 / 按类型」下会整页失灵。 */
const navEntries = computed(() => (scope.value === 'dir' ? entries.value : displayEntries.value))

const vaultNavEnabled = computed(
  () =>
    vault.unlocked && !loading.value && navEntries.value.length > 0 &&
    !isRootOverview.value &&
    !mkdirOpen.value && !renameOpen.value && !infoOpen.value && !pickOpenVault.value &&
    !chpwOpen.value && !migrateOpen.value && !seriesOpen.value && delConfirm.value === null && !menuOpen.value &&
    !player.open && !viewer.open,
)

function moveVaultCursor(delta: number) {
  const list = navEntries.value
  if (list.length === 0) return
  const base = cursor.value < 0 ? (delta > 0 ? -1 : 0) : cursor.value
  cursor.value = Math.max(0, Math.min(base + delta, list.length - 1))
  // 方向键移动 = 选中:右侧详情同步跟进(与单击选中同一口径)。
  const cur = list[cursor.value]
  if (cur) sel.value = cur.path
  void nextTick(() => {
    document.querySelector('.vault .is-cursor')?.scrollIntoView({ block: 'nearest' })
  })
}

function vaultCursorEntry(): VaultEntry | null {
  return navEntries.value[cursor.value] ?? null
}

function vaultGoUp() {
  if (!path.value) return
  path.value = path.value.includes('/') ? path.value.slice(0, path.value.lastIndexOf('/')) : ''
  void load()
}

/** Backspace 语义统一为「返回」,不再与 Delete 一样直接删除。 */
function vaultNavBack() {
  if (scope.value === 'dir') {
    vaultGoUp()
    return
  }
  if (inSeries.value) {
    backToSeries()
    return
  }
  setScope('dir')
}

useHotkeys(
  () => ({
    ArrowDown: () => moveVaultCursor(1),
    ArrowUp: () => moveVaultCursor(-1),
    Home: () => moveVaultCursor(-navEntries.value.length),
    End: () => moveVaultCursor(navEntries.value.length),
    Enter: () => {
      const e = vaultCursorEntry()
      if (e) enter(e)
    },
    space: () => {
      const e = vaultCursorEntry()
      // 空格 = 选中(与单击同义:右侧显示详情),不直接打开。
      if (e) pickRow(e)
    },
    Delete: () => {
      if (selection.selected.value.length > 1) void batchDelete()
      else {
        const e = vaultCursorEntry()
        if (e) delConfirm.value = e
      }
    },
    Backspace: () => vaultNavBack(),
    'ctrl+a': () => selection.selectAll(),
    'meta+a': () => selection.selectAll(),
    Escape: () => clearVaultSelection(),
    u: () => vaultGoUp(),
    n: () => {
      mkdirOpen.value = true
    },
    m: () => {
      const e = vaultCursorEntry()
      if (e) void openPicker('move', e)
    },
    l: () => vault.lock(),
    e: () => {
      const e = vaultCursorEntry()
      if (e && !e.isDir) void exportEntry(e)
    },
    d: () => {
      const e = vaultCursorEntry()
      if (e) void openInfo(e)
    },
  }),
  { enabled: () => vaultNavEnabled.value },
)

// 根层(存储库总览)键盘:方向键在根卡间移动选中、Enter 进入、空格选中、Esc 取消选中。
// 与内部条目互斥(vaultNavEnabled 已排除 isRootOverview),同一按键不会同时动两处光标。
const rootNavEnabled = computed(
  () =>
    isRootOverview.value && vault.unlocked && !loading.value &&
    !mkdirOpen.value && !renameOpen.value && !infoOpen.value && !pickOpenVault.value &&
    !chpwOpen.value && !migrateOpen.value && !seriesOpen.value && delConfirm.value === null && !menuOpen.value &&
    !player.open && !viewer.open,
)

useHotkeys(
  () => ({
    ArrowDown: () => moveRootSelection(1),
    ArrowUp: () => moveRootSelection(-1),
    Home: () => {
      rootCursor.value = 0
      selectedRoot.value = roots.value[0] ?? null
    },
    End: () => {
      rootCursor.value = roots.value.length - 1
      selectedRoot.value = roots.value[roots.value.length - 1] ?? null
    },
    Enter: () => {
      const r = rootCursorObj()
      if (r) enterRoot(r)
    },
    space: () => {
      // 空格 = 选中(显示右侧详情),不进入。
      const r = rootCursorObj() ?? roots.value[0]
      if (r) selectRoot(r)
    },
    Escape: () => {
      selectedRoot.value = null
      rootCursor.value = -1
    },
  }),
  { enabled: () => rootNavEnabled.value },
)
</script>

<template>
  <div class="vault">
    <!-- 状态一:未初始化 -->
    <div v-if="vault.probed && !vault.exists" class="vl">
      <div class="vl__glow" />
      <div class="vl__card">
        <span class="vl__badge"><LnIcon name="lock" :size="26" /></span>
        <h2 class="vl__title">{{ canSetup ? '创建隐私保险箱' : '隐私保险箱' }}</h2>
        <template v-if="canSetup">
          <div class="vl__lbl">设置口令</div>
          <div class="vl__field">
            <input
              v-model="pw"
              class="vl__input"
              :type="showPw ? 'text' : 'password'"
              placeholder="至少 4 位"
              aria-label="设置口令"
              autocomplete="new-password"
              @keyup.enter="doSetup"
            >
            <LnBtn variant="ghost" size="sm" @click="showPw = !showPw">{{ showPw ? '隐藏' : '显示' }}</LnBtn>
          </div>
          <div class="vl__lbl vl__lbl--gap">确认口令</div>
          <div class="vl__field">
            <input
              v-model="pw2"
              class="vl__input"
              :type="showPw ? 'text' : 'password'"
              placeholder="再输一次"
              aria-label="确认口令"
              autocomplete="new-password"
              @keyup.enter="doSetup"
            >
          </div>
          <p class="vl__hint">建议至少 8 位，混合字母与数字；口令无法找回，请先备份重要文件。</p>
          <p v-if="pwErr" class="vl__err">{{ pwErr }}</p>
          <button class="vl__submit" type="button" :disabled="busy" @click="doSetup">
            <LnIcon name="lock" :size="16" />{{ busy ? '创建中…' : '创建保险箱' }}
          </button>
        </template>
        <p v-else class="vl__desc">创建保险箱是管理员专属操作，请联系管理员在服务器上操作。</p>
        <div class="vl__tips">
          <span><LnIcon name="shield" :size="13" />密钥只存本机，忘记口令无法找回</span>
          <span><LnIcon name="users" :size="13" />仅当前账号可见</span>
        </div>
      </div>
    </div>

    <!-- 状态二:已锁 -->
    <div v-else-if="vault.exists && !vault.unlocked" class="vl">
      <div class="vl__glow" />
      <div class="vl__card">
        <span class="vl__badge"><LnIcon name="lock" :size="26" /></span>
        <h2 class="vl__title">隐私保险箱</h2>
        <div class="vl__lbl">访问口令</div>
        <div class="vl__field">
          <input
            v-model="pw"
            class="vl__input"
            :type="showPw ? 'text' : 'password'"
            placeholder="输入保险箱口令"
            aria-label="保险箱密码"
            autocomplete="current-password"
            @keyup.enter="doUnlock"
          >
          <LnBtn variant="ghost" size="sm" @click="showPw = !showPw">{{ showPw ? '隐藏' : '显示' }}</LnBtn>
        </div>
        <p v-if="pwErr" class="vl__err">{{ pwErr }}</p>
        <button class="vl__submit" type="button" :disabled="busy" @click="doUnlock">
          <LnIcon name="unlock" :size="16" />{{ busy ? '解锁中…' : '解锁保险箱' }}
        </button>
        <div class="vl__foot"><span>忘记口令？</span><span class="vl__muted">无法找回，请联系管理员重置（会清空保险箱内容，请先备份）</span></div>
        <div class="vl__tips">
          <span><LnIcon name="shield" :size="13" />连续 5 次失败锁定 10 分钟</span>
          <span><LnIcon name="users" :size="13" />当前登录：{{ auth.username || '本机账号' }}</span>
        </div>
      </div>
    </div>

    <!-- 状态三:已解锁 -->
    <template v-else>
      <div class="vhead">
        <div class="vhead__main">
          <div class="vhead__titleline">
            <h1 class="vhead__h1">隐私保险箱</h1>
            <span class="vhead__status" :class="{ 'is-soon': sessionSoon }">
              已解锁 · {{ sessionLeftText }} · AES-256
            </span>
          </div>
          <p v-if="!isAdmin" class="vhead__sub">修改密码与加密旧文件是管理员专属操作，请联系管理员在服务器上操作。</p>
        </div>
        <div class="vhead__acts">
          <LnBtn
            v-if="canMigrate && vault.legacyFiles > 0"
            variant="tonal"
            size="sm"
            icon="lock"
            title="把保险箱里的旧明文文件加密"
            @click="startMigrate"
          >加密旧文件</LnBtn>
          <LnBtn v-if="canChpw" variant="tonal" size="sm" icon="key" @click="chpwOpen = true">改密</LnBtn>
          <LnBtn variant="primary" size="sm" icon="lock" @click="vault.lock()">锁定</LnBtn>
        </div>
      </div>

      <div class="vault__panel">
      <aside class="vsr">
        <p class="vsr__title">范围</p>
        <button
          class="vsr__item"
          data-testid="vault-scope-dir"
          :class="{ 'vsr__item--on': scope === 'dir' }"
          type="button"
          @click="setScope('dir')"
        >
          <LnIcon name="folder" :size="15" /><span class="vsr__nm">目录浏览</span>
          <span class="vsr__count">{{ dirCount }}</span>
        </button>
        <button
          class="vsr__item"
          data-testid="vault-scope-all"
          :class="{ 'vsr__item--on': scope === 'all' }"
          type="button"
          @click="setScope('all')"
        >
          <LnIcon name="lock" :size="15" /><span class="vsr__nm">全部文件</span>
          <span class="vsr__count" :title="`共 ${entriesSizeText}`">{{ flat.length }}</span>
        </button>
        <p class="vsr__title">按类型</p>
        <button
          v-for="t in KIND_TABS"
          :key="t.k"
          class="vsr__item vsr__item--sub"
          :class="{ 'vsr__item--on': scope === `k:${t.k}` }"
          type="button"
          @click="setScope(`k:${t.k}`)"
        >
          <LnIcon :name="t.icon" :size="15" /><span class="vsr__nm">{{ t.label }}</span>
          <span class="vsr__count">{{ kindCounts[t.k] || 0 }}</span>
        </button>
        <div class="vsr__divider" />
        <!-- 与「我的文件」的「我的合集」同一层级:侧栏只保留一个入口,具体系列在内容区打开。 -->
        <button
          class="vsr__item"
          data-testid="vault-scope-series"
          :class="{ 'vsr__item--on': scope === 'series' || inSeries }"
          type="button"
          @click="setScope('series')"
        >
          <LnIcon name="film" :size="15" /><span class="vsr__nm">我的系列</span>
          <span class="vsr__count">{{ series.length }}</span>
        </button>
      </aside>
      <div class="vault__bar">
        <div class="vault__bar-context">
        <LnBtn
          v-if="scope === 'dir' && !isRootOverview"
          variant="ghost"
          size="sm"
          icon="prev"
          data-testid="dir-back"
          @click="backFromDir"
        >上一级</LnBtn>
        <Breadcrumb :path="crumbPath" :lib-name="'保险箱'" :segment-labels="crumbLabels" :trailing="seriesTrail" @navigate="goSeg" />
        <div v-if="rootFocus === 'primary' && path === ''" class="vault__scopechip" data-testid="vault-primary-head">
          <LnIcon name="folder" :size="14" />默认保险箱
        </div>
        <div v-if="scope === 'series'" class="vault__scopechip" data-testid="series-list-head">
          <LnIcon name="film" :size="14" />我的系列 · {{ series.length }} 个
        </div>
        <div v-else-if="currentSeries" class="vault__scopechip" data-testid="series-head">
          <LnIcon name="film" :size="14" />{{ currentSeries.name }}
          <LnBtn variant="ghost" size="sm" data-testid="series-back" @click="backToSeries">{{ seriesDrill ? '上一级' : '返回系列列表' }}</LnBtn>
        </div>
        <div v-if="inSeries" class="vault__find">
          <LnIcon name="search" :size="14" />
          <input
            v-model="seriesFilter"
            class="vault__find-input"
            type="search"
            data-testid="series-search"
            placeholder="在系列内搜索"
            aria-label="在系列内搜索"
          >
        </div>
        <div v-if="scope !== 'series' && !inSeries" class="vault__find">
          <LnIcon name="search" :size="14" />
          <input
            v-model="vaultQuery"
            class="vault__find-input"
            type="search"
            data-testid="vault-search"
            placeholder="在保险箱内搜索"
            aria-label="在保险箱内搜索"
          >
        </div>
        <div v-if="inSeries" class="vkind vkind--bar" role="group" aria-label="系列内容分类">
          <button
            v-for="c in SERIES_KINDS"
            :key="c.key"
            type="button"
            class="vkind__chip"
            :class="{ 'vkind__chip--on': seriesKind === c.key }"
            :data-testid="'series-kind-' + c.key"
            @click="seriesKind = c.key"
          >
            <LnIcon :name="c.icon" :size="14" /><span>{{ c.label }}</span>
            <span class="vkind__n">{{ seriesKindCounts[c.key] || 0 }}</span>
          </button>
        </div>
        </div>
        <div class="vault__ops">
          <LnBtn v-if="scope === 'series'" variant="primary" size="sm" icon="plus" data-testid="series-create" @click="openCreateSeries">新建系列</LnBtn>
          <LnBtn v-if="inSeries" variant="primary" size="sm" icon="plus" data-testid="series-add-content" @click="openSeriesBrowser">添加内容</LnBtn>
          <LnBtn v-if="inSeries" variant="tonal" size="sm" icon="play" data-testid="series-play-all" @click="playSeries('video')">播放全部</LnBtn>
          <LnBtn v-if="inSeries" variant="tonal" size="sm" icon="image" data-testid="series-slideshow" @click="playSeries('image')">幻灯片</LnBtn>
          <div class="vault__seg">
            <button class="vault__seg-btn" data-testid="vault-view-list" :class="{ 'vault__seg-btn--on': view === 'list' }" type="button" title="列表" @click="setView('list')"><LnIcon name="list" :size="15" /></button>
            <button class="vault__seg-btn" data-testid="vault-view-grid" :class="{ 'vault__seg-btn--on': view === 'grid' }" type="button" title="网格" @click="setView('grid')"><LnIcon name="grid" :size="15" /></button>
          </div>
          <template v-if="!inSeries && !isRootOverview">
            <LnBtn variant="tonal" size="sm" icon="folder-plus" @click="mkdirOpen = true">新建文件夹</LnBtn>
            <LnBtn variant="tonal" size="sm" icon="folder-plus" @click="openImportFromLib">导入加密</LnBtn>
            <LnBtn variant="primary" size="sm" icon="upload" @click="pickFiles">上传加密</LnBtn>
          </template>
          <input ref="fileInput" type="file" multiple hidden @change="onFilesChosen">
        </div>
      </div>
        <div class="vault__body" @scroll="onFlatScroll">
        <!-- 已经有内容时刷新失败:保留已渲染的列表,只给一条内联提示 + 重试 -->
        <div v-if="scopeError && scopeHasContent" class="vault__inline-error" role="alert" data-testid="vault-inline-error">
          <LnIcon name="alert" :size="14" />
          <span>{{ scopeError }}</span>
          <LnBtn size="sm" variant="ghost" data-testid="vault-inline-error-retry" @click="retryScope">重试</LnBtn>
        </div>
        <LnSpinner v-if="!scopeError && loading" class="vault__loading" />
        <!-- 当前范围一条数据都没读到:整块错误态 + 重试(和「还没有内容」的空态区分开) -->
        <LnErrorState
          v-else-if="scopeError && !scopeHasContent"
          :title="scopeErrorTitle"
          :hint="scopeError"
          :busy="loading"
          data-testid="vault-error"
          @retry="retryScope"
        />
        <div v-else-if="scope === 'series'" class="vseries" :class="{ 'vseries--list': view === 'list' }" data-testid="series-list">
          <article
            v-for="it in series"
            :key="it.id"
            class="vser"
            :class="{ 'vser--sel': seriesSel.has(it.id) }"
            data-testid="series-item"
            tabindex="0"
            role="button"
            :aria-label="`打开系列 ${it.name}`"
            @click="openSeries(it.id)"
            @keydown.enter.prevent="openSeries(it.id)"
          >
            <div class="vser__thumb">
              <SeriesCover :input="seriesCoverInput(it)" size="lg" class="vser__cover">
                <!-- 勾选框只切换选择,不进入系列;卡片本体的 click 仍然负责打开。 -->
                <span
                  class="vser__check"
                  :class="{ 'vser__check--on': seriesSel.has(it.id) }"
                  role="checkbox"
                  tabindex="0"
                  title="选择此系列"
                  data-testid="series-toggle-select"
                  :aria-checked="seriesSel.has(it.id)"
                  @click.stop="toggleSeriesPick(it.id)"
                  @keydown.enter.prevent="toggleSeriesPick(it.id)"
                  @keydown.space.prevent="toggleSeriesPick(it.id)"
                >
                  <LnIcon v-if="seriesSel.has(it.id)" name="check" :size="12" />
                </span>
                <span class="vser__badge">{{ it.paths.length }}</span>
              </SeriesCover>
              <div class="vser__acts" @click.stop>
                <button class="vser__act" type="button" title="设置封面" data-testid="series-cover-set" @click="openCoverPick(it)">
                  <LnIcon name="image" :size="15" />
                </button>
                <button class="vser__act" type="button" title="重命名" data-testid="series-rename" @click="openRenameSeries(it)">
                  <LnIcon name="edit" :size="15" />
                </button>
                <button class="vser__act vser__act--danger" type="button" title="删除" data-testid="series-delete" @click="removeSeries(it)">
                  <LnIcon name="trash" :size="15" />
                </button>
              </div>
            </div>
            <div class="vser__label">
              <p class="vser__name" :title="it.name">{{ it.name }}</p>
              <p class="vser__meta">
                {{ it.paths.length }} 项<template v-if="it.updatedAt"> · {{ fmtTime(it.updatedAt) }}</template>
              </p>
            </div>
          </article>
          <LnEmptyState
            v-if="!series.length"
            compact
            icon="film"
            class="vsempty"
            data-testid="series-empty"
            title="还没有系列"
            hint="点右上角「新建系列」,再把保险箱里的文件加入系列,以后就能在一个地方连续观看。"
          />
        </div>
        <!-- 系列内下钻:加载中 / 失败要有可辨认状态,不再拿 [] 冒充空文件夹。 -->
        <div v-else-if="inSeries && seriesDrill && seriesDrillLoading" class="vault__drill-state" data-testid="series-drill-loading">
          <LnSpinner /> <span>正在读取文件夹…</span>
        </div>
        <div v-else-if="inSeries && seriesDrill && seriesDrillError" class="vault__drill-state vault__drill-state--err" data-testid="series-drill-error">
          <span>{{ seriesDrillError }}</span>
          <LnBtn variant="tonal" size="sm" data-testid="series-drill-retry" @click="loadSeriesDrill(seriesDrill?.path ?? '')">重试</LnBtn>
        </div>
        <!-- 最外层:存储库总览(与「我的文件」一致:先选库,再进库里的保险箱) -->
        <div v-else-if="isRootOverview" class="vroots" :class="view === 'list' ? 'vroots--list' : 'vroots--grid'" data-testid="vault-roots">
          <LnSpinner v-if="rootsLoading && !roots.length" />
          <p v-if="!rootsLoading && !roots.length" class="vroots__hint">
            还没有可用的存储库保险箱。先在「我的文件」里添加存储库,再回到这里。
          </p>
          <article
            v-for="r in roots"
            :key="r.id || 'primary'"
            class="vroot"
            :class="{
              'vroot--off': !r.available,
              'is-sel': isRootSelected(selectedRoot, r),
              'is-cursor': rootIsCursor(r),
            }"
            tabindex="0"
            role="button"
            :aria-pressed="isRootSelected(selectedRoot, r)"
            :data-testid="'vault-root-' + (r.id || 'primary')"
            :aria-label="`${r.id ? r.name : '默认保险箱'}:单击查看详情,双击打开保险箱`"
            @click="pickRoot(r, $event)"
            @dblclick="enterRoot(r)"
            @focus="selectRoot(r)"
          >
            <div class="vroot__icon" :class="{ 'vroot__icon--primary': !r.id }">
              <LnIcon name="folder" :size="26" />
            </div>
            <div class="vroot__main">
              <div class="vroot__name">{{ r.id ? r.name : '默认保险箱' }}</div>
              <div class="vroot__usage">{{ rootUsageText(r) }}</div>
              <div class="vroot__bar"><span :style="{ width: rootPct(r) + '%' }" /></div>
              <div class="vroot__meta">
                <span>{{ r.files }} 个文件</span>
                <span>{{ rootPct(r) }}%</span>
              </div>
            </div>
            <span v-if="view === 'list'" class="vroot__state" :class="{ 'vroot__state--off': !r.available }">{{ r.available ? '可用' : '不可用' }}</span>
            <template v-else>
              <span v-if="!r.available" class="vroot__badge">不可用</span>
              <LnIcon v-else name="next" :size="18" class="vroot__chev" />
            </template>
          </article>
        </div>
        <LnEmptyState v-else-if="displayEntries.length === 0" icon="lock" :title="String(scope).startsWith('s:') ? '这个系列还是空的' : '这里还没有内容'" hint="上传文件,或切换到「目录浏览」新建文件夹" />

        <div v-else-if="view === 'list'" class="vault__list">
          <div
            v-for="e in displayEntries"
            :key="e.path"
            class="vrow"
            :class="{
              'vrow--drop': dropTarget === e.path,
              'is-cursor': displayEntries.indexOf(e) === cursor,
              'vrow--on': sel === e.path,
              'vrow--sel': selection.isSelected(e),
              'vrow--grab': reorderable && dragPath === e.path,
              'vrow--over': reorderable && dragOverSeriesPath === e.path && dragPath !== e.path,
            }"
            draggable="true"
            @dragstart="onSeriesDragStart(e, $event)"
            @dragend="onSeriesDragEnd"
            @dragover="onSeriesDragOver(e, $event)"
            @dragleave="dragOverSeriesPath = dragOverSeriesPath === e.path ? '' : dragOverSeriesPath"
            @drop.prevent="inSeries ? dropSeriesOn(e) : e.isDir && onDropFolder(e, $event)"
            @click="pickRow(e, $event)" @dblclick="enter(e)"
          >
            <span v-if="reorderable" class="vrow__grip" title="拖拽排序" aria-hidden="true"><LnIcon name="sort-asc" :size="15" /></span>
            <span
              class="vrow__check"
              :class="{ 'vrow__check--on': selection.isSelected(e) }"
              role="checkbox"
              tabindex="0"
              title="选择此项"
              data-testid="vault-toggle-select"
              :aria-checked="selection.isSelected(e)"
              @click.stop="togglePick(e)"
              @keydown.enter.prevent="togglePick(e)"
              @keydown.space.prevent="togglePick(e)"
            >
              <LnIcon v-if="selection.isSelected(e)" name="check" :size="12" />
            </span>
            <span v-if="thumbable(e)" class="vrow__thumb">
              <img :src="entryThumb(e)" loading="lazy" decoding="async" alt="" @error="markThumbFailed(e.path)">
            </span>
            <span v-else class="vrow__ic" :class="`vrow__ic--${kindKey(e)}`"><LnIcon :name="fileIcon(e.name, e.isDir)" :size="17" /></span>
            <span class="vrow__name">{{ e.name }}</span>
            <span v-if="e.libName" class="vrow__lib" :title="`存储库:${e.libName}`">{{ e.libName }}</span>
            <span v-if="scope !== 'dir'" class="vrow__dir">{{ relDir(e.path) }}</span>
            <span class="vrow__meta">{{ e.isDir ? '文件夹' : fmtSize(e.size) }} · {{ fmtTime(e.modTime) }}</span>
            <span v-if="reorderable" class="vrow__order" @click.stop>
              <button class="vrow__ord" type="button" title="上移" :disabled="seriesIndexOf(e.path) <= 0" @click="moveSeriesEntry(e, -1)"><LnIcon name="arrow-up" :size="15" /></button>
              <button class="vrow__ord" type="button" title="下移" :disabled="seriesIndexOf(e.path) < 0 || seriesIndexOf(e.path) >= seriesEntries.length - 1" @click="moveSeriesEntry(e, 1)"><LnIcon name="arrow-down" :size="15" /></button>
            </span>
            <button class="vrow__more" type="button" title="更多" @click.stop="openMenu(e, $event)">
              <LnIcon name="list" :size="15" />
            </button>
          </div>
        </div>

        <!-- 网格视图:正方形缩略图卡片 -->
        <div v-else class="vault__grid">
          <div
            v-for="e in displayEntries"
            :key="e.path"
            class="vcard"
            :class="{
              'vcard--drop': dropTarget === e.path,
              'is-cursor': displayEntries.indexOf(e) === cursor,
              'vcard--on': sel === e.path,
              'vcard--sel': selection.isSelected(e),
              'vcard--grab': reorderable && dragPath === e.path,
              'vcard--over': reorderable && dragOverSeriesPath === e.path && dragPath !== e.path,
            }"
            draggable="true"
            @dragstart="onSeriesDragStart(e, $event)"
            @dragend="onSeriesDragEnd"
            @dragover="onSeriesDragOver(e, $event)"
            @dragleave="dragOverSeriesPath = dragOverSeriesPath === e.path ? '' : dragOverSeriesPath"
            @drop.prevent="inSeries ? dropSeriesOn(e) : e.isDir && onDropFolder(e, $event)"
            @click="pickRow(e, $event)" @dblclick="enter(e)"
          >
            <div class="vcard__thumb" :class="`vcard__thumb--${kindKey(e)}`">
              <span
                class="vcard__check"
                :class="{ 'vcard__check--on': selection.isSelected(e) }"
                role="checkbox"
                tabindex="0"
                title="选择此项"
                data-testid="vault-toggle-select"
                :aria-checked="selection.isSelected(e)"
                @click.stop="togglePick(e)"
                @keydown.enter.prevent="togglePick(e)"
                @keydown.space.prevent="togglePick(e)"
              >
                <LnIcon v-if="selection.isSelected(e)" name="check" :size="12" />
              </span>
              <span v-if="reorderable" class="vcard__order">#{{ seriesIndexOf(e.path) + 1 }}</span>
              <img v-if="thumbable(e)" :src="entryThumb(e)" loading="lazy" decoding="async" alt="" @error="markThumbFailed(e.path)">
              <LnIcon v-else :name="fileIcon(e.name, e.isDir)" :size="32" />
              <button class="vcard__more" type="button" title="更多" @click.stop="openMenu(e, $event)">
                <LnIcon name="list" :size="15" />
              </button>
            </div>
            <div class="vcard__label">
              <span class="vcard__name" :title="e.name">{{ e.name }}</span>
              <span class="vcard__meta">{{ e.isDir ? '文件夹' : fmtSize(e.size) }}<template v-if="e.libName"> · {{ e.libName }}</template></span>
            </div>
          </div>
        </div>
        <!-- 系列内所有文件(平铺区):与「合集内所有文件」对齐,系列根与下钻目录里都显示。 -->
        <div v-if="inSeries && seriesKind !== 'dir'" class="sflat">
          <div v-if="seriesFlatLoading && !shownSeriesFlat.length" class="sflat__state" data-testid="series-flat-loading">
            <LnSpinner /> <span>正在读取系列文件…</span>
          </div>
          <div v-else-if="seriesFlatError && !shownSeriesFlat.length" class="sflat__state sflat__state--err" data-testid="series-flat-error">
            <span>{{ seriesFlatError }}</span>
            <LnBtn variant="tonal" size="sm" data-testid="series-flat-retry" @click="loadSeriesFlat()">重试</LnBtn>
          </div>
          <div v-else-if="shownSeriesFlat.length" class="sflat__box" data-testid="series-flat-files">
            <div class="sflat__head">
              <span class="sflat__title">系列内所有文件 <small>{{ shownSeriesFlat.length }} 项</small></span>
              <span class="sflat__hint">双击直接播放 / 查看</span>
            </div>
            <div v-if="view === 'list'" class="vault__list">
              <div
                v-for="f in shownSeriesFlat"
                :key="f.path"
                class="sfrow"
                :class="{ 'sfrow--on': sel === f.path }"
                data-testid="series-flat-file"
                :title="f.path"
                @click="pickRow(f, $event)"
                @dblclick="enter(f)"
              >
                <span v-if="thumbable(f)" class="vrow__thumb">
                  <img :src="entryThumb(f)" loading="lazy" decoding="async" alt="" @error="markThumbFailed(f.path)">
                </span>
                <span v-else class="vrow__ic" :class="`vrow__ic--${kindKey(f)}`"><LnIcon :name="fileIcon(f.name, false)" :size="17" /></span>
                <span class="vrow__name">{{ f.name }}</span>
                <span class="vrow__dir">{{ relDir(f.path) }}</span>
                <span class="vrow__meta">{{ fmtSize(f.size) }} · {{ fmtTime(f.modTime) }}</span>
              </div>
            </div>
            <div v-else class="vault__grid sflat__grid">
              <div
                v-for="f in shownSeriesFlat"
                :key="f.path"
                class="vcard"
                :class="{ 'vcard--on': sel === f.path }"
                data-testid="series-flat-file"
                :title="f.path"
                @click="pickRow(f, $event)"
                @dblclick="enter(f)"
              >
                <div class="vcard__thumb" :class="`vcard__thumb--${kindKey(f)}`">
                  <img v-if="thumbable(f)" :src="entryThumb(f)" loading="lazy" decoding="async" alt="" @error="markThumbFailed(f.path)">
                  <LnIcon v-else :name="fileIcon(f.name, false)" :size="32" />
                </div>
                <div class="vcard__label">
                  <span class="vcard__name" :title="f.name">{{ f.name }}</span>
                  <span class="vcard__meta">{{ relDir(f.path) }} · {{ fmtSize(f.size) }}</span>
                </div>
              </div>
            </div>
          </div>
        </div>
        <!-- 底部区块:只保留统计行。批量条已改回「我的文件」同款悬浮胶囊,
             由 offset-bottom 精确浮在统计行上方,不再占满整行、不再挤内容区。 -->
        <div class="vault__foot">
          <div class="vault__stats">
          <span class="vault__stats-text">{{ contentStats }}</span>
          <div v-if="vault.importTask" class="vault__task" data-testid="vault-import-progress" role="status">
            <span class="vault__task-label">{{ vault.importTask.label }}</span>
            <div class="vault__task-track">
              <div
                class="vault__task-fill"
                :class="{ 'is-done': vault.importTask.state === 'done', 'is-paused': vault.importTask.state === 'paused' }"
                :style="{ width: `${importPct}%` }"
              />
            </div>
            <span class="vault__task-num">
              {{ vault.importTask.done }}/{{ vault.importTask.total || '?' }}
              <template v-if="vault.importTask.state === 'failed'"> · 失败</template>
              <template v-if="vault.importTask.state === 'paused'"> · 已暂停</template>
            </span>
            <LnBtn
              v-if="vault.importTask.state === 'running' || vault.importTask.state === 'pending'"
              variant="ghost"
              size="sm"
              icon="pause"
              @click="vault.pauseImport()"
            >暂停</LnBtn>
            <LnBtn
              v-else-if="vault.importTask.state === 'paused'"
              variant="primary"
              size="sm"
              icon="play"
              @click="vault.resumeImport()"
            >继续</LnBtn>
          </div>
          </div>
        </div>
        </div>
        <div class="vault__aside">
          <!-- 根层:右侧显示选中的存储库详情(与内部条目详情互斥) -->
          <VaultRootDetail
            v-if="isRootOverview"
            class="vault__detail"
            :root="selectedRoot"
            :dir="selectedRoot ? rootDir(selectedRoot) : ''"
            :usage-text="selectedRoot ? rootUsageText(selectedRoot) : ''"
            :pct="selectedRoot ? rootPct(selectedRoot) : 0"
            :total="roots.length"
            @open="selectedRoot && enterRoot(selectedRoot)"
            @refresh="loadRoots()"
            @close="selectedRoot = null; rootCursor = -1"
          />
          <template v-else>
            <VaultDetail
              class="vault__detail"
              :entry="selEntry"
              :dir-path="scope === 'dir' ? path : ''"
              :thumb="selThumb"
              :extra="detailExtra"
              :summary="detailSummary"
              @close="sel = ''"
              @action="onDetailAction"
            />
            <!-- 重复文件扫描:按用户要求放在详情栏靠下,不挤占文件列表 -->
            <div class="vault__dupes">
              <LnBtn
                variant="ghost"
                class="vault__dupes-entry"
                data-testid="vault-dupes-open"
                :class="{ 'vault__dupes-entry--on': dupOpen }"
                @click="dupOpen = !dupOpen"
              >重复文件扫描</LnBtn>
              <VaultDupScan
                compact
                :vt="vault.vt"
                :open="dupOpen"
                @close="dupOpen = false"
                @reveal="revealDup"
                @dedupe="dedupePaths"
              />
            </div>
          </template>
        </div>
      </div>

      <!-- 多选条:与「我的文件」完全同款 —— fixed 胶囊、底部居中、可拖动。
           offset-bottom 经 boundingBox 实测调过:胶囊底边距统计行上边框 6~12px。
           文件批量条与系列批量条互斥,同一时刻只有一条 .selbar。 -->
      <SelectionBar
        v-if="scope === 'series' && seriesSel.size > 0"
        :offset-bottom="95"
        :count="seriesSel.size"
        :total="series.length"
        :can-write="true"
        :actions="seriesSelActions"
        @action="onSeriesSelAction"
        @clear="clearSeriesSel()"
      />
      <SelectionBar
        v-else-if="selectionCount > 0"
        :offset-bottom="95"
        :count="selectionCount"
        :total="displayEntries.length"
        :can-write="true"
        :actions="vaultSelActions"
        @action="onVaultSelAction"
        @clear="clearVaultSelection()"
      />

      <!-- 行菜单 -->
      <Teleport to="body">
        <div v-if="menuOpen" class="vault__mask" @click="menuOpen = false">
          <div class="vault__menu" :style="{ left: `${menuPos.x}px`, top: `${menuPos.y}px` }">
            <button v-if="menuFor && !menuFor.isDir" class="vault__menu-item" type="button" @click.stop="menuSelect('open')">
              <LnIcon name="play" :size="15" />打开
            </button>
            <button v-if="menuFor && !menuFor.isDir" class="vault__menu-item" type="button" @click.stop="menuSelect('download')">
              <LnIcon name="download" :size="15" />下载
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('zip')">
              <LnIcon name="archive" :size="15" />打包下载
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('rename')">
              <LnIcon name="edit" :size="15" />重命名
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('move')">
              <LnIcon name="move" :size="15" />移动到…
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('copy')">
              <LnIcon name="copy" :size="15" />复制到…
            </button>
            <button v-if="menuFor && !menuFor.isDir" class="vault__menu-item" type="button" @click.stop="menuSelect('export')">
              <LnIcon name="download" :size="15" />导出到存储库
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('info')">
              <LnIcon name="info" :size="15" />详情
            </button>
            <template v-if="String(scope).startsWith('s:')">
              <button class="vault__menu-item" type="button" data-testid="series-menu-up" @click.stop="menuSelect('s-up')">
                <LnIcon name="arrow-up" :size="15" />上移
              </button>
              <button class="vault__menu-item" type="button" data-testid="series-menu-down" @click.stop="menuSelect('s-down')">
                <LnIcon name="arrow-down" :size="15" />下移
              </button>
              <button class="vault__menu-item" type="button" data-testid="series-menu-remove" @click.stop="menuSelect('unseries')">
                <LnIcon name="x" :size="15" />从系列移除
              </button>
            </template>
            <button v-else class="vault__menu-item" type="button" @click.stop="menuSelect('series')">
              <LnIcon name="film" :size="15" />加入系列
            </button>
            <button class="vault__menu-item vault__menu-item--danger" type="button" @click.stop="menuSelect('delete')">
              <LnIcon name="trash" :size="15" />删除
            </button>
          </div>
        </div>
      </Teleport>
    </template>

    <!-- 新建 / 加入 / 重命名系列 -->
    <LnModal v-if="seriesOpen" v-model="seriesOpen" :title="seriesTitle" width="440px">
      <div class="serm" data-testid="series-modal">
        <LnField label="系列名称">
          <LnInput v-model="seriesName" placeholder="例如:春节全家福" @enter="submitSeries" />
        </LnField>
        <div v-if="seriesMode === 'add' && series.length" class="serm__pick">
          <p class="serm__tip">或加入已有系列:</p>
          <button v-for="it in series" :key="it.id" class="serm__item" type="button" data-testid="series-pick" @click="addToSeries(it.id)">
            <span class="serm__nm">{{ it.name }}</span><span class="serm__count">{{ it.paths.length }} 项</span>
          </button>
        </div>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="seriesOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!seriesName.trim()" @click="submitSeries">
          {{ seriesMode === 'rename' ? '保存' : seriesMode === 'add' ? '创建并加入' : '创建' }}
        </LnBtn>
      </template>
    </LnModal>

    <!-- 系列封面:从系列里挑一张 / 纯色 / 外链 / 恢复自动 -->
    <LnModal v-if="coverPickOpen" v-model="coverPickOpen" title="设置封面" width="520px">
      <div class="cpm" data-testid="series-cover-modal">
        <template v-if="coverPickMark && currentSeriesFor(coverPickMark)">
          <div class="cpm__now">
            <SeriesCover :input="seriesCoverInput(currentSeriesFor(coverPickMark)!)" size="lg" />
            <div class="cpm__nowtext">
              <p class="cpm__title">{{ currentSeriesFor(coverPickMark)!.name }}</p>
              <p class="cpm__hint">默认自动取系列里的第一张图/视频画面。也可以从下面挑一张,或用纯色。</p>
              <LnBtn variant="ghost" size="sm" data-testid="series-cover-reset" @click="resetSeriesCover(currentSeriesFor(coverPickMark)!)">恢复自动</LnBtn>
            </div>
          </div>
          <div class="cpm__colors">
            <button
              v-for="c in SERIES_COLORS"
              :key="c"
              type="button"
              class="cpm__swatch"
              :class="`cpm__swatch--${c}`"
              :title="`纯色封面:${c}`"
              :data-testid="`series-cover-color-${c}`"
              @click="setSeriesCover(currentSeriesFor(coverPickMark)!, '', c)"
            />
          </div>
          <LnField label="图片外链">
            <div class="cpm__url">
              <LnInput v-model="coverUrl" placeholder="https://…" @enter="applyCoverUrl" />
              <LnBtn variant="tonal" size="sm" :disabled="!/^https?:\/\//i.test(coverUrl.trim())" data-testid="series-cover-url" @click="applyCoverUrl">使用</LnBtn>
            </div>
          </LnField>
          <div class="cpm__src">
            <LnBtn :variant="coverSource === 'series' ? 'tonal' : 'ghost'" size="sm" @click="coverSource = 'series'">从系列里选</LnBtn>
            <LnBtn :variant="coverSource === 'vault' ? 'tonal' : 'ghost'" size="sm" data-testid="series-cover-browse" @click="openCoverFromVault">
              从保险箱里选
            </LnBtn>
            <LnBtn variant="ghost" size="sm" data-testid="series-cover-upload" @click="coverFileInput?.click()">从电脑选</LnBtn>
          </div>
          <template v-if="coverSource === 'vault'">
            <div class="vpick__bar">
              <LnBtn variant="ghost" size="sm" :disabled="!coverBrowseDir" @click="coverBrowseUp">上一级</LnBtn>
              <span class="vpick__dir">{{ coverBrowseDir ? '/' + coverBrowseDir : '/' }}</span>
            </div>
            <LnSpinner v-if="coverBrowseLoading" />
            <div v-else-if="coverBrowseRows.length" class="cpm__grid">
              <button
                v-for="e in coverBrowseRows"
                :key="e.name"
                type="button"
                class="cpm__pick"
                :title="e.name"
                @click="e.isDir ? coverBrowseEnter(e.name) : pickVaultCover(e.path)"
              >
                <img v-if="!e.isDir" :src="vaultThumbUrl(vault.vt, e.path)" loading="lazy" decoding="async" alt="">
                <span v-else class="cpm__dirname"><LnIcon name="folder" :size="15" />{{ e.name }}</span>
              </button>
            </div>
            <p v-else class="cpm__empty">这个目录里没有可作封面的图片。</p>
          </template>
          <template v-else>
            <p class="cpm__sub">从系列里选一张</p>
            <LnSpinner v-if="coverPickLoading" />
          <div v-else-if="coverPickList.length" class="cpm__grid">
            <button
              v-for="c in coverPickList"
              :key="c.path"
              type="button"
              class="cpm__pick"
              :title="c.path"
              @click="pickSeriesCover(c)"
            >
              <img :src="c.thumb" loading="lazy" decoding="async" alt="">
            </button>
          </div>
          <p v-else class="cpm__empty">这个系列里还没有图片或视频,先用纯色封面吧。</p>
          </template>
        </template>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="coverPickOpen = false">关闭</LnBtn>
      </template>
    </LnModal>

    <!-- 往系列里添加保险箱里的文件:逐级浏览,勾选文件或整个文件夹 -->
    <LnModal v-if="addBrowseOpen" v-model="addBrowseOpen" title="添加保险箱里的文件" width="560px">
      <div class="vpick" data-testid="series-add-browser">
        <div class="vpick__bar">
          <LnBtn variant="ghost" size="sm" :disabled="!addBrowseDir" @click="addBrowseUp">上一级</LnBtn>
          <span class="vpick__dir">{{ addBrowseDir ? '/' + addBrowseDir : '/' }}</span>
          <span class="vpick__count">已选 {{ addBrowsePicked.size }} 项</span>
        </div>
        <LnSpinner v-if="addBrowseLoading" />
        <div v-else-if="addBrowseRows.length" class="vpick__list">
          <div v-for="e in addBrowseRows" :key="e.name" class="vpick__row">
            <input
              type="checkbox"
              :checked="addBrowsePicked.has(addBrowseKey(e))"
              :data-testid="'series-add-pick-' + e.name"
              @change="addBrowseToggle(e)"
            >
            <span v-if="e.isDir" class="vpick__name vpick__name--dir" @click="addBrowseEnter(e.name)">
              <LnIcon name="folder" :size="15" />{{ e.name }}
            </span>
            <span v-else class="vpick__name">{{ e.name }}</span>
          </div>
        </div>
        <p v-else class="vpick__empty">这个目录是空的。</p>
        <p class="vpick__tip">勾选文件夹会把里面的文件全部加进系列(按加入顺序排列)。</p>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="addBrowseOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!addBrowsePicked.size" data-testid="series-add-submit" @click="submitAddBrowse">
          加入 {{ addBrowsePicked.size }} 项
        </LnBtn>
      </template>
    </LnModal>

    <input ref="coverFileInput" type="file" accept="image/*" hidden @change="onCoverFileChosen">

    <!-- 新建文件夹 -->
    <LnModal v-if="mkdirOpen" v-model="mkdirOpen" title="新建文件夹" width="380px">
      <LnField label="名称">
        <LnInput v-model="mkdirName" placeholder="输入文件夹名称" @enter="doMkdir" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="mkdirOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!mkdirName.trim()" @click="doMkdir">创建</LnBtn>
      </template>
    </LnModal>

    <!-- 删除确认 -->
    <LnModal v-if="delConfirm" :model-value="delConfirm !== null" title="确认删除" width="400px" @update:model-value="delConfirm = null">
      <p class="vault__confirm">将<b>彻底删除</b>保险箱中的「{{ delConfirm?.name }}」,不可恢复。确定?</p>
      <template #footer>
        <LnBtn variant="ghost" @click="delConfirm = null">取消</LnBtn>
        <LnBtn variant="danger" @click="doDelete">删除</LnBtn>
      </template>
    </LnModal>

    <!-- 重命名 -->
    <LnModal v-if="renameOpen" v-model="renameOpen" title="重命名" width="380px">
      <LnField label="名称">
        <LnInput v-model="renameValue" placeholder="输入新名称" @enter="doRename" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="renameOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!renameValue.trim() || renameBusy" :loading="renameBusy" @click="doRename">确定</LnBtn>
      </template>
    </LnModal>

    <!-- 详情 -->
    <LnModal v-if="infoOpen" v-model="infoOpen" title="详情" width="420px">
      <div v-if="infoData" class="vault__info">
        <div><span>名称</span><b>{{ infoData.name }}</b></div>
        <div><span>路径</span><b>/{{ infoData.path }}</b></div>
        <div><span>类型</span><b>{{ infoData.isDir ? '文件夹' : infoData.kind }}</b></div>
        <div><span>大小</span><b>{{ fmtSize(infoData.size) }}</b></div>
        <div v-if="infoData.isDir"><span>文件数</span><b>{{ infoData.fileCount ?? 0 }}</b></div>
        <div><span>修改时间</span><b>{{ fmtTime(infoData.modTime) }}</b></div>
        <div><span>存储</span><b>{{ infoData.encrypted ? '加密容器 (.lvault)' : '旧明文' }}</b></div>
      </div>
      <LnSpinner v-else />
      <template #footer>
        <LnBtn variant="primary" @click="infoOpen = false">关闭</LnBtn>
      </template>
    </LnModal>

    <!-- 移动 / 复制到保险箱内的文件夹 -->
    <LnModal v-if="pickOpenVault" v-model="pickOpenVault" :title="pickMode === 'move' ? '移动到…' : '复制到…'" width="440px">
      <div v-if="pickRoots.length" class="vault__pickroots" data-testid="vault-pick-roots">
        <p class="vault__pickroots-h">各存储库保险箱</p>
        <div class="vault__pickroots-grid">
          <LnBtn
            v-for="r in pickRoots"
            :key="r.id || 'primary'"
            variant="tonal"
            size="sm"
            icon="folder"
            :disabled="!r.available"
            :data-testid="'vault-pick-root-' + (r.id || 'primary')"
            @click="pickRootTarget(r)"
          >{{ r.id ? r.name : '默认保险箱' }}</LnBtn>
        </div>
      </div>
      <div class="vault__pickbar">
        <LnBtn variant="ghost" size="sm" icon="prev" :disabled="!pickDir" @click="pickUp">上一级</LnBtn>
        <span class="vault__pickpath">{{ pickDirLabel }}</span>
      </div>
      <div class="vault__picklist">
        <LnSpinner v-if="pickLoading" />
        <p v-else-if="pickDirs.length === 0" class="vault__confirm">当前目录下没有子文件夹,可直接确认操作。</p>
        <button v-for="d in pickDirs" :key="d.path" class="vault__pickitem" type="button" @click="pickEnter(d)">
          <LnIcon name="folder" :size="15" />
          <span>{{ d.name }}</span>
          <LnIcon name="next" :size="13" />
        </button>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="pickOpenVault = false">取消</LnBtn>
        <LnBtn variant="primary" @click="confirmPick">{{ pickMode === 'move' ? '移动到这里' : '复制到这里' }}</LnBtn>
      </template>
    </LnModal>

    <!-- 改密(仅管理员) -->
    <LnModal v-if="canChpw && chpwOpen" v-model="chpwOpen" title="修改保险箱密码" width="380px">
      <div class="vault__form">
        <LnField label="当前密码">
          <LnInput v-model="oldPw" type="password" />
        </LnField>
        <LnField label="新密码">
          <LnInput v-model="newPw" type="password" placeholder="至少 4 位" />
        </LnField>
        <p v-if="pwErr" class="vault__err">{{ pwErr }}</p>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="chpwOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="busy" @click="doChpw">修改</LnBtn>
      </template>
    </LnModal>

    <!-- 加密旧文件(仅管理员) -->
    <LnModal v-if="canMigrate && migrateOpen" v-model="migrateOpen" title="加密现有文件" width="420px">
      <p class="vault__confirm">
        将把保险箱中的 <b>{{ migratePlan?.files ?? 0 }}</b> 个文件(共 {{ fmtSize(migratePlan?.bytes ?? 0) }})加密为 .lvault 容器。
        其中旧明文 {{ migratePlan?.plaintext ?? 0 }} 个、旧容器 {{ migratePlan?.legacyContainers ?? 0 }} 个。
        <br><br>迁移会删除旧文件,过程中请不要关闭服务。确定继续?
      </p>
      <template #footer>
        <LnBtn variant="ghost" @click="migrateOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="migrating" @click="doMigrate">开始加密</LnBtn>
      </template>
    </LnModal>

    <!-- 导出目标选择 -->
    <FolderPickModal v-if="pickOpen" :open="pickOpen" @update:open="pickOpen = $event" @confirm="onExportConfirm" />

    <!-- 从存储库导入:选源目录 + 勾选文件 + 目标文件夹 -->
    <LnModal v-if="importOpen" v-model="importOpen" title="从存储库导入加密" width="560px">
      <div class="vault__importpick">
        <LnBtn variant="ghost" size="sm" icon="folder" @click="importPickOpen = true">选择源文件夹</LnBtn>
        <span class="vault__importpick-path">{{ importSrc ? `已选:${importSrc}` : '未选择源文件夹' }}</span>
      </div>
      <LnField label="导入到保险箱">
        <LnInput v-model="importDest" :placeholder="`例如:电影/2026(留空=根目录)`" />
        <p class="vault__importdest-hint" data-testid="vault-import-dest-hint">
          默认导入到当前目录 {{ importDest.endsWith('/') || !importDest ? `${path}/` : `/${importDest}` }}
          <button
            v-if="importDest.replace(/\/+$/, '') !== path"
            type="button"
            class="vault__importdest-reset"
            @click="importDest = path; importDestEdited = false"
          >改回当前目录</button>
        </p>
      </LnField>
      <div v-if="importLoading" class="vault__loading-inline"><LnSpinner /></div>
      <template v-else-if="importEntries.length">
        <div class="vault__importbar vault__importbar--check">
          <label class="vault__importall">
            <input type="checkbox" :checked="importAll" @change="toggleImportAll" />
            全选({{ importEntries.length }} 项)
          </label>
          <span class="vault__importbar-num">{{ importChosen.length }} 项已选</span>
        </div>
        <div class="vault__importlist">
          <label v-for="e in importEntries" :key="e.name" class="vault__importitem">
            <input v-model="importChosen" type="checkbox" :value="e.name" />
            <LnIcon :name="e.isDir ? 'folder' : fileIcon(e.name, false)" :size="15" />
            <span class="vault__importitem-nm">{{ e.name }}</span>
            <span class="vault__importitem-meta">{{ e.isDir ? '文件夹' : fmtSize(e.size) }}</span>
          </label>
        </div>
      </template>
      <p v-else class="vault__confirm">选择源文件夹后,在这里勾选要导入的文件或文件夹。</p>
      <template #footer>
        <LnBtn variant="ghost" @click="importOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!importChosen.length || importBusy" @click="startImportFromLib">
          {{ importBusy ? '导入中…' : `导入 ${importChosen.length} 项` }}
        </LnBtn>
      </template>
    </LnModal>
    <FolderPickModal v-if="importPickOpen" :open="importPickOpen" @update:open="importPickOpen = $event" @confirm="onImportSrcChosen" />


  </div>
</template>

<style scoped>

/* 保险箱最外层:存储库总览卡片(与「我的文件」存储库卡同构) */
.vroots {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(240px, 1fr));
  gap: 12px;
  padding: 16px;
  align-content: start;
}
/* 列表模式:一行一个存储库,信息横向铺开,右侧显示可用状态。 */
.vroots--list {
  grid-template-columns: 1fr;
  gap: 6px;
  padding: 12px;
}
.vroots--list .vroot {
  align-items: center;
  padding: 10px 14px;
  border-radius: var(--radius-md);
}
.vroots--list .vroot__icon { width: 34px; height: 34px; border-radius: var(--radius-sm); }
.vroots--list .vroot__usage { margin-top: 1px; }
.vroots--list .vroot__bar { margin-top: 6px; max-width: 360px; }
.vroots--list .vroot__meta { justify-content: flex-start; gap: 14px; margin-top: 4px; }
.vroots__hint {
  grid-column: 1 / -1;
  margin: 8px 4px;
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
}
.vroot {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 14px;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  cursor: pointer;
  transition: border-color .15s ease, background-color .15s ease, transform .15s ease;
}
.vroot:hover,
.vroot:focus-visible {
  border-color: var(--l-primary);
  background: var(--l-surface-high);
  outline: 2px solid rgb(40 91 200 / .18);
  outline: 2px solid color-mix(in srgb, var(--l-primary) 18%, transparent);
  outline-offset: 1px;
}
.vroots--grid .vroot:hover { transform: translateY(-1px); }
/* 选中态:复用「我的文件」FileEntry 的选中视觉(.fe--selected:主色 14% 底 + 55% 主色内描边 + 名称主色加粗),
   扁平不加 box-shadow,与内部条目 .vrow--sel 同口径。 */
.vroot.is-sel {
  border-color: var(--l-primary);
  border-color: color-mix(in srgb, var(--l-primary) 55%, transparent);
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 14%, var(--l-surface));
  outline: var(--stroke) solid var(--l-primary);
  outline: var(--stroke) solid color-mix(in srgb, var(--l-primary) 55%, transparent);
  outline-offset: -1px;
}
.vroot.is-sel .vroot__name { color: var(--l-primary); font-weight: 600; }
.vroot.is-cursor { outline: 2px solid var(--l-primary); outline-offset: -2px; }
.vroot--off { cursor: not-allowed; opacity: .55; }
.vroot__icon {
  flex: none;
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: var(--radius-md);
  color: var(--l-primary);
  background: rgb(40 91 200 / .12);
  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
}
.vroot__icon--primary { color: var(--l-text-dim); background: var(--l-surface-high); }
.vroot__main { flex: 1; min-width: 0; }
.vroot__name {
  font-weight: 600;
  font-size: var(--fs-md, 14px);
  color: var(--l-text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.vroot__usage {
  margin-top: 3px;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.vroot__bar {
  margin-top: 8px;
  height: 4px;
  border-radius: var(--radius-pill);
  background: var(--l-outline);
  overflow: hidden;
}
.vroot__bar > span { display: block; height: 100%; border-radius: var(--radius-pill); background: var(--l-primary); }
.vroot__meta {
  display: flex;
  justify-content: space-between;
  margin-top: 6px;
  font-size: var(--fs-xs, 12px);
  color: var(--l-text-dim);
}
.vroot__badge {
  align-self: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs, 12px);
  color: var(--l-text-dim);
  background: var(--l-surface-high);
}
.vroot__chev { align-self: center; color: var(--l-text-dim)); }
.vroot__state {
  align-self: center;
  flex: none;
  padding: 2px 10px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  background: var(--l-surface-high);
}
.vroot__state--off { opacity: .85; }
/* 键盘光标 */
.is-cursor {
  outline: 2px solid var(--l-primary);
  outline-offset: -2px;
  border-radius: var(--radius-md);
}
/* 未初始化 / 已锁:玻璃卡片(对齐原型 v9 的 .vl) */
.vl {
  position: relative; display: grid; place-items: center;
  padding: var(--sp-6) var(--sp-4) var(--sp-8);
  /* 撑满内容区剩余高度并垂直居中:之前减去固定 150px,在宽屏 / 高窗口下卡片会偏上 */
  flex: 1 1 auto;
  min-height: min(720px, calc(100vh - var(--header-h) - 96px));
}
.vl__glow {
  position: absolute; inset: 0; pointer-events: none;
  background:
    radial-gradient(52% 46% at 50% 0%, color-mix(in srgb, var(--l-primary) 16%, transparent) 0%, transparent 72%),
    radial-gradient(38% 34% at 14% 88%, color-mix(in srgb, var(--l-mint) 14%, transparent) 0%, transparent 70%);
}
.vl__card {
  position: relative; width: 100%; max-width: 412px;
  background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-xl);
  padding: 30px 28px 22px; text-align: center;
  box-shadow: var(--sh-ink-deep);
}
.vl__badge {
  width: 62px; height: 62px; margin: 0 auto 16px; border-radius: var(--radius-xl);
  display: grid; place-items: center; color: var(--l-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: linear-gradient(140deg, color-mix(in srgb, var(--l-primary) 20%, transparent), color-mix(in srgb, var(--l-primary) 7%, transparent));
  border: 1px solid var(--l-primary); /* fallback: color-mix 不支持时 */
  border: var(--stroke) solid color-mix(in srgb, var(--l-primary) 22%, transparent);
}
.vl__title { font-size: var(--fs-xl); font-weight: 700; letter-spacing: -0.01em; }
.vl__desc { font-size: var(--fs-caption); line-height: 1.75; color: var(--l-text-dim); margin: 8px auto 20px; max-width: 320px; }
.vl__lbl { display: block; text-align: left; font-size: var(--fs-xs); font-weight: 600; color: var(--l-text-dim); margin: 0 0 6px 2px; letter-spacing: 0.02em; }
.vl__lbl--gap { margin-top: 12px; }
.vl__field {
  display: flex; align-items: center; gap: 8px; height: 46px; padding: 0 10px 0 14px;
  background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); transition: 0.16s;
}
.vl__field:focus-within {
  background: var(--l-surface); border-color: var(--l-primary);
  box-shadow: var(--sh-ring-primary);
}
.vl__input {
  flex: 1; min-width: 0; border: none; background: none; outline: none;
  font-family: inherit; font-size: var(--fs-sm); color: var(--l-text); letter-spacing: 0.22em;
}
.vl__err { margin: 10px 0 0; text-align: left; font-size: var(--fs-xs); color: var(--l-danger); }
.vl__hint { margin: 10px 0 0; text-align: left; font-size: var(--fs-xs); line-height: 1.5; color: var(--l-text-dim); }
.vl__submit {
  display: flex; align-items: center; justify-content: center; gap: 8px;
  width: 100%; height: 46px; margin-top: 14px; border: 0; border-radius: var(--radius-md); cursor: pointer;
  font: inherit; font-size: var(--fs-sm); font-weight: 600; color: var(--l-on-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: linear-gradient(135deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 68%, #8b5cf6));
  box-shadow: var(--sh-glow-mid);
}
.vl__submit:hover { filter: brightness(1.06); }
.vl__submit:disabled { opacity: 0.6; cursor: not-allowed; filter: none; }
.vl__foot {
  display: flex; align-items: center; justify-content: space-between; gap: 10px;
  margin-top: 16px; padding-top: 14px; border-top: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-xs); color: var(--l-text-dim);
}
.vl__muted { font-size: var(--fs-xs); color: var(--l-text-dim); text-align: right; }
.vl__tips {
  display: flex; flex-wrap: wrap; justify-content: center; gap: 6px 18px;
  margin: 16px auto 0; padding-top: 14px;
  border-top: 1px solid var(--l-outline); /* fallback: color-mix 不支持时 */
  border-top: 1px dashed color-mix(in srgb, var(--l-outline) 80%, transparent);
}
.vl__tips span { display: inline-flex; align-items: center; gap: 5px; font-size: var(--fs-xs); color: var(--l-text-dim); white-space: nowrap; }

.vault__panel {
  display: grid;
  grid-template-columns: 184px minmax(0, 1fr) 280px;
  grid-template-rows: auto minmax(0, 1fr);
  align-items: stretch;
  padding: 0;
  background: var(--l-surface); border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg); box-shadow: var(--card-shadow);
  overflow: hidden;
  flex: 1 1 auto;
  min-height: 0;
}
.vault__panel .vault__bar { padding: var(--sp-2) var(--sp-3); border-bottom: var(--stroke) solid var(--l-outline); }
.vault__importbar { display: flex; align-items: center; gap: var(--sp-3); font-size: var(--fs-xs); color: var(--l-text-dim); }
.vault__importbar--check { padding: var(--sp-1) 0 var(--sp-2); }
.vault__importall { display: inline-flex; align-items: center; gap: 6px; cursor: pointer; font-size: var(--fs-xs); color: var(--l-text); }
.vault__importlist { max-height: 320px; overflow: auto; display: flex; flex-direction: column; gap: 2px; }
.vault__importitem {
  display: flex; align-items: center; gap: var(--sp-2);
  min-height: var(--icon-hit-sm); padding: 0 var(--sp-2);
  border-radius: var(--radius-sm); cursor: pointer;
  font-size: var(--fs-sm); color: var(--l-text);
}
.vault__importitem:hover { background: var(--l-surface-high); }
.vault__importitem-nm { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vault__importitem-meta { flex: none; font-size: var(--fs-xs); color: var(--l-text-dim); }
.vault__importpick { display: flex; align-items: center; gap: var(--sp-2); margin-bottom: var(--sp-3); }
.vault__importpick-path { font-size: var(--fs-xs); color: var(--l-text-dim); word-break: break-all; }
.vault__importdest-hint { display: flex; flex-wrap: wrap; align-items: center; gap: var(--sp-2); margin: 6px 0 0; font-size: var(--fs-xs); color: var(--l-text-dim); }
.vault__importdest-reset { padding: 0; border: 0; background: none; color: var(--l-primary); font-size: inherit; cursor: pointer; text-decoration: underline; text-underline-offset: 2px; }
.vault__loading-inline { padding: var(--sp-4) 0; }

/* 内容区底部区块:批量条 + 统计行。两者一起钉在内容区底部,
   批量条不再 fixed 悬浮(会盖住列表),改为跟随文档流排在这里。 */
.vault__foot {
  flex: 0 0 auto;
  position: sticky;
  bottom: calc(var(--sp-3) * -1);
  z-index: 2;
  margin: auto calc(var(--sp-3) * -1) 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
  background: var(--l-surface);
}
/* 内容区底部统计行:与「我的文件」browse__stats 同一形态,常驻内容区底部。
   贴底(sticky/负底边距/自动上边距)的职责已移交 .vault__foot,这里只保留视觉。 */
.vault__stats {
  flex: 0 0 auto;
  display: flex; align-items: center; gap: var(--sp-2);
  min-height: 26px;
  padding: 2px var(--sp-3);
  border-top: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
}
.vault__stats-text { flex: 0 1 auto; max-width: 360px; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vault__task { display: flex; align-items: center; gap: 6px; flex: 0 1 auto; min-width: 0; margin-left: auto; }
.vault__task-label { flex: none; font-size: var(--fs-caption); color: var(--l-text); }
.vault__task-track { flex: none; width: 72px; height: 4px; border-radius: var(--radius-pill); background: var(--l-outline); overflow: hidden; }
.vault__task-num { flex: none; font-size: var(--fs-caption); font-variant-numeric: tabular-nums; }
.vault__task :deep(.ln-btn) { min-height: 22px; padding: 0 7px; font-size: var(--fs-caption); gap: 4px; }
.vault__task-fill {
  height: 100%; border-radius: var(--radius-pill);
  background: var(--l-primary);
  transition: width 500ms var(--ease, ease);
}
.vault__task-fill.is-done { background: var(--l-success, #22c55e); }
.vault__task-fill.is-paused { background: var(--l-text-dim); }
/* 内容区必须是 flex 列:底部区块的 margin-top:auto 才有「贴底」的效果。
   块级流里 auto 外边距不生效,底部区块会紧跟最后一个卡片,线条压在卡片上。 */
.vault__body {
  grid-column: 2;
  grid-row: 2;
  display: flex;
  flex-direction: column;
  padding: var(--sp-2) var(--sp-3) var(--sp-3);
  min-height: 0;
  overflow: auto;
  overscroll-behavior: contain;
}
/* 内容块按自身高度排布,由 .vault__body 统一滚动;不允许内部再压缩高度,
   否则文件多时列表自己滚、底部区块反而浮在中间。 */
.vault__body > :not(.vault__foot) { flex: 0 0 auto; }
.vault__scopechip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: calc(var(--touch-target) - 10px);
  padding: 0 var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  white-space: nowrap;
}
.vseries {
  display: grid;
  /* 1440 下三栏 + 主导航会压缩内容区;卡片略收窄仍保持两列,不牺牲右侧详情栏 */
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: var(--sp-3);
  padding: var(--sp-3);
  min-height: 0;
  overflow: auto;
  align-content: start;
}
.vseries--list {
  grid-template-columns: minmax(0, 1fr);
  gap: var(--sp-2);
}
/* 系列列表对齐「我的合集」上级页:网格封面卡片(封面 + 名称 + 项数 + 左上勾选框)。 */
.vser {
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  overflow: hidden;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text);
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.vser:hover,
.vser:focus-visible {
  border-color: var(--l-primary);
  border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline));
  outline: none;
}
.vser:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 2px; }
/* 勾选态:与 aggcard--sel 同一语言(描边 + 内缩 outline),不用阴影。 */
.vser--sel { border-color: var(--l-primary); outline: 1px solid var(--l-primary); outline-offset: -1px; }
.vser__thumb { position: relative; min-width: 0; overflow: hidden; }
/* SeriesCover 组件自带 .scov--lg 的 112×112 固定尺寸;这里必须抬高优先级让它填满卡片宽度。 */
.vser__cover {
  position: relative;
  width: 100% !important;
  height: auto !important;
  aspect-ratio: 16 / 10;
  border-radius: 0;
}
.vser__badge {
  position: absolute;
  right: 6px;
  bottom: 6px;
  padding: 0 6px;
  border-radius: var(--radius-pill);
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-size: var(--fs-xs);
  font-weight: 600;
  line-height: 18px;
}
.vser__label { min-width: 0; }
.vser__name {
  display: block;
  margin: 9px 11px 0;
  font-size: var(--fs-sm);
  line-height: 1.35;
  font-weight: 500;
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.vser__meta { margin: 3px 11px 10px; font-size: var(--fs-xs); line-height: 1.3; color: var(--l-text-dim); }
/* 操作按钮收在封面右上角,hover 才显现(触屏常显),不挤占封面旁的版式。 */
.vser__acts {
  position: absolute;
  top: 6px;
  right: 6px;
  z-index: 2;
  display: flex;
  gap: 4px;
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease);
}
.vser:hover .vser__acts,
.vser:focus-within .vser__acts { opacity: 1; }
@media (hover: none) { .vser__acts { opacity: 1; } }
.vser__act {
  display: inline-grid;
  place-items: center;
  width: 26px;
  height: 26px;
  padding: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-surface) 88%, transparent);
  color: var(--l-text-dim);
  cursor: pointer;
}
/* 列表视图:与合集列表态一致,卡片压成一行、缩略图 112→64。 */
.vseries--list .vser { flex-direction: row; align-items: center; }
.vseries--list .vser__thumb { width: 112px; flex: none; }
.vseries--list .vser__cover { height: 64px !important; aspect-ratio: auto; }
.vseries--list .vser__label { flex: 1 1 auto; padding: 8px 0; }
.vseries--list .vser__name,
.vseries--list .vser__meta { margin-top: 0; margin-bottom: 0; }
.vseries--list .vser__meta { margin-top: 4px; }
.vseries--list .vser__acts { position: static; opacity: 1; }
.vser__act:hover { color: var(--l-text); border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 50%, var(--l-outline)); }
.vser__act--danger:hover { color: var(--l-danger); border-color: var(--l-danger); }
.vault__find {
  display: flex;
  align-items: center;
  flex: 0 1 220px;
  gap: 6px;
  min-width: 120px;
  max-width: 220px;
  padding: 0 var(--sp-2);
  height: 30px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-surface);
  color: var(--l-text-dim);
}
.vault__find:focus-within { border-color: var(--l-primary); color: var(--l-primary); }
.vault__find-input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--l-text);
  font: inherit;
  font-size: var(--fs-sm);
}
.vault__find-input::-webkit-search-cancel-button { display: none; }
.vrow__grip { display: inline-flex; color: var(--l-text-dim); cursor: grab; margin-right: -6px; }
.vrow--grab { opacity: 0.45; }
.vrow--over { box-shadow: inset 0 2px 0 var(--l-primary); }
.vrow__order { display: inline-flex; gap: 2px; flex: none; }
.vrow__ord {
  display: inline-grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border: var(--stroke) solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--l-text-dim);
  cursor: pointer;
}
.vrow__ord:hover:not(:disabled) { background: var(--l-surface-high); border-color: var(--l-outline); color: var(--l-text); }
.vrow__ord:disabled { opacity: 0.3; cursor: default; }
.vcard--grab { opacity: 0.45; }
.vcard--over { box-shadow: inset 0 0 0 2px var(--l-primary); }
.vcard__order {
  position: absolute;
  top: 6px;
  left: 6px;
  z-index: 1;
  padding: 0 6px;
  border-radius: var(--radius-pill);
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-size: var(--fs-xs);
  font-weight: 600;
  line-height: 18px;
}
.cpm { display: flex; flex-direction: column; gap: var(--sp-3); }
.cpm__now { display: flex; gap: var(--sp-3); align-items: flex-start; }
.cpm__nowtext { display: flex; flex-direction: column; gap: 6px; align-items: flex-start; min-width: 0; }
.cpm__title { margin: 0; font-weight: 650; color: var(--l-text); }
.cpm__hint { margin: 0; font-size: var(--fs-xs); color: var(--l-text-dim); line-height: 1.5; }
.cpm__colors { display: flex; gap: var(--sp-2); flex-wrap: wrap; }
.cpm__swatch {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  border: 2px solid transparent;
  cursor: pointer;
  box-shadow: var(--sh-hl-ring);
}
.cpm__swatch:hover { border-color: var(--l-text); }
.cpm__swatch--primary { background: var(--l-primary); }
.cpm__swatch--mint { background: var(--l-mint); }
.cpm__swatch--amber { background: var(--l-amber); }
.cpm__swatch--rose { background: #f58fa6; }
.cpm__swatch--violet { background: #b9a3f7; }
.cpm__swatch--sky { background: #8ecdf7; }
.cpm__swatch--slate { background: var(--l-outline); }
.cpm__url { display: flex; gap: var(--sp-2); align-items: center; }
.cpm__sub { margin: var(--sp-1) 0 0; font-size: var(--fs-xs); color: var(--l-text-dim); }
.cpm__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(84px, 1fr));
  gap: 8px;
  max-height: 260px;
  overflow: auto;
}
.cpm__pick {
  aspect-ratio: 4 / 3;
  padding: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  overflow: hidden;
  background: var(--l-surface-high);
  cursor: pointer;
}
.cpm__pick:hover { border-color: var(--l-primary); }
.cpm__pick img { width: 100%; height: 100%; object-fit: cover; display: block; }
.cpm__empty { margin: 0; font-size: var(--fs-sm); color: var(--l-text-dim); }
.vsempty {
  padding: var(--sp-4);
  border: var(--stroke) dashed var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
}
.serm {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.serm__pick {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.serm__tip {
  margin: 0;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.serm__item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  font-size: var(--fs-sm);
  color: var(--l-text);
  cursor: pointer;
}
.serm__item:hover {
  border-color: var(--l-primary);
}
.serm__count {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.vault__aside {
  grid-column: 3;
  grid-row: 1 / -1;
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  border-left: var(--stroke) solid var(--l-outline);
}
.vault__aside .vault__detail {
  grid-column: auto;
  grid-row: auto;
  flex: 1 1 auto;
  min-height: 0;
  overflow: auto;
  border-left: 0;
}
.vault__dupes {
  flex: none;
  border-top: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  padding-top: 2px;
}
.vault__dupes-entry {
  min-height: var(--icon-hit-sm);
  justify-content: flex-start;
  padding: 0 10px;
  background: var(--l-surface);
  width: 100%;
  text-align: left;
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  background: transparent;
  border: 0;
  cursor: pointer;
}
.vault__dupes-entry:hover { background: var(--l-surface-high); color: var(--l-text); }
.vault__dupes-entry--on { color: var(--l-primary); font-weight: 600; }
.vault__panel .vault__list { gap: 0; }
.vault__panel .vrow { border-radius: var(--radius-md); padding-left: var(--sp-2); padding-right: var(--sp-2); }


/* 已解锁:页头(对齐原型 v9 的 .head) */
.vhead { display: flex; align-items: flex-end; gap: var(--sp-3); flex-wrap: wrap; }
.vhead__main { min-width: 0; flex: 1; }
.vhead__titleline { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.vhead__status {
  display: inline-flex; align-items: center;
  height: 22px; padding: 0 8px;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-pill);
  color: var(--l-text-dim); font-size: var(--fs-xs); font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.vhead__status.is-soon { color: var(--l-danger); border-color: var(--l-danger); }
.vhead__crumb { display: flex; align-items: center; gap: 4px; font-size: var(--fs-xs); color: var(--l-text-dim); }
.vhead__h1 { margin: 2px 0 0; font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; }
.vhead__sub { margin: 4px 0 0; font-size: var(--fs-caption); color: var(--l-text-dim); }
.vhead__acts { display: flex; align-items: center; gap: var(--sp-2); }
@media (min-width: 1440px) {
  .vault__panel { grid-template-columns: 216px minmax(0, 1fr) 320px; }
}
@media (max-width: 1200px) {
  /* 窄屏:详情面板常驻但收窄,不遮挡左栏与内容 */
  .vault__panel { grid-template-columns: 168px minmax(0, 1fr) 232px; }
}
@media (max-width: 900px) {
  .vault__panel { grid-template-columns: 140px minmax(0, 1fr) 208px; }
}
@media (max-width: 720px) {
  .vl { min-height: 0; padding: var(--sp-4) 0; }
  .vl__card { padding: 24px 20px 18px; }
  .vhead__acts { width: 100%; }
}

.vault {
  display: flex; flex-direction: column; gap: var(--sp-3); flex: 1 1 auto; min-height: 0;
  /* 点阵底纹:让单张卡片落在一个"页面"上,而不是漂在空白里 */
  border-radius: var(--radius-lg);
  background-image:
    radial-gradient(circle, var(--l-outline) 1px, transparent 1px);
  background-size: 18px 18px;
  background-position: -1px -1px;
  padding: var(--sp-4);
  /* 之前这里是 margin:-8px,把 AppLayout 给页面容器设的 margin-inline:auto 覆盖掉了,
     宽屏(2560)下整个保险箱被顶到左侧、和顶部工具栏/面包屑的中线差出几百像素。
     这里改成正常的居中:横向 auto、纵向不留负边距。 */
  margin-block: 0;
  margin-inline: auto;
  width: 100%;
  /* 保险箱是三栏文件管理器:超宽屏(2K/4K/带鱼屏)必须吃满可用宽度,
     不能像正文那样被 1600/2400 卡住 —— 否则两边各空出几百像素,就是用户说的「两边空了很大一片」。 */
  max-width: 100%;
}
.vault__form {
  width: min(320px, 100%);
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  text-align: left;
}
.vault__err { font-size: var(--fs-sm); color: var(--l-danger); }
.vault__bar {
  grid-column: 2;
  grid-row: 1;
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--sp-2);
}
.vault__bar-context {
  display: flex; align-items: center; gap: var(--sp-2);
  min-width: 0; flex-wrap: nowrap; overflow-x: auto; scrollbar-width: none;
}
.vault__bar-context::-webkit-scrollbar { display: none; }
.vrow__lib {
  flex: none;
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  border: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  white-space: nowrap;
}
.vault__bar-context :deep(.crumbs) { flex: 1 1 auto; min-width: 80px; overflow: hidden; flex-wrap: nowrap; white-space: nowrap; }
.vault__ops { display: flex; align-items: center; justify-content: flex-end; gap: var(--sp-2); flex-wrap: nowrap; flex: none; }
.vrow__check, .vcard__check, .vser__check {
  display: inline-flex; align-items: center; justify-content: center; flex: none;
  width: 15px; height: 15px; border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-xs); background: var(--l-surface); color: var(--l-on-primary);
  cursor: pointer;
}
.vrow__check:focus-visible, .vcard__check:focus-visible, .vser__check:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 2px; }
/* 勾选框默认不占据视觉:悬停 / 已选 / 键盘聚焦时才显现(触摸设备恒显)。 */
.vrow__check, .vcard__check, .vser__check { opacity: 0; transition: opacity var(--dur-fast) var(--ease); }
.vrow:hover .vrow__check, .vrow--sel .vrow__check, .vrow__check:focus-visible,
.vcard:hover .vcard__check, .vcard--sel .vcard__check, .vcard__check:focus-visible,
.vser:hover .vser__check, .vser__check--on, .vser__check:focus-visible { opacity: 1; }
@media (hover: none) { .vrow__check, .vcard__check, .vser__check { opacity: 1; } }
.vrow__check--on, .vcard__check--on, .vser__check--on { background: var(--l-primary); border-color: var(--l-primary); }
.vrow--sel { background: var(--l-surface-high); outline: 1px solid var(--l-primary); outline-offset: -1px; }
.vcard--sel { outline: 2px solid var(--l-primary); outline-offset: -2px; }
.sfrow--on { background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface)); }
.vcard__check, .vser__check { position: absolute; left: 6px; top: 6px; z-index: 1; }
/* 系列封面可能是纯色主题色或任意图片,勾选框不能只靠 --l-surface/--l-outline:
   在纯色封面上会和封面同色「消失」。未选中用浅底 + 细描边,选中直接用主色实底 + 白色对勾。
   (与 .vser__badge 一样对任意封面硬编码颜色,这是封面叠加层的必要代价。) */
.vser__check:not(.vser__check--on) {
  background: rgb(255 255 255 / 0.92);
  border-color: rgb(0 0 0 / 0.25);
  box-shadow: var(--sh-ink-2);
}
.vser__check--on { border-color: var(--l-primary); }
.vault__seg { display: inline-flex; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden; }
.vault__seg-btn { width: 34px; height: 30px; display: inline-flex; align-items: center; justify-content: center; color: var(--l-text-dim); }
.vault__seg-btn--on { background: var(--l-primary); color: var(--l-on-primary); }
/* 已有内容时失败的内联错误条:列表保留,错误只占一行 */
.vault__inline-error {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
}
.vault__inline-error > span { flex: 1 1 auto; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vault__loading { align-self: center; margin: var(--sp-8) 0; }
.vault__list { display: flex; flex-direction: column; gap: 2px; }
/* 系列内下钻的加载/失败态:明确可辨认,可重试,不再把空数组当成空文件夹。 */
.vault__drill-state,
.sflat__state {
  display: flex; align-items: center; gap: var(--sp-2);
  min-height: 42px; padding: var(--sp-2) var(--sp-3);
  color: var(--l-text-dim); font-size: var(--fs-sm);
}
.vault__drill-state--err,
.sflat__state--err { color: var(--l-danger); }
/* 系列内所有文件(平铺区):与合集下钻同一视觉节奏。 */
.sflat { margin-top: var(--sp-3); }
.sflat__box {
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  overflow: hidden;
}
.sflat__head {
  display: flex; align-items: center; gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.sflat__title { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.sflat__title small { color: var(--l-text-dim); font-weight: 400; }
.sflat__hint { margin-left: auto; font-size: var(--fs-xs); color: var(--l-text-dim); }
.sflat__box .vault__list { padding: var(--sp-1); }
.sflat__box .vault__grid { padding: var(--sp-2); }
.sflat__grid { grid-template-columns: repeat(auto-fill, minmax(140px, 1fr)); }
.sflat__grid .vcard__label { padding: var(--sp-1) var(--sp-1) var(--sp-2); }
.vrow, .sfrow {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: var(--touch-target);
  padding: var(--sp-1) var(--sp-3);
  border-radius: var(--radius-md);
  cursor: pointer;
}
.vrow:hover, .sfrow:hover { background: var(--l-surface-high); }
.vrow__thumb { width: 40px; height: 40px; flex: none; border-radius: var(--radius-sm); overflow: hidden; background: var(--l-surface-high); }
.vrow__thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
.vrow__ic { color: var(--l-text-dim); display: inline-flex; align-items: center; justify-content: center; flex: none; width: 40px; height: 40px; border-radius: var(--radius-sm); background: var(--l-surface-high); }
.vrow__ic--dir { color: var(--l-primary); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface-high)); }
.vrow__ic--video { color: var(--l-primary); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface-high)); }
.vrow__ic--image { color: var(--l-mint, var(--l-success)); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-mint, var(--l-success)) 14%, var(--l-surface-high)); }
.vrow__ic--doc { color: var(--l-success); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-success) 12%, var(--l-surface-high)); }
.vrow__ic--archive { color: var(--l-amber); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-amber) 14%, var(--l-surface-high)); }
.vrow__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-md);
}
.vrow__meta { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); }
.vrow__more {
  flex: none;
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.vrow__more:hover { color: var(--l-text); background: var(--l-outline); }

/* 网格:与「我的文件」FileGrid/FileEntry 同一套规格(列宽/比例/hover/标签) */
.vault__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(160px, 1fr)); gap: var(--sp-3); }
.vcard {
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  overflow: hidden;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.vcard:hover {
  border-color: var(--l-primary);
  box-shadow: var(--sh-ink-hair);
}
.vcard__thumb { position: relative; aspect-ratio: 16 / 10; display: flex; align-items: center; justify-content: center; background: var(--l-surface-high); color: var(--l-text-dim); overflow: hidden; }
.vcard__thumb--dir {
  color: var(--l-primary);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface-high));
}
.vcard__thumb--video {
  color: var(--l-primary);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface-high));
}
.vcard__thumb--image {
  color: var(--l-mint, var(--l-success));
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-mint, var(--l-success)) 14%, var(--l-surface-high));
}
.vcard__thumb--doc {
  color: var(--l-success);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-success) 12%, var(--l-surface-high));
}
.vcard__thumb--archive {
  color: var(--l-amber);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-amber) 14%, var(--l-surface-high));
}
.vcard__thumb img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.vcard__more {
  position: absolute;
  top: 6px;
  right: 6px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  padding: 0;
  border-radius: var(--radius-sm);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 82%, transparent);
  color: var(--l-text-dim);
}
.vcard__label { padding: var(--sp-2) var(--sp-2) var(--sp-3); display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.vcard__name { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vcard__meta { font-size: var(--fs-xs); color: var(--l-text-dim); }

.vault__mask { position: fixed; inset: 0; z-index: 1100; }
.vault__menu {
  position: fixed;
  min-width: 160px;
  padding: var(--sp-1);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  box-shadow: var(--sh-ink-drop);
}
.vault__menu-item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  width: 100%;
  min-height: var(--icon-hit);
  padding: 0 var(--sp-3);
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-text);
  text-align: left;
}
.vault__menu-item:hover { background: var(--l-surface-high); }
.vault__menu-item--danger { color: var(--l-danger); }
.vault__confirm { font-size: var(--fs-sm); color: var(--l-text-dim); }
.vault__confirm b { color: var(--l-danger); }

/* 拖拽移动高亮 */
.vrow--drop,
.vcard--drop {
  border-color: var(--l-primary) !important;
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
}

/* 详情 */
.vault__info { display: flex; flex-direction: column; gap: var(--sp-2); }
.vault__info > div { display: flex; gap: var(--sp-3); font-size: var(--fs-sm); }
.vault__info span { flex: none; width: 72px; color: var(--l-text-dim); }
.vault__info b { font-weight: 500; word-break: break-all; }

/* 移动到 / 复制到 文件夹选择 */
.vault__pickbar { display: flex; align-items: center; gap: var(--sp-2); margin-bottom: var(--sp-2); }
.vault__pickpath { font-size: var(--fs-sm); color: var(--l-text-dim); word-break: break-all; }
.vault__pickroots { margin-bottom: var(--sp-3); }
.vault__pickroots-h { margin: 0 0 var(--sp-2); font-size: var(--fs-xs); color: var(--l-text-dim); }
.vault__pickroots-grid { display: flex; flex-wrap: wrap; gap: var(--sp-2); }
.vault__picklist { max-height: 260px; overflow: auto; display: flex; flex-direction: column; gap: 2px; }
.vault__pickitem {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: var(--icon-hit);
  padding: 0 var(--sp-2);
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-text);
  text-align: left;
}
.vault__pickitem span { flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vault__pickitem:hover { background: var(--l-surface-high); }

/* ---- 左范围栏（系列视图） ---- */
.vsr {
  grid-column: 1;
  grid-row: 1 / span 2;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--sp-3) var(--sp-2);
  border-right: var(--stroke) solid var(--l-outline);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 96%, var(--l-ink));
  overflow-y: auto;
}
.vsr__title {
  margin: 6px 0 4px;
  padding: 0 8px;
  font-size: var(--fs-xs);
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--l-text-dim);
}
.vsr__item {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: calc(var(--touch-target) - 8px);
  padding: 0 8px;
  border: 0;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--l-text);
  font-size: var(--fs-sm);
  text-align: left;
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.vsr__item:hover { background: var(--l-surface-high); }
.vsr__item--on {
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 11%, var(--l-surface));
  color: var(--l-primary);
  font-weight: 600;
}
.vsr__item--sub { padding-left: 22px; }
.vsr__nm { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vsr__count { flex: none; font-size: var(--fs-xs); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.vsr__divider { height: var(--stroke); background: var(--l-outline); margin: 6px; }

/* 系列行：类型列与选中/双击语义 */
.vrow { cursor: pointer; }
.vrow--on { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 9%, var(--l-surface)); }
.vrow__dir {
  flex: 0 0 auto;
  max-width: 140px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
}

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .vhead__h1 { font-size: var(--fs-xl); }
}
/* 系列内分类 chip:分段胶囊 + 数量徽标,避免一排裸文字。 */
.vkind { display: flex; flex-wrap: wrap; gap: var(--sp-2); padding: 0 var(--sp-3) var(--sp-2); }
.vkind--bar {
  flex: none;
  flex-wrap: nowrap;
  gap: 2px;
  margin-left: auto;
  padding: 2px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow-x: auto;
  scrollbar-width: none;
}
.vkind--bar::-webkit-scrollbar { display: none; }
.vkind__chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 24px;
  padding: 0 9px;
  border: var(--stroke) solid transparent;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  white-space: nowrap;
  cursor: pointer;
  transition: color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.vkind__chip:hover { color: var(--l-text); background: var(--l-surface); }
.vkind__chip:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 1px; }
.vkind__chip--on { color: var(--l-on-primary); border-color: var(--l-primary); background: var(--l-primary); }
.vkind__n {
  display: inline-grid;
  place-items: center;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: var(--radius-pill);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-micro);
  font-variant-numeric: tabular-nums;
}
.vkind__chip--on .vkind__n { background: rgb(255 255 255 / 18%); color: var(--l-on-primary); }
</style>
