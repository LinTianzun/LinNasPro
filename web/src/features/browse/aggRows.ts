// 聚合视图(收藏 / 合集 / 分享 / 回收站)的纯逻辑:排序、空态文案、筛选、失效折叠。
// 从 BrowseView.vue 抽出来,一是让这个 3000+ 行的组件只留模板与事件,
// 二是排序/空态这种「到处都在用」的规则可以单独写单测。
// 批 0 只补类型与纯函数接口;把筛选/批量真正接入 UI 属于批 2(R03/R04/R05)。
import { fileKind } from '@/lib/format'

export interface AggRowLike {
  name: string
  isDir: boolean
  size?: number
  time?: number
  /** 服务端详情页已有的 kind 字段(批 1 封面/角标用);列表接口暂无,必须可选。 */
  kind?: string
  /** 服务端详情页已有的 missing 字段(批 2 失效折叠用);列表接口暂无,必须可选。 */
  missing?: boolean
  /** 库内路径 / 原始虚拟路径:搜索框同时匹配它们。 */
  path?: string
  vpath?: string
  /** 合集行携带的条目路径:关键词也能命中合集内容。 */
  lines?: string[]
}

/** 筛选条的类型键(与 FileToolbar / AggFilterBar 同一套口径)。 */
export type AggFilterKind = 'all' | 'folder' | 'image' | 'video' | 'audio' | 'doc' | 'archive' | 'other'

const FILTER_KINDS: readonly AggFilterKind[] = ['folder', 'image', 'video', 'audio', 'doc', 'archive', 'other']

/** 取一行的实际类型:目录优先,其次用服务端 kind,最后按文件名扩展名推断。 */
export function aggRowKind(row: AggRowLike): AggFilterKind {
  if (row.isDir) return 'folder'
  const k = row.kind || fileKind(row.name)
  return FILTER_KINDS.includes(k as AggFilterKind) ? (k as AggFilterKind) : 'other'
}

/** 本地筛选:类型 + 关键词(名称/库内路径/原始虚拟路径),不改入参。 */
export function filterAggRows<T extends AggRowLike>(rows: readonly T[], kind: AggFilterKind, keyword: string): T[] {
  const kw = keyword.trim().toLowerCase()
  return rows.filter((r) => {
    if (kind !== 'all' && aggRowKind(r) !== kind) return false
    if (!kw) return true
    return (
      r.name.toLowerCase().includes(kw) ||
      (r.path ?? '').toLowerCase().includes(kw) ||
      (r.vpath ?? '').toLowerCase().includes(kw) ||
      (r.lines ?? []).some((p) => p.toLowerCase().includes(kw))
    )
  })
}

/** 合集范围的内容筛选:合集是容器,类型键按「合集里含有该类条目」解释
 * (文件夹 → 含文件夹;视频 → 含视频……),失效条目不计入命中。
 * 关键词仍匹配合集名与条目路径,空态交给上层统一文案。 */
export function filterCollectionRows<
  T extends AggRowLike & { collEntries?: { vpath: string; isDir: boolean; name?: string; missing?: boolean }[] },
>(rows: readonly T[], kind: AggFilterKind, keyword: string): T[] {
  const kw = keyword.trim().toLowerCase()
  return rows.filter((r) => {
    if (kind !== 'all') {
      const hit = (r.collEntries ?? []).some((en) => {
        if (en.missing) return false
        if (kind === 'folder') return en.isDir
        if (en.isDir) return false
        const k = fileKind(en.name || en.vpath)
        return (FILTER_KINDS.includes(k as AggFilterKind) ? k : 'other') === kind
      })
      if (!hit) return false
    }
    if (!kw) return true
    return r.name.toLowerCase().includes(kw) || (r.lines ?? []).some((p) => p.toLowerCase().includes(kw))
  })
}

/** 把失效条目从主列表折叠出来(批 2「批量移除失效项」的数据源),不改入参。 */
export function collapseMissing<T extends AggRowLike>(rows: readonly T[]): { shown: T[]; missing: T[] } {
  const shown: T[] = []
  const missing: T[] = []
  for (const r of rows) (r.missing ? missing : shown).push(r)
  return { shown, missing }
}

/** 排序键与方向,与左栏「排序」下拉共用同一套偏好。 */
export type AggSortKey = 'name' | 'size' | 'time'
export type AggSortDir = 'asc' | 'desc'

/** 聚合行也吃同一套排序:文件夹在前,再按名称/大小/时间。 */
export function sortAggRows<T extends AggRowLike>(
  rows: readonly T[],
  key: AggSortKey,
  dir: AggSortDir,
): T[] {
  const sign = dir === 'desc' ? -1 : 1
  const out = rows.slice()
  out.sort((a, b) => {
    if (a.isDir !== b.isDir) return a.isDir ? -1 : 1
    if (key === 'size') return ((a.size ?? 0) - (b.size ?? 0)) * sign
    if (key === 'time') return ((a.time ?? 0) - (b.time ?? 0)) * sign
    return a.name.toLowerCase().localeCompare(b.name.toLowerCase(), 'zh-Hans-CN') * sign
  })
  return out
}

/** 回收站排序:按删除时间/大小/名称纯粹排序,不再强制「文件夹在前」。 */
export function sortTrashRows<T extends AggRowLike>(
  rows: readonly T[],
  key: AggSortKey,
  dir: AggSortDir,
): T[] {
  const sign = dir === 'desc' ? -1 : 1
  const out = rows.slice()
  out.sort((a, b) => {
    if (key === 'size') return ((a.size ?? 0) - (b.size ?? 0)) * sign
    if (key === 'time') return ((a.time ?? 0) - (b.time ?? 0)) * sign
    return a.name.toLowerCase().localeCompare(b.name.toLowerCase(), 'zh-Hans-CN') * sign
  })
  return out
}

/** 聚合范围(与路由 ?scope= 同值)。 */
export type AggScope = 'favorites' | 'collections' | 'shares' | 'trash'

/** 聚合范围的空态文案:空态与加载态要能一眼分清。 */
export const AGG_EMPTY: Record<AggScope, { title: string; hint: string }> = {
  favorites: { title: '还没有收藏', hint: '在文件列表里点条目右侧的星标,或选中后点「收藏」。' },
  collections: {
    title: '还没有合集',
    hint: '选中文件或文件夹后点「加入合集」,也可以点右上角「新建合集」。',
  },
  shares: { title: '还没有分享链接', hint: '在文件列表里选一个目录后点「分享」,分享链接会出现在这里。' },
  trash: { title: '回收站是空的', hint: '删除的文件会先进入回收站,在保留期内都可以恢复。' },
}

const EMPTY_FALLBACK = { title: '这个范围还没有内容', hint: '换个范围看看,或先把文件上传到存储库。' }

/** 取空态文案;scope 为空(非聚合视图)时用兜底文案。 */
export function aggEmptyCopy(scope: string | null | undefined): { title: string; hint: string } {
  if (!scope) return EMPTY_FALLBACK
  return AGG_EMPTY[scope as AggScope] ?? EMPTY_FALLBACK
}
