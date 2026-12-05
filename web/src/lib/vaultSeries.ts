// 保险箱「我的系列」:用户自建的条目集合(类似合集),只保存保险箱内的相对路径。
// 系列元数据存在本机 localStorage(与保险箱视图偏好同处),不入服务端明文。

export interface VaultSeries {
  id: string
  name: string
  /** 保险箱内的相对路径,如 "家庭/春节.jpg" */
  paths: string[]
  at: number
}

export const SERIES_KEY = 'linnas_vault_series'
export const SERIES_NAME_MAX = 40
export const SERIES_ITEMS_MAX = 500

let seq = 0

/** 稳定唯一 id:时间戳 + 递增序号(同一毫秒内连续创建也不会撞) */
export function newSeriesId(seed = Date.now()): string {
  seq += 1
  return `vs${seed.toString(36)}${seq.toString(36)}`
}

export function parseSeries(raw: string | null | undefined): VaultSeries[] {
  if (!raw) return []
  let data: unknown
  try {
    data = JSON.parse(raw)
  } catch {
    return []
  }
  if (!Array.isArray(data)) return []
  const out: VaultSeries[] = []
  const seen = new Set<string>()
  for (const item of data) {
    if (!item || typeof item !== 'object') continue
    const o = item as Record<string, unknown>
    const id = typeof o.id === 'string' ? o.id.trim() : ''
    const name = typeof o.name === 'string' ? o.name.trim() : ''
    if (!id || !name || seen.has(id)) continue
    const paths: string[] = []
    if (Array.isArray(o.paths)) {
      for (const p of o.paths) {
        if (typeof p === 'string' && p && !paths.includes(p)) paths.push(p)
      }
    }
    const at = typeof o.at === 'number' && Number.isFinite(o.at) ? o.at : 0
    seen.add(id)
    out.push({ id, name: name.slice(0, SERIES_NAME_MAX), paths, at })
  }
  return out
}

export function serializeSeries(list: VaultSeries[]): string {
  return JSON.stringify(list)
}

/** 新建或按 id 覆盖(改名/更新时间);同名的旧系列不会被自动覆盖。 */
export function upsertSeries(list: VaultSeries[], series: VaultSeries): VaultSeries[] {
  const clean: VaultSeries = {
    id: series.id,
    name: series.name.trim().slice(0, SERIES_NAME_MAX),
    paths: series.paths.filter((p) => typeof p === 'string' && p).slice(0, SERIES_ITEMS_MAX),
    at: series.at,
  }
  const i = list.findIndex((s) => s.id === clean.id)
  if (i < 0) return [...list, clean]
  const out = list.slice()
  out[i] = clean
  return out
}

export function dropSeries(list: VaultSeries[], id: string): VaultSeries[] {
  return list.filter((s) => s.id !== id)
}

export function findSeries(list: VaultSeries[], id: string): VaultSeries | null {
  return list.find((s) => s.id === id) ?? null
}

/** 往系列里加条目:去重、保序,超过上限则丢弃多余的。 */
export function addPaths(list: VaultSeries[], id: string, paths: string[], at = Date.now()): VaultSeries[] {
  const cur = findSeries(list, id)
  if (!cur) return list
  const next = cur.paths.slice()
  for (const p of paths) {
    if (!p || next.includes(p)) continue
    if (next.length >= SERIES_ITEMS_MAX) break
    next.push(p)
  }
  if (next.length === cur.paths.length) return list
  return upsertSeries(list, { ...cur, paths: next, at })
}

export function removePath(list: VaultSeries[], id: string, path: string, at = Date.now()): VaultSeries[] {
  const cur = findSeries(list, id)
  if (!cur || !cur.paths.includes(path)) return list
  return upsertSeries(list, { ...cur, paths: cur.paths.filter((p) => p !== path), at })
}

/**
 * 旧版本地系列 → 服务端系列的迁移计划。
 *
 * 按名称配对(名称已被 parseSeries / 服务端 trim),服务端已有的系列只补缺失路径,
 * 不重建、不覆盖;服务端没有的才新建。每一步彼此独立,便于调用方逐条执行并统计失败。
 *
 * 服务端 series 项只取迁移需要的字段,避免本模块依赖 API 层类型。
 */
export interface SeriesMigrationStep {
  kind: 'create' | 'add' | 'skip'
  name: string
  /** add 时的服务端系列 id */
  id?: string
  /** create 时的初始路径 / add 时要补的路径 */
  paths: string[]
}

export interface SeriesMigrationTarget {
  id: string
  name: string
  paths: string[]
}

export function planSeriesMigration(
  local: VaultSeries[],
  remote: SeriesMigrationTarget[],
): SeriesMigrationStep[] {
  const byName = new Map<string, SeriesMigrationTarget>()
  for (const it of remote) {
    const name = it.name.trim()
    if (name && !byName.has(name)) byName.set(name, it)
  }
  const steps: SeriesMigrationStep[] = []
  for (const item of local) {
    const name = item.name.trim()
    if (!name) continue
    const existing = byName.get(name)
    if (!existing) {
      steps.push({ kind: 'create', name, paths: item.paths.slice(0, SERIES_ITEMS_MAX) })
      continue
    }
    const room = Math.max(0, SERIES_ITEMS_MAX - existing.paths.length)
    const have = new Set(existing.paths)
    const missing: string[] = []
    if (room > 0) {
      for (const p of item.paths) {
        if (!p || have.has(p)) continue
        have.add(p)
        missing.push(p)
        if (missing.length >= room) break
      }
    }
    steps.push(missing.length ? { kind: 'add', name, id: existing.id, paths: missing } : { kind: 'skip', name, paths: [] })
  }
  return steps
}

/** 系列名是否可用:非空、不超长、与其它系列不重名(改名时排除自身) */
export function seriesNameOk(list: VaultSeries[], name: string, selfId = ''): boolean {
  const n = name.trim()
  if (!n || n.length > SERIES_NAME_MAX) return false
  return !list.some((s) => s.id !== selfId && s.name === n)
}
