<script setup lang="ts">
// 存储页 · 概览:实时指标 / 空间构成 / 存储库管理 / 建议操作 / 长期未访问 / 磁盘健康摘要。
// 取数由主视图 StorageView.vue 调度(切页签 / 刷新时调用本组件暴露的 load)。
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnMenu from '@/components/ui/LnMenu.vue'
import DirPickModal from '@/features/browse/DirPickModal.vue'
import { thumbUrl } from '@/api/modules/files'
import {
  addLib as apiAddLib,
  updateLib as apiUpdateLib,
  removeLib as apiRemoveLib
} from '@/api/modules/system'
import { useAppStore } from '@/stores/app'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime, fmtInt } from '@/lib/format'
import { fmtSpeed } from '@/lib/speedmeter'
import { formatAgo, libHealth } from '@/lib/storageHealth'
import { buildStorageActions } from '@/lib/storageActions'
import type { StorageAction } from '@/lib/storageActions'
import { askConfirm } from '@/lib/confirm'
import * as st from '@/api/modules/storage'
import { healthClass, toleranceText } from './storageShared'
import type { LargePreset, StorageTabApi, StorageTotals } from './storageShared'

const emit = defineEmits<{
  'api-ready': [api: StorageTabApi]
  'switch-tab': [tab: '磁盘健康' | '大文件' | '重复文件' | '趋势']
  'drill-large': [preset: LargePreset]
  totals: [totals: StorageTotals]
}>()

const app = useAppStore()
const router = useRouter()

// KeepAlive 下是否停留在本页签:概览轮询用它替代原来的 tab 判断
const active = ref(true)
onDeactivated(() => {
  active.value = false
})
onActivated(() => {
  active.value = true
})

// 概览里也会读一次重复文件结果(给「建议操作」用),与重复文件页签各自独立。
const dups = ref<st.DupStatus | null>(null)

// ---- 概览 / 存储库管理 ----
const libOverview = ref<st.OverviewResp | null>(null)
const libsLoading = ref(false)
/** 概览整块读取失败的原因:一条数据都没读到时给整块错误态,刷新失败时给内联提示(N-19)。 */
const loadError = ref('')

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
      readOnly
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
      health
    }
  })
)

const libTotalBytes = (l: { totalMB: number }) => Math.max(0, l.totalMB) * 1024 * 1024
const libFreeBytes = (l: { freeMB: number }) => Math.max(0, l.freeMB) * 1024 * 1024
function libUsedPct(l: { totalMB: number; freeMB: number }): number {
  const t = libTotalBytes(l)
  if (t <= 0) return 0
  return Math.min(100, Math.round(((t - libFreeBytes(l)) / t) * 100))
}

async function load() {
  libsLoading.value = true
  loadError.value = ''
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
    emit('totals', overviewStats.value)
  } catch (e) {
    // 已有内容时不 toast 轰炸,由模板的内联错误条提示;一条都没读到时给整块错误态。
    loadError.value = e instanceof Error ? e.message : '读取存储库失败'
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
    { key: 'remove', label: '移除存储库', icon: 'trash', danger: true }
  ]
}
function onLibMenu(
  l: { id: string; name: string; path: string; readOnly: boolean; enabled: boolean },
  key: string
) {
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
    await apiAddLib(
      addName.value.trim() || path.split(/[\\/]/).filter(Boolean).pop() || '新目录',
      path
    )
    addNameOpen.value = false
    addPath.value = ''
    addName.value = ''
    toast('存储库已添加', 'ok')
    await app.refreshLibs()
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '添加失败', 'err')
  } finally {
    addBusy.value = false
  }
}

// 存储库设置:库名 / 目录 / 只读
const renameOpen = ref(false)
const renameTarget = ref<{
  id: string
  name: string
  path: string
  readOnly: boolean
  enabled: boolean
} | null>(null)
const renameName = ref('')
const renamePath = ref('')
const renameReadOnly = ref(false)
const settingsPickOpen = ref(false)
const renameBusy = ref(false)

function openRename(l: {
  id: string
  name: string
  path: string
  readOnly: boolean
  enabled: boolean
}) {
  renameTarget.value = {
    id: l.id,
    name: l.name,
    path: l.path,
    readOnly: l.readOnly,
    enabled: l.enabled
  }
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
      enabled: t.enabled
    })
    renameOpen.value = false
    toast('存储库设置已更新', 'ok')
    await app.refreshLibs()
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    renameBusy.value = false
  }
}

