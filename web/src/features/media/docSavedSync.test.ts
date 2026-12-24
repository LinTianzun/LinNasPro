import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { DocSavedState } from '@/api/modules/media'
import { lsRemove, lsSet } from '@/lib/safeStorage'
import { DOC_SHELF_LEGACY_KEY, type DocBookList, type DocBookmark } from './docBookLists'
import {
  BOOKMARK_KEY,
  BOOKMARK_LEGACY_KEY,
  BOOKMARK_V2_KEY,
  listToWire,
  loadActiveBookLists,
  loadActiveBookmarks,
  mergeRemoteSaved,
  normalizeRemoteSaved,
  saveActiveBookLists,
  saveActiveBookmarks,
  type SavedTombstones,
} from './docSavedSync'

const emptyTombs = (): SavedTombstones => ({ bookmarks: {}, lists: {} })

function localBookmark(id: string, path: string, page: number, pct: number, at: number): DocBookmark {
  return { id, path, name: path.split('/').pop() || path, page, pct, at, platform: 'web' }
}

function localList(id: string, name: string, updatedAt: number, paths: string[]): DocBookList {
  return {
    id,
    name,
    createdAt: updatedAt,
    updatedAt,
    items: paths.map((path) => ({
      path,
      name: path.split('/').pop() || path,
      size: 10,
      modTime: 1,
      page: 1,
      pct: 20,
      at: updatedAt,
    })),
  }
}

describe('docSavedSync merge', () => {
  it('pulls remote bookmarks and booklists into an empty device', () => {
    const remote: DocSavedState = {
      bookmarks: [
        {
          id: 'bm-remote',
          vpath: '/lib1/小说/帝尊.txt',
          name: '帝尊.txt',
          page: 0,
          pct: 42,
          chapter: 3,
          para: 5,
          chapterTitle: '第三章 初入山门',
          snippet: '山风拂面',
          platform: 'android',
          at: 200,
        },
      ],
      booklists: [
        {
          id: 'bl-remote',
          name: '年度书单',
          createdAt: 100,
          updatedAt: 300,
          items: [{ path: '/lib1/小说/帝尊.txt', name: '帝尊.txt', page: 0, pct: 42, at: 200 }],
        },
      ],
    }
    const res = mergeRemoteSaved({ bookmarks: [], lists: [] }, emptyTombs(), remote)
    expect(res.bookmarks).toHaveLength(1)
    expect(res.bookmarks[0]).toMatchObject({
      id: 'bm-remote',
      path: '/lib1/小说/帝尊.txt',
      page: 0,
      pct: 42,
      chapterTitle: '第三章 初入山门',
      snippet: '山风拂面',
      platform: 'android',
    })
    expect(res.lists).toHaveLength(1)
    expect(res.lists[0]).toMatchObject({ id: 'bl-remote', name: '年度书单', updatedAt: 300 })
    expect(res.lists[0].items[0]).toMatchObject({ path: '/lib1/小说/帝尊.txt', page: 0, pct: 42 })
    expect(res.pushBookmarks).toEqual([])
    expect(res.pushLists).toEqual([])
  })

  it('pushes local newer bookmark and detects local deletion via tombstone', () => {
    const local = {
      bookmarks: [localBookmark('b1', '/lib1/a.txt', 5, 30, 500)],
      lists: [],
    }
    const remote: DocSavedState = {
      bookmarks: [
        { id: 'b1', vpath: '/lib1/a.txt', page: 1, pct: 5, at: 100 },
        { id: 'b-dead', vpath: '/lib1/dead.txt', page: 2, pct: 20, at: 50 },
      ],
      booklists: [],
    }
    const tombs = emptyTombs()
    tombs.bookmarks['b-dead'] = { id: 'b-dead', vpath: '/lib1/dead.txt', name: 'dead.txt', at: 400, deleted: true }
    const res = mergeRemoteSaved(local, tombs, remote)
    // b1 本地更新 → 保留并回推
    expect(res.bookmarks.map((b) => b.id)).toEqual(['b1'])
    expect(res.bookmarks[0]).toMatchObject({ page: 5, pct: 30, at: 500 })
    expect(res.pushBookmarks.find((b) => b.id === 'b1')).toMatchObject({ vpath: '/lib1/a.txt', page: 5, at: 500 })
    // b-dead 本地墓碑更新 → 从活动列表消失,墓碑回推
    expect(res.bookmarks.some((b) => b.id === 'b-dead')).toBe(false)
    expect(res.pushBookmarks.find((b) => b.id === 'b-dead')).toMatchObject({ deleted: true, at: 400 })
  })

  it('remote newer tombstone removes local bookmark and older local write cannot resurrect it', () => {
    const local = { bookmarks: [localBookmark('b1', '/lib1/a.txt', 3, 20, 100)], lists: [] }
    const remote: DocSavedState = {
      bookmarks: [{ id: 'b1', vpath: '/lib1/a.txt', at: 500, deleted: true }],
      booklists: [],
    }
    const res = mergeRemoteSaved(local, emptyTombs(), remote)
    expect(res.bookmarks).toEqual([])
    expect(res.tombstones.bookmarks['b1']).toMatchObject({ id: 'b1', at: 500, deleted: true })
    expect(res.pushBookmarks).toEqual([])
    // 下一轮同一条远程墓碑仍会压住更旧的本机数据
    const res2 = mergeRemoteSaved(local, res.tombstones, remote)
    expect(res2.bookmarks).toEqual([])
  })

  it('merges booklists as whole snapshots by updatedAt and supports list deletion tombstones', () => {
    const local = { bookmarks: [], lists: [localList('l1', '旧名', 100, ['/lib1/a.txt'])] }
    const remote: DocSavedState = {
      bookmarks: [],
      booklists: [
        {
          id: 'l1',
          name: '新名',
          createdAt: 100,
          updatedAt: 300,
          items: [
            { path: '/lib1/b.txt', name: 'b.txt', page: 2, pct: 30, at: 300 },
            { path: '/lib1/c.txt', name: 'c.txt', page: 1, pct: 5, at: 310 },
          ],
        },
      ],
    }
    const res = mergeRemoteSaved(local, emptyTombs(), remote)
    expect(res.lists[0]).toMatchObject({ name: '新名', updatedAt: 300 })
    expect(res.lists[0].items.map((x) => x.path)).toEqual(['/lib1/b.txt', '/lib1/c.txt'])
    expect(res.pushLists).toEqual([])

    // 本机更新整单 → 回推的新快照保持列表顺序与条目
    const localNewer = {
      bookmarks: [],
      lists: [localList('l1', '本机改名', 500, ['/lib1/z.txt'])],
    }
    const resLocal = mergeRemoteSaved(localNewer, emptyTombs(), remote)
    expect(resLocal.lists[0].name).toBe('本机改名')
    expect(resLocal.pushLists).toHaveLength(1)
    expect(resLocal.pushLists[0].items?.map((x) => x.path)).toEqual(['/lib1/z.txt'])

    // 远端更新删除墓碑 → 本地书单删除
    const deletedRemote: DocSavedState = {
      bookmarks: [],
      booklists: [{ id: 'l1', updatedAt: 900, deleted: true }],
    }
    const resDeleted = mergeRemoteSaved(localNewer, emptyTombs(), deletedRemote)
    expect(resDeleted.lists).toEqual([])
    expect(resDeleted.tombstones.lists['l1']).toMatchObject({ updatedAt: 900, deleted: true })
  })

  it('derives updatedAt for legacy booklists and normalizes malformed remote data', () => {
    const legacy = localList('l1', '旧数据', 0, ['/lib1/a.txt'])
    legacy.updatedAt = undefined
    legacy.items[0].at = 777
    expect(listToWire(legacy).updatedAt).toBe(777)

    const remote = normalizeRemoteSaved({
      bookmarks: [
        { id: 'ok', vpath: '/lib1/a.txt', pct: 999, page: -3, at: 10 },
        { id: 'bad-path', vpath: '../etc/passwd', at: 10 },
        { id: '', vpath: '/lib1/x.txt', at: 10 },
      ],
      booklists: [
        { id: 'l1', name: '书单', updatedAt: 20, items: [{ path: '/lib1/a.txt' }, { path: '../bad' }] },
        { id: 'l2', name: '   ', updatedAt: 20 },
      ],
    })
    expect(remote.bookmarks).toHaveLength(1)
    expect(remote.bookmarks[0]).toMatchObject({ id: 'ok', page: 0, pct: 100, at: 10 })
    expect(remote.booklists).toHaveLength(1)
    expect(remote.booklists[0].items?.map((x) => x.path)).toEqual(['/lib1/a.txt'])
  })
})

