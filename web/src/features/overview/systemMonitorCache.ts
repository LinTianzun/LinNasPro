// 系统监控的跨页面采样缓存:
// 总览与存储概览各自是独立组件,原先每次进入都会从空数组重新开始「采样中」,
// 同一份真实采样应当复用。本模块只保存最近若干次由真实接口得到的数值,
// 不造数据;进入页面时先恢复历史,只有在距上次采样超过间隔或显式强制时才追加新点。

export interface MonitorSnapshot {
  cpuPct?: number
  memPct?: number
  upBps?: number
  downBps?: number
}

export interface MonitorSeries {
  cpu: number[]
  mem: number[]
  up: number[]
  down: number[]
}

/** 两页共用窗口取较大的 36,展示端可再 slice 到自己的窗口。 */
export const MONITOR_CACHE_WINDOW = 36
/** 同一采样间隔内重复进入页面只恢复历史,不追加重复点。 */
export const MONITOR_SAMPLE_INTERVAL_MS = 15000

const cache: MonitorSeries & { lastAt: number } = {
  cpu: [],
  mem: [],
  up: [],
  down: [],
  lastAt: 0,
}

function valid(v: number | undefined): number {
  return Number.isFinite(v ?? Number.NaN) ? Math.max(0, v as number) : 0
}

function push(arr: number[], v: number): void {
  arr.push(v)
  if (arr.length > MONITOR_CACHE_WINDOW) arr.shift()
}

/** 返回当前历史的副本(组件持有独立数组,避免响应式对象共享)。 */
export function monitorHistory(): MonitorSeries {
  return {
    cpu: cache.cpu.slice(),
    mem: cache.mem.slice(),
    up: cache.up.slice(),
    down: cache.down.slice(),
  }
}

/** 上次真实采样的时间戳,0 表示尚未采样。 */
export function monitorLastSampleAt(): number {
  return cache.lastAt
}

/**
 * 用一次真实接口快照更新缓存。
 * force=false 且距上次采样不足间隔时只恢复历史,不重复追加;
 * force=true 用于定时轮询/手动刷新,一定追加。
 */
export function recordMonitorSample(
  s: MonitorSnapshot | null | undefined,
  options: { force?: boolean; now?: number } = {},
): MonitorSeries {
  const now = options.now ?? Date.now()
  if (s && (options.force || now - cache.lastAt >= MONITOR_SAMPLE_INTERVAL_MS)) {
    push(cache.cpu, valid(s.cpuPct))
    push(cache.mem, valid(s.memPct))
    push(cache.up, valid(s.upBps))
    push(cache.down, valid(s.downBps))
    cache.lastAt = now
  }
  return monitorHistory()
}

/** 仅供单测重置模块级缓存。 */
export function resetMonitorCache(): void {
  cache.cpu = []
  cache.mem = []
  cache.up = []
  cache.down = []
  cache.lastAt = 0
}
