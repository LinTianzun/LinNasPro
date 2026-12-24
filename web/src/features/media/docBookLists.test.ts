import { describe, expect, it } from 'vitest'
import {
  addDocToList,
  bookmarksForDoc,
  bootstrapBookLists,
  createBookList,
  deleteBookList,
  listsContaining,
  parseBookLists,
  pickLatestSavedPage,
  removeDocBookmark,
  removeDocFromList,
  renameBookList,
  syncProgressInLists,
  toggleDocBookmarkAt,
  type DocBookList,
  type DocBookmark,
  type DocListEntry,
} from './docBookLists'

const doc: DocListEntry = { path: '/lib1/a.txt', name: 'a.txt', size: 10, modTime: 1, page: 1, pct: 0, at: 1 }

describe('docBookLists', () => {
  it('parses stored lists and drops damaged entries', () => {
    const lists = parseBookLists([
      { id: 'a', name: '小说', items: [doc, { path: '' }, null, doc] },
      { id: 'a', name: '重复ID', items: [] },
      { id: 'b', name: '小说', items: [] },
      { id: '', name: '空ID', items: [] },
    ])
    expect(lists.map((l) => l.name)).toEqual(['小说'])
    expect(lists[0].items).toHaveLength(1)
  })

  it('migrates legacy single shelf into default book list', () => {
    const lists = bootstrapBookLists([], [{ path: '/lib1/old.txt', name: 'old.txt', page: 3, pct: 40, at: 5 }])
    expect(lists).toHaveLength(1)
    expect(lists[0].name).toBe('我的书单')
    expect(lists[0].items[0].page).toBe(3)
  })

  it('creates list and rejects empty or duplicate names', () => {
    const created = createBookList([], '  推理小说  ', 100)
    expect(created?.list.name).toBe('推理小说')
    expect(created?.lists).toHaveLength(1)
    expect(createBookList(created!.lists, '  ', 101)).toBeNull()
    expect(createBookList(created!.lists, '推理小说', 102)).toBeNull()
  })

  it('adds a doc to a list and keeps it deduped at the top', () => {
    const base: DocBookList[] = [{ id: 'l1', name: 'A', createdAt: 1, items: [] }]
    let lists = addDocToList(base, 'l1', doc)
    lists = addDocToList(lists, 'l1', { ...doc, page: 8, pct: 30, at: 2 })
    expect(lists[0].items).toHaveLength(1)
    expect(lists[0].items[0].page).toBe(8)
    expect(listsContaining(lists, '/lib1/a.txt')).toHaveLength(1)
  })

  it('renames a list, rejects empty or duplicate names, and bumps updatedAt', () => {
    const lists: DocBookList[] = [
      { id: 'l1', name: 'A', createdAt: 1, updatedAt: 2, items: [] },
      { id: 'l2', name: 'B', createdAt: 1, updatedAt: 2, items: [] },
    ]
    const next = renameBookList(lists, 'l1', '  新名字  ', 50)
    expect(next?.[0].name).toBe('新名字')
    expect(next?.[0].updatedAt).toBe(50)
    expect(next?.[1].name).toBe('B')
    expect(renameBookList(lists, 'l1', '   ', 50)).toBeNull()
    expect(renameBookList(lists, 'l1', 'b', 50)).toBeNull()
    expect(renameBookList(lists, 'l1', 'A', 50)).toBeNull()
    expect(renameBookList(lists, 'missing', 'C', 50)).toBeNull()
  })

  it('removes doc from selected list and deletes a list', () => {
    const lists: DocBookList[] = [
      { id: 'l1', name: 'A', createdAt: 1, items: [doc] },
      { id: 'l2', name: 'B', createdAt: 1, items: [doc] },
    ]
    const moved = removeDocFromList(lists, 'l1', doc.path)
    expect(moved[0].items).toHaveLength(0)
    expect(moved[1].items).toHaveLength(1)
    expect(deleteBookList(lists, 'l1')).toHaveLength(1)
  })

  it('syncs reading progress into every list containing the document', () => {
    const lists: DocBookList[] = [
      { id: 'l1', name: 'A', createdAt: 1, items: [doc] },
      { id: 'l2', name: 'B', createdAt: 1, items: [] },
    ]
    const next = syncProgressInLists(lists, doc.path, 9, 66, 123)
    expect(next[0].items[0]).toMatchObject({ page: 9, pct: 66, at: 123 })
    expect(next[1].items).toHaveLength(0)
  })

  it('picks the newest valid saved page across progress, bookmark and booklist entries', () => {
    // 进度比书签 / 书单旧时,应回到最新的书签位置而不是旧进度。
    expect(pickLatestSavedPage([
      { page: 12, at: 100 },
      { page: 5, at: 300 },
      { page: 9, at: 200 },
    ])).toBe(5)
    // 非法页码忽略;旧数据没有时间戳时按传入顺序优先。
    expect(pickLatestSavedPage([{ page: 0, at: 999 }, { page: 7 }, { page: 4 }])).toBe(7)
    expect(pickLatestSavedPage([{ page: -2, at: 10 }, { page: NaN, at: 20 }])).toBe(0)
    expect(pickLatestSavedPage([])).toBe(0)
  })

  it('converts Android chapter-local progress to a full-document page via pct', () => {
    // Android 的 page 是章内页号,不能直接当全文页码;按 pct 换算:11 页文档 50% → 第 6 页。
    expect(pickLatestSavedPage([
      { page: 3, at: 100, platform: 'web' },
      { page: 0, at: 200, platform: 'android', pct: 50 },
    ], 11)).toBe(6)
    // 同端 Web 进度仍优先使用自己的精确页码。
    expect(pickLatestSavedPage([
      { page: 8, at: 300, platform: 'web' },
      { page: 2, at: 100, platform: 'android', pct: 20 },
    ], 11)).toBe(8)
    // 只有 pct 的记录也能换算;Android 的 0% 落到第一页。
    expect(pickLatestSavedPage([{ pct: 100, at: 10 }], 11)).toBe(11)
    expect(pickLatestSavedPage([{ page: 3, at: 10, platform: 'android', pct: 0 }], 11)).toBe(1)
    // 未提供总页数时不做换算,避免产生错误页码。
    expect(pickLatestSavedPage([{ page: 0, at: 10, platform: 'android', pct: 50 }])).toBe(0)
  })
})

