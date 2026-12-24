// 文档书签 / 书单跨设备同步(Web 侧):
// - 本地仍使用原有 localStorage 键(书签 v3 / 书单 v2),仅新增一份同步墓碑键;
// - 书签条目级 LWW(at,含删除墓碑),书单整单 LWW(updatedAt,含删除墓碑);
// - 打开阅读器 / 小说书架时先拉取远端合并,本机修改后防抖推送;
// - 旧服务端 404 / 离线时静默降级,只保留本机数据。
import { docSavedGet, docSavedSync, type DocSavedBookmark, type DocSavedList, type DocSavedState } from '@/api/modules/media'
import { lsGet, lsSet } from '@/lib/safeStorage'
import {
  bootstrapBookLists,
  DOC_BOOKLIST_ITEM_MAX,
  DOC_BOOKLIST_MAX,
  DOC_LISTS_KEY,
  DOC_SHELF_LEGACY_KEY,
  parseBookLists,
  type DocBookList,
  type DocBookmark,
  type DocListEntry,
} from './docBookLists'

export const BOOKMARK_KEY = 'linnas.doc.bookmarks.v3'
export const BOOKMARK_V2_KEY = 'linnas.doc.bookmarks.v2'
export const BOOKMARK_LEGACY_KEY = 'linnas.doc.bookmarks.v1'
export const SAVED_TOMB_KEY = 'linnas.doc.savedTomb.v1'
export const SAVED_CHANGED_EVENT = 'linnas:doc-saved-changed'

const MAX_BOOKMARKS = 500
const MAX_TOMBS = 1000
const MAX_LIST_TOMBS = 100

function toNum(v: unknown): number {
  const n = Number(v)
  return Number.isFinite(n) ? n : 0
}
function clampInt(v: unknown, min: number, max: number): number {
  return Math.min(max, Math.max(min, Math.floor(toNum(v))))
}
function readArr<T>(key: string): T[] {
  try {
    const v = JSON.parse(lsGet(key, '[]'))
    return Array.isArray(v) ? (v as T[]) : []
  } catch {
    return []
  }
}
function safeObj(v: unknown): Record<string, unknown> {
  return v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : {}
}

function normalizeStoredBookmark(raw: unknown): DocBookmark | null {
  if (!raw || typeof raw !== 'object') return null
  const b = raw as Record<string, unknown>
  if (typeof b.path !== 'string' || !b.path) return null
  const page = Math.max(0, Math.floor(toNum(b.page)))
  const at = toNum(b.at)
  const id = typeof b.id === 'string' && b.id ? b.id : `legacy-${b.path}-${page}-${at}`
  const platform = b.platform === 'web' ? 'web' : b.platform === 'android' ? 'android' : ''
  return {
    id,
    path: b.path,
    name: typeof b.name === 'string' && b.name ? b.name : (b.path.split('/').pop() || b.path),
    page,
    pct: clampInt(b.pct, 0, 100),
    at,
    chapter: Math.max(0, Math.floor(toNum(b.chapter))),
    para: Math.max(0, Math.floor(toNum(b.para))),
    chapterTitle: typeof b.chapterTitle === 'string' && b.chapterTitle ? b.chapterTitle : undefined,
    snippet: typeof b.snippet === 'string' && b.snippet ? b.snippet : undefined,
    platform,
  }
}

function normalizeStoredBookmarks(raw: unknown[]): DocBookmark[] {
  const seen = new Set<string>()
  const out: DocBookmark[] = []
  for (const it of raw) {
    const b = normalizeStoredBookmark(it)
    if (!b || seen.has(b.id)) continue
    seen.add(b.id)
    out.push(b)
    if (out.length >= MAX_BOOKMARKS) break
  }
  return out
}

/** 读取本机活动书签(v3 优先,自动兼容 v2 / 最早仅路径数组的 v1)。
 *  注意用「键是否存在」而不是「解析后是否非空」判断优先级:
 *  用户删光书签后 v3 是 "[]",若按非空回退旧键会把已删除的书签复活并推回云端。 */
