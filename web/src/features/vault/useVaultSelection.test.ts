import { describe, expect, it } from 'vitest'
import type { VaultEntry } from '@/api/modules/vault'
import { useVaultSelection } from './useVaultSelection'

const rows: VaultEntry[] = ['a.mp4', 'b.txt', 'c.jpg', 'd.zip'].map((name, i) => ({
  name,
  path: name,
  size: i + 1,
  modTime: 1735689600,
  isDir: false,
}))

function ev(mod: 'ctrl' | 'shift' | 'none' = 'none'): MouseEvent | undefined {
  if (mod === 'none') return undefined
  return { ctrlKey: mod === 'ctrl', metaKey: false, shiftKey: mod === 'shift' } as MouseEvent
}

describe('useVaultSelection', () => {
  it('普通单击只选一行', () => {
    const s = useVaultSelection(() => rows)
    s.pick(rows[1])
    expect(s.selected.value).toEqual(['b.txt'])
    expect(s.entries().map((e) => e.name)).toEqual(['b.txt'])
  })

  it('Ctrl 点选可追加/取消', () => {
    const s = useVaultSelection(() => rows)
    s.pick(rows[0])
    s.pick(rows[2], ev('ctrl'))
    expect(s.selected.value).toEqual(['a.mp4', 'c.jpg'])
    s.pick(rows[0], ev('ctrl'))
    expect(s.selected.value).toEqual(['c.jpg'])
  })

  it('Shift 点选按锚点选连续区间', () => {
    const s = useVaultSelection(() => rows)
    s.pick(rows[0])
    s.pick(rows[2], ev('shift'))
    expect(s.selected.value).toEqual(['a.mp4', 'b.txt', 'c.jpg'])
    s.pick(rows[1], ev('shift'))
    expect(s.selected.value).toEqual(['a.mp4', 'b.txt'])
  })

  it('全选按当前列表顺序,清空后不残留', () => {
    const s = useVaultSelection(() => rows)
    s.selectAll()
    expect(s.entries().map((e) => e.name)).toEqual(['a.mp4', 'b.txt', 'c.jpg', 'd.zip'])
    s.clear()
    expect(s.selected.value).toEqual([])
  })
})
