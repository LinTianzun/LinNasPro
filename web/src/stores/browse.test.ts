// viewEntries 排序缓存的回归保护:2000 项目录被多个 getter/模板重复访问时,
// 不应每次都重新排序;但 entries 被整体替换或排序参数变化时必须失效。
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('@/api/modules/files', () => ({ ls: vi.fn() }))
vi.mock('@/api/modules/storage', () => ({ invalidateOverview: vi.fn() }))

import { useBrowseStore } from './browse'
import * as filesApi from '@/api/modules/files'
import * as storageApi from '@/api/modules/storage'
import type { LsEntry, LsResult } from '@/api/modules/files'

beforeEach(() => {
  setActivePinia(createPinia())
  vi.mocked(filesApi.ls).mockReset()
  vi.mocked(storageApi.invalidateOverview).mockClear()
})

const entry = (name: string, size: number, isDir = false): LsEntry => ({
  name,
  isDir,
  size,
  modTime: 1000,
})

describe('browse viewEntries 缓存', () => {
  it('同一参数重复访问返回同一数组引用', () => {
    const s = useBrowseStore()
    s.entries = [entry('b.txt', 2), entry('a.txt', 1)]
    const first = s.viewEntries
    expect(s.viewEntries).toBe(first)
    expect(first).toHaveLength(2)
    // 模拟模板里多个 getter 重复访问
    expect(s.viewEntries.filter((e) => e.isDir)).toHaveLength(0)
    expect(s.viewEntries).toBe(first)
  })

  it('排序参数变化后重排且不再返回旧引用', () => {
    const s = useBrowseStore()
    s.entries = [entry('b.txt', 2), entry('a.txt', 1)]
    expect(s.viewEntries.map((e) => e.name)).toEqual(['a.txt', 'b.txt'])
    s.sortKey = 'size'
    s.sortDir = 'desc'
    expect(s.viewEntries.map((e) => e.name)).toEqual(['b.txt', 'a.txt'])
  })

  it('entries 整体替换后缓存失效', () => {
    const s = useBrowseStore()
    s.entries = [entry('b.txt', 2)]
    expect(s.viewEntries).toHaveLength(1)
    s.entries = [entry('a.txt', 1), entry('c.txt', 3), entry('d.txt', 4)]
    expect(s.viewEntries.map((e) => e.name)).toEqual(['a.txt', 'c.txt', 'd.txt'])
  })

  it('目录优先于文件,与类型筛选一致', () => {
    const s = useBrowseStore()
    s.entries = [entry('z.txt', 1), entry('folder', 0, true)]
    expect(s.viewEntries.map((e) => e.name)).toEqual(['folder', 'z.txt'])
    s.typeFilter = 'folder'
    expect(s.viewEntries.map((e) => e.name)).toEqual(['folder'])
  })

  it('不同 store 实例不共享缓存', () => {
    const a = useBrowseStore()
    setActivePinia(createPinia())
    const b = useBrowseStore()
    a.entries = [entry('a.txt', 1)]
    b.entries = [entry('z.txt', 9)]
    expect(a.viewEntries[0].name).toBe('a.txt')
    expect(b.viewEntries[0].name).toBe('z.txt')
  })
})

describe('loadMore 翻页去重与防重入', () => {
  const page = (names: string[]): LsResult => ({
    lib: { id: 'lib1', name: 'l', path: '/x', enabled: true } as never,
    path: '/lib1',
    exists: true,
    entries: names.map((n) => entry(n, 1)),
    total: 5000,
  })

  it('并发调用只发起一次 /api/ls,结果只追加一次', async () => {
    const s = useBrowseStore()
    s.path = '/lib1'
    s.entries = [entry('a.txt', 1)]
    s.total = 5000
    const dLs = deferred()
    vi.mocked(filesApi.ls).mockReturnValue(dLs.p)
    const p1 = s.loadMore()
    const p2 = s.loadMore() // 在飞期间第二次调用必须复用同一请求
    expect(filesApi.ls).toHaveBeenCalledTimes(1)
    dLs.resolve(page(['b.txt', 'c.txt']))
    await Promise.all([p1, p2])
    expect(s.entries.map((e) => e.name)).toEqual(['a.txt', 'b.txt', 'c.txt'])
    expect(filesApi.ls).toHaveBeenCalledTimes(1)
  })

  it('服务端重名条目不重复追加', async () => {
    const s = useBrowseStore()
    s.path = '/lib1'
    s.entries = [entry('a.txt', 1), entry('dup.txt', 1)]
    s.total = 5000
    vi.mocked(filesApi.ls).mockResolvedValue(page(['dup.txt', 'b.txt']) as never)
    await s.loadMore()
    expect(s.entries.map((e) => e.name)).toEqual(['a.txt', 'dup.txt', 'b.txt'])
  })

  it('refresh 在飞时先等它落地,再按新 entries 翻页', async () => {
    const s = useBrowseStore()
    s.path = '/lib1'
    s.entries = [entry('old.txt', 1)]
    s.total = 5000
    const dRefresh = deferred()
    const dMore = deferred()
    // refresh(无 offset)先被调用,loadMore(offset)后到 —— 按序返回两个未决响应。
    vi.mocked(filesApi.ls).mockReturnValueOnce(dRefresh.p).mockReturnValueOnce(dMore.p)
    const refreshing = s.refresh()
    const paging = s.loadMore() // refresh 未落地时不应发起翻页请求
    expect(filesApi.ls).toHaveBeenCalledTimes(1)
    dRefresh.resolve({ entries: [entry('a.txt', 1)], total: 5000 } as LsResult)
    await refreshing
    // refresh 落地后 loadMore 才发起翻页(第 2 次调用),entries 已被首页替换
    expect(s.entries.map((e) => e.name)).toEqual(['a.txt'])
    dMore.resolve(page(['b.txt']))
    await paging
    expect(filesApi.ls).toHaveBeenCalledTimes(2)
    expect(s.entries.map((e) => e.name)).toEqual(['a.txt', 'b.txt'])
  })
})

