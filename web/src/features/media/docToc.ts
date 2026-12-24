// 阅读器目录视图：按卷分组、关键词过滤与正序 / 倒序切换。
// 只处理目录条目，不碰分页与正文；便于单测与超大目录复用。

export interface TocCatalogItem {
  title: string
  index: number
  /** 1 = 卷 / 部标题，其余为章节。 */
  level: number
  page: number
  endPage: number
}

interface TocGroup {
  vol: TocCatalogItem | null
  chapters: TocCatalogItem[]
}

function groupItems(items: TocCatalogItem[]): TocGroup[] {
  const groups: TocGroup[] = []
  let cur: TocGroup = { vol: null, chapters: [] }
  for (const it of items) {
    if (it.level === 1) {
      if (cur.vol || cur.chapters.length) groups.push(cur)
      cur = { vol: it, chapters: [] }
    } else {
      cur.chapters.push(it)
    }
  }
  if (cur.vol || cur.chapters.length) groups.push(cur)
  return groups
}

/**
 * 生成目录展示列表。
 * - query 为空：全部条目，卷标题始终在它所属章节之前。
 * - query 非空：按章名或卷名不区分大小写匹配；卷名命中时保留该卷全部章节，章名命中时保留卷标题作分组。
 * - desc：卷分组整体倒序、卷内章节倒序，卷标题仍位于该组最前。
 */
export function buildTocView(items: TocCatalogItem[], query = '', desc = false): TocCatalogItem[] {
  const q = query.trim().toLowerCase()
  let groups = groupItems(items)
  if (q) {
    groups = groups
      .map((g) => {
        const volHit = !!g.vol && g.vol.title.toLowerCase().includes(q)
        const chapters = volHit ? g.chapters : g.chapters.filter((c) => c.title.toLowerCase().includes(q))
        return { vol: volHit || chapters.length ? g.vol : null, chapters, volOnly: volHit && !chapters.length }
      })
      .filter((g) => g.chapters.length > 0 || g.volOnly)
  }
  if (desc) {
    groups = groups.slice().reverse().map((g) => ({ ...g, chapters: g.chapters.slice().reverse() }))
  }
  const out: TocCatalogItem[] = []
  for (const g of groups) {
    if (g.vol) out.push(g.vol)
    out.push(...g.chapters)
  }
  return out
}

/** 过滤结果里的正文条目数（不含卷标题），用于目录头部「匹配 X 章」。 */
export function tocChapterCount(view: TocCatalogItem[]): number {
  let n = 0
  for (const it of view) if (it.level !== 1) n++
  return n
}