export function loadActiveBookmarks(): DocBookmark[] {
  if (lsGet(BOOKMARK_KEY, '') !== '') return normalizeStoredBookmarks(readArr<unknown>(BOOKMARK_KEY))
  if (lsGet(BOOKMARK_V2_KEY, '') !== '') return normalizeStoredBookmarks(readArr<unknown>(BOOKMARK_V2_KEY))
  return readArr<unknown>(BOOKMARK_LEGACY_KEY)
    .filter((x): x is string => typeof x === 'string' && !!x)
    .map((path) => ({
      id: `legacy-${path}`,
      path,
      name: path.split('/').pop() || path,
      page: 1,
      pct: 0,
      at: 0,
      platform: 'web' as const,
    }))
}

export function saveActiveBookmarks(list: DocBookmark[]): void {
  lsSet(BOOKMARK_KEY, JSON.stringify(normalizeStoredBookmarks(list).slice(0, MAX_BOOKMARKS)))
}

export function loadActiveBookLists(): DocBookList[] {
  // 同书签:删空书单后 v2 键为 "[]",不能回退到旧书架键把旧书单复活。
  if (lsGet(DOC_LISTS_KEY, '') !== '') return bootstrapBookLists(readArr<unknown>(DOC_LISTS_KEY), [])
  return bootstrapBookLists([], readArr<unknown>(DOC_SHELF_LEGACY_KEY))
}

export function saveActiveBookLists(lists: DocBookList[]): void {
  lsSet(DOC_LISTS_KEY, JSON.stringify(parseBookLists(lists).slice(0, DOC_BOOKLIST_MAX)))
}

export interface SavedTombstones {
  bookmarks: Record<string, DocSavedBookmark>
  lists: Record<string, DocSavedList>
}

export function loadTombstones(): SavedTombstones {
  const raw = safeObj(readParsed(SAVED_TOMB_KEY))
  const bms: Record<string, DocSavedBookmark> = {}
  for (const [id, v] of Object.entries(safeObj(raw.bookmarks))) {
    const b = normalizeWireBookmark({ ...(v as object), id })
    if (b) bms[b.id] = { ...b, deleted: true }
  }
  const lists: Record<string, DocSavedList> = {}
  for (const [id, v] of Object.entries(safeObj(raw.lists))) {
    const l = normalizeWireList({ ...(v as object), id })
    if (l) lists[l.id] = { ...l, deleted: true, items: [] }
  }
  return { bookmarks: bms, lists }
}

function readParsed(key: string): unknown {
  try {
    return JSON.parse(lsGet(key, '{}'))
  } catch {
    return {}
  }
}

export function saveTombstones(t: SavedTombstones): void {
  const bms = Object.entries(t.bookmarks)
    .sort((a, b) => toNum(b[1]?.at) - toNum(a[1]?.at))
    .slice(0, MAX_TOMBS)
  const lists = Object.entries(t.lists)
    .sort((a, b) => toNum(b[1]?.updatedAt) - toNum(a[1]?.updatedAt))
    .slice(0, MAX_LIST_TOMBS)
  lsSet(
    SAVED_TOMB_KEY,
    JSON.stringify({
      bookmarks: Object.fromEntries(bms),
      lists: Object.fromEntries(lists),
    }),
  )
}

/** 记录一条被删除的书签(写入同步墓碑,随下次同步推送)。 */
export function recordBookmarkTombstone(bookmark: DocBookmark | undefined, id: string, now = Date.now()): void {
  const t = loadTombstones()
  const prev = t.bookmarks[id]
  const at = Math.max(now, (bookmark?.at || 0) + 1, toNum(prev?.at))
  t.bookmarks[id] = {
    id,
    vpath: bookmark?.path || prev?.vpath || '',
    name: bookmark?.name || prev?.name || '',
    at,
    deleted: true,
    platform: bookmark?.platform || 'web',
  }
  saveTombstones(t)
}

