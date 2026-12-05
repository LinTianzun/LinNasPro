// 聚合视图(收藏 / 合集 / 分享 / 回收站)的纯逻辑:排序、空态文案、按类型计数。
// 从 BrowseView.vue 抽出来,一是让这个 3000+ 行的组件只留模板与事件,
// 二是排序/空态这种「到处都在用」的规则可以单独写单测。

export interface AggRowLike {
  name: string
  isDir: boolean
  size?: number
  time?: number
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
