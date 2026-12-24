import { describe, expect, it } from 'vitest'
import { sortVaultEntries, type VaultSort } from './useVaultSort'

const items = [
  { name: 'b.mp4', isDir: false, modTime: 200, size: 10 },
  { name: 'A.mp4', isDir: false, modTime: 100, size: 30 },
  { name: 'z', isDir: true, modTime: 50, size: 0 },
  { name: 'a', isDir: true, modTime: 300, size: 0 },
]

const names = (s: VaultSort) => sortVaultEntries(items, s).map((x) => x.name)

describe('sortVaultEntries', () => {
  it('目录始终在文件前,名称按中文数字感知升序', () => {
    expect(names({ key: 'name', desc: false })).toEqual(['a', 'z', 'A.mp4', 'b.mp4'])
    expect(names({ key: 'name', desc: true })).toEqual(['z', 'a', 'b.mp4', 'A.mp4'])
  })

  it('按修改时间/大小排序只在同一组内生效', () => {
    expect(names({ key: 'mtime', desc: true })).toEqual(['a', 'z', 'b.mp4', 'A.mp4'])
    expect(names({ key: 'mtime', desc: false })).toEqual(['z', 'a', 'A.mp4', 'b.mp4'])
    expect(names({ key: 'size', desc: true })).toEqual(['a', 'z', 'A.mp4', 'b.mp4'])
  })

  it('不修改原数组', () => {
    const before = items.map((x) => x.name)
    sortVaultEntries(items, { key: 'size', desc: true })
    expect(items.map((x) => x.name)).toEqual(before)
  })
})