async function removeLibrary(l: { id: string; name: string }) {
  if (!(await askConfirm(`移除存储库「${l.name}」?\n仅从列表取消注册,不会删除磁盘上的任何文件。`)))
    return
  try {
    await apiRemoveLib(l.id)
    toast('存储库已移除', 'ok')
    await app.refreshLibs()
    await load()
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

// ---- 概览:磁盘健康摘要(最多两行) ----
const healthSummary = ref<st.DiskHealthResp | null>(null)

// 概览增强:空间构成(按顶层目录 / 文件类型) / 快捷状态 / 最近活动 / 未读告警
const KIND_META: Record<string, { label: string; icon: string; color: string }> = {
  video: { label: '视频', icon: 'video', color: 'var(--l-primary)' },
  image: { label: '图片', icon: 'image', color: 'var(--l-success)' },
  audio: { label: '音频', icon: 'music', color: 'var(--l-amber)' },
  other: { label: '其他文件', icon: 'file', color: '#8B5CF6' }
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
    const meta = isDir
      ? { label: it.name, icon: 'folder', color: 'var(--l-primary)' }
      : (KIND_META[it.key] ?? KIND_META.other)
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
      open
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
        open: false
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
    emit('drill-large', { kind: r.key, sort: 'size', order: 'desc' })
    return
  }
  if (r.libId) void router.push(`/browse?lib=${r.libId}&path=${encodeURIComponent(r.key)}`)
}
const overviewQuick = computed(() => {
  const o = libOverview.value
  return [
    {
      label: '回收站',
      value: `${o?.trash?.count ?? 0} 项`,
      sub: fmtSize(o?.trash?.bytes ?? 0),
      icon: 'trash',
      tab: '大文件'
    },
    {
      label: '分享链接',
      value: `${o?.shares?.count ?? 0} 条`,
      sub: '对外分享中',
      icon: 'link',
      tab: '概览'
    },
    {
      label: '已登记设备',
      value: `${o?.devices?.count ?? 0} 台`,
      sub: '访问控制',
      icon: 'smartphone',
      tab: '概览'
    },
    {
      label: '未读告警',
      value: `${o?.unreadAlerts ?? 0} 条`,
      sub: o?.index?.scanning ? '索引进行中' : '索引空闲',
      icon: 'info',
      tab: '概览'
    }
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
    stalePreview.value = await st.storageLarge({
      olderThanDays: STALE_DAYS,
      sort: 'time',
      order: 'asc',
      limit: 8
    })
  } catch {
    stalePreview.value = null
  } finally {
    staleLoading.value = false
  }
}
const staleItems = computed(() =>
  (stalePreview.value?.items ?? []).filter((i) => i.libId && i.path)
)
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
  emit('drill-large', { kind: '', minMB: 0, olderDays: STALE_DAYS, sort: 'time', order: 'asc' })
}

// ---- 概览:建议操作(按真实数据生成,全部正常时为空) ----
const storageActions = computed<StorageAction[]>(() =>
  buildStorageActions({
    trashCount: libOverview.value?.trash?.count ?? 0,
    trashBytes: libOverview.value?.trash?.bytes ?? 0,
    dupScanned:
      !!dups.value && (dups.value.scannedAt != null || (dups.value.groups?.length ?? 0) > 0),
    dupGroups: dups.value?.candidateGroups ?? dups.value?.groups?.length ?? 0,
    dupWastedBytes: dups.value?.wastedBytes ?? 0,
    libs: libCards.value.map((l) => ({
      id: l.id,
      name: l.name,
      usedPct: l.usedPct,
      freeBytes: l.freeBytes
    })),
    unreadAlerts: libOverview.value?.unreadAlerts ?? 0,
    staleCount: stalePreview.value?.total ?? 0,
    staleBytes: stalePreview.value?.totalSize ?? 0
  })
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
      void router.push('/browse?scope=trash')
      break
    case 'duplicates':
      emit('switch-tab', '重复文件')
      break
    case 'library':
      if (a.libId) void router.push(`/browse?lib=${a.libId}`)
      break
    case 'alerts':
      alertsExpanded.value = true
      requestAnimationFrame(() =>
        document
          .getElementById('stv-alerts')
          ?.scrollIntoView({ behavior: 'smooth', block: 'center' })
      )
      break
    case 'stale':
      gotoStaleList()
      break
  }
}

/** 生成圆形进度环 conic-gradient CSS(每张卡片固定不同色) */
function ringColor(kind: 'cpu' | 'mem' | 'net', pct: number): Record<string, string> {
  const clamped = Math.max(0, Math.min(100, pct))
  const colorMap: Record<string, string> = { cpu: '#3b82f6', mem: '#a78bfa', net: '#f97316' }
  const c = colorMap[kind] ?? '#22c55e'
  // 用 CSS 变量交给 ::before 画环(带中心镂空),元素本身不再着色
  return {
    '--ring': `conic-gradient(${c} 0% ${clamped}%, rgb(255 255 255 / 14%) ${clamped}% 100%)`
  }
}

// ---------- 实时时序采样(给 SVG 折线图) ----------
const HIST_WINDOW = 36 // 保留最近 36 次采样 // 每 5 秒采样一次
const STV_MIN_SAMPLES = 3 // 少于 3 个采样点时折线看不出趋势,先显示「采样中」占位
const stvCpuHist = ref<number[]>([])
const stvMemHist = ref<number[]>([])
const stvUpHist = ref<number[]>([])
const stvDnHist = ref<number[]>([])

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
    stvUpHist.value.length >= STV_MIN_SAMPLES
)

/** 概览页轮询:只刷新 overview 轻量数据并采样,不触发磁盘 / 索引等重查询。 */
async function poll() {
  if (!active.value || document.visibilityState !== 'visible') return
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
  return arr
    .map(
      (v, i) => `${i === 0 ? 'M' : 'L'}${(i * step).toFixed(1)},${(h - (v / top) * h).toFixed(1)}`
    )
    .join(' ')
}

