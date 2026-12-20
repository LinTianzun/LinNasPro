// 对话空间:归档合集管理(按会话持久化在 localStorage)+ 收藏/归档导出。
// 归档只存消息快照,不依赖服务端;切换会话即切换对应归档集合,互不串数据。
import { computed, ref, type Ref } from 'vue'
import type { SpaceMessage } from '@/api/modules/space'
import { fmtTime } from '@/lib/format'
import {
  buildArchive,
  convKey,
  loadArchives,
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

export function useSpaceArchives(deps: {
  activeConvId: Ref<string>
  chatTitle: () => string
}) {
  const store = ref<Record<string, SpaceArchive[]>>(loadArchives())
  const archives = computed<SpaceArchive[]>(() => store.value[convKey(deps.activeConvId.value)] ?? [])

  function persist(): void {
    saveArchives(store.value)
  }

  function listOf(key: string): SpaceArchive[] {
    return store.value[key] ?? []
  }

  function addArchive(rows: SpaceMessage[], title?: string): SpaceArchive | null {
    if (!rows.length) return null
    const key = convKey(deps.activeConvId.value)
    const arc = buildArchive(title || `归档合集 ${rows.length} 条`, deps.chatTitle(), rows, 'archive')
    store.value = { ...store.value, [key]: [arc, ...listOf(key)] }
    persist()
    return arc
  }

  function renameArchive(id: string, title: string): boolean {
    const name = title.trim()
    if (!name) return false
    const key = convKey(deps.activeConvId.value)
    const list = listOf(key)
    if (!list.some((a) => a.id === id)) return false
    store.value = { ...store.value, [key]: list.map((a) => (a.id === id ? { ...a, title: name } : a)) }
    persist()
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
    return { index, archive }
  }

  function restoreArchive(archive: SpaceArchive, index: number): void {
    const key = convKey(deps.activeConvId.value)
    const list = [...listOf(key)]
    list.splice(Math.max(0, Math.min(index, list.length)), 0, archive)
    store.value = { ...store.value, [key]: list }
    persist()
  }

  function exportArchive(archive: SpaceArchive): number {
    download(`${safeName(archive.title)}.md`, rowsToMarkdown(archive.title, archive.items), 'text/markdown;charset=utf-8')
    return archive.items.length
  }

  function exportAllArchives(): number {
    const list = archives.value
    if (!list.length) return 0
    download(`archives_${safeName(deps.chatTitle())}.json`, JSON.stringify(list, null, 2), 'application/json;charset=utf-8')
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
    addArchive,
    renameArchive,
    removeArchive,
    restoreArchive,
    exportArchive,
    exportAllArchives,
    exportStars,
    snapshot,
  }
}