/** 记录一条被删除的书单。 */
export function recordListTombstone(list: DocBookList | undefined, id: string, now = Date.now()): void {
  const t = loadTombstones()
  const prev = t.lists[id]
  t.lists[id] = {
    id,
    name: list?.name || prev?.name || '',
    updatedAt: Math.max(now, (list?.updatedAt || list?.createdAt || 0) + 1, toNum(prev?.updatedAt)),
    deleted: true,
    items: [],
  }
  saveTombstones(t)
}

export function bookmarkToWire(b: DocBookmark): DocSavedBookmark {
  return {
    id: b.id,
    vpath: b.path,
    name: b.name,
    page: Math.max(0, Math.floor(toNum(b.page))),
    pct: clampInt(b.pct, 0, 100),
    chapter: b.chapter && b.chapter > 0 ? Math.floor(b.chapter) : undefined,
    para: b.para && b.para > 0 ? Math.floor(b.para) : undefined,
    chapterTitle: b.chapterTitle || undefined,
    snippet: b.snippet || undefined,
    platform: b.platform || 'web',
    at: Math.max(0, Math.floor(toNum(b.at))),
  }
}

function normalizeWireBookmark(raw: unknown): DocSavedBookmark | null {
  if (!raw || typeof raw !== 'object') return null
  const b = raw as Record<string, unknown>
  const id = typeof b.id === 'string' ? b.id.trim() : ''
  if (!id) return null
  const vpath = typeof b.vpath === 'string' ? b.vpath : ''
  const deleted = !!b.deleted
  if (!deleted && (!vpath || !vpath.startsWith('/') || vpath.includes('..'))) return null
  const platform = b.platform === 'web' ? 'web' : b.platform === 'android' ? 'android' : ''
  return {
    id,
    vpath,
    name: typeof b.name === 'string' ? b.name : undefined,
    page: Math.max(0, Math.floor(toNum(b.page))),
    pct: clampInt(b.pct, 0, 100),
    chapter: Math.max(0, Math.floor(toNum(b.chapter))),
    para: Math.max(0, Math.floor(toNum(b.para))),
    chapterTitle: typeof b.chapterTitle === 'string' && b.chapterTitle ? b.chapterTitle : undefined,
    snippet: typeof b.snippet === 'string' && b.snippet ? b.snippet : undefined,
    platform,
    at: Math.max(0, Math.floor(toNum(b.at))),
    deleted,
  }
}

function bookmarkFromWire(b: DocSavedBookmark): DocBookmark {
  return {
    id: b.id,
    path: b.vpath,
    name: b.name || b.vpath.split('/').pop() || b.vpath,
    page: Math.max(0, Math.floor(toNum(b.page))),
    pct: clampInt(b.pct, 0, 100),
    at: Math.max(0, Math.floor(toNum(b.at))),
    chapter: Math.max(0, Math.floor(toNum(b.chapter))),
    para: Math.max(0, Math.floor(toNum(b.para))),
    chapterTitle: b.chapterTitle || undefined,
    snippet: b.snippet || undefined,
    platform: b.platform || '',
  }
}

export function listToWire(l: DocBookList): DocSavedList {
  const items = (l.items || []).slice(0, DOC_BOOKLIST_ITEM_MAX).map((e) => ({
    path: e.path,
    name: e.name,
    size: Math.max(0, toNum(e.size)),
    modTime: Math.max(0, toNum(e.modTime)),
    page: Math.max(0, Math.floor(toNum(e.page))),
    pct: clampInt(e.pct, 0, 100),
    at: Math.max(0, Math.floor(toNum(e.at))),
  }))
  const updatedAt = Math.max(
    Math.floor(toNum(l.updatedAt)),
    Math.floor(toNum(l.createdAt)),
    ...items.map((e) => toNum(e.at)),
    0,
  )
  return {
    id: l.id,
    name: l.name,
    createdAt: Math.max(0, Math.floor(toNum(l.createdAt))) || updatedAt,
    updatedAt,
    items,
  }
}

