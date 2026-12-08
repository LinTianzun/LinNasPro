// 「全部文件」= 各存储库的根。库行/卡片的容量口径(已用 / 可用 / 占比)抽成纯函数,便于单测。

export interface LibCapacity {
  totalMB: number
  freeMB: number
  /** 索引里的文件数;undefined / 0 都当作「还没统计」。 */
  files?: number
}

export interface LibCapacityView {
  /** 已用容量(MB),负数归 0。 */
  usedMB: number
  /** 可用容量(MB)。 */
  freeMB: number
  /** 已用占比(0–100 整数);容量未知时为 0。 */
  pct: number
  /** 已用的强度档:容量未知 hex → 'none'。 */
  level: 'ok' | 'warn' | 'high' | 'none'
  /** 文件数展示:0 / undefined → '—'。 */
  filesLabel: string
}

/** 告警线:≥90% 红、≥75% 黄。和存储页的进度条配色一致。 */
export const LIB_WARN_PCT = 75
export const LIB_HIGH_PCT = 90

export function libCapacity(l: LibCapacity): LibCapacityView {
  const total = Number.isFinite(l.totalMB) && l.totalMB > 0 ? l.totalMB : 0
  const free = Math.max(0, Math.min(Number.isFinite(l.freeMB) ? l.freeMB : 0, total || Number.MAX_SAFE_INTEGER))
  const used = Math.max(0, total - free)
  const pct = total ? Math.max(0, Math.min(100, Math.round((used / total) * 100))) : 0
  let level: LibCapacityView['level'] = 'none'
  if (total) level = pct >= LIB_HIGH_PCT ? 'high' : pct >= LIB_WARN_PCT ? 'warn' : 'ok'
  const files = l.files ?? 0
  return {
    usedMB: used,
    freeMB: total ? total - used : 0,
    pct,
    level,
    filesLabel: files > 0 ? `${files.toLocaleString('en-US')} 个文件` : '—',
  }
}

/**
 * 库名首字母(区分同名库的色块):取第一个可显示字符,中文取第一个汉字,其余大写。
 * 空名回落到 '?'。
 */
export function libInitial(name: string): string {
  const t = (name || '').trim()
  if (!t) return '?'
  const ch = Array.from(t)[0] ?? '?'
  return ch.toUpperCase()
}
