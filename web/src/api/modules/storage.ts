// 存储空间分析接口:总览 / 汇总 / 大文件 / 重复文件 / 趋势 / 磁盘健康 / 巡检 / 自动整理。
import { api } from '../client'
import { cached, invalidate } from '@/lib/ttl'

export interface OverviewResp {
  version: string
  libs: { id: string; name: string; path: string; freeMB: number; totalMB: number; files: number; bytes: number; readOnly?: boolean; offline?: boolean; mediaType?: string }[]
  totals: { freeMB: number; totalMB: number; files: number; bytes: number; usedPct: number }
  kinds: { video: number; image: number; audio: number; other: number; dir: number }
  index: { fileCount: number; lastScan: number; scanning: boolean; refreshSeconds: number } | null
  trash: { count: number; bytes: number }
  shares: { count: number }
  devices: { count: number }
  recent: { time: number; user: string; action: string; target: string; status: number }[]
  alerts: { id?: string; level: string; text: string; libId?: string; acked?: boolean }[]
  unreadAlerts: number
  system?: { numCpu: number; goroutine: number; memAlloc: number; memHeapSys: number; memSys: number; nextGc: number; gcCount: number; uptimeSec: number; startAt: number; cpuPct: number; memPct: number; upBps?: number; downBps?: number }
  uploads: { active: number }
  /** 库可用空间告警阈值(百分比) */
  spaceWarnPercent?: number
  spaceCriticalPercent?: number
}

export interface StorageSummaryLib {
  id: string
  name: string
  path: string
  files: number
  bytes: number
}

export interface LargeItem {
  libId: string
  path: string
  name: string
  size: number
  modTime: number
  kind?: string
}

export interface LargeQuery {
  lib?: string
  kind?: string
  minSizeMB?: number
  /** 只看修改时间早于 N 天的文件(索引无访问时间,用修改时间近似「长期未访问」) */
  olderThanDays?: number
  sort?: 'size' | 'time' | 'name'
  order?: 'asc' | 'desc'
  limit?: number
  offset?: number
}

export interface LargeResp {
  items: LargeItem[]
  count: number
  total: number
  totalSize: number
  limit: number
  offset: number
}

export interface DupFile {
  libId: string
  path: string
  name: string
  size: number
  modTime: number
  kind?: string
}

export interface DupGroup {
  size: number
  hash: string
  files: DupFile[]
}

export interface DupStatus {
  scanning: boolean
  groups: DupGroup[]
  progress?: { done: number; total: number }
  scannedAt?: number
  minSize?: number
  kind?: string
  candidateGroups?: number
  candidateFiles?: number
  wastedBytes?: number
  scannedFiles?: number
  error?: string
}

export interface DupScanOptions {
  lib?: string
  minSizeMB?: number
  exclude?: string[]
  /** 只扫描某一类型:image 用于「重复照片」。 */
  kind?: 'image' | 'video' | 'audio'
}

export interface TrendLib {
  id: string
  name: string
  points: { t: number; bytes: number; files: number; delta: number }[]
}

export interface TrendResp {
  days: number
  libs: TrendLib[]
  total?: { points: { t: number; bytes: number; files: number; delta: number }[]; weekDeltaBytes?: number; weekDeltaPct?: number }
}

export interface DiskHealthEntry {
  drive: string
  model: string
  mediaType: string
  healthStatus: string
  operationalStatus: string
  sizeGB: number
  totalGB: number
  freeGB: number
}

export interface DiskHealthResp {
  supported: boolean
  reason?: string
  note?: string
  at: number
  disks: DiskHealthEntry[]
}

export interface PatrolItem {
  libId: string
  path: string
  name: string
  reason: string
  size: number
  modTime: number
}

export interface PatrolStatus {
  running: boolean
  mode: string
  libId: string
  startedAt: number
  finishedAt: number
  done: number
  total: number
  baseline: number
  current: string
  changed: PatrolItem[]
  missing: PatrolItem[]
  failed: PatrolItem[]
  lastError: string
}