function normalizeListItem(raw: unknown): DocListEntry | null {
  if (!raw || typeof raw !== 'object') return null
  const o = raw as Record<string, unknown>
  if (typeof o.path !== 'string' || !o.path || !o.path.startsWith('/') || o.path.includes('..')) return null
  return {
    path: o.path,
    name: typeof o.name === 'string' && o.name ? o.name : (o.path.split('/').pop() || o.path),
    size: Math.max(0, toNum(o.size)),
    modTime: Math.max(0, toNum(o.modTime)),
    page: Math.max(0, Math.floor(toNum(o.page))),
    pct: clampInt(o.pct, 0, 100),
    at: Math.max(0, Math.floor(toNum(o.at))),
  }
}

function normalizeWireList(raw: unknown): DocSavedList | null {
  if (!raw || typeof raw !== 'object') return null
  const o = raw as Record<string, unknown>
  const id = typeof o.id === 'string' ? o.id.trim() : ''
  if (!id) return null
  const deleted = !!o.deleted
  const name = typeof o.name === 'string' ? o.name.trim().slice(0, 24) : ''
  if (!deleted && !name) return null
  const itemsRaw = Array.isArray(o.items) ? o.items : []
  const seen = new Set<string>()
  const items: DocListEntry[] = []
  for (const r of itemsRaw) {
    const it = normalizeListItem(r)
    if (!it || seen.has(it.path)) continue
    seen.add(it.path)
    items.push(it)
    if (items.length >= DOC_BOOKLIST_ITEM_MAX) break
  }
  const updatedAt = Math.max(0, Math.floor(toNum(o.updatedAt)))
  return {
    id,
    name: name || undefined,
    createdAt: Math.max(0, Math.floor(toNum(o.createdAt))) || updatedAt,
    updatedAt,
    deleted,
    items: deleted ? [] : items,
  }
}

function listFromWire(l: DocSavedList): DocBookList {
  return {
    id: l.id,
    name: (l.name || '').trim().slice(0, 24),
    createdAt: Math.max(0, Math.floor(toNum(l.createdAt))) || Math.max(0, Math.floor(toNum(l.updatedAt))),
    updatedAt: Math.max(0, Math.floor(toNum(l.updatedAt))),
    items: (l.items || []).map(normalizeListItem).filter((x): x is DocListEntry => !!x).slice(0, DOC_BOOKLIST_ITEM_MAX),
  }
}

export function normalizeRemoteSaved(raw: unknown): DocSavedState {
  const o = safeObj(raw)
  const bookmarks = (Array.isArray(o.bookmarks) ? o.bookmarks : [])
    .map(normalizeWireBookmark)
    .filter((x): x is DocSavedBookmark => !!x)
  const booklists = (Array.isArray(o.booklists) ? o.booklists : [])
    .map(normalizeWireList)
    .filter((x): x is DocSavedList => !!x)
  return { bookmarks, booklists }
}

export interface SavedLocalState {
  bookmarks: DocBookmark[]
  lists: DocBookList[]
}

export interface SavedMergeResult extends SavedLocalState {
  tombstones: SavedTombstones
  pushBookmarks: DocSavedBookmark[]
  pushLists: DocSavedList[]
}

