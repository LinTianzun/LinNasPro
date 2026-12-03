<script setup lang="ts">
// 存储空间分析:概览 / 趋势 / 磁盘健康 / 大文件 / 重复文件 / 巡检 / 自动整理。
// 统一工具栏(存储库筛选 + 刷新 + 导出 CSV),筛选偏好写入 localStorage 记住上次选择。
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import LnMenu from '@/components/ui/LnMenu.vue'
import LnPagination from '@/components/ui/LnPagination.vue'
import DirPickModal from '@/features/browse/DirPickModal.vue'
import FolderPickModal from '@/features/browse/FolderPickModal.vue'
import { rawDownloadUrl, thumbUrl } from '@/api/modules/files'
import { addLib as apiAddLib, updateLib as apiUpdateLib, removeLib as apiRemoveLib } from '@/api/modules/system'
import { useAppStore } from '@/stores/app'
import { useTaskStore } from '@/stores/tasks'
import { useLocalTaskStore } from '@/stores/localTasks'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime, fileIcon, fmtInt } from '@/lib/format'
import { fmtSpeed } from '@/lib/speedmeter'
import { multiAreaChart } from '@/lib/charts'
import { toCsv, downloadCsv } from '@/lib/csv'
import { forecastCapacity, forecastHeadline } from '@/lib/storageForecast'
import { formatAgo, libHealth } from '@/lib/storageHealth'
import { buildStorageActions } from '@/lib/storageActions'
import type { StorageAction } from '@/lib/storageActions'
import { pickKeepPath, selectablePaths } from '@/lib/dupSelection'
import * as st from '@/api/modules/storage'
import type { OrganizeJob, OrganizeRule, OrganizeMatch, OrganizeAction } from '@/api/modules/storage'
import { askConfirm } from '@/lib/confirm'

type RuleDraft = OrganizeRule & { match: Required<OrganizeMatch>; action: Required<OrganizeAction> }

const app = useAppStore()
const tasks = useTaskStore()
const router = useRouter()

const TABS = ['概览', '趋势', '磁盘健康', '大文件', '重复文件', '巡检', '自动整理'] as const
const tab = ref<(typeof TABS)[number]>('概览')

// ---------- 偏好持久化 ----------
const PREF_KEY = 'linnas.storage.prefs'
interface Prefs {
  lib: string
  trendDays: number
  trendMetric: 'bytes' | 'files'
  largeMinMB: number
  largeKind: string
  largeSort: 'size' | 'time' | 'name'
  largeOrder: 'asc' | 'desc'
  largeOlderDays: number
  dupMinMB: number
  dupExclude: string
}
function loadPrefs(): Partial<Prefs> {
  try {
    return JSON.parse(localStorage.getItem(PREF_KEY) || '{}') as Partial<Prefs>
  } catch {
    return {}
  }
}
const saved = loadPrefs()

const libFilter = ref(typeof saved.lib === 'string' ? saved.lib : '')
const trendDays = ref(saved.trendDays === 7 || saved.trendDays === 90 ? saved.trendDays : 30)
const trendMetric = ref<'bytes' | 'files'>(saved.trendMetric === 'files' ? 'files' : 'bytes')
const largeMinMB = ref(typeof saved.largeMinMB === 'number' ? saved.largeMinMB : 100)
const largeKind = ref(typeof saved.largeKind === 'string' ? saved.largeKind : '')
const largeSort = ref<'size' | 'time' | 'name'>(
  saved.largeSort === 'time' || saved.largeSort === 'name' ? saved.largeSort : 'size',
)
const largeOrder = ref<'asc' | 'desc'>(saved.largeOrder === 'asc' ? 'asc' : 'desc')
const largeOlderDays = ref(typeof saved.largeOlderDays === 'number' ? saved.largeOlderDays : 0)
const dupMinMB = ref(typeof saved.dupMinMB === 'number' ? saved.dupMinMB : 1)
const dupExclude = ref(typeof saved.dupExclude === 'string' ? saved.dupExclude : '')

watch([libFilter, trendDays, trendMetric, largeMinMB, largeKind, largeSort, largeOrder, largeOlderDays, dupMinMB, dupExclude], () => {
  const prefs: Prefs = {
    lib: libFilter.value,
    trendDays: trendDays.value,
    trendMetric: trendMetric.value,
    largeMinMB: largeMinMB.value,
    largeKind: largeKind.value,
    largeSort: largeSort.value,
    largeOrder: largeOrder.value,
    largeOlderDays: largeOlderDays.value,
    dupMinMB: dupMinMB.value,
    dupExclude: dupExclude.value,
  }
  try {
    localStorage.setItem(PREF_KEY, JSON.stringify(prefs))
  } catch {
    /* 隐私模式下忽略 */
  }
})

const libOptions = computed(() => [
  { value: '', label: '全部存储库' },
  ...app.enabledLibs.map((l) => ({ value: l.id, label: l.name })),
])
const ruleLibOptions = computed(() => app.enabledLibs.map((l) => ({ value: l.id, label: l.name })))
const kindOptions = [
  { value: '', label: '不限' },
  { value: 'video', label: '视频' },
  { value: 'image', label: '图片' },
  { value: 'audio', label: '音频' },
  { value: 'doc', label: '文档' },
  { value: 'archive', label: '压缩包' },
]
const largeKindOptions = [
  { value: '', label: '全部类型' },
  { value: 'video', label: '视频' },
  { value: 'image', label: '图片' },
  { value: 'audio', label: '音频' },
  { value: 'other', label: '其他' },
]
const minSizeOptions = [
  { value: 0, label: '不限大小' },
  { value: 50, label: '≥ 50 MB' },
  { value: 100, label: '≥ 100 MB' },
  { value: 500, label: '≥ 500 MB' },
  { value: 1024, label: '≥ 1 GB' },
  { value: 5120, label: '≥ 5 GB' },
]
const largeSortOptions = [
  { value: 'size', label: '按大小' },
  { value: 'time', label: '按修改时间' },
  { value: 'name', label: '按名称' },
]
const staleAgeOptions = [
  { value: 0, label: '不限时间' },
  { value: 180, label: '早于 180 天' },
  { value: 365, label: '早于 1 年' },
  { value: 730, label: '早于 2 年' },
]
const groupByOptions = [
  { value: '', label: '不分组' },
  { value: 'ext', label: '按扩展名' },
  { value: 'kind', label: '按类型' },
  { value: 'yearmonth', label: '按年月' },
]

const showLibFilter = computed(() => ['趋势', '磁盘健康', '大文件', '重复文件', '巡检'].includes(tab.value))
const canExport = computed(() => ['磁盘健康', '大文件', '重复文件', '巡检'].includes(tab.value))
const refreshing = ref(false)

// ---- 概览 / 存储库管理 ----
const libOverview = ref<st.OverviewResp | null>(null)
const libsLoading = ref(false)

const libCards = computed(() =>
  app.libs.map((l) => {
    const cap = libOverview.value?.libs.find((x) => x.id === l.id)
    const totalMB = cap?.totalMB ?? 0
    const freeMB = cap?.freeMB ?? 0
    const usedPct = libUsedPct({ totalMB, freeMB })
    const alerts = (libOverview.value?.alerts ?? []).filter((a) => a.libId === l.id)
    const offline = cap?.offline === true
    const readOnly = cap?.readOnly ?? !!l.readOnly
    const health = libHealth({
      usedPct,
      path: l.path,
      alerts,
      disks: healthSummary.value?.disks,
      diskSupported: healthSummary.value?.supported,
      offline,
      readOnly,
    })
    const warnPct = libOverview.value?.spaceWarnPercent ?? 10
    const criticalPct = libOverview.value?.spaceCriticalPercent ?? 3
    return {
      id: l.id,
      name: l.name,
      path: l.path,
      enabled: l.enabled,
      readOnly,
      offline,
      mediaType: cap?.mediaType ?? '',
      files: cap?.files ?? 0,
      bytes: cap?.bytes ?? 0,
      totalMB,
      freeMB,
      usedPct,
      freePct: totalMB > 0 ? Math.round((freeMB / totalMB) * 100) : 0,
      warnPct,
      criticalPct,
      freeBytes: Math.max(0, freeMB) * 1024 * 1024,
      health,
    }
  }),
)

const libTotalBytes = (l: { totalMB: number }) => Math.max(0, l.totalMB) * 1024 * 1024
const libFreeBytes = (l: { freeMB: number }) => Math.max(0, l.freeMB) * 1024 * 1024
function libUsedPct(l: { totalMB: number; freeMB: number }): number {
  const t = libTotalBytes(l)
  if (t <= 0) return 0
  return Math.min(100, Math.round(((t - libFreeBytes(l)) / t) * 100))
}

async function loadLibsOverview() {
  libsLoading.value = true
  try {
    libOverview.value = await st.overview()
    stvSample()
    if (app.libs.length === 0) await app.refreshLibs()
    try {
      healthSummary.value = await st.disksHealth('libs')
    } catch {
      /* 磁盘健康为可选信息,失败不阻塞概览 */
    }
    try {
      dups.value = await st.dupStatus()
    } catch {
      /* 重复文件摘要为可选信息,失败不阻塞概览 */
    }
    await loadBreakdown()
    await loadStalePreview()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取存储库失败', 'err')
  } finally {
    libsLoading.value = false
  }
}

// 存储库卡片操作菜单
const libMenuId = ref('')
function libMenuItems() {
  return [
    { key: 'browse', label: '浏览文件', icon: 'folder' },
    { key: 'settings', label: '存储库设置', icon: 'settings' },
    { key: 'remove', label: '移除存储库', icon: 'trash', danger: true },
  ]
}
function onLibMenu(l: { id: string; name: string; path: string; readOnly: boolean; enabled: boolean }, key: string) {
  if (key === 'browse') router.push(`/browse?lib=${l.id}`)
  else if (key === 'settings') openRename(l)
  else if (key === 'remove') void removeLibrary(l)
}

// 添加存储库:选服务器目录 → 自定义库名
const addPickOpen = ref(false)
const addNameOpen = ref(false)
const addPath = ref('')
const addName = ref('')
const addBusy = ref(false)

function openAddLib() {
  addPickOpen.value = true
}
function onAddPathPicked(p: string) {
  addPath.value = p
  addPickOpen.value = false
  addName.value = p.split(/[\\/]/).filter(Boolean).pop() ?? ''
  addNameOpen.value = true
}
async function confirmAddLib() {
  const path = addPath.value.trim()
  if (!path || addBusy.value) return
  addBusy.value = true
  try {
    await apiAddLib(addName.value.trim() || path.split(/[\\/]/).filter(Boolean).pop() || '新目录', path)
    addNameOpen.value = false
    addPath.value = ''
    addName.value = ''
    toast('存储库已添加', 'ok')
    await app.refreshLibs()
    await loadLibsOverview()
  } catch (e) {
    toast(e instanceof Error ? e.message : '添加失败', 'err')
  } finally {
    addBusy.value = false
  }
}

// 存储库设置:库名 / 目录 / 只读
const renameOpen = ref(false)
const renameTarget = ref<{ id: string; name: string; path: string; readOnly: boolean; enabled: boolean } | null>(null)
const renameName = ref('')
const renamePath = ref('')
const renameReadOnly = ref(false)
const settingsPickOpen = ref(false)
const renameBusy = ref(false)

function openRename(l: { id: string; name: string; path: string; readOnly: boolean; enabled: boolean }) {
  renameTarget.value = { id: l.id, name: l.name, path: l.path, readOnly: l.readOnly, enabled: l.enabled }
  renameName.value = l.name
  renamePath.value = l.path
  renameReadOnly.value = l.readOnly
  renameOpen.value = true
}
function onSettingsPathPicked(p: string) {
  renamePath.value = p
  settingsPickOpen.value = false
}
async function confirmRename() {
  const t = renameTarget.value
  const name = renameName.value.trim()
  if (!t || !name || renameBusy.value) return
  renameBusy.value = true
  try {
    await apiUpdateLib(t.id, {
      name,
      path: renamePath.value.trim() || t.path,
      readOnly: renameReadOnly.value,
      enabled: t.enabled,
    })
    renameOpen.value = false
    toast('存储库设置已更新', 'ok')
    await app.refreshLibs()
    await loadLibsOverview()
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    renameBusy.value = false
  }
}

async function removeLibrary(l: { id: string; name: string }) {
  if (!await askConfirm(`移除存储库「${l.name}」?\n仅从列表取消注册,不会删除磁盘上的任何文件。`)) return
  try {
    await apiRemoveLib(l.id)
    toast('存储库已移除', 'ok')
    await app.refreshLibs()
    await loadLibsOverview()
  } catch (e) {
    toast(e instanceof Error ? e.message : '移除失败', 'err')
  }
}

/** 概览统计:总容量 / 已用 / 可用 / 文件数。 */
const overviewStats = computed(() => {
  const libs = libOverview.value?.libs ?? []
  const total = libs.reduce((a, l) => a + Math.max(0, l.totalMB) * 1024 * 1024, 0)
  const free = libs.reduce((a, l) => a + Math.max(0, l.freeMB) * 1024 * 1024, 0)
  const files = libs.reduce((a, l) => a + (l.files ?? 0), 0)
  return { total, used: Math.max(0, total - free), free, files }
})
const overviewUsedPct = computed(() => {
  const t = overviewStats.value.total
  if (t <= 0) return 0
  return Math.min(100, Math.round((overviewStats.value.used / t) * 100))
})

/** 页头副标题:各库「已用 / 总量」+ 合计 + 可用 + 索引文件数(全部来自概览接口)。 */


// ---- 概览:磁盘健康摘要(最多两行) ----
const healthSummary = ref<st.DiskHealthResp | null>(null)

// 概览增强:空间构成(按顶层目录 / 文件类型) / 快捷状态 / 最近活动 / 未读告警
const KIND_META: Record<string, { label: string; icon: string; color: string }> = {
  video: { label: '视频', icon: 'video', color: 'var(--l-primary)' },
  image: { label: '图片', icon: 'image', color: 'var(--l-success)' },
  audio: { label: '音频', icon: 'music', color: 'var(--l-amber)' },
  other: { label: '其他文件', icon: 'file', color: '#8B5CF6' },
}
const breakGroup = ref<'dir' | 'kind'>('dir')
const breakdown = ref<st.BreakdownResp | null>(null)
const breakdownLoading = ref(false)
// 二级下钻:展开中的目录与已加载的子级数据(按目录 key 缓存)。
const expandedDirs = ref<Record<string, boolean>>({})
const dirChildren = ref<Record<string, st.BreakdownResp | null>>({})
const dirLoading = ref<Record<string, boolean>>({})

interface BreakRow {
  key: string
  libId: string
  name: string
  bytes: number
  files: number
  icon: string
  color: string
  pct: number
  depth: number
  expandable: boolean
  open: boolean
}