export interface OrganizeMatch {
  pathPrefix?: string
  exts?: string[]
  nameContains?: string
  kind?: string
  minSizeMB?: number
  maxSizeMB?: number
  olderThanDays?: number
}

export interface OrganizeAction {
  moveTo: string
  groupBy?: string // ext | kind | yearmonth
}

export interface OrganizeRule {
  id: string
  name: string
  enabled: boolean
  libId: string
  match: OrganizeMatch
  action: OrganizeAction
  intervalHours?: number
}

export interface OrganizeJob {
  jobId: string
  kind: 'run' | 'undo'
  ruleId: string
  ruleName: string
  startedAt: number
  finishedAt: number
  total: number
  done: number
  moved: number
  failed: number
  skipped: number
}

/**
 * 服务端与 Web 是独立发版的(老服务端 + 新前端很常见),缺字段时下游 computed 会直接抛错,
 * 一次渲染异常会把整棵更新队列带崩(表现为别的页面突然空白)。所以在入口把结构补齐。
 */
export function normalizeOverview(raw: Partial<OverviewResp> | null | undefined): OverviewResp {
  const r = raw ?? {}
  const arr = <T,>(v: T[] | undefined): T[] => (Array.isArray(v) ? v : [])
  return {
    version: r.version ?? '',
    libs: arr(r.libs),
    totals: r.totals ?? { freeMB: 0, totalMB: 0, files: 0, bytes: 0, usedPct: 0 },
    kinds: r.kinds ?? { video: 0, image: 0, audio: 0, other: 0, dir: 0 },
    index: r.index ?? null,
    trash: r.trash ?? { count: 0, bytes: 0 },
    shares: r.shares ?? { count: 0 },
    devices: r.devices ?? { count: 0 },
    recent: arr(r.recent),
    alerts: arr(r.alerts),
    unreadAlerts: r.unreadAlerts ?? 0,
    system: r.system,
    uploads: r.uploads ?? { active: 0 },
    spaceWarnPercent: r.spaceWarnPercent,
    spaceCriticalPercent: r.spaceCriticalPercent,
  }
}

export function overview(): Promise<OverviewResp> {
  // 侧栏 / 总览 / 存储页都会拉它:5 秒内复用同一请求
  return cached('overview', 5000, () => api<OverviewResp>('/api/overview').then(normalizeOverview))
}

/** 跳过 5 秒 TTL 缓存强制拉一次(总览页系统监控轮询 / 写操作空间校验用:网络速率与容量不能复用旧值)。
 *  同时传 noCache 绕过 API 客户端 1.2 秒 GET 缓存与在飞请求合并,否则紧接登录/首屏的刷新仍可能拿到旧 overview。 */
export function overviewFresh(): Promise<OverviewResp> {
  invalidate('overview')
  return cached('overview', 5000, () =>
    api<OverviewResp>('/api/overview', { noCache: true }).then(normalizeOverview),
  )
}

export interface BreakdownItem {
  key: string
  name: string
  libId?: string
  files: number
  bytes: number
  /** 目录分组(可继续展开);直接文件聚合组为 false */
  dir: boolean
}

export interface BreakdownResp {
  group: 'dir' | 'kind'
  lib: string
  /** 二级下钻时的目录虚拟路径;顶层为空 */
  path: string
  totalBytes: number
  totalFiles: number
  count: number
  items: BreakdownItem[]
}

export function storageSummary(): Promise<{ libs: StorageSummaryLib[] }> {
  return api('/api/storage/summary')
}

/** 空间构成:按顶层目录或文件类型聚合体积,items 按体积降序;path 用于目录二级下钻。 */
export function storageBreakdown(group: 'dir' | 'kind', lib = '', path = '', limit = 12): Promise<BreakdownResp> {
  const params = new URLSearchParams({ group, limit: String(limit) })
  if (lib) params.set('lib', lib)
  if (path) params.set('path', path)
  return api(`/api/storage/breakdown?${params.toString()}`)
}