/** 纯合并:把远端快照按 LWW 合入本机,同时计算本机比远端新的记录用于回推。 */
export function mergeRemoteSaved(
  local: SavedLocalState,
  tombstones: SavedTombstones,
  remoteRaw: Partial<DocSavedState> | null | undefined,
): SavedMergeResult {
  const remote = normalizeRemoteSaved(remoteRaw)
  const outTombs: SavedTombstones = {
    bookmarks: { ...tombstones.bookmarks },
    lists: { ...tombstones.lists },
  }
  const pushBookmarks: DocSavedBookmark[] = []
  const pushLists: DocSavedList[] = []

  const remoteBm = new Map<string, DocSavedBookmark>()
  for (const b of remote.bookmarks) {
    const prev = remoteBm.get(b.id)
    if (!prev || b.at > prev.at) remoteBm.set(b.id, b)
  }
  const localActiveBm = new Map<string, DocSavedBookmark>()
  for (const b of local.bookmarks) localActiveBm.set(b.id, bookmarkToWire(b))
  const outBm = new Map<string, DocBookmark>()
  const bmIds = new Set([
    ...localActiveBm.keys(),
    ...Object.keys(outTombs.bookmarks),
    ...remoteBm.keys(),
  ])
  for (const id of bmIds) {
    const active = localActiveBm.get(id)
    const tomb = outTombs.bookmarks[id]
    const localRec: DocSavedBookmark | undefined = active || (tomb ? { ...tomb, deleted: true } : undefined)
    const remoteRec = remoteBm.get(id)
    if (!localRec && !remoteRec) continue
    const localAt = toNum(localRec?.at)
    const remoteAt = toNum(remoteRec?.at)
    const remoteWins = !!remoteRec && (!localRec || remoteAt >= localAt)
    const winner = remoteWins ? remoteRec! : localRec!
    if (!remoteWins && localRec) pushBookmarks.push(localRec)
    if (winner.deleted) {
      delete outTombs.bookmarks[id]
      outTombs.bookmarks[id] = { ...winner, deleted: true }
    } else {
      delete outTombs.bookmarks[id]
      outBm.set(id, bookmarkFromWire(winner))
    }
  }

  const remoteLists = new Map<string, DocSavedList>()
  for (const l of remote.booklists) {
    const prev = remoteLists.get(l.id)
    if (!prev || l.updatedAt > prev.updatedAt) remoteLists.set(l.id, l)
  }
  const localActiveLists = new Map<string, DocSavedList>()
  for (const l of local.lists) localActiveLists.set(l.id, listToWire(l))
  const outLists = new Map<string, DocBookList>()
  const listIds = new Set([
    ...localActiveLists.keys(),
    ...Object.keys(outTombs.lists),
    ...remoteLists.keys(),
  ])
  for (const id of listIds) {
    const active = localActiveLists.get(id)
    const tomb = outTombs.lists[id]
    const localRec: DocSavedList | undefined = active || (tomb ? { ...tomb, deleted: true, items: [] } : undefined)
    const remoteRec = remoteLists.get(id)
    if (!localRec && !remoteRec) continue
    const localAt = toNum(localRec?.updatedAt)
    const remoteAt = toNum(remoteRec?.updatedAt)
    const remoteWins = !!remoteRec && (!localRec || remoteAt >= localAt)
    const winner = remoteWins ? remoteRec! : localRec!
    if (!remoteWins && localRec) pushLists.push(localRec)
    if (winner.deleted) {
      delete outTombs.lists[id]
      outTombs.lists[id] = { ...winner, deleted: true, items: [] }
    } else {
      delete outTombs.lists[id]
      outLists.set(id, listFromWire(winner))
    }
  }

  // 活动条目里若重新出现同 id,清掉旧墓碑,防止下一次合并被旧墓碑误删。
  for (const id of outBm.keys()) delete outTombs.bookmarks[id]
  for (const id of outLists.keys()) delete outTombs.lists[id]

  return {
    bookmarks: Array.from(outBm.values()).sort((a, b) => b.at - a.at).slice(0, MAX_BOOKMARKS),
    lists: Array.from(outLists.values()).slice(0, DOC_BOOKLIST_MAX),
    tombstones: outTombs,
    pushBookmarks: pushBookmarks.slice(0, MAX_BOOKMARKS),
    pushLists: pushLists.slice(0, DOC_BOOKLIST_MAX),
  }
}

function emitSavedChanged(): void {
  if (typeof window !== 'undefined') window.dispatchEvent(new Event(SAVED_CHANGED_EVENT))
}
/** 本机书签 / 书单被直接改写过本地存储后调用:通知订阅方刷新,并安排一次同步回推。 */
export function notifySavedChanged(): void {
  emitSavedChanged()
  scheduleDocSavedSync()
}

export interface ImportSavedResult {
  ok: boolean
  lists: number
  bookmarks: number
}

