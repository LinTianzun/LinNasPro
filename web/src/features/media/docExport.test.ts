import { describe, expect, it } from 'vitest'
import type { DocBookList, DocBookmark } from './docBookLists'
import {
  booklistsToMarkdown,
  buildSavedExport,
  exportFileName,
  parseSavedImport,
  savedExportJson,
} from './docExport'
import { normalizeRemoteSaved } from './docSavedSync'

const now = new Date(2026, 11, 24, 15, 30).getTime()

const lists: DocBookList[] = [
  {
    id: 'l1',
    name: '推理小说',
    createdAt: 1,
    updatedAt: 10,
    items: [
      { path: '/lib1/books/无人生还.txt', name: '无人生还.txt', size: 2048, modTime: 1700000000000, page: 12, pct: 37, at: 10 },
    ],
  },
  { id: 'l2', name: '空书单', createdAt: 2, updatedAt: 2, items: [] },
]
const bookmarks: DocBookmark[] = [
  {
    id: 'b1',
    path: '/lib1/books/无人生还.txt',
    name: '无人生还.txt',
    page: 12,
    pct: 37,
    at: 20,
    chapterTitle: '第三章 孤岛来客',
    snippet: '十个小士兵，出门去用膳；\n一个被噎死，还剩九个。',
    platform: 'web',
  },
]

describe('docExport', () => {
  it('builds a JSON backup that round-trips through the saved-sync normalizer', () => {
    const json = savedExportJson(lists, bookmarks, now)
    const raw = parseSavedImport(json)
    expect(raw).not.toBeNull()
    expect(raw?.version).toBe(1)
    expect(raw?.app).toBe('LinNasPro')
    const normalized = normalizeRemoteSaved(raw)
    expect(normalized.booklists).toHaveLength(2)
    expect(normalized.booklists[0].name).toBe('推理小说')
    expect(normalized.booklists[0].items?.[0].pct).toBe(37)
    expect(normalized.bookmarks).toHaveLength(1)
    expect(normalized.bookmarks[0]).toMatchObject({
      id: 'b1',
      vpath: '/lib1/books/无人生还.txt',
      snippet: bookmarks[0].snippet,
    })
  })

  it('rejects non-backup JSON input', () => {
    expect(parseSavedImport('not json')).toBeNull()
    expect(parseSavedImport('[]')).toBeNull()
    expect(parseSavedImport('{"foo":1}')).toBeNull()
    expect(parseSavedImport('{"booklists":[]}')).toEqual({ booklists: [] })
  })

  it('renders Markdown with lists, progress, bookmarks and empty hints', () => {
    const md = booklistsToMarkdown(lists, bookmarks, now)
    expect(md).toContain('# LinNasPro 书单与书签导出')
    expect(md).toContain('### 1. 推理小说（1 本）')
    expect(md).toContain('《无人生还.txt》')
    expect(md).toContain('已读 37% · 第 12 页')
    expect(md).toContain('### 2. 空书单（0 本）')
    expect(md).toContain('_书单内暂无文档_')
    expect(md).toContain('### 《无人生还.txt》')
    expect(md).toContain('第 12 页 · 37% · 第三章 孤岛来客')
    expect(md).toContain('> 十个小士兵，出门去用膳； 一个被噎死，还剩九个。')
    expect(md).toContain('大小：2.0 KB')
  })

  it('handles empty data and names export files by date', () => {
    const md = booklistsToMarkdown([], [], now)
    expect(md).toContain('_暂无书单_')
    expect(md).toContain('_暂无书签_')
    expect(exportFileName('json', now)).toBe('linNasPro-doc-saved-20261224.json')
    expect(exportFileName('md', now)).toBe('linNasPro-booklists-20261224.md')
    const payload = buildSavedExport([], [], now)
    expect(payload.exportedAtMs).toBe(now)
    expect(payload.booklists).toEqual([])
  })
})