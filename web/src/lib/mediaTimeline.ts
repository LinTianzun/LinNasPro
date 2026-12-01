// 媒体时间轴分组与日期范围工具(纯函数,供媒体库视图与单测使用)。
// 时间口径:优先 takenTime(EXIF 拍摄时间),缺失回退 modTime。

export interface MediaTimeItem {
  takenTime?: number
  modTime: number
}

/** 媒体实际时间(unix 秒):EXIF 优先,其次文件修改时间。 */
export function mediaTimestamp(item: MediaTimeItem): number {
  const t = item.takenTime && item.takenTime > 0 ? item.takenTime : item.modTime
  return Number.isFinite(t) && t > 0 ? t : 0
}

export interface TimelineDay<T> {
  key: string
  label: string
  items: T[]
}

export interface TimelineMonth<T> {
  key: string
  label: string
  count: number
  days: TimelineDay<T>[]
}

const WEEKDAYS = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']

function pad2(n: number): string {
  return n < 10 ? `0${n}` : String(n)
}

/**
 * 把媒体列表按「月 → 日」分组,月份与日期均倒序(最新在前)。
 * 输入通常已按时间倒序,分组内保持原有顺序。
 */
export function buildTimeline<T extends MediaTimeItem>(items: T[]): TimelineMonth<T>[] {
  const months = new Map<string, TimelineMonth<T>>()
  const dayIndex = new Map<string, Map<string, TimelineDay<T>>>()

  for (const item of items) {
    const ts = mediaTimestamp(item)
    if (ts <= 0) continue
    const d = new Date(ts * 1000)
    const mk = `${d.getFullYear()}-${pad2(d.getMonth() + 1)}`
    let month = months.get(mk)
    if (!month) {
      month = { key: mk, label: `${d.getFullYear()}年${d.getMonth() + 1}月`, count: 0, days: [] }
      months.set(mk, month)
      dayIndex.set(mk, new Map())
    }
    const dk = `${mk}-${pad2(d.getDate())}`
    const days = dayIndex.get(mk)!
    let day = days.get(dk)
    if (!day) {
      day = { key: dk, label: `${d.getMonth() + 1}月${d.getDate()}日 ${WEEKDAYS[d.getDay()]}`, items: [] }
      days.set(dk, day)
      month.days.push(day)
    }
    day.items.push(item)
    month.count++
  }

  const out = Array.from(months.values())
  for (const m of out) m.days.sort((a, b) => b.key.localeCompare(a.key))
  out.sort((a, b) => b.key.localeCompare(a.key))
  return out
}

/**
 * 年份 / 月份对应的 unix 秒区间(本地时区,含首尾)。
 * month 为空时返回整年范围。
 */
export function monthRange(year: number, month?: number): { from: number; to: number } {
  const start = month ? new Date(year, month - 1, 1, 0, 0, 0, 0) : new Date(year, 0, 1, 0, 0, 0, 0)
  const end = month ? new Date(year, month, 1, 0, 0, 0, 0) : new Date(year + 1, 0, 1, 0, 0, 0, 0)
  return { from: Math.floor(start.getTime() / 1000), to: Math.floor(end.getTime() / 1000) - 1 }
}

/** 秒数格式化为 "1:02:03" / "3:45"。 */
export function fmtDuration(sec: number): string {
  if (!Number.isFinite(sec) || sec <= 0) return ''
  const total = Math.round(sec)
  const h = Math.floor(total / 3600)
  const m = Math.floor((total % 3600) / 60)
  const s = total % 60
  return h > 0 ? `${h}:${pad2(m)}:${pad2(s)}` : `${m}:${pad2(s)}`
}