/**
 * 导入书单 / 书签 JSON(导出文件或同格式备份):按现有 LWW 规则合并进本机,不整包覆盖。
 * 不认识的字段忽略;没有任何有效条目时返回 ok=false。
 */
export function applyImportedSaved(raw: unknown): ImportSavedResult {
  const remote = normalizeRemoteSaved(raw)
  if (!remote.booklists.length && !remote.bookmarks.length) {
    return { ok: false, lists: 0, bookmarks: 0 }
  }
  const local = { bookmarks: loadActiveBookmarks(), lists: loadActiveBookLists() }
  const merged = mergeRemoteSaved(local, loadTombstones(), remote)
  saveActiveBookmarks(merged.bookmarks)
  saveActiveBookLists(merged.lists)
  saveTombstones(merged.tombstones)
  emitSavedChanged()
  scheduleDocSavedSync()
  return { ok: true, lists: merged.lists.length, bookmarks: merged.bookmarks.length }
}

export function onSavedChanged(cb: () => void): () => void {
  if (typeof window === 'undefined') return () => {}
  window.addEventListener(SAVED_CHANGED_EVENT, cb)
  return () => window.removeEventListener(SAVED_CHANGED_EVENT, cb)
}

let syncChain: Promise<boolean> = Promise.resolve(false)
/** 串行执行一次「拉取远端 → 合并 → 回推本机较新记录」。失败静默返回 false。 */
export function syncDocSaved(): Promise<boolean> {
  syncChain = syncChain.catch(() => false).then(() => doSyncDocSaved())
  return syncChain
}

async function doSyncDocSaved(): Promise<boolean> {
  try {
    const remote = normalizeRemoteSaved(await docSavedGet())
    const local = { bookmarks: loadActiveBookmarks(), lists: loadActiveBookLists() }
    const tombs = loadTombstones()
    const before = JSON.stringify({ b: local.bookmarks, l: local.lists, t: tombs })
    const first = mergeRemoteSaved(local, tombs, remote)
    let changed = JSON.stringify({ b: first.bookmarks, l: first.lists, t: first.tombstones }) !== before
    if (changed) {
      saveActiveBookmarks(first.bookmarks)
      saveActiveBookLists(first.lists)
      saveTombstones(first.tombstones)
      emitSavedChanged()
    }
    if (first.pushBookmarks.length || first.pushLists.length) {
      try {
        const synced = normalizeRemoteSaved(
          await docSavedSync({ bookmarks: first.pushBookmarks, booklists: first.pushLists }),
        )
        const second = mergeRemoteSaved(
          { bookmarks: first.bookmarks, lists: first.lists },
          first.tombstones,
          synced,
        )
        const after = JSON.stringify({ b: second.bookmarks, l: second.lists, t: second.tombstones })
        if (after !== JSON.stringify({ b: first.bookmarks, l: first.lists, t: first.tombstones })) {
          saveActiveBookmarks(second.bookmarks)
          saveActiveBookLists(second.lists)
          saveTombstones(second.tombstones)
          emitSavedChanged()
          changed = true
        }
      } catch {
        // 回推失败:本机合并结果已保留,下次同步会重新回推本机较新记录。
      }
    }
    return changed
  } catch {
    return false
  }
}

let debounceTimer: number | undefined
/** 本机书签 / 书单变更后调用:防抖串行同步到服务端。 */
export function scheduleDocSavedSync(delay = 600): void {
  if (typeof window === 'undefined') return
  if (debounceTimer) window.clearTimeout(debounceTimer)
  debounceTimer = window.setTimeout(() => {
    debounceTimer = undefined
    void syncDocSaved()
  }, delay)
}

/** 立即触发待执行的同步(离开阅读器 / 页面关闭前兜底)。 */
export function flushDocSavedSync(): Promise<boolean> {
  if (debounceTimer) {
    window.clearTimeout(debounceTimer)
    debounceTimer = undefined
    return syncDocSaved()
  }
  return Promise.resolve(false)
}