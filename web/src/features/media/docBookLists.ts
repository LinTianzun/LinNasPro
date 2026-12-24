/** 文档阅读器的多书单持久化纯逻辑:创建书单、加入 / 移出文档、同步阅读进度。 */

export type DocListEntry = {
  path: string
  name: string
  size: number
  modTime: number
  page: number
  pct: number
  at: number
}

export type DocBookList = {
  id: string
  name: string
  createdAt: number
  /** 整单最后修改时间(毫秒),跨设备同步按它做整单 LWW;旧数据缺失时按创建时间/条目时间推导。 */
  updatedAt?: number
  items: DocListEntry[]
}

export const DOC_LISTS_KEY = 'linnas.doc.lists.v2'
export const DOC_SHELF_LEGACY_KEY = 'linnas.doc.shelf.v1'
export const DOC_BOOKLIST_MAX = 30
export const DOC_BOOKLIST_ITEM_MAX = 200
export const DOC_BOOKLIST_NAME_MAX = 24

function num(v: unknown, fallback = 0): number {
  const n = Number(v)
  return Number.isFinite(n) ? n : fallback
}

function sanitizeEntry(raw: unknown): DocListEntry | null {
  if (!raw || typeof raw !== 'object') return null
  const o = raw as Record<string, unknown>
  if (typeof o.path !== 'string' || !o.path.trim()) return null
  const path = o.path
  return {
    path,
    name: typeof o.name === 'string' && o.name.trim() ? o.name : path.split('/').pop() || path,
    size: Math.max(0, num(o.size)),
    modTime: Math.max(0, num(o.modTime)),
    page: Math.max(0, Math.round(num(o.page, 1))),
    pct: Math.min(100, Math.max(0, Math.round(num(o.pct)))),
    at: num(o.at),
  }
}

function dedupeEntries(list: DocListEntry[]): DocListEntry[] {
  const seen = new Set<string>()
  const out: DocListEntry[] = []
  for (const e of list) {
    if (seen.has(e.path)) continue
    seen.add(e.path)
    out.push(e)
    if (out.length >= DOC_BOOKLIST_ITEM_MAX) break
  }
  return out
}

/** 清洗本地存储里的书单数据(损坏项丢弃、超量截断)。 */
export function parseBookLists(raw: unknown): DocBookList[] {
  if (!Array.isArray(raw)) return []
  const out: DocBookList[] = []
  const seenIds = new Set<string>()
  const seenNames = new Set<string>()
  for (const x of raw) {
    if (!x || typeof x !== 'object') continue
    const o = x as Record<string, unknown>
    const id = typeof o.id === 'string' ? o.id.trim() : ''
    const name = typeof o.name === 'string' ? o.name.trim().slice(0, DOC_BOOKLIST_NAME_MAX) : ''
    if (!id || !name || seenIds.has(id) || seenNames.has(name.toLowerCase())) continue
    const itemsRaw = Array.isArray(o.items) ? o.items : []
    const items = dedupeEntries(
      itemsRaw.map(sanitizeEntry).filter((e): e is DocListEntry => !!e),
    )
    seenIds.add(id)
    seenNames.add(name.toLowerCase())
    const createdAt = num(o.createdAt)
    const updatedAt = num(o.updatedAt) || Math.max(createdAt, ...items.map((e) => e.at || 0), 0)
    out.push({ id, name, createdAt, updatedAt, items })
    if (out.length >= DOC_BOOKLIST_MAX) break
  }
  return out
}

/** 启动时加载书单:新结构优先;旧版单一书单(linnas.doc.shelf.v1)迁移成「我的书单」。 */
export function bootstrapBookLists(rawLists: unknown, legacyShelf: unknown, now = Date.now()): DocBookList[] {
  const lists = parseBookLists(rawLists)
  if (lists.length) return lists
  if (!Array.isArray(legacyShelf)) return []
  const items = dedupeEntries(
    legacyShelf.map(sanitizeEntry).filter((e): e is DocListEntry => !!e),
  )
  if (!items.length) return []
  return [{ id: 'legacy-shelf', name: '我的书单', createdAt: now, updatedAt: now, items }]
}

/** 新建书单:名称去空白、限长、不允许重名(忽略大小写)与超量。 */
export function createBookList(
  lists: DocBookList[],
  rawName: string,
  now = Date.now(),
): { lists: DocBookList[]; list: DocBookList } | null {
  const name = rawName.trim().slice(0, DOC_BOOKLIST_NAME_MAX)
  if (!name || lists.length >= DOC_BOOKLIST_MAX) return null
  if (lists.some((l) => l.name.trim().toLowerCase() === name.toLowerCase())) return null
  const list: DocBookList = {
    id: `bl_${now.toString(36)}_${Math.random().toString(36).slice(2, 8)}`,
    name,
    createdAt: now,
    updatedAt: now,
    items: [],
  }
  return { lists: [...lists, list], list }
}