export function storageLarge(q: LargeQuery = {}): Promise<LargeResp> {
  const params = new URLSearchParams()
  if (q.lib) params.set('lib', q.lib)
  if (q.kind) params.set('kind', q.kind)
  if (q.minSizeMB && q.minSizeMB > 0) params.set('minSizeMB', String(q.minSizeMB))
  if (q.olderThanDays && q.olderThanDays > 0) params.set('olderThanDays', String(q.olderThanDays))
  if (q.sort) params.set('sort', q.sort)
  if (q.order) params.set('order', q.order)
  params.set('limit', String(q.limit ?? 100))
  params.set('offset', String(q.offset ?? 0))
  return api(`/api/storage/large?${params.toString()}`)
}

// ---- 清理建议(GET /api/storage/suggestions) ----
export type SuggestKind = 'duplicate' | 'stale' | 'large'

export interface SuggestItem {
  id: string
  kind: SuggestKind
  title: string
  detail: string
  /** 该条建议的可回收字节:duplicate 为「组内总和 - 保留一份」,stale 为文件体积,large 为文件体积(不计入可回收)。 */
  bytes: number
  count: number
  /** 涉及的虚拟路径;duplicate 含组内全部文件(保留 paths[0]),stale/large 为单个文件。 */
  paths: string[]
}

export interface SuggestResp {
  items: SuggestItem[]
  /** 只累计 duplicate + stale 的可回收字节(大文件不计入)。 */
  totalReclaimBytes: number
  generatedAt: number
}

/**
 * 服务端与 Web 独立发版,缺字段时下游 computed 会抛错。这里把结构补齐,
 * 并保证 kind 落在已知枚举内、paths 始终是字符串数组。
 */
export function normalizeSuggestions(raw: Partial<SuggestResp> | null | undefined): SuggestResp {
  const r = raw ?? {}
  const rawItems = Array.isArray(r.items) ? r.items : []
  const items: SuggestItem[] = []
  for (const it of rawItems) {
    if (!it || typeof it.id !== 'string') continue
    const kind: SuggestKind =
      it.kind === 'duplicate' || it.kind === 'stale' || it.kind === 'large' ? it.kind : 'large'
    items.push({
      id: it.id,
      kind,
      title: it.title ?? '',
      detail: it.detail ?? '',
      bytes: Number.isFinite(it.bytes) ? it.bytes : 0,
      count: Number.isFinite(it.count) ? it.count : Array.isArray(it.paths) ? it.paths.length : 0,
      paths: Array.isArray(it.paths) ? it.paths.filter((p): p is string => typeof p === 'string') : []
    })
  }
  const totalReclaimBytes = Number.isFinite(r.totalReclaimBytes)
    ? (r.totalReclaimBytes as number)
    : items.filter((i) => i.kind !== 'large').reduce((a, i) => a + i.bytes, 0)
  return { items, totalReclaimBytes, generatedAt: Number.isFinite(r.generatedAt) ? (r.generatedAt as number) : 0 }
}

/** GET /api/storage/suggestions?lib= 只读清理建议聚合;lib 为空表示全部存储库。 */
export function storageSuggestions(lib = ''): Promise<SuggestResp> {
  const q = lib ? `?lib=${encodeURIComponent(lib)}` : ''
  return api<SuggestResp>(`/api/storage/suggestions${q}`).then(normalizeSuggestions)
}

export function dupScan(opts: DupScanOptions = {}): Promise<{ started: boolean; busy?: boolean }> {
  return api('/api/storage/duplicates/scan', { method: 'POST', body: opts })
}

export function dupStatus(): Promise<DupStatus> {
  return api('/api/storage/duplicates')
}

export function storageTrend(days: number, lib = ''): Promise<TrendResp> {
  const q = lib ? `&lib=${encodeURIComponent(lib)}` : ''
  return api(`/api/storage/trend?days=${days}${q}`)
}

