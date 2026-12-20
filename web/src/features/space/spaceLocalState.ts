// 对话空间:本地持久化(归档合集 / 界面偏好 / 已移除的落盘记录)+ 搜索筛选纯函数。
// 归档在服务端没有对应表,按会话存 localStorage;切会话即切换对应归档集合,天然隔离。
import type { SpaceMessage } from '@/api/modules/space'
import { highlightParts } from '@/lib/highlight'

export type SpaceSearchFilter = 'all' | 'text' | 'image' | 'link' | 'starred'

export const SEARCH_FILTERS: ReadonlyArray<{ key: SpaceSearchFilter; label: string }> = [
  { key: 'all', label: '全部' },
  { key: 'text', label: '文本' },
  { key: 'image', label: '图片/文件' },
  { key: 'link', label: '链接' },
  { key: 'starred', label: '收藏' },
]

/** 归档合集 / 合并转发快照(消息体与 SpaceMessage 同构,可直接喂给记录查看器)。 */
export interface SpaceArchive {
  id: string
  title: string
  /** 归属会话展示名(查看器副标题用)。 */
  targetName: string
  type: 'archive' | 'forward'
  created: number
  items: SpaceMessage[]
}

export interface SpacePrefs {
  sideStarCollapsed?: boolean
  sideArchiveCollapsed?: boolean
  showSystem?: boolean
  searchFilter?: SpaceSearchFilter
}

export const ARCHIVES_KEY = 'linnas_space_archives_v1'
export const ARCHIVES_DEL_KEY = 'linnas_space_archives_del_v1'
export const PREFS_KEY = 'linnas_space_prefs_v1'
export const HIDDEN_FILES_KEY = 'linnas_space_hidden_files_v1'
export const CONV_DROP_KEY = 'linnas_space_drop_dirs_v1'

/** 会话键:未指定会话等价 self。 */
export function convKey(id: string): string {
  return id || 'self'
}

/** 深拷贝一条消息作为归档快照,避免后续收藏/表情等交互改动污染归档内容。 */
export function snapshotMessage(m: SpaceMessage): SpaceMessage {
  return JSON.parse(JSON.stringify(m)) as SpaceMessage
}

export function buildArchive(title: string, targetName: string, rows: SpaceMessage[], type: SpaceArchive['type'] = 'archive'): SpaceArchive {
  return {
    id: `arc-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`,
    title: title.trim() || `归档合集 ${rows.length} 条`,
    targetName,
    type,
    created: Math.floor(Date.now() / 1000),
    items: rows.map(snapshotMessage),
  }
}

/** 按关键词过滤归档:标题命中或任一条目正文/引用/附件名命中。 */
export function filterArchives(list: SpaceArchive[], kw: string): SpaceArchive[] {
  const q = kw.trim().toLowerCase()
  if (!q) return list
  return list.filter((a) => {
    if ((a.title || '').toLowerCase().includes(q)) return true
    return (a.items || []).some((m) => messageHaystack(m).includes(q))
  })
}

/** 搜索匹配文本:正文 + 引用快照 + 附件名(文件名) + 正文里的链接。 */
export function messageHaystack(m: SpaceMessage): string {
  const parts: string[] = [m.text || '', m.replyText || '']
  for (const a of m.attachments ?? []) parts.push(a.name || '', a.mime || '')
  return parts.join(' ').toLowerCase()
}

