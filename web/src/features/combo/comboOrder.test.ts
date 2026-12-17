import { describe, expect, it } from 'vitest'
import { comboStats, moveItem, rankEntries, sortGrouped } from './comboOrder'

const keyOf = (v: string): string => v.replace(/^\/lib\d+/, '').toLowerCase()

describe('comboOrder.moveItem', () => {
  it('把一项从 from 移到 to', () => {
    expect(moveItem(['a', 'b', 'c'], 0, 2)).toEqual(['b', 'c', 'a'])
    expect(moveItem(['a', 'b', 'c'], 2, 0)).toEqual(['c', 'a', 'b'])
  })
  it('越界或原地不动时原样返回(且不改入参)', () => {
    const src = ['a', 'b']
    expect(moveItem(src, 1, 1)).toEqual(['a', 'b'])
    expect(moveItem(src, -1, 0)).toEqual(['a', 'b'])
    expect(moveItem(src, 0, 9)).toEqual(['a', 'b'])
    expect(src).toEqual(['a', 'b'])
  })
})

describe('comboOrder.rankEntries', () => {
  it('文件夹取其条目下标,根文件取自身下标,子文件跟随所属文件夹', () => {
    const entries = [
      { vpath: '/lib1/第二季', isDir: true },
      { vpath: '/lib1/第三季', isDir: true },
      { vpath: '/lib1/花絮.mp4' },
      { vpath: '/lib1/第一季', isDir: true },
    ]
    const rank = rankEntries(entries, keyOf)
    expect(rank('/lib1/第二季')).toBe(0)
    expect(rank('/lib1/第三季')).toBe(1)
    expect(rank('/lib1/花絮.mp4')).toBe(2)
    expect(rank('/lib1/第二季/E01.mp4')).toBe(0)
    expect(rank('/lib1/第一季/E10.mp4')).toBe(3)
    expect(rank('/lib9/未登记.mp4')).toBe(Number.MAX_SAFE_INTEGER)
  })
  it('文件夹内文件与冗余根文件条目同 key 时,排序跟文件夹走(直存双重登记不跳序)', () => {
    const entries = [
      { vpath: '/lib1/第一季', isDir: true },
      // 直存条目与文件夹里第 01 集是同一个文件(key 相同),只是多登记了一份。
      { vpath: '/lib1/第一季/E01.mp4' },
    ]
    const rank = rankEntries(entries, keyOf)
    // 文件夹子文件必须拿文件夹的下标 0,而不是冗余根条目的下标 1。
    expect(rank('/lib1/第一季/E01.mp4')).toBe(0)
    expect(rank('/lib1/第一季/E02.mp4')).toBe(0)
    // 真正的独立根文件仍取自身下标。
    expect(rank('/lib1/花絮.mp4')).toBe(Number.MAX_SAFE_INTEGER)
  })
})

describe('comboOrder.sortGrouped', () => {
  it('按组排、组内自然序(10 排在 2 之后)', () => {
    const rank = (p: string): number => (p.includes('第一季') ? 0 : 1)
    const cmp = (a: string, b: string): number => a.localeCompare(b, 'zh-Hans-CN', { numeric: true, sensitivity: 'base' })
    const files = [
      { vpath: '/lib1/第二季/E01.mp4', name: 'E01.mp4' },
      { vpath: '/lib1/第一季/E10.mp4', name: 'E10.mp4' },
      { vpath: '/lib1/第一季/E2.mp4', name: 'E2.mp4' },
    ]
    expect(sortGrouped(files, rank, cmp).map((f) => f.name)).toEqual(['E2.mp4', 'E10.mp4', 'E01.mp4'])
  })
})

describe('comboOrder.comboStats', () => {
  it('合集把文件夹里的文件也算进总数', () => {
    const entries = [
      { vpath: '/lib1/第一季', isDir: true },
      { vpath: '/lib1/第二季', isDir: true },
      { vpath: '/lib1/第三季', isDir: true },
      { vpath: '/lib1/花絮.mp4' },
    ]
    expect(comboStats(entries, 7, true)).toEqual({ dirs: 3, files: 7 })
  })
  it('收藏夹只数直接条目(不展平)', () => {
    const entries = [{ vpath: '/lib1/a.mp4' }, { vpath: '/lib1/b.mp4' }]
    expect(comboStats(entries, 99, false)).toEqual({ dirs: 0, files: 2 })
  })
})
