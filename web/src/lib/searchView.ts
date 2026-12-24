// 搜索结果展示相关的纯逻辑(便于 Vitest 覆盖):视图模式解析、命中是否可缩略图、
// 最近搜索持久化与 PDF 过滤。
import { fileKind } from './format'

export type SearchViewMode = 'list' | 'grid'

/** 从 localStorage / 任意来源解析视图模式,非法值回退到列表。 */
export function parseViewMode(v: string | null | undefined): SearchViewMode {
  return v === 'grid' ? 'grid' : 'list'
}

/** 搜索结果是否可展示缩略图:图片 / 视频,且不是目录。 */
export function isThumbableHit(name: string, isDir: boolean): boolean {
  return !isDir && ['video', 'image'].includes(fileKind(name))
}

export const RECENT_SEARCH_KEY = 'search.recent'
export const RECENT_SEARCH_MAX = 8

/** 解析最近搜索:只接受字符串数组,去空、去重并截断到上限。 */
export function parseRecentSearches(raw: string | null | undefined): string[] {
  if (!raw) return []
  try {
    const v: unknown = JSON.parse(raw)
    if (!Array.isArray(v)) return []
    const out: string[] = []
    for (const item of v) {
      if (typeof item !== 'string') continue
      const q = item.trim()
      if (!q || out.includes(q)) continue
      out.push(q)
      if (out.length >= RECENT_SEARCH_MAX) break
    }
    return out
  } catch {
    return []
  }
}

/** 把新查询放到最前并去重,最多保留 max 条。 */
export function pushRecentSearch(list: string[], q: string, max = RECENT_SEARCH_MAX): string[] {
  const query = q.trim()
  if (!query) return list
  return [query, ...list.filter((x) => x !== query)].slice(0, max)
}

/** 文件名是否 PDF(用于「仅 PDF」筛选)。 */
export function isPdfName(name: string): boolean {
  return /\.pdf$/i.test(name.trim())
}

/** 一段正文命中片段拆成「命中前 / 命中词 / 命中后」。
 *  服务端给了 start/len 就按字符(码点)定位;缺失或越界时回退到关键词匹配。 */
export function splitSnippet(
  text: string,
  start: number | undefined,
  len: number | undefined,
  keyword = '',
): { before: string; hit: string; after: string } {
  const chars = Array.from(text ?? '')
  if (typeof start === 'number' && typeof len === 'number' && len > 0 && start >= 0 && start < chars.length) {
    const from = Math.floor(start)
    const to = Math.min(chars.length, from + Math.floor(len))
    return {
      before: chars.slice(0, from).join(''),
      hit: chars.slice(from, to).join(''),
      after: chars.slice(to).join(''),
    }
  }
  const q = keyword.trim()
  if (q) {
    const idx = chars.join('').toLowerCase().indexOf(q.toLowerCase())
    if (idx >= 0) {
      const raw = chars.join('')
      return { before: raw.slice(0, idx), hit: raw.slice(idx, idx + q.length), after: raw.slice(idx + q.length) }
    }
  }
  return { before: chars.join(''), hit: '', after: '' }
}
