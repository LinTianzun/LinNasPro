// 对话空间:归档合集管理(服务端同步 + 本地 localStorage 缓存)+ 收藏/归档导出/导入。
// 归档以服务端 space_archives 为准,Web 与 Android 共用;离线时照常读写本地缓存,
// 联网后 refresh() 重放待删、上传本地独有条目并回填其他端的变更。
import { computed, ref, type Ref } from 'vue'
import {
  deleteSpaceArchive as deleteSpaceArchiveApi,
  listSpaceArchives,
  saveSpaceArchives,
  type SpaceArchivePayload,
  type SpaceMessage,
} from '@/api/modules/space'
import { fmtTime } from '@/lib/format'
import {
  buildArchive,
  convKey,
  loadArchiveDeletes,
  loadArchives,
  saveArchiveDeletes,
  saveArchives,
  snapshotMessage,
  type SpaceArchive,
} from './spaceLocalState'

function download(name: string, content: string, mime: string): void {
  const blob = new Blob([content], { type: mime })
  const a = document.createElement('a')
  const href = URL.createObjectURL(blob)
  a.href = href
  a.download = name
  document.body.appendChild(a)
  a.click()
  a.remove()
  window.setTimeout(() => URL.revokeObjectURL(href), 1000)
}

function safeName(s: string): string {
  return (s || 'chat').replace(/[\\/:*?"<>|]/g, '_').slice(0, 60)
}

export function rowsToMarkdown(title: string, rows: SpaceMessage[]): string {
  const lines = rows.map((m) => {
    const who = `${m.sender || '我'}${m.deviceName ? ` · ${m.deviceName}` : ''}`
    const reply = m.replyTo ? `> 回复 #${m.replyTo}${m.replyText ? `：${m.replyText}` : ''}\n\n` : ''
    const atts = (m.attachments ?? []).map((a) => `- [附件] ${a.name}`).join('\n')
    return `### ${who} · ${fmtTime(m.created)}\n\n${reply}${m.text || ''}${atts ? `\n${atts}` : ''}\n`
  })
  return `# ${title}\n\n${lines.join('\n')}`
}

/** 上传结构:归属会话空串表示「我的设备」。 */
function toPayload(key: string, a: SpaceArchive): SpaceArchivePayload {
  return {
    id: a.id,
    conv: key === 'self' ? '' : key,
    title: a.title,
    targetName: a.targetName || '',
    type: a.type === 'forward' ? 'forward' : 'archive',
    created: a.created || 0,
    items: a.items ?? [],
  }
}

function fromPayload(p: SpaceArchivePayload): { key: string; archive: SpaceArchive } {
  return {
    key: convKey(p.conv || ''),
    archive: {
      id: p.id,
      title: p.title || '',
      targetName: p.targetName || '',
      type: p.type === 'forward' ? 'forward' : 'archive',
      created: p.created || 0,
      items: Array.isArray(p.items) ? p.items : [],
    },
  }
}

/** 把导入条目统一成 SpaceMessage 同构快照;兼容 Android 导出的 {seq,sender,device,time,text,quote}。 */
function normalizeImportedItem(raw: unknown): SpaceMessage | null {
  if (!raw || typeof raw !== 'object') return null
  const o = raw as Record<string, unknown>
  const seq = Number(o.seq) || 0
  const text = typeof o.text === 'string' ? o.text : ''
  const sender = typeof o.sender === 'string' ? o.sender : ''
  if (typeof o.created !== 'number' && typeof o.time === 'string') {
    // Android 归档条目:time 是展示用字符串,尽量解析回秒级时间戳。
    const parsed = Date.parse(o.time.replace(' ', 'T'))
    const created = Number.isNaN(parsed) ? 0 : Math.floor(parsed / 1000)
    const quote = typeof o.quote === 'string' ? o.quote : ''
    return {
      seq,
      kind: 'text',
      text,
      sender,
      deviceName: typeof o.device === 'string' ? o.device : '',
      created,
      replyTo: 0,
      replyText: quote,
    } as SpaceMessage
  }
  return { ...(o as unknown as SpaceMessage), seq, text, sender }
}

function sortByCreatedDesc(list: SpaceArchive[]): SpaceArchive[] {
  return list.slice().sort((a, b) => (b.created || 0) - (a.created || 0))
}

export function useSpaceArchives(deps: {
  activeConvId: Ref<string>
  chatTitle: () => string
}) {
  const store = ref<Record<string, SpaceArchive[]>>(loadArchives())
  const archives = computed<SpaceArchive[]>(() => store.value[convKey(deps.activeConvId.value)] ?? [])
  /** 最近一次同步是否失败(离线/旧服务端):界面可据此提示「仅本机」。 */
  const syncFailed = ref(false)

  function persist(): void {
    saveArchives(store.value)
  }

  function listOf(key: string): SpaceArchive[] {
    return store.value[key] ?? []
  }

  function pendingDelete(id: string): void {
    const ids = loadArchiveDeletes()
    if (!ids.includes(id)) saveArchiveDeletes([...ids, id])
  }

  function clearPendingDelete(id: string): void {
    const ids = loadArchiveDeletes()
    if (ids.includes(id)) saveArchiveDeletes(ids.filter((x) => x !== id))
  }

  /** 异步推送到服务端;失败只记本地,下次 refresh 会重传。 */
  function push(key: string, archive: SpaceArchive): void {
    void saveSpaceArchives([toPayload(key, archive)]).then(
      () => { syncFailed.value = false; clearPendingDelete(archive.id) },
      () => { syncFailed.value = true },
    )
  }

  function pushDelete(id: string): void {
    void deleteSpaceArchiveApi(id).then(
      () => { syncFailed.value = false; clearPendingDelete(id) },
      () => { syncFailed.value = true; pendingDelete(id) },
    )
  }

  /**
   * 与服务端对齐:先重放待删除,再拉全部归档;本地有而服务端没有的(升级前旧数据/
   * 离线新建)补传;服务端有而本地没有的(其他设备新建)回填到本地缓存。
   */
  async function refresh(): Promise<void> {
    try {
      // 1) 重放离线删除
      const pending = loadArchiveDeletes()
      if (pending.length) {
        const left: string[] = []
        for (const id of pending) {
          try {
            await deleteSpaceArchiveApi(id)
          } catch {
            left.push(id)
          }
        }
        if (left.length !== pending.length) saveArchiveDeletes(left)
      }
      // 2) 拉服务端
      const r = await listSpaceArchives()
      const server = new Map<string, { key: string; archive: SpaceArchive }>()
      for (const p of r?.archives ?? []) {
        if (!p || typeof p.id !== 'string' || !p.id) continue
        const row = fromPayload(p)
        server.set(row.archive.id, row)
      }
      const deleting = new Set(loadArchiveDeletes())
      // 3) 本地独有条目补传(排除已删除待重放的)
      const uploading: SpaceArchivePayload[] = []
      const localExtra: Record<string, SpaceArchive[]> = {}
      for (const [key, list] of Object.entries(store.value)) {
        for (const a of list) {
          if (!a?.id || server.has(a.id) || deleting.has(a.id)) continue
          uploading.push(toPayload(key, a))
          ;(localExtra[key] ||= []).push(a)
        }
      }
      if (uploading.length) {
        try {
          await saveSpaceArchives(uploading)
        } catch {
          syncFailed.value = true
        }
      }
      // 4) 合并:服务端为准 + 尚未同步成功的本地条目
      const merged: Record<string, SpaceArchive[]> = {}
      for (const { key, archive } of server.values()) {
        ;(merged[key] ||= []).push(archive)
      }
      for (const [key, list] of Object.entries(localExtra)) {
        for (const a of list) {
          if (!server.has(a.id)) (merged[key] ||= []).push(a)
        }
      }
      for (const key of Object.keys(merged)) merged[key] = sortByCreatedDesc(merged[key])
      store.value = merged
      persist()
      syncFailed.value = false
    } catch {
      // 离线或旧服务端:保留本地缓存照常使用。
      syncFailed.value = true
    }
  }

  function addArchive(rows: SpaceMessage[], title?: string): SpaceArchive | null {
    if (!rows.length) return null
    const key = convKey(deps.activeConvId.value)
    const arc = buildArchive(title || `归档合集 ${rows.length} 条`, deps.chatTitle(), rows, 'archive')
    store.value = { ...store.value, [key]: [arc, ...listOf(key)] }
    persist()
    push(key, arc)
    return arc
  }

  function renameArchive(id: string, title: string): boolean {
    const name = title.trim()
    if (!name) return false
    const key = convKey(deps.activeConvId.value)
    const list = listOf(key)
    const hit = list.find((a) => a.id === id)
    if (!hit) return false
    const next = { ...hit, title: name }
    store.value = { ...store.value, [key]: list.map((a) => (a.id === id ? next : a)) }
    persist()
    push(key, next)
    return true
  }

  function removeArchive(id: string): { index: number; archive: SpaceArchive } | null {
    const key = convKey(deps.activeConvId.value)
    const list = listOf(key)
    const index = list.findIndex((a) => a.id === id)
    if (index < 0) return null
    const archive = list[index]
    store.value = { ...store.value, [key]: list.filter((a) => a.id !== id) }
    persist()
    pushDelete(id)
    return { index, archive }
  }

  function restoreArchive(archive: SpaceArchive, index: number): void {
    const key = convKey(deps.activeConvId.value)
    const list = [...listOf(key)]
    list.splice(Math.max(0, Math.min(index, list.length)), 0, archive)
    store.value = { ...store.value, [key]: list }
    persist()
    clearPendingDelete(archive.id)
    push(key, archive)
  }

  /**
   * 导入归档 JSON(Web 导出的 archives_*.json 或 Android 导出的同结构文件均可):
   * 数组元素支持 {id,title,targetName,type,created,items} + 可选 conv/targetConv。
   * id 冲突时自动换新 id;没有 conv 的条目落到 fallbackConvKey(默认当前会话)。
   */
  function importArchivesFromJson(text: string, fallbackConvKey?: string): { count: number; error?: string } {
    let data: unknown
    try {
      data = JSON.parse(text)
    } catch {
      return { count: 0, error: 'JSON 解析失败' }
    }
    const rows: unknown[] | null = Array.isArray(data)
      ? data
      : data && typeof data === 'object' && Array.isArray((data as { archives?: unknown[] }).archives)
        ? (data as { archives: unknown[] }).archives
        : null
    if (!rows) return { count: 0, error: '不是有效的归档 JSON' }
    const existing = new Set<string>()
    for (const list of Object.values(store.value)) for (const a of list) existing.add(a.id)
    const fallback = fallbackConvKey ?? convKey(deps.activeConvId.value)
    const added: Array<{ key: string; archive: SpaceArchive }> = []
    for (const raw of rows) {
      if (!raw || typeof raw !== 'object') continue
      const r = raw as Partial<SpaceArchive> & { conv?: string; targetConv?: string; items?: unknown[] }
      const rawConv = typeof r.conv === 'string' && r.conv ? r.conv : typeof r.targetConv === 'string' && r.targetConv ? r.targetConv : ''
      const key = rawConv ? convKey(rawConv) : fallback
      const items = (Array.isArray(r.items) ? r.items : [])
        .map(normalizeImportedItem)
        .filter((m): m is SpaceMessage => !!m)
      let id = typeof r.id === 'string' && r.id.trim() ? r.id.trim() : ''
      if (!id || existing.has(id)) {
        id = `arc-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`
      }
      existing.add(id)
      const archive: SpaceArchive = {
        id,
        title: String(r.title || '').trim() || `归档合集 ${items.length} 条`,
        targetName: String(r.targetName || r.targetConv || '').trim(),
        type: r.type === 'forward' ? 'forward' : 'archive',
        created: Number(r.created) || Math.floor(Date.now() / 1000),
        items,
      }
      added.push({ key, archive })
    }
    if (!added.length) return { count: 0, error: '没有可导入的归档' }
    const next = { ...store.value }
    for (const { key, archive } of added) {
      next[key] = [archive, ...(next[key] ?? [])]
    }
    store.value = next
    persist()
    for (const { key, archive } of added) push(key, archive)
    return { count: added.length }
  }

  function exportArchive(archive: SpaceArchive): number {
    download(`${safeName(archive.title)}.md`, rowsToMarkdown(archive.title, archive.items), 'text/markdown;charset=utf-8')
    return archive.items.length
  }

  function exportAllArchives(): number {
    const list = archives.value
    if (!list.length) return 0
    const key = convKey(deps.activeConvId.value)
    // 带上归属会话,跨端/换会话导入时还能回到原会话。
    const payload = list.map((a) => ({ ...a, conv: key === 'self' ? '' : key }))
    download(`archives_${safeName(deps.chatTitle())}.json`, JSON.stringify(payload, null, 2), 'application/json;charset=utf-8')
    return list.length
  }

  function exportStars(rows: SpaceMessage[]): number {
    const stars = rows.filter((m) => m.starred)
    if (!stars.length) return 0
    download(`stars_${safeName(deps.chatTitle())}.md`, rowsToMarkdown(`${deps.chatTitle()} · 收藏`, stars), 'text/markdown;charset=utf-8')
    return stars.length
  }

  /** 归档条目快照(供合并转发等场景复用)。 */
  function snapshot(rows: SpaceMessage[]): SpaceMessage[] {
    return rows.map(snapshotMessage)
  }

  return {
    archives,
    syncFailed,
    refresh,
    addArchive,
    renameArchive,
    removeArchive,
    restoreArchive,
    importArchivesFromJson,
    exportArchive,
    exportAllArchives,
    exportStars,
    snapshot,
  }
}