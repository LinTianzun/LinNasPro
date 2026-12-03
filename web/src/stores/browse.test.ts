// viewEntries 排序缓存的回归保护:2000 项目录被多个 getter/模板重复访问时,
// 不应每次都重新排序;但 entries 被整体替换或排序参数变化时必须失效。
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it } from 'vitest'
import { useBrowseStore } from './browse'
import type { LsEntry } from '@/api/modules/files'

beforeEach(() => setActivePinia(createPinia()))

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