describe('静默同步不推翻已加载状态', () => {
  const page = (names: string[], total = 5000): LsResult => ({
    lib: { id: 'lib1', name: 'l', path: '/x', enabled: true } as never,
    path: '/lib1',
    exists: true,
    entries: names.map((n) => entry(n, 1)),
    total,
  })

  it('按已加载条数取首页,不把翻过的页砍掉', async () => {
    const s = useBrowseStore()
    s.path = '/lib1'
    s.total = 5000
    s.entries = Array.from({ length: 2001 }, (_, i) => entry(`n${String(i).padStart(4, '0')}`, 1))
    vi.mocked(filesApi.ls).mockResolvedValue(page(s.entries.slice(0, 2000).map((e) => e.name)))
    await s.refresh({ silent: true })
    expect(filesApi.ls).toHaveBeenCalledWith('/lib1', { limit: 2001 })
    expect(s.entries).toHaveLength(2001)
    expect(s.entries[2000].name).toBe('n2000')
  })

  it('服务端仍限制单页条数时保留尾部,且不清掉后几页的选中', async () => {
    const s = useBrowseStore()
    s.path = '/lib1'
    s.total = 5000
    s.entries = [entry('a', 1), entry('b', 1), entry('c', 1)]
    s.selected.add('/lib1/a')
    s.selected.add('/lib1/c')
    vi.mocked(filesApi.ls).mockResolvedValue(page(['a', 'b']))
    await s.refresh({ silent: true })
    expect(s.entries.map((e) => e.name)).toEqual(['a', 'b', 'c'])
    expect(Array.from(s.selected)).toEqual(['/lib1/a', '/lib1/c'])
  })

  it('静默失败只记轻提示,不清空列表也不翻成整页错误态', async () => {
    const s = useBrowseStore()
    s.path = '/lib1'
    s.exists = true
    s.entries = [entry('a', 1)]
    vi.mocked(filesApi.ls).mockRejectedValue(new Error('boom'))
    await s.refresh({ silent: true })
    expect(s.exists).toBe(true)
    expect(s.entries.map((e) => e.name)).toEqual(['a'])
    expect(s.errorMsg).toBe('')
    expect(s.syncError).toBe('boom')
  })

  it('下一次静默成功清掉上一轮的同步告警', async () => {
    const s = useBrowseStore()
    s.path = '/lib1'
    s.syncError = 'boom'
    vi.mocked(filesApi.ls).mockResolvedValue(page(['a']))
    await s.refresh({ silent: true })
    expect(s.syncError).toBe('')
  })

  it('非静默刷新仍按整页重置,失败仍进入整页错误态', async () => {
    const s = useBrowseStore()
    s.path = '/lib1'
    s.entries = [entry('a', 1), entry('b', 1)]
    vi.mocked(filesApi.ls).mockRejectedValue(new Error('offline'))
    await s.refresh()
    expect(s.exists).toBe(false)
    expect(s.entries).toEqual([])
    expect(s.errorMsg).toBe('offline')
  })

  it('只有非静默刷新才让总览缓存失效', async () => {
    const s = useBrowseStore()
    s.path = '/lib1'
    vi.mocked(filesApi.ls).mockResolvedValue(page(['a']))
    await s.refresh({ silent: true })
    expect(storageApi.invalidateOverview).not.toHaveBeenCalled()
    await s.refresh()
    expect(storageApi.invalidateOverview).toHaveBeenCalledTimes(1)
  })
})

/** 未决 Promise:测试里手动 resolve,模拟慢接口。 */
function deferred<T = LsResult>() {
  let resolve!: (r: T) => void
  const p = new Promise<T>((res) => { resolve = res })
  return { p, resolve }
}
