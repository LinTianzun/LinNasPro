// 回收站专属筛选的纯逻辑:按库 + 按删除时间范围。
// 与类型/关键词筛选(aggRows.filterAggRows)串联,但不混在一起——
// 这两项是回收站独有的,别往共用筛选条里塞 scope 专属字段。

export type TrashTimeRange = 'all' | 'today' | '7d' | '30d'

export const TRASH_TIME_OPTIONS: { key: TrashTimeRange; label: string }[] = [
  { key: 'all', label: '全部时间' },
  { key: 'today', label: '今天' },
  { key: '7d', label: '近 7 天' },
  { key: '30d', label: '近 30 天' },
]

/** 时间窗起点(Unix 秒)。today 按本地零点算,不是滚动 24 小时。 */
export function trashTimeSince(range: TrashTimeRange, now = Date.now()): number {
  if (range === 'today') {
    const d = new Date(now)
    d.setHours(0, 0, 0, 0)
    return Math.floor(d.getTime() / 1000)
  }
  if (range === '7d') return Math.floor(now / 1000) - 7 * 86400
  if (range === '30d') return Math.floor(now / 1000) - 30 * 86400
  return 0
}

export interface TrashFilterRow {
  lib?: string
  time?: number
}

/**
 * 按库 + 已冻结的时间窗起点筛选(不自己取 Date.now())。
 * 调用方必须拿同一个 from 去请求服务端:本地过滤与请求参数同源,跨秒才不会互相打架。
 */
export function filterTrashRowsSince<T extends TrashFilterRow>(
  rows: readonly T[],
  lib: string,
  since: number,
): T[] {
  return rows.filter((r) => {
    if (lib && r.lib !== lib) return false
    if (since && (r.time ?? 0) < since) return false
    return true
  })
}

/** 按库 + 时间筛选,不改入参。lib='' 与时间 all 都表示不过滤。 */
export function filterTrashRows<T extends TrashFilterRow>(
  rows: readonly T[],
  lib: string,
  range: TrashTimeRange,
  now = Date.now(),
): T[] {
  return filterTrashRowsSince(rows, lib, trashTimeSince(range, now))
}

/** 从行数据里收集实际出现的库 id,用于筛选下拉只显示有回收站内容的库。 */
export function trashLibs<T extends TrashFilterRow>(rows: readonly T[]): string[] {
  const seen = new Set<string>()
  for (const r of rows) if (r.lib) seen.add(r.lib)
  return Array.from(seen).sort()
}