const breakRows = computed<BreakRow[]>(() => {
  const resp = breakdown.value
  if (!resp || resp.group !== breakGroup.value) return []
  const total = Math.max(0, resp.totalBytes)
  const isDir = breakGroup.value === 'dir'
  const rows: BreakRow[] = []
  for (const it of resp.items) {
    const meta = isDir ? { label: it.name, icon: 'folder', color: 'var(--l-primary)' } : (KIND_META[it.key] ?? KIND_META.other)
    const open = isDir && !!expandedDirs.value[it.key]
    rows.push({
      key: it.key,
      libId: it.libId ?? '',
      name: isDir ? meta.label : meta.label,
      bytes: it.bytes,
      files: it.files,
      icon: meta.icon,
      color: meta.color,
      pct: total > 0 ? Math.max(1, Math.round((it.bytes / total) * 100)) : 0,
      depth: 0,
      expandable: isDir && it.dir,
      open,
    })
    if (!open) continue
    const child = dirChildren.value[it.key]
    if (!child) continue
    const childTotal = Math.max(1, child.totalBytes)
    for (const c of child.items) {
      rows.push({
        key: c.key,
        libId: c.libId ?? it.libId ?? '',
        name: c.name,
        bytes: c.bytes,
        files: c.files,
        icon: 'folder',
        color: meta.color,
        pct: Math.max(1, Math.round((c.bytes / childTotal) * 100)),
        depth: 1,
        expandable: false,
        open: false,
      })
    }
  }
  return rows
})
/** 超出 top N 之后剩余的目录 / 类型,汇总成一行提示。 */
const breakRest = computed(() => {
  const resp = breakdown.value
  if (!resp || resp.group !== breakGroup.value) return null
  const shown = resp.items.reduce((a, i) => a + i.bytes, 0)
  const count = resp.count - resp.items.length
  const bytes = resp.totalBytes - shown
  return count > 0 && bytes > 0 ? { count, bytes } : null
})
async function loadBreakdown() {
  breakdownLoading.value = true
  expandedDirs.value = {}
  dirChildren.value = {}
  try {
    breakdown.value = await st.storageBreakdown(breakGroup.value)
  } catch {
    breakdown.value = null
  } finally {
    breakdownLoading.value = false
  }
}
watch(breakGroup, () => {
  void loadBreakdown()
})
/** 展开 / 收起某个目录;首次展开才请求子级数据。 */
async function toggleDir(key: string) {
  if (expandedDirs.value[key]) {
    expandedDirs.value = { ...expandedDirs.value, [key]: false }
    return
  }
  expandedDirs.value = { ...expandedDirs.value, [key]: true }
  if (dirChildren.value[key] !== undefined) return
  dirLoading.value = { ...dirLoading.value, [key]: true }
  try {
    const r = await st.storageBreakdown('dir', '', key)
    dirChildren.value = { ...dirChildren.value, [key]: r }
  } catch {
    dirChildren.value = { ...dirChildren.value, [key]: null }
  } finally {
    dirLoading.value = { ...dirLoading.value, [key]: false }
  }
}
/** 按目录时跳到对应文件夹浏览;按类型时沿用「大文件按类型筛选」。 */
function onBreakRow(r: { key: string; libId: string }) {
  if (breakGroup.value === 'kind') {
    drillKind(r.key)
    return
  }
  if (r.libId) void router.push(`/browse?lib=${r.libId}&path=${encodeURIComponent(r.key)}`)
}
const overviewQuick = computed(() => {
  const o = libOverview.value
  return [
    { label: '回收站', value: `${o?.trash?.count ?? 0} 项`, sub: fmtSize(o?.trash?.bytes ?? 0), icon: 'trash', tab: '大文件' },
    { label: '分享链接', value: `${o?.shares?.count ?? 0} 条`, sub: '对外分享中', icon: 'link', tab: '概览' },
    { label: '已登记设备', value: `${o?.devices?.count ?? 0} 台`, sub: '访问控制', icon: 'smartphone', tab: '概览' },
    { label: '未读告警', value: `${o?.unreadAlerts ?? 0} 条`, sub: o?.index?.scanning ? '索引进行中' : '索引空闲', icon: 'info', tab: '概览' },
  ]
})
const overviewRecent = computed(() => (libOverview.value?.recent ?? []).slice(0, 6))
const alertsExpanded = ref(false)
const overviewAlerts = computed(() => {
  const all = libOverview.value?.alerts ?? []
  return alertsExpanded.value ? all : all.slice(0, 4)
})
const overviewIndex = computed(() => libOverview.value?.index ?? null)
const indexScanAgo = computed(() => formatAgo(overviewIndex.value?.lastScan ?? 0))
/** 最近扫描的可读标签:未启用 / 扫描中 / 尚未扫描都给明确文案,避免只显示破折号 */
const indexScanLabel = computed(() => {
  const idx = overviewIndex.value
  if (!idx) return '未启用'
  if (idx.scanning) return '扫描中…'
  return idx.lastScan ? indexScanAgo.value : '尚未扫描'
})
const unreadAlertsLabel = computed(() => {
  const n = libOverview.value?.unreadAlerts ?? 0
  return n > 0 ? `${n} 条未读` : '全部已读'
})

// ---- 概览:长期未访问(>1 年未修改)预览,带缩略图 ----
const STALE_DAYS = 365
const stalePreview = ref<st.LargeResp | null>(null)
const staleLoading = ref(false)
async function loadStalePreview() {
  staleLoading.value = true
  try {
    stalePreview.value = await st.storageLarge({ olderThanDays: STALE_DAYS, sort: 'time', order: 'asc', limit: 8 })
  } catch {
    stalePreview.value = null
  } finally {
    staleLoading.value = false
  }
}
const staleItems = computed(() => (stalePreview.value?.items ?? []).filter((i) => i.libId && i.path))
function staleThumb(it: st.LargeItem): string {
  return thumbUrl(it.path, 240)
}
function staleHasThumb(it: st.LargeItem): boolean {
  return it.kind === 'image' || it.kind === 'video'
}
/** 打开文件所在目录(浏览页不定位到文件本身,避免依赖额外参数)。 */
function openStale(it: st.LargeItem) {
  const parent = it.path.slice(0, it.path.lastIndexOf('/')) || `/${it.libId}`
  void router.push(`/browse?lib=${it.libId}&path=${encodeURIComponent(parent)}`)
}
function gotoStaleList() {
  largeKind.value = ''
  largeMinMB.value = 0
  largeOlderDays.value = STALE_DAYS
  largeSort.value = 'time'
  largeOrder.value = 'asc'
  largePage.value = 1
  switchTab('大文件')
}

// ---- 概览:建议操作(按真实数据生成,全部正常时为空) ----
const storageActions = computed<StorageAction[]>(() =>
  buildStorageActions({
    trashCount: libOverview.value?.trash?.count ?? 0,
    trashBytes: libOverview.value?.trash?.bytes ?? 0,
    dupScanned: !!dups.value && (dups.value.scannedAt != null || (dups.value.groups?.length ?? 0) > 0),
    dupGroups: dups.value?.candidateGroups ?? dups.value?.groups?.length ?? 0,
    dupWastedBytes: dups.value?.wastedBytes ?? 0,
    libs: libCards.value.map((l) => ({ id: l.id, name: l.name, usedPct: l.usedPct, freeBytes: l.freeBytes })),
    unreadAlerts: libOverview.value?.unreadAlerts ?? 0,
    staleCount: stalePreview.value?.total ?? 0,
    staleBytes: stalePreview.value?.totalSize ?? 0,
  }),
)
function actionIcon(kind: StorageAction['kind']): string {
  switch (kind) {
    case 'trash':
      return 'trash'
    case 'duplicates':
      return 'copy'
    case 'library':
      return 'drive'
    case 'alerts':
      return 'info'
    case 'stale':
      return 'archive'
  }
}
function runAction(a: StorageAction) {
  switch (a.kind) {
    case 'trash':
      void router.push('/trash')
      break
    case 'duplicates':
      switchTab('重复文件')
      break
    case 'library':
      if (a.libId) void router.push(`/browse?lib=${a.libId}`)
      break
    case 'alerts':
      alertsExpanded.value = true
      requestAnimationFrame(() => document.getElementById('stv-alerts')?.scrollIntoView({ behavior: 'smooth', block: 'center' }))
      break
    case 'stale':
      gotoStaleList()
      break
  }
}

// ---- 趋势 ----
const TREND_COLORS = ['var(--l-primary)', 'var(--l-success)', 'var(--l-amber)', 'var(--l-danger)', '#8B5CF6', '#0EA5E9', '#F97316', '#14B8A6']
const trendResp = ref<st.TrendResp | null>(null)
const trendSvg = ref('')
const trendLoading = ref(false)
const trendLegend = computed(() =>
  (trendResp.value?.libs ?? []).map((l, i) => ({ name: l.name || l.id, color: TREND_COLORS[i % TREND_COLORS.length] })),
)
const trendHasData = computed(() => (trendResp.value?.libs ?? []).some((l) => l.points.length > 0))
const trendDelta = computed(() => {
  const pts = trendResp.value?.total?.points ?? []
  if (pts.length < 2) return 0
  return trendMetric.value === 'bytes' ? pts[pts.length - 1].bytes - pts[0].bytes : pts[pts.length - 1].files - pts[0].files
})
const trendDeltaLabel = computed(() => {
  const d = trendDelta.value
  if (d === 0) return '区间持平'
  const word = trendMetric.value === 'bytes' ? fmtSize(Math.abs(d)) : `${fmtInt(Math.abs(d))} 个`
  return d > 0 ? `区间增长 ${word}` : `区间减少 ${word}`
})
const trendPointCount = computed(() => trendResp.value?.total?.points?.length ?? 0)
const trendLatest = computed(() => {
  const pts = trendResp.value?.total?.points ?? []
  const p = pts[pts.length - 1]
  return p ? (trendMetric.value === 'bytes' ? fmtSize(p.bytes) : `${fmtInt(p.files)} 个`) : '—'
})
const trendWeekDelta = computed(() => {
  const t = trendResp.value?.total
  if (!t || t.weekDeltaBytes == null) return '—'
  const d = t.weekDeltaBytes
  if (d === 0) return '持平'
  return `${d > 0 ? '+' : '-'}${fmtSize(Math.abs(d))}${t.weekDeltaPct != null ? ` (${d > 0 ? '+' : '-'}${Math.abs(t.weekDeltaPct).toFixed(1)}%)` : ''}`
})
const trendLibRows = computed(() => {
  const rows = trendResp.value?.libs ?? []
  const latestTotal = rows.reduce((a, l) => {
    const p = l.points[l.points.length - 1]
    return a + (p?.bytes ?? 0)
  }, 0)
  return rows.map((l, i) => {
    const first = l.points[0]
    const last = l.points[l.points.length - 1]
    const delta = last && first ? last.bytes - first.bytes : 0
    return {
      id: l.id,
      name: l.name || l.id,
      color: TREND_COLORS[i % TREND_COLORS.length],
      latest: last ? last.bytes : 0,
      files: last?.files ?? 0,
      delta,
      share: latestTotal > 0 && last ? Math.round((last.bytes / latestTotal) * 100) : 0,
      points: l.points.length,
    }
  })
})
/** 容量预测:用当前趋势总容量点估算日均增长与写满日期。 */
const forecast = computed(() =>
  forecastCapacity(trendResp.value?.total?.points ?? [], overviewStats.value.total, overviewStats.value.used, {
    windowDays: trendDays.value,
    now: Math.floor(Date.now() / 1000),
  }),
)
const forecastText = computed(() => forecastHeadline(forecast.value))

// ---- 磁盘健康 ----
const health = ref<st.DiskHealthResp | null>(null)
const healthStats = computed(() => {
  const disks = health.value?.disks ?? []
  const totalGB = disks.reduce((a, d) => a + (d.totalGB || 0), 0)
  const freeGB = disks.reduce((a, d) => a + (d.freeGB || 0), 0)
  const healthy = disks.filter((d) => d.healthStatus === 'Healthy').length
  return { count: disks.length, healthy, totalGB, freeGB, usedPct: totalGB > 0 ? Math.round(((totalGB - freeGB) / totalGB) * 100) : 0 }
})
function diskUsedPct(d: { totalGB: number; freeGB: number }): number {
  if (d.totalGB <= 0) return 0
  return Math.min(100, Math.round(((d.totalGB - d.freeGB) / d.totalGB) * 100))
}

// ---- 大文件 ----
const large = ref<st.LargeItem[]>([])
const largeTotal = ref(0)
const largeTotalSize = ref(0)
const largePage = ref(1)
const largePageSize = ref(50)
const largeSelected = ref<string[]>([])
const largeLoading = ref(false)

// ---- 重复文件 ----
const dups = ref<st.DupStatus | null>(null)
const dupKeep = ref<Record<number, string>>({})
const dupSelected = ref<string[]>([])

// ---- 巡检 ----
const patrol = ref<st.PatrolStatus | null>(null)
const patrolHistory = ref<st.PatrolHistoryItem[]>([])

// ---- 自动整理 ----
const rules = ref<OrganizeRule[]>([])
const jobs = ref<OrganizeJob[]>([])
const orgStatus = ref<{ running: boolean; done?: number; total?: number; moved?: number } | null>(null)
const ruleEditorOpen = ref(false)
const ruleDraft = ref<(OrganizeRule & { match: Required<OrganizeMatch>; action: Required<OrganizeAction> }) | null>(null)
const previewOpen = ref(false)
const previewItems = ref<{ path: string; dest: string; conflict: boolean }[]>([])
const rulePreviews = ref<Record<string, number>>({})
const jobPage = ref(1)
const jobPageSize = ref(10)

// ---- 批量清理确认 ----
const cleanupOpen = ref(false)
const cleanupBusy = ref(false)
const cleanupKind = ref<'large' | 'dup'>('large')
/** 批量清理进度,让用户能确认清理正在执行 / 已完成多少。 */
const cleanupDone = ref(0)

async function loadTab(t: (typeof TABS)[number]) {
  refreshing.value = true
  try {
    if (t === '概览') await loadLibsOverview()
    if (t === '趋势') await loadTrend()
    if (t === '磁盘健康') await loadHealth()
    if (t === '大文件') await loadLarge()
    if (t === '重复文件') await loadDup()
    if (t === '巡检') await loadPatrol()
    if (t === '自动整理') await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '加载失败', 'err')
  } finally {
    refreshing.value = false
  }
}

function switchTab(t: (typeof TABS)[number]) {
  tab.value = t
  void loadTab(t)
}

function refreshCurrent() {
  void loadTab(tab.value)
}

function onLibFilterChange() {
  largePage.value = 1
  dupKeep.value = {}
  dupSelected.value = []
  void loadTab(tab.value)
}

// 趋势
async function loadTrend() {
  trendLoading.value = true
  try {
    const r = await st.storageTrend(trendDays.value, libFilter.value)
    trendResp.value = r
    const series = r.libs.map((l, i) => ({
      name: l.name || l.id,
      color: TREND_COLORS[i % TREND_COLORS.length],
      points: l.points.map((p) => ({ t: p.t, v: trendMetric.value === 'bytes' ? p.bytes : p.files })),
    }))
    trendSvg.value = multiAreaChart(series, { unit: trendMetric.value })
  } finally {
    trendLoading.value = false
  }
}
function setTrendDays(d: number) {
  trendDays.value = d
  void loadTrend()
}
function setTrendMetric(m: 'bytes' | 'files') {
  trendMetric.value = m
  void loadTrend()
}

// 磁盘健康
async function loadHealth() {
  try {
    health.value = await st.disksHealth(libFilter.value || 'libs')
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取磁盘健康失败', 'err')
  }
}

// 大文件
async function loadLarge() {
  largeLoading.value = true
  try {
    const r = await st.storageLarge({
      lib: libFilter.value,
      kind: largeKind.value,
      minSizeMB: largeMinMB.value,
      olderThanDays: largeOlderDays.value || undefined,
      sort: largeSort.value,
      order: largeOrder.value,
      limit: largePageSize.value,
      offset: (largePage.value - 1) * largePageSize.value,
    })
    large.value = r.items
    largeTotal.value = r.total
    largeTotalSize.value = r.totalSize
    const visible = new Set(r.items.map((i) => i.path))
    largeSelected.value = largeSelected.value.filter((p) => visible.has(p))
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取大文件失败', 'err')
  } finally {
    largeLoading.value = false
  }
}
function reloadLarge() {
  largePage.value = 1
  void loadLarge()
}
/** 从概览的类型构成下钻到大文件,并预设类型与「从大到小」排序。 */
function drillKind(key: string) {
  if (key === 'dir') return
  largeKind.value = key
  largeSort.value = 'size'
  largeOrder.value = 'desc'
  largePage.value = 1
  switchTab('大文件')
}
function clearLargeKind() {
  largeKind.value = ''
  reloadLarge()
}
function onLargePage(p: number) {
  largePage.value = p
  void loadLarge()
}
function onLargePageSize(n: number) {
  largePageSize.value = n
  largePage.value = 1
  void loadLarge()
}
function toggleLargeOrder() {
  largeOrder.value = largeOrder.value === 'desc' ? 'asc' : 'desc'
  reloadLarge()
}
const largeAllSelected = computed(
  () => large.value.length > 0 && large.value.every((i) => largeSelected.value.includes(i.path)),
)
function toggleLarge(path: string) {
  largeSelected.value = largeSelected.value.includes(path)
    ? largeSelected.value.filter((p) => p !== path)
    : [...largeSelected.value, path]
}
function toggleLargeAll() {
  if (largeAllSelected.value) largeSelected.value = []
  else largeSelected.value = large.value.map((i) => i.path)
}
const largeSelectedBytes = computed(() =>
  large.value.filter((i) => largeSelected.value.includes(i.path)).reduce((a, i) => a + i.size, 0),
)
const largePct = computed(() => {
  const used = overviewStats.value.used
  if (used <= 0) return 0
  return Math.min(100, Math.round((largeTotalSize.value / used) * 100))
})