describe('docSavedSync local storage precedence', () => {
  const mem = new Map<string, string>()
  const storage = (): Storage =>
    ({
      getItem: (k: string) => (mem.has(k) ? mem.get(k)! : null),
      setItem: (k: string, v: string) => void mem.set(k, String(v)),
      removeItem: (k: string) => void mem.delete(k),
      clear: () => mem.clear(),
      key: (i: number) => Array.from(mem.keys())[i] ?? null,
      get length() {
        return mem.size
      },
    }) as Storage

  beforeEach(() => {
    mem.clear()
    vi.stubGlobal('localStorage', storage())
  })
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('v3/v2 空数组是权威结果,不回退旧键复活已删除的书签与书单', () => {
    // 旧键里有数据
    lsSet(BOOKMARK_V2_KEY, JSON.stringify([{ path: '/lib1/old.txt', page: 2, pct: 10, at: 1 }]))
    lsSet(BOOKMARK_LEGACY_KEY, JSON.stringify(['/lib1/old2.txt']))
    lsSet(DOC_SHELF_LEGACY_KEY, JSON.stringify([{ id: 'legacy', name: '旧书单: /lib1/a.txt:5' }]))

    // 新键被写成空(用户删光)
    saveActiveBookmarks([])
    saveActiveBookLists([])
    expect(loadActiveBookmarks()).toEqual([])
    expect(loadActiveBookLists()).toEqual([])

    // 没有 v3 但 v2 明确是空数组时,同样不能回退 v1
    lsRemove(BOOKMARK_KEY)
    lsSet(BOOKMARK_V2_KEY, '[]')
    expect(loadActiveBookmarks()).toEqual([])
  })
})