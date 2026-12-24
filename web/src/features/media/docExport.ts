// 书单 / 书签导出与导入:JSON 备份(可直接再导入,按 LWW 合并)与 Markdown 只读整理稿。
// 纯函数集中在这里,便于单测;真正的文件下载 / 读取由组件调用浏览器 API。
import type { DocBookList, DocBookmark } from './docBookLists'
import { bookmarkToWire, listToWire } from './docSavedSync'

export const SAVED_EXPORT_VERSION = 1

export interface SavedExportPayload {
  app: 'LinNasPro'
  version: number
  exportedAt: string
  exportedAtMs: number
  booklists: ReturnType<typeof listToWire>[]
  bookmarks: ReturnType<typeof bookmarkToWire>[]
}

function pad2(n: number): string {
  return String(n).padStart(2, '0')
}

function dateTag(now: number): string {
  const d = new Date(now)
  return `${d.getFullYear()}${pad2(d.getMonth() + 1)}${pad2(d.getDate())}`
}

function timeText(now: number): string {
  const d = new Date(now)
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())} ${pad2(d.getHours())}:${pad2(d.getMinutes())}`
}

/** 导出文件名:linNasPro-doc-saved-YYYYMMDD.json / linNasPro-booklists-YYYYMMDD.md。 */
export function exportFileName(kind: 'json' | 'md', now = Date.now()): string {
  return kind === 'json'
    ? `linNasPro-doc-saved-${dateTag(now)}.json`
    : `linNasPro-booklists-${dateTag(now)}.md`
}

/**
 * 生成 JSON 备份载荷。字段与 /api/doc/saved 的协议同形(booklists / bookmarks),
 * 因此导入时可直接复用跨设备同步的 normalize + LWW 合并逻辑。
 */
export function buildSavedExport(lists: DocBookList[], bookmarks: DocBookmark[], now = Date.now()): SavedExportPayload {
  return {
    app: 'LinNasPro',
    version: SAVED_EXPORT_VERSION,
    exportedAt: new Date(now).toISOString(),
    exportedAtMs: now,
    booklists: lists.map(listToWire),
    bookmarks: bookmarks.map(bookmarkToWire),
  }
}

export function savedExportJson(lists: DocBookList[], bookmarks: DocBookmark[], now = Date.now()): string {
  return JSON.stringify(buildSavedExport(lists, bookmarks, now), null, 2)
}

/** 解析导入文件文本:必须是 JSON 对象且带 booklists / bookmarks 数组之一,否则返回 null。 */
export function parseSavedImport(text: string): Record<string, unknown> | null {
  try {
    const raw = JSON.parse(text)
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null
    const o = raw as Record<string, unknown>
    if (!Array.isArray(o.booklists) && !Array.isArray(o.bookmarks)) return null
    return o
  } catch {
    return null
  }
}

function humanSize(n: number): string {
  const v = Math.max(0, Number(n) || 0)
  if (v < 1024) return `${v} B`
  if (v < 1024 * 1024) return `${(v / 1024).toFixed(1)} KB`
  if (v < 1024 * 1024 * 1024) return `${(v / 1024 / 1024).toFixed(1)} MB`
  return `${(v / 1024 / 1024 / 1024).toFixed(2)} GB`
}

function mdText(s: string): string {
  // 标题 / 列表 / 引用里不出现裸换行,避免破坏 Markdown 结构。
  return (s || '').replace(/\r?\n+/g, ' ').trim()
}

function progressText(pct: number, page: number): string {
  const p = Math.max(0, Math.min(100, Math.floor(Number(pct) || 0)))
  const pg = Math.max(0, Math.floor(Number(page) || 0))
  if (p >= 100) return '已读完'
  if (p > 0 && pg > 0) return `已读 ${p}% · 第 ${pg} 页`
  if (p > 0) return `已读 ${p}%`
  if (pg > 0) return `第 ${pg} 页`
  return '未开始'
}

/**
 * 生成 Markdown 书单整理稿:每个书单一个二级标题 + 文档条目(进度 / 大小 / 路径),
 * 末尾附书签(章节 / 页码 / 摘录)。只读导出,不改变任何同步数据。
 */
export function booklistsToMarkdown(lists: DocBookList[], bookmarks: DocBookmark[], now = Date.now()): string {
  const lines: string[] = []
  lines.push('# LinNasPro 书单与书签导出')
  lines.push('')
  lines.push(`> 导出时间：${timeText(now)} · ${lists.length} 个书单 · ${bookmarks.length} 个书签`)
  lines.push('')

  lines.push('## 书单')
  lines.push('')
  if (!lists.length) {
    lines.push('_暂无书单_')
    lines.push('')
  }
  lists.forEach((l, i) => {
    lines.push(`### ${i + 1}. ${mdText(l.name)}（${l.items.length} 本）`)
    lines.push('')
    if (!l.items.length) {
      lines.push('_书单内暂无文档_')
      lines.push('')
      return
    }
    l.items.forEach((it, k) => {
      lines.push(`${k + 1}. **《${mdText(it.name)}》**`)
      lines.push(`   - 路径：\`${mdText(it.path)}\``)
      lines.push(`   - 进度：${progressText(it.pct, it.page)} · 大小：${humanSize(it.size)}`)
      if (it.modTime > 0) {
        lines.push(`   - 文件时间：${new Date(it.modTime * (it.modTime < 1e12 ? 1000 : 1)).toLocaleString('zh-CN', { hour12: false })}`)
      }
    })
    lines.push('')
  })

  lines.push('## 书签')
  lines.push('')
  if (!bookmarks.length) {
    lines.push('_暂无书签_')
    lines.push('')
  } else {
    const byDoc = new Map<string, DocBookmark[]>()
    for (const b of bookmarks) {
      const arr = byDoc.get(b.path) || []
      arr.push(b)
      byDoc.set(b.path, arr)
    }
    for (const [path, arr] of byDoc) {
      const name = arr[0]?.name || path.split('/').pop() || path
      lines.push(`### 《${mdText(name)}》`)
      lines.push('')
      lines.push(`> 路径：\`${mdText(path)}\``)
      lines.push('')
      const sorted = [...arr].sort((a, b) => (b.at || 0) - (a.at || 0))
      for (const b of sorted) {
        const parts: string[] = []
        const pct = Math.max(0, Math.min(100, Math.floor(Number(b.pct) || 0)))
        if (b.page > 0) parts.push(`第 ${b.page} 页`)
        if (pct > 0) parts.push(`${pct}%`)
        if (b.chapterTitle) parts.push(mdText(b.chapterTitle))
        lines.push(`- ${parts.join(' · ') || '书签'}`)
        if (b.snippet) {
          lines.push(`  > ${mdText(b.snippet)}`)
        }
      }
      lines.push('')
    }
  }
  return lines.join('\n').trimEnd() + '\n'
}

/** 触发浏览器下载文本文件(非浏览器环境直接跳过,便于单测)。 */
export function downloadTextFile(filename: string, text: string, mime = 'text/plain;charset=utf-8'): void {
  if (typeof document === 'undefined' || typeof URL === 'undefined') return
  const blob = new Blob([text], { type: mime })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  a.remove()
  URL.revokeObjectURL(url)
}