describe('multi doc bookmarks', () => {
  const bm = (id: string, page: number, at = 1, path = '/lib1/a.txt'): DocBookmark => ({
    id, path, name: 'a.txt', page, pct: page * 10, at,
  })

  it('adds multiple bookmarks in one document and toggles the same page off', () => {
    let list: DocBookmark[] = []
    const first = toggleDocBookmarkAt(list, bm('b1', 3, 10))
    expect(first.added).toBe(true)
    list = first.list
    const second = toggleDocBookmarkAt(list, bm('b2', 8, 20))
    expect(second.added).toBe(true)
    list = second.list
    expect(bookmarksForDoc(list, '/lib1/a.txt').map((b) => b.page)).toEqual([8, 3])
    // 同一页再次点击 → 移除该页书签,保留另一条。
    const off = toggleDocBookmarkAt(list, bm('b3', 3, 30))
    expect(off.added).toBe(false)
    list = off.list
    expect(list.map((b) => b.id)).toEqual(['b2'])
  })

  it('removes a bookmark by id without touching other documents or pages', () => {
    const list = [bm('b1', 3, 10), bm('b2', 8, 20), bm('b3', 5, 30, '/lib1/b.txt')]
    expect(removeDocBookmark(list, 'b2').map((b) => b.id)).toEqual(['b1', 'b3'])
    expect(bookmarksForDoc(list, '/lib1/b.txt').map((b) => b.id)).toEqual(['b3'])
  })

  it('caps stored bookmarks at the configured maximum', () => {
    let list: DocBookmark[] = []
    for (let i = 0; i < 5; i++) {
      const res = toggleDocBookmarkAt(list, bm(`b${i}`, i + 1, i), 3)
      list = res.list
    }
    expect(list.map((b) => b.id)).toEqual(['b4', 'b3', 'b2'])
  })
})