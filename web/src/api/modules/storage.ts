// 存储空间分析接口:总览 / 汇总 / 大文件 / 重复文件 / 趋势 / 磁盘健康 / 巡检 / 自动整理。
import { api } from '../client'

export interface OverviewResp {
  version: string
  libs: { id: string; name: string; path: string; freeMB: number; totalMB: number; files: number; bytes: number }[]
  totals: { freeMB: number; totalMB: number; files: number; bytes: number; usedPct: number }
  kinds: { video: number; image: number; audio: number; other: number; dir: number }
  index: { fileCount: number; lastScan: number; scanning: boolean; refreshSeconds: number } | null
  trash: { count: number; bytes: number }
  shares: { count: number }
  devices: { count: number }
  recent: { time: number; user: string; action: string; target: string; status: number }[]
  alerts: { id?: string; level: string; text: string; libId?: string; acked?: boolean }[]
  unreadAlerts: number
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
}

export interface DupGroup {
  size: number
  count: number
  items: { libId: string; path: string; name: string; size: number; modTime: number }[]
}

export interface DupStatus {
  scanning: boolean
  groups: DupGroup[]
  scannedFiles?: number
  error?: string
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

export function overview(): Promise<OverviewResp> {
  return api('/api/overview')
}

export function storageSummary(): Promise<{ libs: StorageSummaryLib[] }> {
  return api('/api/storage/summary')
}

export function storageLarge(lib: string, limit = 20): Promise<{ items: LargeItem[] } | LargeItem[]> {
  const q = lib ? `&lib=${encodeURIComponent(lib)}` : ''
  return api(`/api/storage/large?limit=${limit}${q}`)
}

export function dupScan(): Promise<{ started: boolean }> {
  return api('/api/storage/duplicates/scan', { method: 'POST' })
}

export function dupStatus(): Promise<DupStatus> {
  return api('/api/storage/duplicates')
}

export function storageTrend(days: number): Promise<TrendResp> {
  return api(`/api/storage/trend?days=${days}`)
}

export function disksHealth(lib = 'added'): Promise<DiskHealthResp> {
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

export function patrolLast(): Promise<PatrolStatus & { lastAt?: number }> {
  return api('/api/storage/patrol/last')
}

// ---- 自动整理 ----
export function organizeRules(): Promise<{ rules: OrganizeRule[] }> {
  return api('/api/organize/rules')
}

export function organizeSaveRules(rules: OrganizeRule[]): Promise<unknown> {
  return api('/api/organize/rules', { method: 'POST', body: { rules } })
}

export function organizePreview(rule: OrganizeRule): Promise<{ total: number; items: { path: string; dest: string; conflict: boolean }[] }> {
  return api('/api/organize/preview', { method: 'POST', body: { rule } })
}

export function organizeRun(rule: OrganizeRule): Promise<{ started: boolean; jobId?: string }> {
  return api('/api/organize/run', { method: 'POST', body: { rule } })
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

export function organizeJobs(): Promise<{ jobs: OrganizeJob[] }> {
  return api('/api/organize/jobs')
}
