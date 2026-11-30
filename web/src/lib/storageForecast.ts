// 存储容量增长预测:基于趋势总容量的首尾快照点估算日均增长与预计写满日期。
// 快照点不足、时间跨度非法或增长趋缓时不做预测,由界面展示对应文案。

export interface CapacityPoint {
  t: number
  bytes: number
}

export type ForecastStatus = 'insufficient' | 'flat' | 'risk' | 'safe'

export interface CapacityForecast {
  status: ForecastStatus
  /** 日均增长字节数(数据不足或增长趋缓时为 0) */
  dailyBytes: number
  /** 预计写满所需天数(status = risk 时有效) */
  daysToFull: number | null
  /** 预计写满时间(unix 秒,status = risk 且传入 now 时有效) */
  fullAt: number | null
  /** 总容量减去已用的剩余字节 */
  remainingBytes: number
  /** 展示用统计窗口天数(近 N 天) */
  windowDays: number
  pointCount: number
}

const DAY = 86400
/** 超过 5 年视为短期无写满风险 */
export const SAFE_HORIZON_DAYS = 365 * 5

export function forecastCapacity(
  points: CapacityPoint[],
  totalBytes: number,
  usedBytes: number,
  opts: { windowDays?: number; now?: number; horizonDays?: number } = {},
): CapacityForecast {
  const windowDays = opts.windowDays ?? 0
  const now = opts.now ?? 0
  const horizon = opts.horizonDays ?? SAFE_HORIZON_DAYS
  const total = Number.isFinite(totalBytes) ? totalBytes : 0
  const used = Number.isFinite(usedBytes) ? usedBytes : 0
  const remainingBytes = Math.max(0, total - used)
  const base: CapacityForecast = {
    status: 'insufficient',
    dailyBytes: 0,
    daysToFull: null,
    fullAt: null,
    remainingBytes,
    windowDays,
    pointCount: points.length,
  }
  if (points.length < 2 || total <= 0) return base

  const first = points[0]
  const last = points[points.length - 1]
  const elapsedDays = (last.t - first.t) / DAY
  if (!(elapsedDays > 0)) return base

  const daily = (last.bytes - first.bytes) / elapsedDays
  if (!Number.isFinite(daily) || daily <= 0) return { ...base, status: 'flat', dailyBytes: 0 }

  const daysToFull = remainingBytes <= 0 ? 0 : remainingBytes / daily
  if (daysToFull > horizon) return { ...base, status: 'safe', dailyBytes: daily, daysToFull }

  return {
    ...base,
    status: 'risk',
    dailyBytes: daily,
    daysToFull,
    fullAt: now > 0 ? now + daysToFull * DAY : null,
  }
}

function pad(n: number): string {
  return n < 10 ? `0${n}` : String(n)
}

/** unix 秒 → 本地日期 YYYY-MM-DD(用于「预计何时写满」)。 */
export function formatForecastDate(unix: number): string {
  const d = new Date(unix * 1000)
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

/** 预测结论的一句话文案。 */
export function forecastHeadline(f: CapacityForecast): string {
  switch (f.status) {
    case 'insufficient':
      return '数据不足'
    case 'flat':
      return '增长趋缓'
    case 'safe':
      return '短期无写满风险'
    case 'risk':
      return f.fullAt != null ? `预计 ${formatForecastDate(f.fullAt)} 写满` : '预计将写满'
  }
}