/** 面积 path — 折线 + 下底线闭合 */
function sparkArea(arr: number[], max = 100): string {
  if (arr.length < 2) return ''
  const w = 100
  const h = 40
  const step = w / (arr.length - 1)
  const top = Math.max(1, max)
  let d = arr
    .map(
      (v, i) => `${i === 0 ? 'M' : 'L'}${(i * step).toFixed(1)},${(h - (v / top) * h).toFixed(1)}`
    )
    .join(' ')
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

async function onFilterChange() {
  await load()
}

/** 归档完成后刷新「长期未访问」预览(与原 onArchiveDest 里的那次请求一致)。 */
async function reloadStale() {
  await loadStalePreview()
}

onBeforeUnmount(() => {
  /* 轮询定时器由主视图统一管理 */
})
onMounted(() => emit('api-ready', { load, onFilterChange, reloadStale, poll }))
</script>

<template>
  <section class="stv__hero" data-testid="storage-hero">
    <!-- 3 张实时指标卡:环形仪表 + 明细行 -->
    <div class="stv__hero-cards">
      <!-- CPU -->
      <div class="stv__hero-card">
        <div class="stv__hero-ring" :style="ringColor('cpu', libOverview?.system?.cpuPct ?? 0)">
          <span class="stv__hero-ring-inner"
            >{{ (libOverview?.system?.cpuPct ?? 0).toFixed(0) }}%</span
          >
        </div>
        <div class="stv__hero-detail">
          <div class="stv__hero-detail-top">
            <LnIcon name="monitor" :size="15" />
            <span
              class="stv__hero-label"
              title="Go 服务进程自身的 CPU 占用:按协程密度相对 CPU 核心数估算,不是操作系统级 CPU"
              >进程 CPU</span
            >
          </div>
          <ul class="stv__hero-rows">
            <li>
              <span>进程 (goroutine)</span><b>{{ libOverview?.system?.goroutine ?? 0 }}</b>
            </li>
            <li>
              <span>核心数</span><b>{{ libOverview?.system?.numCpu ?? 0 }}</b>
            </li>
            <li>
              <span>GC 次数</span><b>{{ libOverview?.system?.gcCount ?? 0 }}</b>
            </li>
            <li>
              <span>运行时长</span><b>{{ stvUptimeStr }}</b>
            </li>
          </ul>
        </div>
      </div>
      <!-- 内存 -->
      <div class="stv__hero-card">
        <div class="stv__hero-ring" :style="ringColor('mem', libOverview?.system?.memPct ?? 0)">
          <span class="stv__hero-ring-inner"
            >{{ (libOverview?.system?.memPct ?? 0).toFixed(0) }}%</span
          >
        </div>
        <div class="stv__hero-detail">
          <div class="stv__hero-detail-top">
            <LnIcon name="archive" :size="15" />
            <span class="stv__hero-label" title="Go 服务进程的运行时内存,不是整机内存"
              >进程内存</span
            >
          </div>
          <ul class="stv__hero-rows">
            <li>
              <span>已分配</span><b>{{ fmtSize(libOverview?.system?.memAlloc ?? 0) }}</b>
            </li>
            <li>
              <span>进程堆</span><b>{{ fmtSize(libOverview?.system?.memHeapSys ?? 0) }}</b>
            </li>
            <li>
              <span>进程合计</span><b>{{ fmtSize(libOverview?.system?.memSys ?? 0) }}</b>
            </li>
            <li>
              <span>下次 GC</span><b>{{ fmtSize(libOverview?.system?.nextGc ?? 0) }}</b>
            </li>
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
            <li>
              <span>已用</span><b>{{ fmtSize(overviewStats.used) }}</b>
            </li>
            <li>
              <span>总容量</span><b>{{ fmtSize(overviewStats.total) }}</b>
            </li>
            <li>
              <span>可用</span><b>{{ fmtSize(overviewStats.free) }}</b>
            </li>
            <li>
              <span>文件数</span><b>{{ fmtInt(overviewStats.files) }}</b>
            </li>
          </ul>
        </div>
      </div>
    </div>

    <!-- 3 张趋势卡:当前值 + 实时折线;采样不足 3 点时改显示「采样中」占位,避免纯空框 -->
    <div class="stv__hero-charts">
      <div class="stv__hero-spark">
        <div class="stv__hero-spark-title">
          <span>进程 CPU · 最近 {{ stvCpuHist.length }} 次采样</span>
          <span class="stv__chart-val"
            ><i class="stv__chart-dot" style="background: #3b82f6" />{{
              (libOverview?.system?.cpuPct ?? 0).toFixed(1)
            }}%</span
          >
        </div>
        <div v-if="!stvChartsReady" class="stv__chart-wait" data-testid="chart-placeholder">
          <span class="stv__skeleton stv__chart-wait-bar" />
          <span class="stv__skeleton stv__chart-wait-bar stv__chart-wait-bar--short" />
          <span class="stv__chart-wait-tip">采样中，约 10 秒后出图</span>
        </div>
        <svg v-else :viewBox="sparkViewBox" preserveAspectRatio="none" class="stv__hero-spark-svg">
          <defs>
            <linearGradient id="sparkCpu" x1="0" x2="0" y1="0" y2="1">
              <stop offset="0%" stop-color="#3b82f6" stop-opacity="0.35" />
              <stop offset="100%" stop-color="#3b82f6" stop-opacity="0" />
            </linearGradient>
          </defs>
          <path :d="sparkArea(stvCpuHist)" fill="url(#sparkCpu)" />
          <path
            :d="sparkLine(stvCpuHist)"
            fill="none"
            stroke="#3b82f6"
            stroke-width="1.8"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </svg>
      </div>
      <div class="stv__hero-spark">
        <div class="stv__hero-spark-title">
          <span>进程堆占用 · 最近 {{ stvMemHist.length }} 次采样</span>
          <span class="stv__chart-val"
            ><i class="stv__chart-dot" style="background: #a78bfa" />{{
              (libOverview?.system?.memPct ?? 0).toFixed(1)
            }}%</span
          >
        </div>
        <div v-if="!stvChartsReady" class="stv__chart-wait" data-testid="chart-placeholder">
          <span class="stv__skeleton stv__chart-wait-bar" />
          <span class="stv__skeleton stv__chart-wait-bar stv__chart-wait-bar--short" />
          <span class="stv__chart-wait-tip">采样中，约 10 秒后出图</span>
        </div>
        <svg v-else :viewBox="sparkViewBox" preserveAspectRatio="none" class="stv__hero-spark-svg">
          <defs>
            <linearGradient id="sparkMem" x1="0" x2="0" y1="0" y2="1">
              <stop offset="0%" stop-color="#a78bfa" stop-opacity="0.35" />
              <stop offset="100%" stop-color="#a78bfa" stop-opacity="0" />
            </linearGradient>
          </defs>
          <path :d="sparkArea(stvMemHist)" fill="url(#sparkMem)" />
          <path
            :d="sparkLine(stvMemHist)"
            fill="none"
            stroke="#a78bfa"
            stroke-width="1.8"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </svg>
      </div>
      <div class="stv__hero-spark">
        <div class="stv__hero-spark-title">
          <span>网络传输 · 最近 {{ stvUpHist.length }} 次采样</span>
          <span class="stv__legend">
            <span><i style="background: #22c55e" />上 {{ fmtSpeed(stvUpBps) }}</span>
            <span><i style="background: #f97316" />下 {{ fmtSpeed(stvDownBps) }}</span>
          </span>
        </div>
        <div v-if="!stvChartsReady" class="stv__chart-wait" data-testid="chart-placeholder">
          <span class="stv__skeleton stv__chart-wait-bar" />
          <span class="stv__skeleton stv__chart-wait-bar stv__chart-wait-bar--short" />
          <span class="stv__chart-wait-tip">采样中，约 10 秒后出图</span>
        </div>
        <svg v-else :viewBox="sparkViewBox" preserveAspectRatio="none" class="stv__hero-spark-svg">
          <path :d="sparkArea(stvUpHist, stvNetMax)" fill="#22c55e" fill-opacity="0.18" />
          <path
            :d="sparkLine(stvUpHist, stvNetMax)"
            fill="none"
            stroke="#22c55e"
            stroke-width="1.6"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
          <path :d="sparkArea(stvDnHist, stvNetMax)" fill="#f97316" fill-opacity="0.18" />
          <path
            :d="sparkLine(stvDnHist, stvNetMax)"
            fill="none"
            stroke="#f97316"
            stroke-width="1.6"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </svg>
      </div>
    </div>
  </section>

  <!-- hero 下方的管理面汇总:容量明细(已用/总容量/可用/文件数)已在上方面板内,这里只放不重复的指标 -->
  <div v-if="libOverview" class="stv__stats">
    <div class="stv__stat" data-testid="storage-stat">
      <span>存储库</span><strong>{{ libCards.length }} 个</strong>
    </div>
    <div class="stv__stat">
      <span>最近扫描</span><strong>{{ indexScanLabel }}</strong>
    </div>
    <div class="stv__stat">
      <span>分享链接</span><strong>{{ libOverview?.shares?.count ?? 0 }} 条</strong>
    </div>
    <div class="stv__stat">
      <span>已登记设备</span><strong>{{ libOverview?.devices?.count ?? 0 }} 台</strong>
    </div>
  </div>

  <LnCard v-if="libOverview" class="stv__card">
    <div class="stv__hb-head">
      <h3 class="stv__card-title">建议操作</h3>
      <span v-if="storageActions.length" class="stv__dim"
        >{{ storageActions.length }} 项待处理</span
      >
    </div>
    <div v-if="storageActions.length" class="stv__actions">
      <button
        v-for="(a, i) in storageActions"
        :key="`${a.kind}-${a.libId || i}`"
        class="stv__action"
        type="button"
        @click="runAction(a)"
      >
        <span class="stv__action-ic" :class="`stv__action-ic--${a.tone}`"
          ><LnIcon :name="actionIcon(a.kind)" :size="16"
        /></span>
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
          <img
            decoding="async"
            v-if="staleHasThumb(it)"
            :src="staleThumb(it)"
            :alt="it.name"
            loading="lazy"
          />
          <LnIcon v-else :name="it.kind === 'audio' ? 'music' : 'file'" :size="24" />
        </span>
        <span class="stv__stalename">{{ it.name }}</span>
        <span class="stv__stalemeta">{{ fmtSize(it.size) }} · {{ formatAgo(it.modTime) }}</span>
      </button>
    </div>
    <LnEmptyState v-else compact icon="folder" title="没有需要归档的旧文件" hint="近一年内都有修改。" />
  </LnCard>

  <!-- 刷新失败但概览已渲染:内联提示 + 重试,不把整页换成错误块(N-19) -->
  <div v-if="loadError && libOverview" class="stv__inline-err" role="alert">
    <LnIcon name="alert" :size="14" />
    <span>{{ loadError }}</span>
    <LnBtn size="sm" variant="ghost" @click="load">重试</LnBtn>
  </div>

  <div v-if="libsLoading && !libOverview" class="stv__libgrid">
    <LnCard v-for="n in 3" :key="n" class="stv__libcard stv__skeleton-card">
      <span class="stv__skeleton stv__skeleton--title" />
      <span class="stv__skeleton stv__skeleton--line" />
      <span class="stv__skeleton stv__skeleton--bar" />
      <span class="stv__skeleton stv__skeleton--line" />
    </LnCard>
  </div>
  <LnErrorState
    v-else-if="loadError && !libOverview"
    title="存储概览没加载出来"
    :hint="loadError"
    :busy="libsLoading"
    @retry="load"
  />
  <LnEmptyState
    v-else-if="libCards.length === 0"
    icon="drive"
    title="还没有存储库"
    hint="添加一个服务器目录后即可开始浏览、上传与管理文件"
  >
    <LnBtn variant="primary" icon="plus" @click="openAddLib">添加存储库</LnBtn>
  </LnEmptyState>
  <div v-else class="stv__libgrid">
    <LnCard v-for="l in libCards" :key="l.id" class="stv__libcard" interactive>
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
          >{{ l.health.label }}</span
        >
        <span class="stv__pill" :class="l.enabled ? 'stv__pill--ok' : 'stv__pill--idle'">{{
          l.enabled ? '运行中' : '已停用'
        }}</span>
      </div>
      <div class="stv__libbar">
        <div
          class="stv__libfill"
          :class="{ 'stv__libfill--warn': l.usedPct >= 90, 'stv__libfill--off': l.offline }"
          :style="{ width: `${l.offline ? 100 : l.usedPct}%` }"
        />
      </div>
      <div class="stv__libmeta">
        <span v-if="l.offline">路径不可访问</span>
        <template v-else>
          <span>已用 {{ l.usedPct }}%</span>
          <span
            >{{ fmtSize(libTotalBytes(l) - libFreeBytes(l)) }} /
            {{ fmtSize(libTotalBytes(l)) }}</span
          >
        </template>
      </div>
      <p class="stv__libfiles">
        <template v-if="l.offline"
          >索引记录 {{ fmtInt(l.files) }} 文件 · {{ fmtSize(l.bytes) }}</template
        >
        <template v-else
          >剩余 {{ fmtSize(l.freeBytes) }} ({{ l.freePct }}%) · {{ fmtInt(l.files) }} 文件 ·
          {{ fmtSize(l.bytes) }}</template
        >
        <span v-if="l.mediaType" class="stv__pill stv__pill--idle">{{ l.mediaType }}</span>
        <span v-if="l.offline" class="stv__pill stv__pill--bad">离线</span>
        <span v-if="l.readOnly" class="stv__pill stv__pill--idle">只读</span>
        <span
          v-if="!l.offline"
          class="stv__pill stv__pill--idle"
          :title="`可用空间低于 ${l.warnPct}% 告警、低于 ${l.criticalPct}% 严重`"
          >阈值 {{ l.warnPct }}% / {{ l.criticalPct }}%</span
        >
      </p>
      <p class="stv__libscan">索引扫描:{{ indexScanAgo }}</p>
      <div class="stv__libops">
        <LnBtn variant="tonal" size="sm" icon="folder" @click="router.push(`/browse?lib=${l.id}`)"
          >浏览</LnBtn
        >
        <LnMenu
          :open="libMenuId === l.id"
          :items="libMenuItems()"
          @update:open="libMenuId = $event ? l.id : ''"
          @select="onLibMenu(l, $event)"
        >
          <button class="stv__op" type="button" title="更多操作">
            <LnIcon name="more" :size="16" />
          </button>
        </LnMenu>
      </div>
    </LnCard>
    <button class="stv__libadd" type="button" @click="openAddLib">
      <LnIcon name="plus" :size="28" />
      <span>添加存储库</span>
      <small>选择服务器目录,并可自定义库名</small>
    </button>
  </div>

  <LnCard v-if="healthSummary" class="stv__card stv__hb">
    <div class="stv__hb-head">
      <h3 class="stv__card-title">磁盘健康</h3>
      <LnBtn variant="ghost" size="sm" @click="emit('switch-tab', '磁盘健康')">查看详情</LnBtn>
    </div>
    <p v-if="!healthSummary.supported" class="stv__dim">
      {{ healthSummary.reason || '当前环境不支持磁盘健康查询' }}
    </p>
    <div v-else class="stv__hb-list">
      <div v-for="d in healthSummary.disks" :key="d.drive + d.model" class="stv__hb-item">
        <span class="stv__hb-drive">{{ d.drive }}</span>
        <span class="stv__hb-model stv__clip" :title="d.model">{{ d.model }}</span>
        <span class="stv__pill" :class="`stv__pill--${healthClass(d.healthStatus)}`">{{
          toleranceText(d.healthStatus)
        }}</span>
        <span class="stv__hb-free"
          ><b>{{ d.freeGB }} GB</b> 可用</span
        >
      </div>
    </div>
    <p v-if="healthSummary.note" class="stv__dim">{{ healthSummary.note }}</p>
  </LnCard>

  <div class="stv__ovgrid">
    <LnCard class="stv__card">
      <div class="stv__hb-head">
        <h3 class="stv__card-title">空间构成</h3>
        <div class="stv__seg">
          <LnChip :active="breakGroup === 'dir'" clickable @click="breakGroup = 'dir'"
            >按目录</LnChip
          >
          <LnChip :active="breakGroup === 'kind'" clickable @click="breakGroup = 'kind'"
            >按类型</LnChip
          >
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
            <div class="stv__kind-bar">
              <i :style="{ width: `${k.pct}%`, background: k.color }" />
            </div>
          </div>
          <span class="stv__kind-pct">{{ k.pct }}%</span>
        </div>
      </div>
      <LnEmptyState
        v-else
        compact
        icon="pie"
        title="还没有索引数据"
        :hint="breakGroup === 'dir' ? '完成一次索引后这里会展示目录占用。' : '完成一次索引后这里会展示文件类型构成。'"
      />
      <p v-if="breakRest" class="stv__dim">
        其余 {{ breakRest.count }} 项 · {{ fmtSize(breakRest.bytes) }}
      </p>
      <p class="stv__dim stv__indexline">
        索引文件 {{ fmtInt(overviewIndex?.fileCount ?? overviewStats.files) }} 个 ·
        <template v-if="overviewIndex?.scanning">正在扫描…</template>
        <template v-else-if="overviewIndex?.lastScan"
          >最近扫描 {{ fmtTime(overviewIndex.lastScan) }}</template
        >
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
          <div>
            <strong>{{ q.value }}</strong><span>{{ q.label }} · {{ q.sub }}</span>
          </div>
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
      <LnEmptyState v-else compact icon="list" title="暂无活动记录" hint="索引、巡检等后台动作会记录在这里。" />

      <template v-if="overviewAlerts.length">
        <h3 id="stv-alerts" class="stv__card-title stv__card-title--gap">
          告警 <span class="stv__pill stv__pill--warn">{{ unreadAlertsLabel }}</span>
          <LnBtn
            v-if="alertsExpanded && (libOverview?.alerts?.length ?? 0) > 4"
            variant="ghost"
            size="sm"
            @click="alertsExpanded = false"
            >收起</LnBtn
          >
        </h3>
        <ul class="stv__alerts">
          <li v-for="(a, i) in overviewAlerts" :key="a.id || i">
            <span
              class="stv__pill"
              :class="`stv__pill--${a.level === 'error' ? 'bad' : a.level === 'warn' ? 'warn' : 'idle'}`"
              >{{ a.level }}</span
            >
            <span class="stv__clip">{{ a.text }}</span>
          </li>
        </ul>
      </template>
    </LnCard>
  </div>

  <DirPickModal
    :open="addPickOpen"
    @update:open="addPickOpen = $event"
    @confirm="onAddPathPicked"
  />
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
        <LnBtn variant="tonal" size="sm" icon="folder" @click="settingsPickOpen = true"
          >更改目录</LnBtn
        >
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
      >
        <span />
      </button>
    </div>
    <template #footer>
      <LnBtn variant="ghost" @click="renameOpen = false">取消</LnBtn>
      <LnBtn variant="primary" :loading="renameBusy" @click="confirmRename">保存</LnBtn>
    </template>
  </LnModal>
  <DirPickModal
    :open="settingsPickOpen"
    @update:open="settingsPickOpen = $event"
    @confirm="onSettingsPathPicked"
  />
</template>

<style scoped>
.stv__seg {
  display: flex;
  align-items: center;
  gap: var(--sp-1);
}
.stv__card {
  padding: var(--sp-3);
}
.stv__card-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-sm);
  font-weight: 600;
  letter-spacing: 0.01em;
  color: var(--l-text);
  margin-bottom: var(--sp-2);
}
/* 小标题前加一段主色短杠,和正文拉开层级 */
.stv__card-title::before {
  content: '';
  flex: none;
  width: 3px;
  height: 13px;
  border-radius: 2px;
  background: var(--l-primary);
}
/* 数据驾驶舱:始终深色的二级语言,与浅色页面形成有意对比;主色跟随主题派生 */
.stv__hero {
  position: relative;
  padding: var(--sp-6);
  border-radius: var(--radius-lg);
  overflow: hidden;
  border: var(--stroke) solid var(--l-outline);
  background: linear-gradient(135deg, #0d1a26 0%, #122a3d 48%, #0b141d 100%);
  background:
    radial-gradient(
      120% 140% at 88% 8%,
      color-mix(in srgb, var(--l-primary) 34%, transparent) 0%,
      transparent 55%
    ),
    linear-gradient(
      135deg,
      color-mix(in srgb, var(--l-primary) 18%, #0b141d) 0%,
      color-mix(in srgb, var(--l-primary) 30%, #0b141d) 48%,
      #0b141d 100%
    );
  box-shadow: var(--sh-2);
}
/* 纯 CSS 细网格纹理:两层线性渐变交叉,不依赖图片 */
.stv__hero::before {
  content: '';
  position: absolute;
  inset: 0;
  z-index: 1;
  background-image:
    linear-gradient(to right, rgb(255 255 255 / 5%) 1px, transparent 1px),
    linear-gradient(to bottom, rgb(255 255 255 / 5%) 1px, transparent 1px);
  background-size: 28px 28px;
  -webkit-mask-image: linear-gradient(to bottom, #000 0%, transparent 85%);
  mask-image: linear-gradient(to bottom, #000 0%, transparent 85%);
  pointer-events: none;
}
.stv__hero-cards {
  position: relative;
  z-index: 2;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--sp-4);
}
.stv__hero-charts {
  position: relative;
  z-index: 2;
  margin-top: var(--sp-4);
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--sp-4);
}
.stv__hero-rows {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.stv__hero-rows li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: var(--fs-xs);
  color: rgb(255 255 255 / 52%);
  font-variant-numeric: tabular-nums;
}
.stv__hero-rows b {
  font-weight: 600;
  color: #fff;
}
.stv__chart-val {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: var(--fs-sm);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--l-text);
}
.stv__chart-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  display: inline-block;
  flex: none;
  background: var(--l-text-dim);
}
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
.stv__hero-ring::before {
  content: '';
  position: absolute;
  inset: 0;
  border-radius: 50%;
  background: rgb(255 255 255 / 14%));
  -webkit-mask: radial-gradient(circle at 50% 50%, transparent 0 24px, #000 24.5px);
  mask: radial-gradient(circle at 50% 50%, transparent 0 24px, #000 24.5px);
}
.stv__hero-ring-inner {
  position: relative;
  z-index: 1;
  font-size: var(--fs-sm);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: #fff;
  text-shadow: var(--sh-text-soft);
}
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
  font-size: var(--fs-caption);
  font-weight: 500;
  letter-spacing: 0.01em;
}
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
  font-size: var(--fs-xs);
  font-weight: 500;
  color: var(--l-text-dim);
  padding: 0 2px 4px;
}
.stv__legend {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  font-size: var(--fs-xs);
}
.stv__legend i {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  display: inline-block;
  margin-right: 2px;
  vertical-align: middle;
}
.stv__hero-spark-svg {
  width: 100%;
  height: 44px;
  display: block;
}
.stv__chart-wait {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 6px;
  height: 44px;
}
.stv__chart-wait-bar {
  height: 6px;
}
.stv__chart-wait-bar--short {
  width: 62%;
}
.stv__chart-wait-tip {
  font-size: var(--fs-xs);
  line-height: 1.2;
  color: var(--l-text-dim);
}
.stv__stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
}
.stv__stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--sp-3) var(--sp-4);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.stv__stat span {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__stat strong {
  font-size: var(--fs-lg);
  font-variant-numeric: tabular-nums;
}
.stv__hb {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.stv__hb-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.stv__hb-head .stv__card-title {
  margin-bottom: 0;
}
.stv__hb-list {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
  gap: var(--sp-2);
}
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
.stv__hb-drive {
  font-weight: 700;
}
.stv__hb-model {
  flex: 1;
  min-width: 0;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.stv__hb-free {
  white-space: nowrap;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__hb-free b {
  color: var(--l-success);
}
.stv__libgrid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(268px, 1fr));
  gap: var(--sp-3);
  align-items: stretch;
}
.stv__libcard {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.stv__libcard-top {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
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
.stv__libtitles {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}
.stv__libtitles strong {
  font-size: var(--fs-md);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stv__libtitles span {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stv__libbar {
  height: 8px;
  margin-top: var(--sp-1);
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.stv__libfill {
  height: 100%;
  border-radius: var(--radius-pill);
  background: linear-gradient(90deg, var(--l-primary), #6d94e8);
  background: linear-gradient(
    90deg,
    var(--l-primary),
    color-mix(in srgb, var(--l-primary) 60%, #fff)
  );
  transition: width var(--dur) var(--ease);
}
.stv__libfill--warn {
  background: linear-gradient(90deg, var(--l-amber), var(--l-danger));
}
.stv__libfill--off {
  background: var(--l-outline);
}
.stv__libmeta {
  display: flex;
  justify-content: space-between;
  gap: var(--sp-2);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
.stv__libfiles {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.stv__libscan {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__libops {
  display: flex;
  align-items: center;
  gap: var(--sp-1);
  flex-wrap: wrap;
  margin-top: auto;
  padding-top: var(--sp-1);
}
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
.stv__libadd:hover {
  color: var(--l-primary);
  border-color: var(--l-primary);
  background: rgb(40 91 200 / 0.05);
  background: color-mix(in srgb, var(--l-primary) 5%, transparent);
}
.stv__libadd span {
  font-size: var(--fs-md);
  font-weight: 600;
}
.stv__libadd small {
  font-size: var(--fs-xs);
}
/* 刷新失败但概览已渲染时的内联错误条(N-19) */
.stv__inline-err {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-sm);
  color: var(--l-danger);
  border: var(--stroke) solid var(--l-danger);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-danger) 8%, transparent);
}
.stv__inline-err > span {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stv__modal-path {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  word-break: break-all;
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface-high);
  border-radius: var(--radius-md);
  margin-bottom: var(--sp-3);
}
.stv__empty-hint {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  padding: var(--sp-3);
}
.stv__skeleton-card {
  min-height: 188px;
}
.stv__skeleton {
  display: block;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: linear-gradient(
    90deg,
    var(--l-surface-high) 25%,
    color-mix(in srgb, var(--l-surface-high) 55%, var(--l-outline)) 50%,
    var(--l-surface-high) 75%
  );
  background-size: 200% 100%;
  animation: stvSkeleton 1.2s ease-in-out infinite;
}
.stv__skeleton--title {
  height: 16px;
  width: 55%;
}
.stv__skeleton--line {
  height: 10px;
  width: 80%;
}
.stv__skeleton--bar {
  height: 8px;
  width: 100%;
}
.stv__skeleton-list {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-3);
}
.stv__skeleton--row {
  height: 18px;
}
.stv__dirpick {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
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
.stv__switchtext {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.stv__switchtext strong {
  font-size: var(--fs-sm);
}
.stv__switchtext span {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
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
  transition:
    background var(--dur-fast) var(--ease),
    border-color var(--dur-fast) var(--ease);
}
.stv__switch:disabled {
  opacity: 0.45;
}
.stv__switch span {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: var(--l-text-dim);
  transition:
    transform var(--dur-fast) var(--ease),
    background var(--dur-fast) var(--ease);
}
.stv__switch--on {
  background: var(--l-primary);
  border-color: var(--l-primary);
}
.stv__switch--on span {
  transform: translateX(18px);
  background: var(--l-on-primary);
}
.stv__legend {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  flex-wrap: wrap;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__clip {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stv__op {
  width: 26px;
  height: 26px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.stv__op:hover {
  color: var(--l-text);
  background: var(--l-surface-high);
}
.stv__pill {
  display: inline-block;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  border: var(--stroke) solid var(--l-outline);
}
.stv__pill--ok {
  color: var(--l-success);
  border-color: var(--l-success);
}
.stv__pill--warn {
  color: var(--l-amber);
  border-color: var(--l-amber);
}
.stv__pill--bad {
  color: var(--l-danger);
  border-color: var(--l-danger);
}
.stv__pill--idle {
  color: var(--l-text-dim);
}
.stv__dim {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__ovgrid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--sp-3);
}
.stv__card-title--gap {
  margin-top: var(--sp-4);
}
.stv__indexline {
  margin-top: var(--sp-2);
}
.stv__kinds {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.stv__kexp {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-xs);
  background: transparent;
  color: var(--l-text-dim);
  cursor: pointer;
}
.stv__kexp:hover {
  background: var(--l-surface-high);
  color: var(--l-text);
}
.stv__kind--child {
  padding-left: 16px;
}
.stv__kind--child .stv__kind-bar {
  opacity: 0.75;
}
.stv__hb-right {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
.stv__stale {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: var(--sp-3);
}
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
.stv__stalethumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.stv__stalecard:hover .stv__stalethumb {
  outline: 1px solid var(--l-outline);
}
.stv__stalename,
.stv__stalemeta {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-xs);
}
.stv__stalename {
  color: var(--l-text);
}
.stv__stalemeta {
  color: var(--l-text-dim);
}
.stv__kind {
  display: grid;
  grid-template-columns: 26px minmax(0, 1fr) 40px;
  align-items: center;
  gap: var(--sp-2);
}
.stv__kind-ic {
  color: var(--l-text-dim);
  display: inline-flex;
  justify-content: center;
}
.stv__kind-main {
  min-width: 0;
}
.stv__kind-top {
  display: flex;
  justify-content: space-between;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
  margin-bottom: 3px;
}
.stv__kind-top .stv__clip {
  min-width: 0;
  flex: 1;
}
.stv__kind-top b {
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.stv__kind-bar {
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.stv__kind-bar i {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
}
.stv__kind-pct {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.stv__quickgrid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--sp-2);
}
.stv__quick {
  display: flex;
  gap: var(--sp-2);
  align-items: flex-start;
  padding: var(--sp-2);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
}
.stv__quick-ic {
  color: var(--l-primary);
  display: inline-flex;
  padding-top: 2px;
}
.stv__quick div {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
}
.stv__quick strong {
  font-size: var(--fs-md);
  font-variant-numeric: tabular-nums;
}
.stv__quick span {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.stv__feed,
.stv__alerts {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.stv__feed li {
  display: grid;
  grid-template-columns: 112px minmax(0, 1fr) 8px;
  gap: var(--sp-2);
  align-items: center;
  font-size: var(--fs-xs);
}
.stv__feed-time {
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
.stv__feed-text b {
  font-weight: 600;
}
.stv__feed-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--l-success);
}
.stv__feed-dot--bad {
  background: var(--l-danger);
}
.stv__alerts li {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
}
.stv__actions {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(240px, 1fr));
  gap: var(--sp-2);
}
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
.stv__action:hover {
  border-color: var(--l-outline);
  border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline));
}
.stv__action-ic {
  display: inline-flex;
  flex: none;
  padding: 6px;
  border-radius: var(--radius-sm);
}
.stv__action-ic--info {
  color: var(--l-primary);
  background: rgb(40 91 200 / 0.14);
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
}
.stv__action-ic--warn {
  color: var(--l-amber);
  background: rgb(242 200 121 / 0.14);
  background: color-mix(in srgb, var(--l-amber) 14%, transparent);
}
.stv__action-ic--bad {
  color: var(--l-danger);
  background: rgb(220 38 38 / 0.14);
  background: color-mix(in srgb, var(--l-danger) 14%, transparent);
}
.stv__action-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.stv__action-main strong {
  font-size: var(--fs-sm);
}
.stv__action-main small {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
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
.stv__good div {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.stv__good strong {
  font-size: var(--fs-sm);
  color: var(--l-text);
}
.stv__good span {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__kind--click {
  cursor: pointer;
  border-radius: var(--radius-sm);
  padding: 2px 4px;
  margin: -2px -4px;
}
.stv__kind--click:hover {
  background: var(--l-surface-high);
}
.stv__diskbar i.stv__libfill--warn {
  background: var(--l-danger);
}
.stv__patrol-ok .stv__card-title {
  margin-bottom: 4px;
  color: var(--l-text);
}
@media (max-width: 720px) {
  .stv__stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .stv__stale {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 1200px) {
  .stv__stale {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 900px) {
  .stv__ovgrid {
    grid-template-columns: 1fr;
  }
  .stv__hero-cards,
  .stv__hero-charts {
    grid-template-columns: 1fr;
  }
}
@keyframes stvSkeleton {
  from {
    background-position: 200% 0;
  }
  to {
    background-position: -200% 0;
  }
}
</style>