async function deleteLarge(item: st.LargeItem) {
  if (!await askConfirm(`把「${item.name}」移入回收站?`)) return
  try {
    const { remove } = await import('@/api/modules/files')
    await remove(item.path)
    toast('已移入回收站', 'ok')
    await loadLarge()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

// 重复文件
const dupLoading = ref(false)
async function loadDup() {
  dupLoading.value = true
  try {
    dups.value = await st.dupStatus()
    if (dups.value.scanning) void pollDup()
  } finally {
    dupLoading.value = false
  }
}
const dupGroups = computed(() => (dups.value?.groups ?? []).filter((g) => Array.isArray(g.files) && g.files.length > 0))
const dupFileTotal = computed(() => dupGroups.value.reduce((a, g) => a + g.files.length, 0))
const dupScanPct = computed(() => {
  const p = dups.value?.progress
  if (!p || p.total <= 0) return 0
  return Math.min(100, Math.round((p.done / p.total) * 100))
})
const dupTotalWaste = computed(() =>
  dups.value?.wastedBytes != null
    ? dups.value.wastedBytes
    : dupGroups.value.reduce((a, g) => a + g.size * (g.files.length - 1), 0),
)
function keptPath(i: number, g: st.DupGroup): string {
  return dupKeep.value[i] ?? pickKeepPath(g.files)
}
function setKeep(i: number, path: string) {
  dupKeep.value = { ...dupKeep.value, [i]: path }
  dupSelected.value = dupSelected.value.filter((p) => p !== path)
}
function toggleDup(path: string) {
  dupSelected.value = dupSelected.value.includes(path)
    ? dupSelected.value.filter((p) => p !== path)
    : [...dupSelected.value, path]
}
function selectRest(i: number, g: st.DupGroup) {
  const keep = keptPath(i, g)
  const paths = selectablePaths(g.files, keep)
  const allSelected = paths.length > 0 && paths.every((p) => dupSelected.value.includes(p))
  dupSelected.value = allSelected
    ? dupSelected.value.filter((p) => !paths.includes(p))
    : Array.from(new Set([...dupSelected.value, ...paths]))
}
/** 全部重复项(排除每组保留项)。 */
const dupAllSelectable = computed(() =>
  dupGroups.value.flatMap((g, i) => selectablePaths(g.files, keptPath(i, g))),
)
const dupAllSelected = computed(
  () =>
    dupAllSelectable.value.length > 0 &&
    dupAllSelectable.value.every((p) => dupSelected.value.includes(p)),
)
function toggleAllDup() {
  dupSelected.value = dupAllSelected.value ? [] : Array.from(new Set(dupAllSelectable.value))
}
const dupSelectedBytes = computed(() => {
  let sum = 0
  for (const g of dupGroups.value) {
    for (const it of g.files) if (dupSelected.value.includes(it.path)) sum += it.size
  }
  return sum
})

let dupTimer: number | null = null
async function pollDup() {
  if (dupTimer !== null) window.clearTimeout(dupTimer)
  dupTimer = window.setTimeout(async () => {
    if (tab.value !== '重复文件') return
    try {
      dups.value = await st.dupStatus()
      if (dups.value?.scanning) void pollDup()
    } catch {
      /* 忽略 */
    }
  }, 2000)
}
async function startDupScan() {
  const exclude = dupExclude.value
    .split(/[,，\n]/)
    .map((s) => s.trim())
    .filter(Boolean)
  dupKeep.value = {}
  dupSelected.value = []
  try {
    const r = await st.dupScan({ lib: libFilter.value, minSizeMB: dupMinMB.value, exclude })
    toast(r.busy ? '已有扫描在进行中' : '重复文件扫描已开始(抽样哈希,清理前请人工确认)', r.busy ? 'info' : 'ok')
    dups.value = await st.dupStatus()
    void pollDup()
  } catch (e) {
    toast(e instanceof Error ? e.message : '启动扫描失败', 'err')
  }
}

// 巡检
const patrolLoading = ref(false)
async function loadPatrol() {
  patrolLoading.value = true
  try {
    const [s, h] = await Promise.all([st.patrolStatus(), st.patrolLast()])
    patrol.value = s
    patrolHistory.value = h.items
    if (s.running) void pollPatrol()
  } finally {
    patrolLoading.value = false
  }
}
const patrolGroups = computed(() => {
  const p = patrol.value
  if (!p) return [] as { title: string; items: st.PatrolItem[]; tone: string }[]
  return [
    { title: '内容已变化', items: p.changed, tone: 'warn' },
    { title: '文件缺失', items: p.missing, tone: 'bad' },
    { title: '读取失败', items: p.failed, tone: 'bad' },
  ].filter((g) => g.items.length > 0)
})
const patrolHasResult = computed(() => patrolGroups.value.length > 0)
const patrolPct = computed(() => {
  const p = patrol.value
  if (!p || p.total <= 0) return 0
  return Math.min(100, Math.round((p.done / p.total) * 100))
})
const patrolClean = computed(() => {
  const p = patrol.value
  return !!p && !p.running && p.finishedAt > 0 && !patrolHasResult.value && !p.lastError
})

// 自动整理 / 巡检都是长任务,登记到任务中心做汇总展示(启停仍在本页)。
const localTasks = useLocalTaskStore()

function syncOrganizeTask(status: { running: boolean; total?: number; done?: number; current?: string; kind?: string } | null): void {
  if (status?.running) {
    const pct = status.total && status.total > 0 ? ((status.done ?? 0) / status.total) * 100 : undefined
    localTasks.upsert({
      id: 'organize',
      kind: 'organize',
      title: '自动整理',
      detail: status.total ? `${status.done ?? 0}/${status.total} 项` : status.current || status.kind || '',
      percent: pct,
    })
    return
  }
  localTasks.remove('organize')
}

function syncPatrolTask(status: { running: boolean; mode?: string; done?: number; total?: number; current?: string } | null): void {
  if (status?.running) {
    const pct = status.total && status.total > 0 ? ((status.done ?? 0) / status.total) * 100 : undefined
    localTasks.upsert({
      id: 'patrol',
      kind: 'other',
      title: status.mode === 'deep' ? '深度校验巡检' : '快速巡检',
      detail: status.total ? `${status.done ?? 0}/${status.total} 项` : status.current || '',
      percent: pct,
    })
    return
  }
  localTasks.remove('patrol')
}

let patrolTimer: number | null = null
async function pollPatrol() {
  if (patrolTimer !== null) window.clearTimeout(patrolTimer)
  patrolTimer = window.setTimeout(async () => {
    if (tab.value !== '巡检') return
    try {
      patrol.value = await st.patrolStatus()
      syncPatrolTask(patrol.value)
      if (patrol.value?.running) void pollPatrol()
      else patrolHistory.value = (await st.patrolLast()).items
    } catch {
      /* 忽略 */
    }
  }, 1500)
}
async function startPatrol(mode: 'quick' | 'deep') {
  try {
    await st.patrolStart(mode, libFilter.value)
    toast(`校验巡检已启动(${mode === 'quick' ? '快速' : '深度'})`, 'info')
    patrol.value = await st.patrolStatus()
    syncPatrolTask(patrol.value)
    void pollPatrol()
  } catch (e) {
    toast(e instanceof Error ? e.message : '启动巡检失败', 'err')
  }
}
async function cancelPatrol() {
  try {
    await st.patrolCancel()
    toast('已请求取消', 'info')
    patrol.value = await st.patrolStatus()
    void pollPatrol()
  } catch (e) {
    toast(e instanceof Error ? e.message : '取消失败', 'err')
  }
}

// 自动整理
const orgLoading = ref(false)
async function loadOrg() {
  orgLoading.value = true
  try {
    const [r1, r2, r3] = await Promise.all([st.organizeRules(), st.organizeJobs(), st.organizeStatus()])
    rules.value = r1.rules ?? []
    jobs.value = r2.items ?? []
    orgStatus.value = r3
    syncOrganizeTask(r3)
    if ((jobPage.value - 1) * jobPageSize.value >= jobs.value.length) jobPage.value = 1
    if (r3.running) setTimeout(() => tab.value === '自动整理' && loadOrg(), 1500)
  } catch (e) {
    toast(e instanceof Error ? e.message : '加载自动整理失败', 'err')
  } finally {
    orgLoading.value = false
  }
}
const allRulesEnabled = computed(() => rules.value.length > 0 && rules.value.every((r) => r.enabled))
async function toggleAllRules() {
  const next = !allRulesEnabled.value
  try {
    await Promise.all(rules.value.map((r) => st.organizeUpdateRule({ ...r, enabled: next })))
    toast(next ? '已启用全部规则' : '已停用全部规则', 'ok')
    await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}
const jobPageItems = computed(() => jobs.value.slice((jobPage.value - 1) * jobPageSize.value, jobPage.value * jobPageSize.value))
function onJobPage(p: number) {
  jobPage.value = p
}
function onJobPageSize(n: number) {
  jobPageSize.value = n
  jobPage.value = 1
}

function normalizeDraft(r: OrganizeRule): RuleDraft {
  return {
    ...JSON.parse(JSON.stringify(r)),
    match: { pathPrefix: '', nameContains: '', exts: [], kind: '', minSizeMB: 0, maxSizeMB: 0, olderThanDays: 0, ...r.match },
    action: { groupBy: '', ...r.action },
  } as RuleDraft
}

function newRule() {
  ruleDraft.value = normalizeDraft({
    id: '',
    name: '新规则',
    enabled: true,
    libId: app.enabledLibs[0]?.id ?? '',
    match: {},
    action: { moveTo: '' },
  })
  ruleEditorOpen.value = true
}
function editRule(r: OrganizeRule) {
  ruleDraft.value = normalizeDraft(r)
  ruleEditorOpen.value = true
}
function setDraftExts(v: string) {
  if (!ruleDraft.value) return
  ruleDraft.value.match.exts = v.split(',').map((s) => s.trim()).filter(Boolean)
}
function setDraftOlder(v: string) {
  if (!ruleDraft.value) return
  ruleDraft.value.match.olderThanDays = Number(v) || 0
}

async function previewRule() {
  if (!ruleDraft.value) return
  try {
    const r = await st.organizePreview(ruleDraft.value)
    previewItems.value = r.items ?? []
    previewOpen.value = true
  } catch (e) {
    toast(e instanceof Error ? e.message : '预览失败', 'err')
  }
}

/** 试运行:只统计命中数,不打开详情弹窗(用于表格里的快速确认)。 */
async function previewRuleCount(r: OrganizeRule) {
  try {
    const res = await st.organizePreview(r)
    rulePreviews.value = { ...rulePreviews.value, [r.id]: res.total }
    toast(`「${r.name}」命中 ${res.total} 个文件${res.total > 0 ? '(执行前请再次确认)' : ''}`, 'info')
  } catch (e) {
    toast(e instanceof Error ? e.message : '试运行失败', 'err')
  }
}

async function saveRule() {
  if (!ruleDraft.value) return
  const draft = ruleDraft.value
  if (!draft.name.trim()) {
    toast('请填写规则名称', 'info')
    return
  }
  if (!draft.libId) {
    toast('请选择存储库', 'info')
    return
  }
  if (!draft.action.moveTo.trim()) {
    toast('请填写目标目录', 'info')
    return
  }
  try {
    if (draft.id) await st.organizeUpdateRule(draft)
    else await st.organizeCreateRule(draft)
    toast('规则已保存', 'ok')
    ruleEditorOpen.value = false
    await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  }
}

async function toggleRule(r: OrganizeRule) {
  try {
    await st.organizeUpdateRule({ ...r, enabled: !r.enabled })
    await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

async function deleteRule(r: OrganizeRule) {
  if (!await askConfirm(`删除规则「${r.name}」?\n只删除规则,不会移动或删除任何文件。`)) return
  try {
    await st.organizeDeleteRule(r.id)
    toast('规则已删除', 'ok')
    await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

async function runRule(r: OrganizeRule) {
  if (!await askConfirm(`执行「${r.name}」?执行前会移动命中的文件(不删除),可用撤销回搬。`)) return
  try {
    await st.organizeRun(r.id)
    toast('整理任务已开始', 'info')
    await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '执行失败', 'err')
  }
}

async function undoJob(j: OrganizeJob) {
  if (!await askConfirm(`撤销作业「${j.ruleName}」?\n将按日志倒序把文件搬回原位置;原位置被占用时会跳过。`)) return
  try {
    await st.organizeUndo(j.jobId)
    toast('撤销任务已开始', 'info')
    await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '撤销失败', 'err')
  }
}

// 批量清理(大文件 / 重复文件共用)
const cleanupPaths = computed(() => (cleanupKind.value === 'large' ? largeSelected.value : dupSelected.value))
const cleanupBytes = computed(() => (cleanupKind.value === 'large' ? largeSelectedBytes.value : dupSelectedBytes.value))
function askCleanup(kind: 'large' | 'dup') {
  if ((kind === 'large' ? largeSelected.value : dupSelected.value).length === 0) {
    toast('请先勾选要清理的文件', 'info')
    return
  }
  cleanupKind.value = kind
  cleanupDone.value = 0
  cleanupOpen.value = true
}
async function runCleanup() {
  if (cleanupBusy.value) return
  cleanupBusy.value = true
  cleanupDone.value = 0
  const { remove } = await import('@/api/modules/files')
  let ok = 0
  let fail = 0
  let firstErr = ''
  for (const p of cleanupPaths.value) {
    try {
      await remove(p)
      ok++
    } catch (e) {
      fail++
      if (!firstErr) firstErr = e instanceof Error ? e.message : String(e)
    } finally {
      cleanupDone.value++
    }
  }
  const wasDup = cleanupKind.value === 'dup'
  cleanupBusy.value = false
  cleanupOpen.value = false
  if (wasDup) {
    dupSelected.value = []
    // 服务端已在删除时同步剔除结果中的路径,这里重新读取即可立即看到清理效果。
    dups.value = await st.dupStatus()
    dupKeep.value = {}
  } else {
    largeSelected.value = []
    await loadLarge()
  }
  const left = wasDup ? `,重复列表已更新(剩余 ${dupGroups.value.length} 组)` : ''
  toast(
    fail
      ? `已移入回收站 ${ok} 个,失败 ${fail} 个${firstErr ? `:${firstErr}` : ''}${left}`
      : `已移入回收站 ${ok} 个${left}`,
    fail ? 'err' : 'ok',
  )
}

// 批量归档(长期未访问 / 大文件):移动到用户选择的目录
const archivePickOpen = ref(false)
const archiveBusy = ref(false)
function startArchive() {
  if (!largeSelected.value.length) {
    toast('请先勾选要归档的文件', 'info')
    return
  }
  archivePickOpen.value = true
}
async function onArchiveDest(dest: string) {
  archivePickOpen.value = false
  if (!dest || archiveBusy.value || !largeSelected.value.length) return
  archiveBusy.value = true
  try {
    const { move } = await import('@/api/modules/files')
    const r = await move(largeSelected.value, dest)
    if (r.errors?.length) {
      toast(`已归档 ${r.count} 个,${r.errors.length} 个失败`, 'err')
    } else {
      toast(`已归档 ${r.count} 个文件`, 'ok')
    }
    largeSelected.value = []
    await loadLarge()
    await loadStalePreview()
  } catch (e) {
    toast(e instanceof Error ? e.message : '归档失败', 'err')
  } finally {
    archiveBusy.value = false
  }
}

// 通用
function downloadItem(path: string) {
  void tasks.downloadRaw(path, path.split('/').pop() || '文件', rawDownloadUrl(path))
}
function locateItem(it: { libId: string; path: string }) {
  const i = it.path.lastIndexOf('/')
  const dir = i > 0 ? it.path.slice(0, i) : `/${it.libId}`
  router.push({ path: '/browse', query: { lib: it.libId, path: dir } })
}
function libName(id: string): string {
  return app.libs.find((l) => l.id === id)?.name ?? (id || '全部')
}
function fmtDuration(sec: number): string {
  if (!Number.isFinite(sec) || sec <= 0) return '0 秒'
  if (sec < 60) return `${sec} 秒`
  return `${Math.floor(sec / 60)} 分 ${sec % 60} 秒`
}
function toleranceText(s: string): string {
  return s === 'Healthy' ? '健康' : s === 'Warning' ? '警告' : s || '未知'
}
const healthClass = (s: string) => (s === 'Healthy' ? 'ok' : s === 'Warning' ? 'warn' : 'bad')

function matchingText(r: OrganizeRule): string {
  return (
    [
      r.match.pathPrefix,
      r.match.exts?.length ? `扩展名 ${r.match.exts.join('/')}` : '',
      r.match.nameContains,
      r.match.kind,
      r.match.olderThanDays ? `>${r.match.olderThanDays}天` : '',
    ]
      .filter(Boolean)
      .join(' · ') || '全部文件'
  )
}

// 导出 CSV
function exportCsv() {
  if (tab.value === '大文件') {
    const csv = toCsv(
      ['文件', '虚拟路径', '大小(字节)', '修改时间'],
      large.value.map((i) => [i.name, i.path, i.size, fmtTime(i.modTime)]),
    )
    downloadCsv('大文件.csv', csv)
    return
  }
  if (tab.value === '重复文件') {
    const rows: (string | number)[][] = []
    dupGroups.value.forEach((g, i) => {
      const keep = keptPath(i, g)
      g.files.forEach((it) => rows.push([i + 1, g.files.length, g.size, it.path, fmtTime(it.modTime), it.path === keep ? '保留' : '']))
    })
    downloadCsv('重复文件.csv', toCsv(['组', '组内数量', '单文件大小(字节)', '虚拟路径', '修改时间', '标记'], rows))
    return
  }
  if (tab.value === '磁盘健康') {
    const rows = (health.value?.disks ?? []).map((d) => [d.drive, d.model, d.mediaType, toleranceText(d.healthStatus), d.freeGB, d.totalGB])
    downloadCsv('磁盘健康.csv', toCsv(['盘符', '型号', '类型', '健康', '可用(GB)', '总量(GB)'], rows))
    return
  }
  if (tab.value === '巡检') {
    const rows = patrolGroups.value.flatMap((g) =>
      g.items.map((it) => [g.title, it.path, it.reason, it.size, fmtTime(it.modTime)]),
    )
    downloadCsv('巡检结果.csv', toCsv(['类型', '虚拟路径', '原因', '大小(字节)', '修改时间'], rows))
    return
  }
  toast('当前页签没有可导出的表格', 'info')
}

/** 生成圆形进度环 conic-gradient CSS(每张卡片固定不同色) */
function ringColor(kind: 'cpu' | 'mem' | 'net', pct: number): Record<string, string> {
  const clamped = Math.max(0, Math.min(100, pct))
  const colorMap: Record<string, string> = { cpu: '#3b82f6', mem: '#a78bfa', net: '#f97316' }
  const c = colorMap[kind] ?? '#22c55e'
  // 用 CSS 变量交给 ::before 画环(带中心镂空),元素本身不再着色
  return {
    '--ring': `conic-gradient(${c} 0% ${clamped}%, rgb(255 255 255 / 14%) ${clamped}% 100%)`,
  }
}

// ---------- 实时时序采样(给 SVG 折线图) ----------
const HIST_WINDOW = 36 // 保留最近 36 次采样
const SAMPLE_MS = 5000 // 每 5 秒采样一次
const STV_MIN_SAMPLES = 3 // 少于 3 个采样点时折线看不出趋势,先显示「采样中」占位
const stvCpuHist = ref<number[]>([])
const stvMemHist = ref<number[]>([])
const stvUpHist = ref<number[]>([])
const stvDnHist = ref<number[]>([])
let stvHistTimer: number | null = null

function stvPush(arr: number[], v: number) {
  arr.push(Math.max(0, v))
  if (arr.length > HIST_WINDOW) arr.shift()
}

/** 把当前 overview 的真实值追加到时序,不做随机抖动。 */
function stvSample() {
  const o = libOverview.value
  if (!o) return
  stvPush(stvCpuHist.value, o.system?.cpuPct ?? 0)
  stvPush(stvMemHist.value, o.system?.memPct ?? 0)
  stvPush(stvUpHist.value, o.system?.upBps ?? 0)
  stvPush(stvDnHist.value, o.system?.downBps ?? 0)
}

/** 三张趋势图是否已攒够采样点:不足时改用占位块,避免出现纯空框。 */
const stvChartsReady = computed(
  () =>
    stvCpuHist.value.length >= STV_MIN_SAMPLES &&
    stvMemHist.value.length >= STV_MIN_SAMPLES &&
    stvUpHist.value.length >= STV_MIN_SAMPLES,
)

/** 概览页轮询:只刷新 overview 轻量数据并采样,不触发磁盘 / 索引等重查询。 */
async function stvPollOverview() {
  if (tab.value !== '概览' || document.visibilityState !== 'visible') return
  try {
    libOverview.value = await st.overview()
    stvSample()
  } catch {
    /* 单次采样失败忽略,下一次继续 */
  }
}

/** SVG viewBox — 折线图 100×40 网格, preserveAspectRatio none 撑满容器 */
const sparkViewBox = '0 0 100 40'

/** 折线 path — 把 0..max 映射到 0-40(Y 轴翻转,上方=高值) */
function sparkLine(arr: number[], max = 100): string {
  if (arr.length < 2) return ''
  const w = 100
  const h = 40
  const step = w / (arr.length - 1)
  const top = Math.max(1, max)
  return arr.map((v, i) => `${i === 0 ? 'M' : 'L'}${(i * step).toFixed(1)},${(h - (v / top) * h).toFixed(1)}`).join(' ')
}

/** 面积 path — 折线 + 下底线闭合 */
function sparkArea(arr: number[], max = 100): string {
  if (arr.length < 2) return ''
  const w = 100
  const h = 40
  const step = w / (arr.length - 1)
  const top = Math.max(1, max)
  let d = arr.map((v, i) => `${i === 0 ? 'M' : 'L'}${(i * step).toFixed(1)},${(h - (v / top) * h).toFixed(1)}`).join(' ')
  d += ` L${w},${h} L0,${h} Z`
  return d
}

/** 网络折线的动态上限:至少 1 KB/s,跟随窗口内峰值,避免小流量被压成直线。 */
const stvNetMax = computed(() => Math.max(1024, ...stvUpHist.value, ...stvDnHist.value))
const stvUpBps = computed(() => libOverview.value?.system?.upBps ?? 0)
const stvDownBps = computed(() => libOverview.value?.system?.downBps ?? 0)

/** uptime 友好化 */
const stvUptimeStr = computed(() => {
  const sec = libOverview.value?.system?.uptimeSec ?? 0
  if (sec < 60) return `${sec}s`
  if (sec < 3600) return `${Math.floor(sec / 60)}m ${sec % 60}s`
  const h = Math.floor(sec / 3600)
  if (h < 24) return `${h}h ${Math.floor((sec % 3600) / 60)}m`
  return `${Math.floor(h / 24)}d ${h % 24}h`
})

onMounted(() => {
  void app.refreshLibs()
  void loadTab('概览')
  // 实时采样 CPU / 内存 / 存储使用率(页面可见且停留在概览时)
  stvHistTimer = window.setInterval(stvPollOverview, SAMPLE_MS)
})
onBeforeUnmount(() => {
  if (dupTimer !== null) window.clearTimeout(dupTimer)
  if (patrolTimer !== null) window.clearTimeout(patrolTimer)
  if (stvHistTimer !== null) { window.clearInterval(stvHistTimer); stvHistTimer = null }
})
</script>

<template>
  <div class="stv">
    <!-- 页头(对齐原型 v9 存储空间) -->
    <div class="stv__head">
      <div class="stv__hd-main">
        <div class="stv__crumb">
          <b>存储</b>
          <LnIcon name="chevron-right" :size="12" />
          <b>存储空间</b>
        </div>
        <h1 class="stv__h1">存储空间</h1>
      </div>
      <div class="stv__hd-acts">
        <LnBtn variant="ghost" size="sm" icon="refresh" :loading="refreshing" @click="refreshCurrent">重新统计</LnBtn>
        <LnBtn variant="ghost" size="sm" icon="shield" @click="switchTab('磁盘健康')">磁盘健康</LnBtn>
        <LnBtn v-if="canExport" variant="ghost" size="sm" icon="download" @click="exportCsv">导出 CSV</LnBtn>
      </div>
    </div>

    <div class="stv__tabs">
      <div class="stv__tabs-left">
        <button
          v-for="t in TABS"
          :key="t"
          type="button"
          class="stv__chip"
          :data-testid="`storage-tab-${t}`"
          :class="{ on: tab === t }"
          @click="switchTab(t)"
        >
          {{ t }}
        </button>
        <LnSelect
          v-if="showLibFilter"
          v-model="libFilter"
          class="stv__select"
          :options="libOptions"
          title="按存储库过滤"
          @change="onLibFilterChange"
        />
        <template v-if="tab === '趋势'">
          <div class="stv__seg">
            <LnChip v-for="d in [7, 30, 90]" :key="d" :active="trendDays === d" clickable @click="setTrendDays(d)">{{ d }} 天</LnChip>
          </div>
          <div class="stv__seg">
            <LnChip :active="trendMetric === 'bytes'" clickable @click="setTrendMetric('bytes')">容量</LnChip>
            <LnChip :active="trendMetric === 'files'" clickable @click="setTrendMetric('files')">文件数</LnChip>
          </div>
        </template>
      </div>
    </div>

    <!-- 概览:存储库管理 -->
    <template v-if="tab === '概览'">
      <section class="stv__hero" data-testid="storage-hero">
        <!-- 3 张实时指标卡:环形仪表 + 明细行 -->
        <div class="stv__hero-cards">
          <!-- CPU -->
          <div class="stv__hero-card">
            <div class="stv__hero-ring" :style="ringColor('cpu', libOverview?.system?.cpuPct ?? 0)">
              <span class="stv__hero-ring-inner">{{ (libOverview?.system?.cpuPct ?? 0).toFixed(0) }}%</span>
            </div>
            <div class="stv__hero-detail">
              <div class="stv__hero-detail-top">
                <LnIcon name="monitor" :size="15" />
                <span class="stv__hero-label" title="Go 服务进程自身的 CPU 占用:按协程密度相对 CPU 核心数估算,不是操作系统级 CPU">进程 CPU</span>
              </div>
              <ul class="stv__hero-rows">
                <li><span>进程 (goroutine)</span><b>{{ libOverview?.system?.goroutine ?? 0 }}</b></li>
                <li><span>核心数</span><b>{{ libOverview?.system?.numCpu ?? 0 }}</b></li>
                <li><span>GC 次数</span><b>{{ libOverview?.system?.gcCount ?? 0 }}</b></li>
                <li><span>运行时长</span><b>{{ stvUptimeStr }}</b></li>
              </ul>
            </div>
          </div>
          <!-- 内存 -->
          <div class="stv__hero-card">
            <div class="stv__hero-ring" :style="ringColor('mem', libOverview?.system?.memPct ?? 0)">
              <span class="stv__hero-ring-inner">{{ (libOverview?.system?.memPct ?? 0).toFixed(0) }}%</span>
            </div>
            <div class="stv__hero-detail">
              <div class="stv__hero-detail-top">
                <LnIcon name="archive" :size="15" />
                <span class="stv__hero-label" title="Go 服务进程的运行时内存,不是整机内存">进程内存</span>
              </div>
              <ul class="stv__hero-rows">
                <li><span>已分配</span><b>{{ fmtSize(libOverview?.system?.memAlloc ?? 0) }}</b></li>
                <li><span>进程堆</span><b>{{ fmtSize(libOverview?.system?.memHeapSys ?? 0) }}</b></li>
                <li><span>进程合计</span><b>{{ fmtSize(libOverview?.system?.memSys ?? 0) }}</b></li>
                <li><span>下次 GC</span><b>{{ fmtSize(libOverview?.system?.nextGc ?? 0) }}</b></li>
              </ul>
            </div>
          </div>
          <!-- 存储空间 -->
          <div class="stv__hero-card">
            <div class="stv__hero-ring" :style="ringColor('net', overviewUsedPct)">
              <span class="stv__hero-ring-inner">{{ overviewUsedPct }}%</span>
            </div>
            <div class="stv__hero-detail">
              <div class="stv__hero-detail-top">
                <LnIcon name="drive" :size="15" />
                <span class="stv__hero-label">存储空间</span>
              </div>
              <ul class="stv__hero-rows">
                <li><span>已用</span><b>{{ fmtSize(overviewStats.used) }}</b></li>
                <li><span>总容量</span><b>{{ fmtSize(overviewStats.total) }}</b></li>
                <li><span>可用</span><b>{{ fmtSize(overviewStats.free) }}</b></li>
                <li><span>文件数</span><b>{{ fmtInt(overviewStats.files) }}</b></li>
              </ul>
            </div>
          </div>
        </div>

        <!-- 3 张趋势卡:当前值 + 实时折线;采样不足 3 点时改显示「采样中」占位,避免纯空框 -->
        <div class="stv__hero-charts">
          <div class="stv__hero-spark">
            <div class="stv__hero-spark-title">
              <span>进程 CPU · 最近 {{ stvCpuHist.length }} 次采样</span>
              <span class="stv__chart-val"><i class="stv__chart-dot" style="background:#3b82f6" />{{ (libOverview?.system?.cpuPct ?? 0).toFixed(1) }}%</span>
            </div>
            <div v-if="!stvChartsReady" class="stv__chart-wait" data-testid="chart-placeholder">
              <span class="stv__skeleton stv__chart-wait-bar" />
              <span class="stv__skeleton stv__chart-wait-bar stv__chart-wait-bar--short" />
              <span class="stv__chart-wait-tip">采样中，约 10 秒后出图</span>
            </div>
            <svg v-else :viewBox="sparkViewBox" preserveAspectRatio="none" class="stv__hero-spark-svg">
              <defs><linearGradient id="sparkCpu" x1="0" x2="0" y1="0" y2="1"><stop offset="0%" stop-color="#3b82f6" stop-opacity="0.35"/><stop offset="100%" stop-color="#3b82f6" stop-opacity="0"/></linearGradient></defs>
              <path :d="sparkArea(stvCpuHist)" fill="url(#sparkCpu)" />
              <path :d="sparkLine(stvCpuHist)" fill="none" stroke="#3b82f6" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </div>
          <div class="stv__hero-spark">
            <div class="stv__hero-spark-title">
              <span>进程堆占用 · 最近 {{ stvMemHist.length }} 次采样</span>
              <span class="stv__chart-val"><i class="stv__chart-dot" style="background:#a78bfa" />{{ (libOverview?.system?.memPct ?? 0).toFixed(1) }}%</span>
            </div>
            <div v-if="!stvChartsReady" class="stv__chart-wait" data-testid="chart-placeholder">
              <span class="stv__skeleton stv__chart-wait-bar" />
              <span class="stv__skeleton stv__chart-wait-bar stv__chart-wait-bar--short" />
              <span class="stv__chart-wait-tip">采样中，约 10 秒后出图</span>
            </div>
            <svg v-else :viewBox="sparkViewBox" preserveAspectRatio="none" class="stv__hero-spark-svg">
              <defs><linearGradient id="sparkMem" x1="0" x2="0" y1="0" y2="1"><stop offset="0%" stop-color="#a78bfa" stop-opacity="0.35"/><stop offset="100%" stop-color="#a78bfa" stop-opacity="0"/></linearGradient></defs>
              <path :d="sparkArea(stvMemHist)" fill="url(#sparkMem)" />
              <path :d="sparkLine(stvMemHist)" fill="none" stroke="#a78bfa" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </div>
          <div class="stv__hero-spark">
            <div class="stv__hero-spark-title">
              <span>网络传输 · 最近 {{ stvUpHist.length }} 次采样</span>
              <span class="stv__legend">
                <span><i style="background:#22c55e" />上 {{ fmtSpeed(stvUpBps) }}</span>
                <span><i style="background:#f97316" />下 {{ fmtSpeed(stvDownBps) }}</span>
              </span>
            </div>
            <div v-if="!stvChartsReady" class="stv__chart-wait" data-testid="chart-placeholder">
              <span class="stv__skeleton stv__chart-wait-bar" />
              <span class="stv__skeleton stv__chart-wait-bar stv__chart-wait-bar--short" />
              <span class="stv__chart-wait-tip">采样中，约 10 秒后出图</span>
            </div>
            <svg v-else :viewBox="sparkViewBox" preserveAspectRatio="none" class="stv__hero-spark-svg">
              <path :d="sparkArea(stvUpHist, stvNetMax)" fill="#22c55e" fill-opacity="0.18" />
              <path :d="sparkLine(stvUpHist, stvNetMax)" fill="none" stroke="#22c55e" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
              <path :d="sparkArea(stvDnHist, stvNetMax)" fill="#f97316" fill-opacity="0.18" />
              <path :d="sparkLine(stvDnHist, stvNetMax)" fill="none" stroke="#f97316" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </div>
        </div>
      </section>

      <!-- hero 下方的管理面汇总:容量明细(已用/总容量/可用/文件数)已在上方面板内,这里只放不重复的指标 -->
      <div v-if="libOverview" class="stv__stats">
        <div class="stv__stat" data-testid="storage-stat"><span>存储库</span><strong>{{ libCards.length }} 个</strong></div>
        <div class="stv__stat"><span>最近扫描</span><strong>{{ indexScanLabel }}</strong></div>
        <div class="stv__stat"><span>分享链接</span><strong>{{ libOverview?.shares?.count ?? 0 }} 条</strong></div>
        <div class="stv__stat"><span>已登记设备</span><strong>{{ libOverview?.devices?.count ?? 0 }} 台</strong></div>
      </div>

      <LnCard v-if="libOverview" class="stv__card">
        <div class="stv__hb-head">
          <h3 class="stv__card-title">建议操作</h3>
          <span v-if="storageActions.length" class="stv__dim">{{ storageActions.length }} 项待处理</span>
        </div>
        <div v-if="storageActions.length" class="stv__actions">
          <button
            v-for="(a, i) in storageActions"
            :key="`${a.kind}-${a.libId || i}`"
            class="stv__action"
            type="button"
            @click="runAction(a)"
          >
            <span class="stv__action-ic" :class="`stv__action-ic--${a.tone}`"><LnIcon :name="actionIcon(a.kind)" :size="16" /></span>
            <span class="stv__action-main">
              <strong>{{ a.title }}</strong>
              <small>{{ a.hint }}</small>
            </span>
          </button>
        </div>
        <div v-else class="stv__good">
          <LnIcon name="check" :size="20" />
          <div>
            <strong>状态良好</strong>
            <span>暂无需要处理的存储建议</span>
          </div>
        </div>
      </LnCard>

      <!-- 长期未访问:>1 年未修改的文件,带缩略图 -->
      <LnCard v-if="libOverview" class="stv__card">
        <div class="stv__hb-head">
          <h3 class="stv__card-title">长期未访问</h3>
          <div class="stv__hb-right">
            <span v-if="stalePreview?.total" class="stv__dim">
              {{ fmtInt(stalePreview.total) }} 个 · {{ fmtSize(stalePreview.totalSize) }}
            </span>
            <LnBtn variant="ghost" size="sm" @click="gotoStaleList">查看全部</LnBtn>
          </div>
        </div>
        <div v-if="staleLoading && !stalePreview" class="stv__skeleton-list">
          <span v-for="n in 3" :key="n" class="stv__skeleton stv__skeleton--row" />
        </div>
        <div v-else-if="staleItems.length" class="stv__stale">
          <button
            v-for="it in staleItems.slice(0, 6)"
            :key="it.path"
            class="stv__stalecard"
            type="button"
            :title="it.path"
            @click="openStale(it)"
          >
            <span class="stv__stalethumb">
              <img decoding="async" v-if="staleHasThumb(it)" :src="staleThumb(it)" :alt="it.name" loading="lazy" />
              <LnIcon v-else :name="it.kind === 'audio' ? 'music' : 'file'" :size="24" />
            </span>
            <span class="stv__stalename">{{ it.name }}</span>
            <span class="stv__stalemeta">{{ fmtSize(it.size) }} · {{ formatAgo(it.modTime) }}</span>
          </button>
        </div>
        <p v-else class="stv__empty-hint">近一年内都有修改,没有需要归档的旧文件</p>
      </LnCard>

      <div v-if="libsLoading && !libOverview" class="stv__libgrid">
        <div v-for="n in 3" :key="n" class="stv__libcard stv__skeleton-card">
          <span class="stv__skeleton stv__skeleton--title" />
          <span class="stv__skeleton stv__skeleton--line" />
          <span class="stv__skeleton stv__skeleton--bar" />
          <span class="stv__skeleton stv__skeleton--line" />
        </div>
      </div>
      <LnEmptyState
        v-else-if="libCards.length === 0"
        icon="drive"
        title="还没有存储库"
        hint="添加一个服务器目录后即可开始浏览、上传与管理文件"
      >
        <LnBtn variant="primary" icon="plus" @click="openAddLib">添加存储库</LnBtn>
      </LnEmptyState>
      <div v-else class="stv__libgrid">
        <article v-for="l in libCards" :key="l.id" class="stv__libcard">
          <div class="stv__libcard-top">
            <span class="stv__libcover"><LnIcon name="drive" :size="22" /></span>
            <div class="stv__libtitles">
              <strong>{{ l.name }}</strong>
              <span :title="l.path">{{ l.path }}</span>
            </div>
            <span
              class="stv__pill"
              :class="`stv__pill--${l.health.level}`"
              :title="l.health.reasons.join(' · ') || '运行正常'"
            >{{ l.health.label }}</span>
            <span class="stv__pill" :class="l.enabled ? 'stv__pill--ok' : 'stv__pill--idle'">{{ l.enabled ? '运行中' : '已停用' }}</span>
          </div>
          <div class="stv__libbar">
            <div class="stv__libfill" :class="{ 'stv__libfill--warn': l.usedPct >= 90, 'stv__libfill--off': l.offline }" :style="{ width: `${l.offline ? 100 : l.usedPct}%` }" />
          </div>
          <div class="stv__libmeta">
            <span v-if="l.offline">路径不可访问</span>
            <template v-else>
              <span>已用 {{ l.usedPct }}%</span>
              <span>{{ fmtSize(libTotalBytes(l) - libFreeBytes(l)) }} / {{ fmtSize(libTotalBytes(l)) }}</span>
            </template>
          </div>
          <p class="stv__libfiles">
            <template v-if="l.offline">索引记录 {{ fmtInt(l.files) }} 文件 · {{ fmtSize(l.bytes) }}</template>
            <template v-else>剩余 {{ fmtSize(l.freeBytes) }} ({{ l.freePct }}%) · {{ fmtInt(l.files) }} 文件 · {{ fmtSize(l.bytes) }}</template>
            <span v-if="l.mediaType" class="stv__pill stv__pill--idle">{{ l.mediaType }}</span>
            <span v-if="l.offline" class="stv__pill stv__pill--bad">离线</span>
            <span v-if="l.readOnly" class="stv__pill stv__pill--idle">只读</span>
            <span v-if="!l.offline" class="stv__pill stv__pill--idle" :title="`可用空间低于 ${l.warnPct}% 告警、低于 ${l.criticalPct}% 严重`">阈值 {{ l.warnPct }}% / {{ l.criticalPct }}%</span>
          </p>
          <p class="stv__libscan">索引扫描:{{ indexScanAgo }}</p>
          <div class="stv__libops">
            <LnBtn variant="tonal" size="sm" icon="folder" @click="router.push(`/browse?lib=${l.id}`)">浏览</LnBtn>
            <LnMenu
              :open="libMenuId === l.id"
              :items="libMenuItems()"
              @update:open="libMenuId = $event ? l.id : ''"
              @select="onLibMenu(l, $event)"
            >
              <button class="stv__op" type="button" title="更多操作"><LnIcon name="more" :size="16" /></button>
            </LnMenu>
          </div>
        </article>
        <button class="stv__libadd" type="button" @click="openAddLib">
          <LnIcon name="plus" :size="28" />
          <span>添加存储库</span>
          <small>选择服务器目录,并可自定义库名</small>
        </button>
      </div>

      <LnCard v-if="healthSummary" class="stv__card stv__hb">
        <div class="stv__hb-head">
          <h3 class="stv__card-title">磁盘健康</h3>
          <LnBtn variant="ghost" size="sm" @click="switchTab('磁盘健康')">查看详情</LnBtn>
        </div>
        <p v-if="!healthSummary.supported" class="stv__dim">{{ healthSummary.reason || '当前环境不支持磁盘健康查询' }}</p>
        <div v-else class="stv__hb-list">
          <div v-for="d in healthSummary.disks" :key="d.drive + d.model" class="stv__hb-item">
            <span class="stv__hb-drive">{{ d.drive }}</span>
            <span class="stv__hb-model stv__clip" :title="d.model">{{ d.model }}</span>
            <span class="stv__pill" :class="`stv__pill--${healthClass(d.healthStatus)}`">{{ toleranceText(d.healthStatus) }}</span>
            <span class="stv__hb-free"><b>{{ d.freeGB }} GB</b> 可用</span>
          </div>
        </div>
        <p v-if="healthSummary.note" class="stv__dim">{{ healthSummary.note }}</p>
      </LnCard>

      <div class="stv__ovgrid">
        <LnCard class="stv__card">
          <div class="stv__hb-head">
            <h3 class="stv__card-title">空间构成</h3>
            <div class="stv__seg">
              <LnChip :active="breakGroup === 'dir'" clickable @click="breakGroup = 'dir'">按目录</LnChip>
              <LnChip :active="breakGroup === 'kind'" clickable @click="breakGroup = 'kind'">按类型</LnChip>
            </div>
          </div>
          <div v-if="breakdownLoading || (libsLoading && !breakdown)" class="stv__skeleton-list">
            <span v-for="n in 4" :key="n" class="stv__skeleton stv__skeleton--row" />
          </div>
          <div v-else-if="breakRows.length" class="stv__kinds">
            <div
              v-for="k in breakRows"
              :key="k.key"
              class="stv__kind"
              :class="{ 'stv__kind--click': k.bytes > 0, 'stv__kind--child': k.depth > 0 }"
              :title="`${fmtInt(k.files)} 个文件 · ${fmtSize(k.bytes)}`"
              @click="k.bytes > 0 && onBreakRow(k)"
            >
              <span class="stv__kind-ic">
                <button
                  v-if="k.expandable"
                  class="stv__kexp"
                  :class="{ 'stv__kexp--open': k.open }"
                  type="button"
                  :title="k.open ? '收起子目录' : '展开子目录'"
                  @click.stop="toggleDir(k.key)"
                >
                  <LnIcon :name="k.open ? 'chevron-down' : 'chevron-right'" :size="13" />
                </button>
                <LnIcon v-else :name="k.icon" :size="15" />
              </span>
              <div class="stv__kind-main">
                <div class="stv__kind-top">
                  <span class="stv__clip">{{ k.name }}</span>
                  <b>{{ fmtSize(k.bytes) }}</b>
                </div>
                <div class="stv__kind-bar"><i :style="{ width: `${k.pct}%`, background: k.color }" /></div>
              </div>
              <span class="stv__kind-pct">{{ k.pct }}%</span>
            </div>
          </div>
          <p v-else class="stv__empty-hint">
            {{ breakGroup === 'dir' ? '还没有索引数据,完成一次索引后这里会展示目录占用' : '还没有索引数据,完成一次索引后这里会展示文件类型构成' }}
          </p>
          <p v-if="breakRest" class="stv__dim">其余 {{ breakRest.count }} 项 · {{ fmtSize(breakRest.bytes) }}</p>
          <p class="stv__dim stv__indexline">
            索引文件 {{ fmtInt(overviewIndex?.fileCount ?? overviewStats.files) }} 个 ·
            <template v-if="overviewIndex?.scanning">正在扫描…</template>
            <template v-else-if="overviewIndex?.lastScan">最近扫描 {{ fmtTime(overviewIndex.lastScan) }}</template>
            <template v-else>尚未完成扫描</template>
          </p>
        </LnCard>

        <LnCard class="stv__card">
          <h3 class="stv__card-title">运行概况</h3>
          <div v-if="libsLoading && !libOverview" class="stv__skeleton-list">
            <span v-for="n in 3" :key="n" class="stv__skeleton stv__skeleton--row" />
          </div>
          <div v-else class="stv__quickgrid">
            <div v-for="q in overviewQuick" :key="q.label" class="stv__quick">
              <span class="stv__quick-ic"><LnIcon :name="q.icon" :size="15" /></span>
              <div><strong>{{ q.value }}</strong><span>{{ q.label }} · {{ q.sub }}</span></div>
            </div>
          </div>

          <h3 class="stv__card-title stv__card-title--gap">最近活动</h3>
          <ul v-if="overviewRecent.length" class="stv__feed">
            <li v-for="(r, i) in overviewRecent" :key="`${r.time}-${i}`">
              <span class="stv__feed-time">{{ fmtTime(r.time) }}</span>
              <span class="stv__feed-text stv__clip" :title="`${r.action} ${r.target}`">
                <b>{{ r.user || '系统' }}</b> {{ r.action }} {{ r.target }}
              </span>
              <span class="stv__feed-dot" :class="{ 'stv__feed-dot--bad': r.status >= 400 }" />
            </li>
          </ul>
          <p v-else class="stv__empty-hint">暂无活动记录</p>

          <template v-if="overviewAlerts.length">
            <h3 id="stv-alerts" class="stv__card-title stv__card-title--gap">
              告警 <span class="stv__pill stv__pill--warn">{{ unreadAlertsLabel }}</span>
              <LnBtn
                v-if="alertsExpanded && (libOverview?.alerts?.length ?? 0) > 4"
                variant="ghost"
                size="sm"
                @click="alertsExpanded = false"
              >收起</LnBtn>
            </h3>
            <ul class="stv__alerts">
              <li v-for="(a, i) in overviewAlerts" :key="a.id || i">
                <span class="stv__pill" :class="`stv__pill--${a.level === 'error' ? 'bad' : a.level === 'warn' ? 'warn' : 'idle'}`">{{ a.level }}</span>
                <span class="stv__clip">{{ a.text }}</span>
              </li>
            </ul>
          </template>
        </LnCard>
      </div>

      <DirPickModal :open="addPickOpen" @update:open="addPickOpen = $event" @confirm="onAddPathPicked" />
      <LnModal v-model="addNameOpen" title="存储库名称" width="400px">
        <p class="stv__modal-path">{{ addPath }}</p>
        <LnField label="显示名称" hint="只是库的显示名称,不会修改磁盘或目录名">
          <LnInput v-model="addName" placeholder="例如:电影库 / H盘备份" @enter="confirmAddLib" />
        </LnField>
        <template #footer>
          <LnBtn variant="ghost" @click="addNameOpen = false">取消</LnBtn>
          <LnBtn variant="primary" :loading="addBusy" @click="confirmAddLib">添加</LnBtn>
        </template>
      </LnModal>

      <LnModal v-model="renameOpen" title="存储库设置" width="440px">
        <p v-if="renameTarget" class="stv__modal-path">{{ renameTarget.path }}</p>
        <LnField label="自定义库名" hint="仅修改显示名称,不会修改磁盘名或目录名">
          <LnInput v-model="renameName" placeholder="存储库显示名称" @enter="confirmRename" />
        </LnField>
        <LnField label="存储目录" hint="更换后仅改变本库指向的文件夹,不会移动磁盘上的文件">
          <div class="stv__dirpick">
            <span class="stv__dirpick-path" :title="renamePath">{{ renamePath || '（未选择）' }}</span>
            <LnBtn variant="tonal" size="sm" icon="folder" @click="settingsPickOpen = true">更改目录</LnBtn>
          </div>
        </LnField>
        <div class="stv__switchrow">
          <div class="stv__switchtext">
            <strong>只读模式</strong>
            <span>开启后禁止在本库上传、重命名、删除等写操作</span>
          </div>
          <button
            type="button"
            class="stv__switch"
            :class="{ 'stv__switch--on': renameReadOnly }"
            role="switch"
            :aria-checked="renameReadOnly"
            @click="renameReadOnly = !renameReadOnly"
          ><span /></button>
        </div>
        <template #footer>
          <LnBtn variant="ghost" @click="renameOpen = false">取消</LnBtn>
          <LnBtn variant="primary" :loading="renameBusy" @click="confirmRename">保存</LnBtn>
        </template>
      </LnModal>
      <DirPickModal :open="settingsPickOpen" @update:open="settingsPickOpen = $event" @confirm="onSettingsPathPicked" />
    </template>

    <!-- 趋势 -->
    <template v-else-if="tab === '趋势'">
      <div class="stv__stats">
        <div class="stv__stat"><span>当前{{ trendMetric === 'bytes' ? '容量' : '文件数' }}</span><strong>{{ trendLatest }}</strong></div>
        <div class="stv__stat"><span>区间变化</span><strong>{{ trendDeltaLabel }}</strong></div>
        <div class="stv__stat"><span>近 7 天</span><strong>{{ trendWeekDelta }}</strong></div>
        <div class="stv__stat"><span>快照点数</span><strong>{{ trendPointCount }}</strong></div>
      </div>
      <LnCard class="stv__card">
        <div class="stv__hb-head">
          <h3 class="stv__card-title">容量预测</h3>
          <span class="stv__dim">基于近 {{ trendDays }} 天总容量快照</span>
        </div>
        <p class="stv__forecast-main" :class="`stv__forecast-main--${forecast.status}`">{{ forecastText }}</p>
        <p class="stv__dim">
          日均增长 <b>{{ forecast.dailyBytes > 0 ? `+${fmtSize(forecast.dailyBytes)}` : '—' }}</b>
          <template v-if="forecast.windowDays"> · 近 {{ forecast.windowDays }} 天</template>
          · 剩余 {{ fmtSize(forecast.remainingBytes) }}
        </p>
      </LnCard>
      <LnCard class="stv__card">
        <div class="stv__trend-head">
          <div class="stv__trend-sum">
            <strong>{{ trendDeltaLabel }}</strong>
            <span class="stv__dim">{{ trendMetric === 'bytes' ? '按容量统计' : '按文件数统计' }} · 近 {{ trendDays }} 天</span>
          </div>
          <div class="stv__legend">
            <span v-for="lg in trendLegend" :key="lg.name" class="stv__legend-item">
              <i :style="{ background: lg.color }" />{{ lg.name }}
            </span>
          </div>
        </div>
        <!-- eslint-disable-next-line vue/no-v-html -->
        <div v-if="trendLoading && !trendResp" class="stv__skeleton-list">
          <span v-for="n in 6" :key="n" class="stv__skeleton stv__skeleton--row" />
        </div>
        <div v-else-if="trendHasData" class="stv__chart" v-html="trendSvg" />
        <LnEmptyState v-else icon="info" title="暂无趋势数据" hint="索引扫描或对账成功后才会生成按小时快照,稍后再来看看" />
      </LnCard>

      <LnCard v-if="trendHasData && trendLibRows.length" class="stv__card">
        <h3 class="stv__card-title">各存储库占用</h3>
        <div class="stv__table stv__table--flat">
          <div class="stv__tr stv__tr--head stv__tr--trend">
            <span>存储库</span><span>最新占用</span><span>文件数</span><span>区间变化</span><span>占比</span>
          </div>
          <div v-for="l in trendLibRows" :key="l.id" class="stv__tr stv__tr--trend">
            <span class="stv__cell stv__clip" data-label="存储库">
              <i class="stv__dot" :style="{ background: l.color }" />{{ l.name }}
            </span>
            <span class="stv__cell" data-label="最新占用">{{ fmtSize(l.latest) }}</span>
            <span class="stv__cell" data-label="文件数">{{ fmtInt(l.files) }}</span>
            <span class="stv__cell" data-label="区间变化" :class="l.delta > 0 ? 'stv__up' : l.delta < 0 ? 'stv__down' : ''">
              {{ l.delta === 0 ? '持平' : `${l.delta > 0 ? '+' : '-'}${fmtSize(Math.abs(l.delta))}` }}
            </span>
            <span class="stv__cell" data-label="占比">{{ l.share }}%</span>
          </div>
        </div>
      </LnCard>
    </template>

    <!-- 磁盘健康 -->
    <template v-else-if="tab === '磁盘健康'">
      <LnEmptyState v-if="health && !health.supported" icon="info" title="当前环境不支持磁盘健康查询" :hint="health.reason" />
      <template v-else-if="health">
        <div class="stv__stats">
          <div class="stv__stat"><span>磁盘数量</span><strong>{{ healthStats.count }}</strong></div>
          <div class="stv__stat"><span>健康磁盘</span><strong>{{ healthStats.healthy }}</strong></div>
          <div class="stv__stat"><span>总容量</span><strong>{{ healthStats.totalGB }} GB</strong></div>
          <div class="stv__stat"><span>整体已用</span><strong>{{ healthStats.usedPct }}%</strong></div>
        </div>
        <div class="stv__table">
          <div class="stv__tr stv__tr--head stv__tr--disk">
            <span>盘符</span><span>型号</span><span>类型</span><span>健康</span><span>使用率</span><span>可用空间</span>
          </div>
          <div v-for="d in health.disks" :key="d.drive + d.model" class="stv__tr stv__tr--disk">
            <span class="stv__cell" data-label="盘符"><b>{{ d.drive }}</b></span>
            <span class="stv__cell stv__clip" data-label="型号" :title="d.model">{{ d.model }}</span>
            <span class="stv__cell" data-label="类型">{{ d.mediaType || '—' }}</span>
            <span class="stv__cell" data-label="健康">
              <span class="stv__pill" :class="`stv__pill--${healthClass(d.healthStatus)}`">{{ toleranceText(d.healthStatus) }}</span>
            </span>
            <span class="stv__cell" data-label="使用率">
              <span class="stv__diskuse">
                <span class="stv__diskbar"><i :class="{ 'stv__libfill--warn': diskUsedPct(d) >= 90 }" :style="{ width: `${diskUsedPct(d)}%` }" /></span>
                <small>{{ diskUsedPct(d) }}%</small>
              </span>
            </span>
            <span class="stv__cell stv__free" data-label="可用空间"><b>{{ d.freeGB }} GB</b><small>/ {{ d.totalGB }} GB</small></span>
          </div>
          <p v-if="health.disks.length === 0" class="stv__empty-hint">没有读取到磁盘信息,请确认服务端在 Windows 上运行且磁盘已挂载</p>
        </div>
        <p v-if="health.note" class="stv__note">{{ health.note }}</p>
      </template>
      <div v-else class="stv__skeleton-list">
        <span v-for="n in 4" :key="n" class="stv__skeleton stv__skeleton--row" />
      </div>
      <p class="stv__dim stv__indexline">
        <template v-if="health">读取于 {{ fmtTime(health.at) }} · </template>健康状态来自 Windows 存储 WMI,仅覆盖物理磁盘
      </p>
    </template>

    <!-- 大文件 -->
    <template v-else-if="tab === '大文件'">
      <div class="stv__filters">
        <LnSelect v-model="largeMinMB" :options="minSizeOptions" title="最小文件大小" @change="reloadLarge" />
        <LnSelect v-model="largeOlderDays" :options="staleAgeOptions" title="修改时间" @change="reloadLarge" />
        <LnSelect v-model="largeKind" :options="largeKindOptions" title="文件类型" @change="reloadLarge" />
        <LnBtn v-if="largeKind" variant="ghost" size="sm" icon="x" @click="clearLargeKind">清除类型筛选</LnBtn>
        <LnSelect v-model="largeSort" :options="largeSortOptions" title="排序字段" @change="reloadLarge" />
        <LnChip :active="largeOrder === 'desc'" clickable @click="toggleLargeOrder">{{ largeOrder === 'desc' ? '从大到小' : '从小到大' }}</LnChip>
        <span class="stv__spacer" />
        <span class="stv__dim">
          共 {{ largeTotal }} 个 · 合计 {{ fmtSize(largeTotalSize) }}
          <template v-if="overviewStats.used > 0"> · 占已用 {{ largePct }}%</template>
        </span>
        <LnBtn v-if="largeSelected.length" variant="tonal" size="sm" icon="archive" @click="startArchive">
          归档到目录 ({{ largeSelected.length }})
        </LnBtn>
        <LnBtn v-if="largeSelected.length" variant="danger" size="sm" icon="trash" @click="askCleanup('large')">
          移入回收站 ({{ largeSelected.length }})
        </LnBtn>
      </div>

      <div class="stv__table">
        <div class="stv__tr stv__tr--head stv__tr--large">
          <span class="stv__checkcell">
            <button class="stv__check" :class="{ 'stv__check--on': largeAllSelected }" type="button" title="全选本页" @click="toggleLargeAll">
              <LnIcon :name="largeAllSelected ? 'check-square' : 'square'" :size="16" />
            </button>
          </span>
          <span>文件</span><span>大小</span><span>修改时间</span><span></span>
        </div>
        <div v-for="it in large" :key="it.path" class="stv__tr stv__tr--large">
          <span class="stv__checkcell" data-label="">
            <button
              class="stv__check"
              :class="{ 'stv__check--on': largeSelected.includes(it.path) }"
              type="button"
              :title="largeSelected.includes(it.path) ? '取消选择' : '选择'"
              @click="toggleLarge(it.path)"
            >
              <LnIcon :name="largeSelected.includes(it.path) ? 'check-square' : 'square'" :size="16" />
            </button>
          </span>
          <span class="stv__cell stv__clip stv__filecell" data-label="文件" :title="it.path">
            <LnIcon :name="fileIcon(it.name, false)" :size="14" />{{ it.name }}
          </span>
          <span class="stv__cell" data-label="大小">{{ fmtSize(it.size) }}</span>
          <span class="stv__cell" data-label="修改时间">{{ fmtTime(it.modTime) }}</span>
          <span class="stv__cell stv__ops" data-label="操作">
            <button class="stv__op" type="button" title="下载" @click="downloadItem(it.path)"><LnIcon name="download" :size="14" /></button>
            <button class="stv__op stv__op--danger" type="button" title="移入回收站" @click="deleteLarge(it)"><LnIcon name="trash" :size="14" /></button>
          </span>
        </div>
        <p v-if="!largeLoading && large.length === 0" class="stv__empty-hint">没有符合条件的大文件</p>
        <div v-if="largeLoading && large.length === 0" class="stv__skeleton-list">
          <span v-for="n in 5" :key="n" class="stv__skeleton stv__skeleton--row" />
        </div>
      </div>
      <LnPagination
        v-if="largeTotal > 0"
        :page="largePage"
        :page-size="largePageSize"
        :total="largeTotal"
        :sizes="[50, 100, 200]"
        @update:page="onLargePage"
        @update:page-size="onLargePageSize"
      />
    </template>

    <!-- 重复文件 -->
    <template v-else-if="tab === '重复文件'">
      <div class="stv__dup-head">
        <LnSelect v-model="dupMinMB" :options="minSizeOptions" title="最小文件大小" />
        <LnInput v-model="dupExclude" class="stv__dup-exclude" placeholder="排除目录(逗号分隔),如 /lib1/tmp" />
        <LnBtn variant="primary" size="sm" icon="search" :loading="dups?.scanning" @click="startDupScan">
          {{ dups?.scanning ? '扫描中…' : '开始扫描' }}
        </LnBtn>
        <span class="stv__spacer" />
        <LnBtn v-if="dupGroups.length" variant="ghost" size="sm" @click="toggleAllDup">
          {{ dupAllSelected ? '取消全选' : '一键勾选' }}
        </LnBtn>
        <LnBtn v-if="dupSelected.length" variant="danger" size="sm" icon="trash" @click="askCleanup('dup')">
          清理选中 ({{ dupSelected.length }})
        </LnBtn>
      </div>

      <div v-if="dupLoading && !dups" class="stv__skeleton-list">
        <span v-for="n in 5" :key="n" class="stv__skeleton stv__skeleton--row" />
      </div>
      <template v-else>
        <div v-if="dups?.scanning" class="stv__patrol-progress">
        <p>扫描中 {{ dupScanPct }}% · {{ dups.progress?.done ?? 0 }}/{{ dups.progress?.total ?? 0 }}</p>
        <div class="stv__patrol-bar"><div class="stv__patrol-fill" :style="{ width: `${dupScanPct}%` }" /></div>
      </div>
      <div v-else-if="dups" class="stv__dup-summary">
        <span class="stv__pill stv__pill--warn">{{ dupGroups.length }} 组</span>
        <span class="stv__pill stv__pill--idle">{{ dupFileTotal }} 个文件</span>
        <span class="stv__pill stv__pill--ok">可节省 {{ fmtSize(dupTotalWaste) }}</span>
        <span class="stv__dim">
          <template v-if="dups.scannedFiles">已扫描 {{ fmtInt(dups.scannedFiles) }} 个文件 · </template>
          <template v-if="dups.scannedAt">扫描于 {{ fmtTime(dups.scannedAt) }} · </template>
          已勾选 {{ dupSelected.length }} 项({{ fmtSize(dupSelectedBytes) }}),清理前请确认「保留」项
        </span>
      </div>

      <LnEmptyState
        v-if="!dups?.scanning && dupGroups.length === 0"
        icon="copy"
        title="还没有重复文件结果"
        hint="设置最小大小后可开始扫描;扫描只读,清理前必须人工确认"
      >
        <LnBtn variant="primary" icon="search" @click="startDupScan">开始扫描</LnBtn>
      </LnEmptyState>

      <div v-for="(g, i) in dupGroups" :key="g.hash || `${i}-${g.size}`" class="stv__dupgroup">
        <div class="stv__dupg-head">
          <p class="stv__dupg-title">
            {{ g.files.length }} 个文件 · 每个 {{ fmtSize(g.size) }}
            <span class="stv__dim">· 最多可释放 {{ fmtSize(g.size * (g.files.length - 1)) }}</span>
          </p>
          <LnBtn variant="ghost" size="sm" @click="selectRest(i, g)">勾选其余</LnBtn>
        </div>
        <div
          v-for="it in g.files"
          :key="it.path"
          class="stv__duprow"
          :class="{ 'stv__duprow--keep': it.path === keptPath(i, g) }"
        >
          <button
            class="stv__check"
            :class="{ 'stv__check--on': dupSelected.includes(it.path) }"
            type="button"
            :disabled="it.path === keptPath(i, g)"
            :title="it.path === keptPath(i, g) ? '已标记保留' : '选择清理'"
            @click="toggleDup(it.path)"
          >
            <LnIcon :name="dupSelected.includes(it.path) ? 'check-square' : 'square'" :size="16" />
          </button>
          <label class="stv__keep" :class="{ 'stv__keep--on': it.path === keptPath(i, g) }">
            <input type="radio" :checked="it.path === keptPath(i, g)" @change="setKeep(i, it.path)" />
            保留
          </label>
          <span class="stv__dupfile stv__clip" :title="it.path">
            <LnIcon :name="fileIcon(it.name, false)" :size="14" />
            <b>{{ it.name }}</b>
            <small>{{ it.path }}</small>
          </span>
          <span class="stv__dupmeta stv__clip" :title="`${libName(it.libId)} · ${fmtTime(it.modTime)}`">{{ libName(it.libId) }} · {{ fmtTime(it.modTime) }}</span>
          <span class="stv__ops">
            <button class="stv__op" type="button" title="在文件浏览中定位" @click="locateItem(it)"><LnIcon name="folder" :size="13" /></button>
            <button class="stv__op" type="button" title="下载" @click="downloadItem(it.path)"><LnIcon name="download" :size="13" /></button>
          </span>
        </div>
      </div>
      </template>
    </template>

    <!-- 巡检 -->
    <template v-else-if="tab === '巡检'">
      <div class="stv__patrol-head">
        <LnBtn variant="primary" size="sm" :loading="patrol?.running" @click="startPatrol('quick')">快速巡检</LnBtn>
        <LnBtn variant="tonal" size="sm" :loading="patrol?.running" @click="startPatrol('deep')">深度巡检</LnBtn>
        <LnBtn v-if="patrol?.running" variant="danger" size="sm" @click="cancelPatrol">取消</LnBtn>
        <span class="stv__dim">快速 = 大小 + 首尾 64KB 抽样哈希;深度 = 全文件 SHA-256(约 20MB/s),只报告不修改</span>
      </div>
      <div v-if="patrolLoading && !patrol" class="stv__skeleton-list">
        <span v-for="n in 5" :key="n" class="stv__skeleton stv__skeleton--row" />
      </div>
      <div v-if="patrol?.running" class="stv__patrol-progress">
        <p>
          {{ patrolPct }}% · {{ patrol.done }}/{{ patrol.total }}
          <span v-if="patrol.baseline"> · 已建立 {{ patrol.baseline }} 个签名基线</span>
          <span v-if="patrol.current" class="stv__dim"> · {{ patrol.current }}</span>
        </p>
        <div class="stv__patrol-bar">
          <div class="stv__patrol-fill" :style="{ width: `${patrolPct}%` }" />
        </div>
      </div>
      <template v-else-if="patrolHasResult">
        <LnCard v-for="group in patrolGroups" :key="group.title" class="stv__card">
          <h3 class="stv__card-title">
            {{ group.title }}({{ group.items.length }})
            <span class="stv__pill" :class="`stv__pill--${group.tone}`">{{ group.items.length }}</span>
          </h3>
          <div v-for="it in group.items" :key="it.path" class="stv__patrolrow">
            <span class="stv__clip" :title="it.path">{{ it.path }}</span>
            <span class="stv__dim">{{ it.reason }}</span>
            <span class="stv__dim">{{ fmtTime(it.modTime) }}</span>
            <span class="stv__ops">
              <button class="stv__op" type="button" title="在文件浏览中定位" @click="locateItem(it)"><LnIcon name="folder" :size="14" /></button>
              <button class="stv__op" type="button" title="下载" @click="downloadItem(it.path)"><LnIcon name="download" :size="14" /></button>
            </span>
          </div>
        </LnCard>
      </template>
      <LnCard v-else-if="patrolClean" class="stv__card stv__patrol-ok">
        <LnIcon name="check" :size="26" />
        <div>
          <h3 class="stv__card-title">本次巡检未发现异常</h3>
          <p class="stv__dim">
            已检查 {{ patrol?.total ?? 0 }} 个文件
            <template v-if="patrol?.baseline">,其中 {{ patrol.baseline }} 个为首次建立签名基线(基线文件从下次巡检开始参与比对)</template>
            ,耗时 {{ fmtDuration(patrol?.finishedAt && patrol?.startedAt ? Math.round((patrol.finishedAt - patrol.startedAt) / 1000) : 0) }}
          </p>
        </div>
      </LnCard>
      <LnEmptyState
        v-else-if="!patrol?.running && !patrolLoading"
        icon="info"
        title="还没有巡检记录"
        hint="点击「快速巡检」或「深度巡检」开始;首次运行会先建立签名基线,不会修改任何文件"
      />

      <LnCard v-if="patrolHistory.length > 0" class="stv__card">
        <h3 class="stv__card-title">巡检历史(最近 {{ patrolHistory.length }} 次)</h3>
        <div class="stv__table stv__table--flat">
          <div class="stv__tr stv__tr--head stv__tr--hist">
            <span>时间</span><span>方式</span><span>存储库</span><span>变化 / 缺失 / 失败</span><span>耗时</span>
          </div>
          <div v-for="(h, i) in patrolHistory" :key="`${h.startedAt}-${i}`" class="stv__tr stv__tr--hist">
            <span class="stv__cell" data-label="时间">{{ fmtTime(h.startedAt) }}</span>
            <span class="stv__cell" data-label="方式">
              {{ h.mode === 'deep' ? '深度' : '快速' }}<template v-if="h.cancelled">(已取消)</template>
            </span>
            <span class="stv__cell" data-label="存储库">{{ libName(h.libId) }}</span>
            <span class="stv__cell" data-label="变化 / 缺失 / 失败">
              {{ h.changed }} / {{ h.missing }} / {{ h.failed }}
              <span class="stv__dim">(共 {{ h.total }}<template v-if="h.baseline">,新基线 {{ h.baseline }}</template>)</span>
            </span>
            <span class="stv__cell" data-label="耗时">{{ fmtDuration(h.durationSec) }}</span>
          </div>
        </div>
      </LnCard>
    </template>

    <!-- 自动整理 -->
    <template v-else-if="tab === '自动整理'">
      <div class="stv__org-head">
        <LnBtn variant="primary" size="sm" icon="plus" @click="newRule">新建规则</LnBtn>
        <span v-if="orgStatus?.running" class="stv__dim">执行中 {{ orgStatus.done ?? 0 }}/{{ orgStatus.total ?? 0 }}(已移动 {{ orgStatus.moved ?? 0 }})</span>
        <span class="stv__dim">整理只移动文件,不删除;执行后可整体撤销</span>
      </div>

      <div class="stv__switchrow stv__orgglobal">
        <div class="stv__switchtext">
          <strong>全部规则</strong>
          <span>{{ rules.length }} 条规则 · 已启用 {{ rules.filter((r) => r.enabled).length }} 条;单条规则仍可单独开关</span>
        </div>
        <button
          type="button"
          class="stv__switch"
          :class="{ 'stv__switch--on': allRulesEnabled }"
          role="switch"
          :aria-checked="allRulesEnabled"
          :disabled="rules.length === 0"
          @click="toggleAllRules"
        ><span /></button>
      </div>

      <div class="stv__table">
        <div class="stv__tr stv__tr--head"><span>规则</span><span>匹配</span><span>动作</span><span>状态</span><span></span></div>
        <div v-for="r in rules" :key="r.id" class="stv__tr">
          <span class="stv__cell" data-label="规则">
            {{ r.name }}
            <span v-if="rulePreviews[r.id] != null" class="stv__dim">(命中 {{ rulePreviews[r.id] }})</span>
          </span>
          <span class="stv__cell stv__clip" data-label="匹配" :title="matchingText(r)">{{ matchingText(r) }}</span>
          <span class="stv__cell stv__clip" data-label="动作">
            移到 {{ r.action.moveTo }}{{ r.action.groupBy ? ` · 按${r.action.groupBy}分组` : '' }}
          </span>
          <span class="stv__cell" data-label="状态">
            <span class="stv__pill" :class="r.enabled ? 'stv__pill--ok' : 'stv__pill--idle'">{{ r.enabled ? '启用' : '停用' }}</span>
          </span>
          <span class="stv__cell stv__ops" data-label="操作">
            <button class="stv__op" type="button" title="试运行(只统计命中数)" @click="previewRuleCount(r)"><LnIcon name="eye" :size="14" /></button>
            <button class="stv__op" type="button" title="编辑" @click="editRule(r)"><LnIcon name="edit" :size="14" /></button>
            <button class="stv__op" type="button" :title="r.enabled ? '停用' : '启用'" @click="toggleRule(r)">
              <LnIcon :name="r.enabled ? 'eye-off' : 'eye'" :size="14" />
            </button>
            <button class="stv__op" type="button" title="执行" @click="runRule(r)"><LnIcon name="play" :size="14" /></button>
            <button class="stv__op stv__op--danger" type="button" title="删除规则" @click="deleteRule(r)"><LnIcon name="trash" :size="14" /></button>
          </span>
        </div>
        <template v-if="orgLoading && rules.length === 0">
          <span v-for="n in 3" :key="n" class="stv__skeleton stv__skeleton--row" />
        </template>
        <p v-else-if="rules.length === 0" class="stv__empty-hint">还没有规则</p>
      </div>

      <h3 class="stv__jobs-title">最近作业</h3>
      <div class="stv__table">
        <div class="stv__tr stv__tr--head"><span>规则</span><span>类型</span><span>时间</span><span>结果</span><span></span></div>
        <div v-for="j in jobPageItems" :key="j.jobId" class="stv__tr">
          <span class="stv__cell" data-label="规则">{{ j.ruleName }}</span>
          <span class="stv__cell" data-label="类型">{{ j.kind === 'run' ? '整理' : '撤销' }}</span>
          <span class="stv__cell" data-label="时间">{{ fmtTime(j.startedAt) }}</span>
          <span class="stv__cell" data-label="结果">移动 {{ j.moved }} · 跳过 {{ j.skipped }} · 失败 {{ j.failed }}</span>
          <span class="stv__cell stv__ops" data-label="操作">
            <button v-if="j.kind === 'run' && j.moved > 0" class="stv__op" type="button" title="撤销此作业" @click="undoJob(j)">
              <LnIcon name="refresh" :size="14" />
            </button>
          </span>
        </div>
        <template v-if="orgLoading && jobs.length === 0">
          <span v-for="n in 3" :key="n" class="stv__skeleton stv__skeleton--row" />
        </template>
        <p v-else-if="jobs.length === 0" class="stv__empty-hint">还没有作业</p>
      </div>
      <LnPagination
        v-if="jobs.length > 0"
        :page="jobPage"
        :page-size="jobPageSize"
        :total="jobs.length"
        :sizes="[10, 20, 50]"
        @update:page="onJobPage"
        @update:page-size="onJobPageSize"
      />

      <!-- 规则编辑器 -->
      <LnModal v-model="ruleEditorOpen" title="整理规则" width="520px">
        <div v-if="ruleDraft" class="stv__ruleform">
          <LnField label="规则名称"><LnInput v-model="ruleDraft.name" /></LnField>
          <LnField label="存储库">
            <LnSelect v-model="ruleDraft.libId" class="stv__select stv__select--full" :options="ruleLibOptions" full />
          </LnField>
          <LnField label="路径前缀" hint="库内子目录前缀,留空 = 整个库">
            <LnInput v-model="ruleDraft.match.pathPrefix" placeholder="如 photos/" />
          </LnField>
          <LnField label="扩展名" hint="逗号分隔,如 jpg, png">
            <LnInput
              :model-value="(ruleDraft.match.exts ?? []).join(', ')"
              placeholder="jpg, png"
              @update:model-value="setDraftExts"
            />
          </LnField>
          <LnField label="文件类型">
            <LnSelect v-model="ruleDraft.match.kind" class="stv__select stv__select--full" :options="kindOptions" full />
          </LnField>
          <LnField label="超过天数" hint="只整理修改时间早于 N 天的文件,0 = 不限">
            <LnInput
              :model-value="ruleDraft.match.olderThanDays ?? 0"
              placeholder="0"
              @update:model-value="setDraftOlder"
            />
          </LnField>
          <LnField label="目标目录" hint="库内相对路径,如 sorted/2024">
            <LnInput v-model="ruleDraft.action.moveTo" placeholder="sorted/" />
          </LnField>
          <LnField label="子分组">
            <LnSelect v-model="ruleDraft.action.groupBy" class="stv__select stv__select--full" :options="groupByOptions" full />
          </LnField>
        </div>
        <template #footer>
          <LnBtn variant="ghost" @click="ruleEditorOpen = false">取消</LnBtn>
          <LnBtn variant="tonal" @click="previewRule">预览详情</LnBtn>
          <LnBtn variant="primary" @click="saveRule">保存</LnBtn>
        </template>
      </LnModal>

      <!-- 预览结果 -->
      <LnModal v-model="previewOpen" title="预览(前 50 条)" width="640px">
        <div v-for="(it, i) in previewItems.slice(0, 50)" :key="i" class="stv__duprow">
          <span class="stv__clip">{{ it.path }}</span>
          <span class="stv__dim">→ {{ it.dest }}{{ it.conflict ? ' ⚠ 同名冲突' : '' }}</span>
        </div>
        <p v-if="previewItems.length === 0" class="stv__dim">没有命中的文件</p>
      </LnModal>
    </template>

    <!-- 批量归档:选择目标目录后移动选中文件 -->
    <FolderPickModal :open="archivePickOpen" @update:open="archivePickOpen = $event" @confirm="onArchiveDest" />

    <!-- 批量清理确认(大文件 / 重复文件共用) -->
    <LnModal v-model="cleanupOpen" title="移入回收站" width="440px">
      <p class="stv__cleanup-text">
        将把 <b>{{ cleanupPaths.length }}</b> 个文件移入回收站(可恢复),合计
        <b>{{ fmtSize(cleanupBytes) }}</b>。
      </p>
      <p class="stv__dim">不会永久删除;确认后逐个执行,失败会汇总提示。</p>
      <p v-if="cleanupBusy" class="stv__dim">
        正在清理 {{ cleanupDone }} / {{ cleanupPaths.length }} …
      </p>
      <template #footer>
        <LnBtn variant="ghost" @click="cleanupOpen = false">取消</LnBtn>
        <LnBtn variant="danger" :loading="cleanupBusy" @click="runCleanup">确认移入回收站</LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.stv { display: flex; flex-direction: column; gap: var(--sp-3); }
.stv__tabs {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.stv__tabs-left { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; min-width: 0; }
.stv__tabs-right { display: flex; align-items: center; gap: var(--sp-2); }
.stv__bar {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.stv__spacer { flex: 1; }
.stv__seg { display: flex; align-items: center; gap: var(--sp-1); }
.stv__filters { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.stv__select { min-width: 148px; }
.stv__select--full { width: 100%; }
.stv__card { padding: var(--sp-3); }
.stv__card-title { font-size: var(--fs-sm); color: var(--l-text-dim); margin-bottom: var(--sp-2); }

/* 概览英雄区:3 个大卡片(CPU/内存/存储) */
.stv__hero {
  position: relative;
  padding: var(--sp-6);
  border-radius: var(--radius-lg);
  overflow: hidden;
  border: var(--stroke) solid var(--l-outline);
  background:
    radial-gradient(120% 140% at 88% 8%, color-mix(in srgb, var(--l-primary) 34%, transparent) 0%, transparent 55%),
    linear-gradient(135deg, #0d1a26 0%, #122a3d 48%, #0b141d 100%);
}
.stv__hero-cards {
  position: relative;
  z-index: 2;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--sp-4);
}
/* 下方 3 张实时趋势卡 */
.stv__hero-charts {
  position: relative;
  z-index: 2;
  margin-top: var(--sp-4);
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--sp-4);
}
/* 指标卡右侧明细行 */
.stv__hero-rows { display: flex; flex-direction: column; gap: 4px; min-width: 0; }
.stv__hero-rows li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 11px;
  color: rgb(255 255 255 / 52%);
  font-variant-numeric: tabular-nums;
}
.stv__hero-rows b { font-weight: 600; color: #fff; }
/* 趋势图当前值:文本改用 --l-text(每个主题都 ≥4.5:1),彩色圆点仅用于标识系列身份 */
.stv__chart-val {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 13px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--l-text);
}
.stv__chart-dot { width: 7px; height: 7px; border-radius: 50%; display: inline-block; flex: none; background: var(--l-text-dim); }
.stv__hero-card {
  display: flex;
  align-items: center;
  gap: var(--sp-5);
  padding: var(--sp-5) var(--sp-4);
  border-radius: var(--radius-md);
  background: rgb(255 255 255 / 5%);
  border: 1px solid rgb(255 255 255 / 10%);
  color: #fff;
  min-width: 0;
  flex: 1;
}
/* 圆形进度环 —— 去掉黑色内圈,纯圆弧 */
.stv__hero-ring {
  position: relative;
  flex: none;
  width: 64px;
  height: 64px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
}
/* 环形:用遮罩挖空中心,保留 8px 环宽 */
.stv__hero-ring::before {
  content: '';
  position: absolute;
  inset: 0;
  border-radius: 50%;
  background: var(--ring, rgb(255 255 255 / 14%));
  -webkit-mask: radial-gradient(circle at 50% 50%, transparent 0 24px, #000 24.5px);
  mask: radial-gradient(circle at 50% 50%, transparent 0 24px, #000 24.5px);
}
/* 旧的 ::before 挖黑洞已删除 —— 现在圆环内部是透明的,露出 hero 背景渐变 */
.stv__hero-ring-inner {
  position: relative;
  z-index: 1;
  font-size: 14px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: #fff;
  text-shadow: 0 1px 2px rgb(0 0 0 / 55%);
}
/* 右侧详情 */
.stv__hero-detail {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  flex: 1;
}
.stv__hero-detail-top {
  display: flex;
  align-items: center;
  gap: 6px;
  color: rgb(255 255 255 / 65%);
}
.stv__hero-label {
  font-size: 12px;
  font-weight: 500;
  letter-spacing: 0.01em;
}
/* 折线图小卡片 */
.stv__hero-spark {
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  padding: 6px 8px 4px;
  color: var(--l-text-dim);
}
.stv__hero-spark-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11px;
  font-weight: 500;
  color: var(--l-text-dim);
  padding: 0 2px 4px;
}
.stv__legend { display: inline-flex; align-items: center; gap: 10px; font-size: 10px; }
.stv__legend i { width: 8px; height: 8px; border-radius: 50%; display: inline-block; margin-right: 2px; vertical-align: middle; }
.stv__hero-spark-svg { width: 100%; height: 44px; display: block; }
/* 采样不足 3 点时的趋势图占位:骨架条 + 说明,高度与折线图一致避免布局跳动 */
.stv__chart-wait {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 6px;
  height: 44px;
}
.stv__chart-wait-bar { height: 6px; }
.stv__chart-wait-bar--short { width: 62%; }
.stv__chart-wait-tip { font-size: 10px; line-height: 1.2; color: var(--l-text-dim); }

/* 概览统计 */
.stv__stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--sp-3); }
.stv__stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--sp-3) var(--sp-4);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.stv__stat span { font-size: var(--fs-caption); color: var(--l-text-dim); }
.stv__stat strong { font-size: var(--fs-lg); font-variant-numeric: tabular-nums; }

/* 概览磁盘健康摘要 */
.stv__hb { display: flex; flex-direction: column; gap: var(--sp-2); }
.stv__hb-head { display: flex; align-items: center; justify-content: space-between; }
.stv__hb-head .stv__card-title { margin-bottom: 0; }
.stv__hb-actions { display: flex; align-items: center; gap: var(--sp-2); }
.stv__hb-list { display: grid; grid-template-columns: repeat(auto-fill, minmax(260px, 1fr)); gap: var(--sp-2); }
.stv__hb-item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-width: 0;
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface-high);
  border-radius: var(--radius-md);
  font-size: var(--fs-sm);
}
.stv__hb-drive { font-weight: 700; }
.stv__hb-model { flex: 1; min-width: 0; font-size: var(--fs-xs); color: var(--l-text-dim); }
.stv__hb-free { white-space: nowrap; font-size: var(--fs-caption); color: var(--l-text-dim); }
.stv__hb-free b { color: var(--l-success); }

/* 存储库卡片 */
.stv__libgrid { display: grid; grid-template-columns: repeat(auto-fill, minmax(268px, 1fr)); gap: var(--sp-3); align-items: stretch; }
.stv__libcard {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-4);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  transition: border-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.stv__libcard:hover { border-color: var(--l-outline); border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline)); transform: translateY(-2px); }
.stv__libcard-top { display: flex; align-items: center; gap: var(--sp-2); }
.stv__libcover {
  width: 44px;
  height: 44px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: var(--radius-md);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
  color: var(--l-primary);
}
.stv__libtitles { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.stv__libtitles strong { font-size: var(--fs-md); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.stv__libtitles span { font-size: var(--fs-xs); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.stv__libbar { height: 8px; margin-top: var(--sp-1); border-radius: var(--radius-pill); background: var(--l-surface-high); overflow: hidden; }
.stv__libfill { height: 100%; border-radius: var(--radius-pill);
  background: linear-gradient(90deg, var(--l-primary), #6d94e8);
  background: linear-gradient(90deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 60%, #fff)); transition: width var(--dur) var(--ease); }
.stv__libfill--warn { background: linear-gradient(90deg, var(--l-amber), var(--l-danger)); }
.stv__libfill--off { background: var(--l-outline); }
.stv__libmeta { display: flex; justify-content: space-between; gap: var(--sp-2); font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.stv__libfiles { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-xs); color: var(--l-text-dim); }
.stv__libscan { font-size: var(--fs-caption); color: var(--l-text-dim); }
.stv__libops { display: flex; align-items: center; gap: var(--sp-1); flex-wrap: wrap; margin-top: auto; padding-top: var(--sp-1); }
.stv__libadd {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--sp-1);
  min-height: 100%;
  padding: var(--sp-4);
  border: 2px dashed var(--l-outline);
  border-radius: var(--radius-lg);
  color: var(--l-text-dim);
  background: transparent;
}
.stv__libadd:hover { color: var(--l-primary); border-color: var(--l-primary); background: rgb(40 91 200 / 0.05); background: color-mix(in srgb, var(--l-primary) 5%, transparent); }
.stv__libadd span { font-size: var(--fs-md); font-weight: 600; }
.stv__libadd small { font-size: var(--fs-xs); }
.stv__modal-path {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  word-break: break-all;
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface-high);
  border-radius: var(--radius-md);
  margin-bottom: var(--sp-3);
}
.stv__empty-hint { font-size: var(--fs-sm); color: var(--l-text-dim); padding: var(--sp-3); }

/* 骨架屏 */
.stv__skeleton-card { min-height: 188px; }
.stv__skeleton {
  display: block;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: linear-gradient(90deg, var(--l-surface-high) 25%, color-mix(in srgb, var(--l-surface-high) 55%, var(--l-outline)) 50%, var(--l-surface-high) 75%);
  background-size: 200% 100%;
  animation: stvSkeleton 1.2s ease-in-out infinite;
}
.stv__skeleton--title { height: 16px; width: 55%; }
.stv__skeleton--line { height: 10px; width: 80%; }
.stv__skeleton--bar { height: 8px; width: 100%; }
.stv__skeleton-list { display: flex; flex-direction: column; gap: var(--sp-2); padding: var(--sp-3); }
.stv__skeleton--row { height: 18px; }
@keyframes stvSkeleton { from { background-position: 200% 0; } to { background-position: -200% 0; } }

/* 存储库设置:目录选择 + 只读开关 */
.stv__dirpick { display: flex; align-items: center; gap: var(--sp-2); }
.stv__dirpick-path {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface-high);
  border-radius: var(--radius-md);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.stv__switchrow {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-top: var(--sp-2);
  padding: var(--sp-2) 0;
}
.stv__orgglobal { margin: 0; padding: var(--sp-3); background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); }
.stv__switchtext { display: flex; flex-direction: column; gap: 2px; }
.stv__switchtext strong { font-size: var(--fs-sm); }
.stv__switchtext span { font-size: var(--fs-caption); color: var(--l-text-dim); }
.stv__switch {
  width: 44px;
  height: 26px;
  flex: none;
  display: flex;
  align-items: center;
  padding: 2px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  transition: background var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.stv__switch:disabled { opacity: 0.45; }
.stv__switch span {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: var(--l-text-dim);
  transition: transform var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.stv__switch--on { background: var(--l-primary); border-color: var(--l-primary); }
.stv__switch--on span { transform: translateX(18px); background: var(--l-on-primary); }

@media (max-width: 720px) {
  .stv__stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .stv__bar { align-items: stretch; }
  .stv__spacer { display: none; }
}

/* 趋势 */
.stv__trend-head { display: flex; justify-content: space-between; align-items: flex-start; flex-wrap: wrap; gap: var(--sp-2); }
.stv__trend-sum { display: flex; flex-direction: column; gap: 2px; }
.stv__trend-sum strong { font-size: var(--fs-md); }
.stv__legend { display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap; font-size: var(--fs-caption); color: var(--l-text-dim); }
.stv__legend-item { display: inline-flex; align-items: center; gap: 4px; }
.stv__legend-item i { width: 8px; height: 8px; border-radius: 50%; }
.stv__chart { min-height: 200px; }
.stv__chart :deep(svg) { width: 100%; height: auto; min-height: 220px; display: block; overflow: visible; }
.stv__chart :deep(.chart-grid) { stroke: var(--l-outline); stroke-width: 1; }
.stv__chart :deep(.chart-tick) { fill: var(--l-text-dim); font-size: 10px; }
.stv__chart :deep(.chart-hover):hover { fill: rgb(40 91 200 / 0.20); fill: color-mix(in srgb, var(--l-primary) 20%, transparent); }
.stv__chart :deep(.chart-empty) { fill: var(--l-text-dim); font-size: 13px; }

/* 表格 */
.stv__table { display: flex; flex-direction: column; background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); overflow: hidden; }
.stv__table--flat { border: none; background: transparent; }
.stv__tr {
  display: grid;
  grid-template-columns: 2fr 1fr 1fr 1fr auto;
  gap: var(--sp-2);
  align-items: center;
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-sm);
  border-bottom: var(--stroke) solid var(--l-outline);
}
/* 磁盘健康:盘符 / 型号 / 类型 / 健康 / 可用空间 */
.stv__tr--disk { grid-template-columns: 62px minmax(0, 1.5fr) 92px 96px 110px 150px; }
/* 大文件:选择 / 文件 / 大小 / 修改时间 / 操作 */
.stv__tr--large { grid-template-columns: 28px minmax(0, 1fr) 100px 140px 64px; }
/* 巡检历史:时间 / 方式 / 存储库 / 结果 / 耗时 */
.stv__tr--hist { grid-template-columns: 150px 90px minmax(0, 1fr) 170px 90px; }
.stv__tr--trend { grid-template-columns: minmax(0, 1fr) 110px 90px 120px 70px; }
.stv__free { display: flex; align-items: baseline; gap: 4px; font-variant-numeric: tabular-nums; }
.stv__free b { color: var(--l-success); }
.stv__free small { font-size: var(--fs-xs); color: var(--l-text-dim); }
.stv__tr:last-child { border-bottom: none; }
.stv__tr--head { color: var(--l-text-dim); font-size: var(--fs-caption); background: var(--l-surface-high); }
.stv__clip { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.stv__filecell { display: flex; align-items: center; gap: 6px; min-width: 0; color: var(--l-text); }
.stv__ops { display: inline-flex; gap: var(--sp-1); }
.stv__op {
  width: 26px;
  height: 26px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.stv__op:hover { color: var(--l-text); background: var(--l-surface-high); }
.stv__op--danger:hover { color: var(--l-danger); }
.stv__checkcell { display: inline-flex; align-items: center; }
.stv__check {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--l-text-dim);
  border-radius: var(--radius-sm);
}
.stv__check:hover:not(:disabled) { color: var(--l-primary); }
.stv__check--on { color: var(--l-primary); }
.stv__check:disabled { opacity: 0.35; }
.stv__keep {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  white-space: nowrap;
}
.stv__keep--on { color: var(--l-success); }
.stv__keep input { accent-color: var(--l-success); }

.stv__pill {
  display: inline-block;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  border: var(--stroke) solid var(--l-outline);
}
.stv__pill--ok { color: var(--l-success); border-color: var(--l-success); }
.stv__pill--warn { color: var(--l-amber); border-color: var(--l-amber); }
.stv__pill--bad { color: var(--l-danger); border-color: var(--l-danger); }
.stv__pill--idle { color: var(--l-text-dim); }

.stv__note { font-size: var(--fs-caption); color: var(--l-text-dim); }
.stv__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }

.stv__dup-head, .stv__patrol-head, .stv__org-head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.stv__dup-exclude { flex: 1; min-width: 220px; max-width: 380px; }
.stv__dupgroup { display: flex; flex-direction: column; gap: var(--sp-1); background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); padding: var(--sp-3); }
.stv__dupg-head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); }
.stv__dupg-title { font-size: var(--fs-sm); font-weight: 600; }
.stv__duprow {
  display: grid;
  grid-template-columns: 24px auto minmax(0, 1fr) minmax(0, 190px) 60px;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
  padding: 3px 0;
  border-top: var(--stroke) solid transparent;
}
.stv__duprow--keep { background: rgb(22 163 74 / 0.06); background: color-mix(in srgb, var(--l-success) 6%, transparent); border-radius: var(--radius-sm); }
.stv__dupmeta { font-size: var(--fs-xs); color: var(--l-text-dim); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.stv__duprow .stv__ops { justify-content: flex-end; }
.stv__patrol-progress { display: flex; flex-direction: column; gap: var(--sp-2); font-size: var(--fs-sm); }
.stv__patrol-bar { height: 6px; border-radius: var(--radius-pill); background: var(--l-surface-high); }
.stv__patrol-fill { height: 100%; border-radius: var(--radius-pill); background: var(--l-primary); transition: width var(--dur) var(--ease); }
.stv__patrolrow {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto 100px 60px;
  gap: var(--sp-2);
  align-items: center;
  font-size: var(--fs-xs);
  padding: 3px 0;
}
.stv__jobs-title { font-size: var(--fs-md); margin-top: var(--sp-2); }
.stv__ruleform { display: flex; flex-direction: column; gap: var(--sp-3); }
.stv__cleanup-text { font-size: var(--fs-md); }
.stv__cleanup-text b { color: var(--l-danger); }

/* 概览增强 */
.stv__ovgrid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--sp-3); }
.stv__card-title--gap { margin-top: var(--sp-4); }
.stv__indexline { margin-top: var(--sp-2); }
.stv__kinds { display: flex; flex-direction: column; gap: var(--sp-2); }
/* 目录二级下钻 */
.stv__kexp {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  padding: 0;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--l-text-dim);
  cursor: pointer;
}
.stv__kexp:hover { background: var(--l-surface-high); color: var(--l-text); }
.stv__kind--child { padding-left: 16px; }
.stv__kind--child .stv__kind-bar { opacity: 0.75; }
/* 长期未访问:缩略图网格 */
.stv__hb-right { display: flex; align-items: center; gap: var(--sp-2); }
.stv__stale { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: var(--sp-3); }
@media (max-width: 1200px) { .stv__stale { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
@media (max-width: 720px) { .stv__stale { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
.stv__stalecard {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  padding: 0;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
}
.stv__stalethumb {
  display: flex;
  align-items: center;
  justify-content: center;
  aspect-ratio: 4 / 3;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  overflow: hidden;
}
.stv__stalethumb img { width: 100%; height: 100%; object-fit: cover; }
.stv__stalecard:hover .stv__stalethumb { outline: 1px solid var(--l-outline); }
.stv__stalename,
.stv__stalemeta { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-xs); }
.stv__stalename { color: var(--l-text); }
.stv__stalemeta { color: var(--l-text-dim); }
.stv__kind { display: grid; grid-template-columns: 26px minmax(0, 1fr) 40px; align-items: center; gap: var(--sp-2); }
.stv__kind-ic { color: var(--l-text-dim); display: inline-flex; justify-content: center; }
.stv__kind-main { min-width: 0; }
.stv__kind-top { display: flex; justify-content: space-between; gap: var(--sp-2); font-size: var(--fs-xs); margin-bottom: 3px; }
.stv__kind-top .stv__clip { min-width: 0; flex: 1; }
.stv__kind-top b { font-variant-numeric: tabular-nums; white-space: nowrap; }
.stv__kind-bar { height: 6px; border-radius: var(--radius-pill); background: var(--l-surface-high); overflow: hidden; }
.stv__kind-bar i { display: block; height: 100%; border-radius: var(--radius-pill); }
.stv__kind-pct { font-size: var(--fs-xs); color: var(--l-text-dim); text-align: right; font-variant-numeric: tabular-nums; }
.stv__quickgrid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--sp-2); }
.stv__quick { display: flex; gap: var(--sp-2); align-items: flex-start; padding: var(--sp-2); border-radius: var(--radius-md); background: var(--l-surface-high); }
.stv__quick-ic { color: var(--l-primary); display: inline-flex; padding-top: 2px; }
.stv__quick div { display: flex; flex-direction: column; gap: 1px; min-width: 0; }
.stv__quick strong { font-size: var(--fs-md); font-variant-numeric: tabular-nums; }
.stv__quick span { font-size: var(--fs-xs); color: var(--l-text-dim); }
.stv__feed, .stv__alerts { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 6px; }
.stv__feed li { display: grid; grid-template-columns: 112px minmax(0, 1fr) 8px; gap: var(--sp-2); align-items: center; font-size: var(--fs-xs); }
.stv__feed-time { color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.stv__feed-text b { font-weight: 600; }
.stv__feed-dot { width: 6px; height: 6px; border-radius: 50%; background: var(--l-success); }
.stv__feed-dot--bad { background: var(--l-danger); }
.stv__alerts li { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-xs); }
.stv__dot { display: inline-block; width: 8px; height: 8px; border-radius: 50%; margin-right: 6px; vertical-align: middle; }
.stv__up { color: var(--l-danger); }
.stv__down { color: var(--l-success); }

/* 建议操作 */
.stv__actions { display: grid; grid-template-columns: repeat(auto-fill, minmax(240px, 1fr)); gap: var(--sp-2); }
.stv__action {
  display: flex;
  align-items: flex-start;
  gap: var(--sp-2);
  padding: var(--sp-3);
  background: var(--l-surface-high);
  border: var(--stroke) solid transparent;
  border-radius: var(--radius-md);
  text-align: left;
  transition: border-color var(--dur-fast) var(--ease);
}
.stv__action:hover { border-color: var(--l-outline); border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline)); }
.stv__action-ic { display: inline-flex; flex: none; padding: 6px; border-radius: var(--radius-sm); }
.stv__action-ic--info { color: var(--l-primary); background: rgb(40 91 200 / 0.14); background: color-mix(in srgb, var(--l-primary) 14%, transparent); }
.stv__action-ic--warn { color: var(--l-amber); background: rgb(242 200 121 / 0.14); background: color-mix(in srgb, var(--l-amber) 14%, transparent); }
.stv__action-ic--bad { color: var(--l-danger); background: rgb(220 38 38 / 0.14); background: color-mix(in srgb, var(--l-danger) 14%, transparent); }
.stv__action-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.stv__action-main strong { font-size: var(--fs-sm); }
.stv__action-main small { font-size: var(--fs-caption); color: var(--l-text-dim); }
.stv__good {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-3);
  color: var(--l-success);
  background: var(--l-success); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-success) 8%, transparent);
  border-radius: var(--radius-md);
}
.stv__good div { display: flex; flex-direction: column; gap: 2px; }
.stv__good strong { font-size: var(--fs-sm); color: var(--l-text); }
.stv__good span { font-size: var(--fs-caption); color: var(--l-text-dim); }