/** 搜索类型筛选(全部/文本/图片文件/链接/收藏)。 */
export function matchSearchFilter(m: SpaceMessage, filter: SpaceSearchFilter): boolean {
  switch (filter) {
    case 'text':
      return !!(m.text || '').trim()
    case 'image':
      return (m.attachments?.length ?? 0) > 0
    case 'link':
      return /https?:\/\/[^\s<>"']+/.test(m.text || '')
    case 'starred':
      return !!m.starred
    default:
      return true
  }
}

/** 搜索命中:关键词(空则只按筛选) + 类型筛选同时满足。 */
export function matchSearch(m: SpaceMessage, kw: string, filter: SpaceSearchFilter): boolean {
  if (!matchSearchFilter(m, filter)) return false
  const q = kw.trim().toLowerCase()
  if (!q) return true
  return messageHaystack(m).includes(q)
}

export interface RichTextPart {
  text: string
  /** 搜索关键词命中。 */
  hit: boolean
  /** @提及片段。 */
  mention: boolean
}

/**
 * 正文富文本切片:@名字单独标记(设计稿的提及胶囊),其余段落按搜索词高亮。
 * 两段可以叠加(提及里含关键词时 hit 与 mention 同为 true)。
 */
export function richTextParts(text: string, query: string): RichTextPart[] {
  if (!text) return []
  const out: RichTextPart[] = []
  const re = /@[^\s@:：,，。!！?？]+/g
  let from = 0
  let m: RegExpExecArray | null
  while ((m = re.exec(text)) !== null) {
    if (m.index > from) out.push(...highlightParts(text.slice(from, m.index), query).map((p) => ({ ...p, mention: false })))
    out.push(...highlightParts(m[0], query).map((p) => ({ ...p, mention: true })))
    from = m.index + m[0].length
  }
  if (from < text.length) out.push(...highlightParts(text.slice(from), query).map((p) => ({ ...p, mention: false })))
  return out
}

/** 从正文里提取 @ 提及的名字（与 richTextParts 的胶囊口径一致）。 */
export function mentionTargets(text: string): string[] {
  return (text.match(/@[^\s@:：,，。!！?？]+/g) ?? []).map((x) => x.slice(1))
}

/** 提及通知语义：@所有人 或 @当前用户名即视为提及我。 */
export function mentionsMe(text: string, myName: string): boolean {
  const name = (myName || '').trim()
  const targets = mentionTargets(text)
  return targets.some((t) => /^(all|everyone|所有人|大家)$/i.test(t) || (!!name && t === name))
}

function readJson<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key)
    if (!raw) return fallback
    return JSON.parse(raw) as T
  } catch {
    return fallback
  }
}

function writeJson(key: string, value: unknown): void {
  try {
    localStorage.setItem(key, JSON.stringify(value))
  } catch {
    /* 隐私模式 / 配额不足:忽略,不阻塞交互 */
  }
}

// ---------- 归档 ----------
export function loadArchives(): Record<string, SpaceArchive[]> {
  const data = readJson<Record<string, SpaceArchive[]>>(ARCHIVES_KEY, {})
  return data && typeof data === 'object' ? data : {}
}

export function saveArchives(map: Record<string, SpaceArchive[]>): void {
  writeJson(ARCHIVES_KEY, map)
}

// ---------- 待同步的删除(离线删归档后,联网重放给服务端) ----------
export function loadArchiveDeletes(): string[] {
  const data = readJson<unknown>(ARCHIVES_DEL_KEY, [])
  return Array.isArray(data) ? data.filter((x): x is string => typeof x === 'string' && !!x) : []
}

export function saveArchiveDeletes(ids: string[]): void {
  writeJson(ARCHIVES_DEL_KEY, Array.from(new Set(ids)))
}

// ---------- 界面偏好 ----------
export function loadPrefs(): SpacePrefs {
  const data = readJson<SpacePrefs>(PREFS_KEY, {})
  return data && typeof data === 'object' ? data : {}
}

export function savePrefs(patch: Partial<SpacePrefs>): SpacePrefs {
  const next = { ...loadPrefs(), ...patch }
  writeJson(PREFS_KEY, next)
  return next
}

// ---------- 从落盘列表移除的附件 ----------
export function loadHiddenFiles(): Record<string, string[]> {
  const data = readJson<Record<string, string[]>>(HIDDEN_FILES_KEY, {})
  return data && typeof data === 'object' ? data : {}
}

export function saveHiddenFiles(map: Record<string, string[]>): void {
  writeJson(HIDDEN_FILES_KEY, map)
}

// ---------- 按会话的落盘目录覆盖(服务端只有账号级默认值) ----------
export function loadConvDropDirs(): Record<string, string> {
  const data = readJson<Record<string, string>>(CONV_DROP_KEY, {})
  return data && typeof data === 'object' ? data : {}
}

export function saveConvDropDir(conv: string, dir: string): void {
  const next = { ...loadConvDropDirs(), [convKey(conv)]: dir }
  writeJson(CONV_DROP_KEY, next)
}

/** 系统设置改了账号级落盘目录后，清掉所有会话的本地覆盖，避免新旧目录互相打架。 */
export function clearConvDropDirs(): void {
  writeJson(CONV_DROP_KEY, {})
}

/** 重置本机在对话空间的本地持久化(偏好 / 归档 / 隐藏记录 / 落盘覆盖 / 抽屉开关)。 */
export function resetSpaceLocalState(): void {
  for (const key of [ARCHIVES_KEY, ARCHIVES_DEL_KEY, PREFS_KEY, HIDDEN_FILES_KEY, CONV_DROP_KEY, 'linnas_space_drawer']) {
    try {
      localStorage.removeItem(key)
    } catch {
      /* ignore */
    }
  }
}