export function disksHealth(lib = 'libs'): Promise<DiskHealthResp> {
  return api(`/api/disks/health?lib=${encodeURIComponent(lib)}`)
}

export function patrolStart(mode: 'quick' | 'deep', lib = ''): Promise<{ started: boolean }> {
  return api('/api/storage/patrol/start', { method: 'POST', body: { mode, lib } })
}

export function patrolStatus(): Promise<PatrolStatus> {
  return api('/api/storage/patrol/status')
}

export function patrolCancel(): Promise<unknown> {
  return api('/api/storage/patrol/cancel', { method: 'POST' })
}

export interface PatrolHistoryItem {
  startedAt: number
  finishedAt: number
  mode: string
  libId: string
  total: number
  changed: number
  missing: number
  failed: number
  baseline: number
  durationSec: number
  cancelled: boolean
}

export function patrolLast(limit = 20): Promise<{ items: PatrolHistoryItem[] }> {
  return api(`/api/storage/patrol/last?limit=${limit}`)
}

// ---- 自动整理 ----
export function organizeRules(): Promise<{ rules: OrganizeRule[] }> {
  return api('/api/organize/rules')
}

export function organizeCreateRule(rule: OrganizeRule): Promise<{ ok: boolean; rule: OrganizeRule }> {
  return api('/api/organize/rules', { method: 'POST', body: rule })
}

export function organizeUpdateRule(rule: OrganizeRule): Promise<{ ok: boolean }> {
  return api('/api/organize/rules', { method: 'PUT', body: rule })
}

export function organizeDeleteRule(id: string): Promise<{ ok: boolean }> {
  return api(`/api/organize/rules?id=${encodeURIComponent(id)}`, { method: 'DELETE' })
}

export function organizePreview(rule: OrganizeRule): Promise<{ total: number; items: { path: string; dest: string; conflict: boolean }[] }> {
  return api('/api/organize/preview', { method: 'POST', body: { rule } })
}

export function organizeRun(ruleId: string): Promise<{ started: boolean; jobId?: string; total?: number }> {
  return api('/api/organize/run', { method: 'POST', body: { ruleId } })
}

export function organizeUndo(jobId: string): Promise<{ started: boolean }> {
  return api('/api/organize/undo', { method: 'POST', body: { jobId } })
}

export function organizeStatus(): Promise<{ running: boolean; jobId?: string; kind?: string; total?: number; done?: number; current?: string; moved?: number; failed?: number; skipped?: number }> {
  return api('/api/organize/status')
}

export function organizeCancel(): Promise<unknown> {
  return api('/api/organize/cancel', { method: 'POST' })
}

export function organizeJobs(): Promise<{ items: OrganizeJob[] }> {
  return api('/api/organize/jobs')
}

/** 触发一次索引刷新(admin):服务端立即返回,扫描在后台继续。 */
export function indexRefresh(): Promise<{ ok: boolean }> {
  return api('/api/index/refresh', { method: 'POST' })
}

/** 写操作后调用:让下一次 overview() 重新取数 */
export function invalidateOverview(): void {
  invalidate('overview')
}

export interface LibUpdateReq {
  id: string
  name: string
  /** 留空表示不改路径;服务端仅在非空时校验并覆盖路径。 */
  path?: string
  /** 服务端会整体覆盖只读开关,必须传当前值,否则重命名会把只读库改成可写。 */
  readOnly?: boolean
  enabled?: boolean
  exclude?: string[]
  mediaHide?: string[]
}

/** 编辑已有存储库(仅管理员):重命名时请带上当前 readOnly,避免误改只读状态。 */
export function libUpdate(req: LibUpdateReq): Promise<{ id: string; name: string }> {
  return api('/api/libs/update', { method: 'POST', body: { path: '', ...req } }).then((r) => {
    invalidateOverview()
    return r as { id: string; name: string }
  })
}