/* 类型下钻 + 容量预测 */
.stv__kind--click { cursor: pointer; border-radius: var(--radius-sm); padding: 2px 4px; margin: -2px -4px; }
.stv__kind--click:hover { background: var(--l-surface-high); }
.stv__forecast-main { font-size: var(--fs-xl); font-weight: 750; letter-spacing: -0.01em; margin-bottom: var(--sp-1); }
.stv__forecast-main--risk { color: var(--l-danger); }
.stv__forecast-main--safe { color: var(--l-success); }
.stv__forecast-main--flat { color: var(--l-amber); }

/* 重复文件 */
.stv__dup-summary { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.stv__dupfile { display: flex; align-items: center; gap: 6px; min-width: 0; }
.stv__dupfile b { font-weight: 600; white-space: nowrap; }
.stv__dupfile small { color: var(--l-text-dim); font-size: var(--fs-xs); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

/* 磁盘健康 */
.stv__diskuse { display: inline-flex; align-items: center; gap: var(--sp-2); }
.stv__diskbar { width: 64px; height: 6px; border-radius: var(--radius-pill); background: var(--l-surface-high); overflow: hidden; flex: none; }
.stv__diskbar i { display: block; height: 100%; border-radius: var(--radius-pill); background: var(--l-primary); }
.stv__diskbar i.stv__libfill--warn { background: var(--l-danger); }
.stv__diskuse small { color: var(--l-text-dim); font-variant-numeric: tabular-nums; }

/* 巡检无异常 */
.stv__patrol-ok { display: flex; align-items: flex-start; gap: var(--sp-3); color: var(--l-success); }
.stv__patrol-ok .stv__card-title { margin-bottom: 4px; color: var(--l-text); }

@media (max-width: 900px) {
  .stv__ovgrid { grid-template-columns: 1fr; }
  .stv__hero-cards, .stv__hero-charts { grid-template-columns: 1fr; }
}

/* 窄屏:表格转卡片 */
@media (max-width: 760px) {
  .stv__tr--head { display: none; }
  .stv__tr {
    grid-template-columns: 1fr !important;
    gap: 4px;
    padding: var(--sp-3);
    border-bottom: var(--stroke) solid var(--l-outline);
  }
  .stv__tr .stv__cell { display: flex; align-items: center; gap: var(--sp-2); }
  .stv__tr .stv__cell[data-label]:not([data-label=''])::before {
    content: attr(data-label);
    flex: none;
    min-width: 68px;
    color: var(--l-text-dim);
  }
  .stv__tr .stv__checkcell { justify-content: flex-end; }
  .stv__duprow { grid-template-columns: 24px auto minmax(0, 1fr); }
  .stv__duprow .stv__dupmeta { grid-column: 3; }
  .stv__duprow .stv__ops { grid-column: 3; }
  .stv__patrolrow { grid-template-columns: 1fr; }
  .stv__patrolrow .stv__ops { justify-content: flex-end; }
}

/* ---------- 页头 + chip 标签(对齐 v9 存储空间) ---------- */
.stv__head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--sp-4); margin-bottom: var(--sp-3); }
.stv__crumb { display: flex; align-items: center; gap: 6px; font-size: var(--fs-xs); color: var(--l-text-dim); margin-bottom: 6px; }
.stv__crumb b { font-weight: 600; }
.stv__h1 { font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; }
.stv__sub { margin-top: 4px; font-size: var(--fs-sm); color: var(--l-text-dim); }
.stv__hd-acts { display: flex; gap: var(--sp-2); flex: none; flex-wrap: wrap; }
.stv__tabs { margin-bottom: var(--sp-3); }
.stv__chip {
  height: calc(var(--touch-target) - 8px);
  padding: 0 12px;
  border-radius: var(--radius-pill, 999px);
  border: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  background: var(--l-surface);
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.stv__chip:hover { color: var(--l-text); border-color: var(--l-text-dim); }
.stv__chip.on { background: var(--l-primary); border-color: var(--l-primary); color: var(--l-on-primary); font-weight: 600; }
</style>