/** 重命名书单:去空白、限长、不允许与其他书单重名(忽略大小写);返回 null 表示非法/重名/不存在。 */
export function renameBookList(
  lists: DocBookList[],
  listId: string,
  rawName: string,
  now = Date.now(),
): DocBookList[] | null {
  const name = rawName.trim().slice(0, DOC_BOOKLIST_NAME_MAX)
  const cur = lists.find((l) => l.id === listId)
  if (!cur || !name) return null
  if (name === cur.name) return null
  if (lists.some((l) => l.id !== listId && l.name.trim().toLowerCase() === name.toLowerCase())) return null
  return lists.map((l) => (l.id === listId ? { ...l, name, updatedAt: Math.max(now, l.updatedAt || 0, l.createdAt || 0) } : l))
}

/** 把文档加入指定书单(已存在则刷新元信息并置顶);不修改原数组。 */
export function addDocToList(lists: DocBookList[], listId: string, entry: DocListEntry, now = Date.now()): DocBookList[] {
  return lists.map((l) => {
    if (l.id !== listId) return l
    const rest = l.items.filter((x) => x.path !== entry.path)
    return {
      ...l,
      updatedAt: Math.max(now, l.updatedAt || 0, l.createdAt || 0),
      items: [entry, ...rest].slice(0, DOC_BOOKLIST_ITEM_MAX),
    }
  })
}

/** 从指定书单移出文档。 */
export function removeDocFromList(lists: DocBookList[], listId: string, path: string, now = Date.now()): DocBookList[] {
  return lists.map((l) => {
    if (l.id !== listId) return l
    if (!l.items.some((x) => x.path === path)) return l
    return {
      ...l,
      updatedAt: Math.max(now, l.updatedAt || 0, l.createdAt || 0),
      items: l.items.filter((x) => x.path !== path),
    }
  })
}

/** 删除整份书单。 */
export function deleteBookList(lists: DocBookList[], listId: string): DocBookList[] {
  return lists.filter((l) => l.id !== listId)
}

/** 文档所在的书单列表。 */
export function listsContaining(lists: DocBookList[], path: string): DocBookList[] {
  return lists.filter((l) => l.items.some((x) => x.path === path))
}

/** 阅读进度变化时同步到所有包含该文档的书单条目。 */
export function syncProgressInLists(
  lists: DocBookList[],
  path: string,
  page: number,
  pct: number,
  at: number,
): DocBookList[] {
  return lists.map((l) => {
    if (!l.items.some((x) => x.path === path)) return l
    return {
      ...l,
      updatedAt: Math.max(l.updatedAt || 0, at),
      items: l.items.map((x) => (x.path === path ? { ...x, page, pct, at } : x)),
    }
  })
}

export type DocBookmark = {
  id: string
  path: string
  name: string
  /** Web 全文页码;来自 Android 的书签可能为 0,此时用 pct 定位。 */
  page: number
  pct: number
  at: number
  /** Android 来源书签附带的章节 / 段落 / 摘要,便于跨端展示。 */
  chapter?: number
  para?: number
  chapterTitle?: string
  snippet?: string
  platform?: 'web' | 'android' | ''
}

/** 当前页已加书签则移除,否则在列表头部新增一条(支持同一文档多个书签)。 */
export function toggleDocBookmarkAt(
  list: DocBookmark[],
  entry: DocBookmark,
  max = 500,
): { list: DocBookmark[]; added: boolean } {
  const same = list.find((b) => b.path === entry.path && b.page === entry.page)
  if (same) return { list: list.filter((b) => b.id !== same.id), added: false }
  return { list: [entry, ...list].slice(0, max), added: true }
}

export function removeDocBookmark(list: DocBookmark[], id: string): DocBookmark[] {
  return list.filter((b) => b.id !== id)
}

export function bookmarksForDoc(list: DocBookmark[], path: string): DocBookmark[] {
  return list.filter((b) => b.path === path).sort((a, b) => b.at - a.at)
}

export type SavedPageCandidate = { page?: number; at?: number; pct?: number; platform?: string }

/**
 * 从阅读进度 / 书签 / 书单条目中选出最新的有效页码。
 * 按 at 取最大;旧数据没有 at(同为 0)时保持传入顺序优先。
 * 传入 totalPages 后:来自 Android 的条目(章内页号)按 pct 换算成全文页码,
 * 避免把章内第 N 页误当成全文第 N 页。
 */
export function pickLatestSavedPage(candidates: SavedPageCandidate[], totalPages = 0): number {
  let chosen: SavedPageCandidate | null = null
  let bestAt = -Infinity
  for (const item of candidates) {
    if (!item) continue
    const p = Math.floor(num(item.page))
    const percent = Math.max(0, Math.min(100, Math.floor(num(item.pct))))
    const usable = p > 0 || (totalPages > 1 && percent > 0)
    if (!usable) continue
    const at = num(item.at)
    if (at > bestAt) {
      bestAt = at
      chosen = item
    }
  }
  if (!chosen) return 0
  const p = Math.floor(num(chosen.page))
  const percent = Math.max(0, Math.min(100, Math.floor(num(chosen.pct))))
  const fromPct = () => Math.min(totalPages, Math.max(1, Math.round(percent / 100 * (totalPages - 1)) + 1))
  if (chosen.platform === 'android') {
    if (totalPages > 1) return percent > 0 ? fromPct() : 1
    return 0
  }
  if (p > 0) return p
  return totalPages > 1 && percent > 0 ? fromPct() : 0
}