/**
 * 「最近访问」目录列表(纯逻辑)。
 *
 * 记录的是**打开过的目录**,而不是文件:文件在浏览页里只是列表行,
 * 真正需要快速回到的是「上次整理到哪」。数据只存 localStorage,不落服务端
 * (每台设备的访问习惯不同,也没有跨端同步的必要)。
 */
export interface RecentDir {
  /** 完整虚拟路径,如 /lib1/家庭影音/2024 */
  vpath: string
  libId: string
  /** 库名(用于「家庭影音 / 2024」这种展示) */
  libName: string
  /** 目录名,库根为空串 */
  name: string
  /** 最近一次访问时间(ms) */
  at: number
}

export const RECENT_MAX = 8

/** 插到最前面并按 vpath 去重(重复访问只更新时间),再按长度截断。 */
export function pushRecent(
  list: RecentDir[],
  item: Omit<RecentDir, 'at'>,
  at: number,
  max = RECENT_MAX,
): RecentDir[] {
  if (!item.vpath) return list
  const rest = list.filter((r) => r.vpath !== item.vpath)
  return [{ ...item, at }, ...rest].slice(0, Math.max(1, max))
}

/** 从 localStorage 读回来的原始字符串解析;坏数据一律当空列表。 */
export function parseRecent(raw: string | null): RecentDir[] {
  if (!raw) return []
  try {
    const arr = JSON.parse(raw)
    if (!Array.isArray(arr)) return []
    return arr
      .filter(
        (r): r is RecentDir =>
          !!r &&
          typeof r.vpath === 'string' &&
          typeof r.libId === 'string' &&
          typeof r.at === 'number',
      )
      .map((r) => ({
        vpath: r.vpath,
        libId: r.libId,
        libName: typeof r.libName === 'string' ? r.libName : '',
        name: typeof r.name === 'string' ? r.name : '',
        at: r.at,
      }))
      .slice(0, RECENT_MAX)
  } catch {
    return []
  }
}

/** 「家庭影音 / 2024」;库根只显示库名。 */
export function recentLabel(r: RecentDir): string {
  const lib = r.libName || r.libId
  return r.name ? `${lib} / ${r.name}` : lib
}

/** 相对时间:刚刚 / N 分钟前 / N 小时前 / 昨天 / MM-DD。 */
export function formatAgo(ts: number, now: number): string {
  const diff = Math.max(0, now - ts)
  const min = Math.floor(diff / 60000)
  if (min < 1) return '刚刚'
  if (min < 60) return `${min} 分钟前`
  const hour = Math.floor(min / 60)
  if (hour < 24 && new Date(ts).toDateString() === new Date(now).toDateString()) return `${hour} 小时前`
  const day = 86400000
  if (now - ts < 2 * day) return '昨天'
  const d = new Date(ts)
  return `${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
