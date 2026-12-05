import { describe, expect, it } from 'vitest'
import { filterPaletteCmds, moveActive, type PaletteCmd } from './commandPalette'

function cmd(id: string, label: string, hint = ''): PaletteCmd {
  return { id, group: '动作', label, hint, icon: 'search', run: () => {} }
}

describe('filterPaletteCmds', () => {
  it('空查询返回默认项(保持传入顺序)', () => {
    const all = [cmd('a', '前往总览'), cmd('b', '前往我的文件'), cmd('c', '前往媒体库')]
    const defaults = [cmd('a', '前往总览'), cmd('b', '前往我的文件')]
    expect(filterPaletteCmds(all, '   ', defaults).map((c) => c.id)).toEqual(['a', 'b'])
  })

  it('按 label 匹配,忽略大小写与首尾空白', () => {
    const all = [cmd('a', '前往总览'), cmd('b', '前往媒体库')]
    expect(filterPaletteCmds(all, '  媒体 ', all).map((c) => c.id)).toEqual(['b'])
  })

  it('按 hint 匹配', () => {
    const all = [cmd('a', '总览', '查看运行状态'), cmd('b', '前往媒体库', '视频/图片/音乐')]
    expect(filterPaletteCmds(all, '运行状态', all).map((c) => c.id)).toEqual(['a'])
  })

  it('label 与 hint 都命中时只出现一次', () => {
    const all = [cmd('a', '刷新文件索引', '立即提交索引刷新')]
    const hits = filterPaletteCmds(all, '刷新', all)
    expect(hits).toHaveLength(1)
    expect(hits[0]!.id).toBe('a')
  })

  it('无匹配时返回空列表', () => {
    const all = [cmd('a', '前往总览')]
    expect(filterPaletteCmds(all, 'zzz-not-exist', all)).toEqual([])
  })

  it('默认项不要求出现在 all 中也能展示', () => {
    // 组件的默认视图含权限相关的设置项切片,不必与 all 同一来源。
    const defaults = [cmd('set-1', '通用')]
    expect(filterPaletteCmds([], '', defaults).map((c) => c.id)).toEqual(['set-1'])
  })
})

describe('moveActive', () => {
  it('向下移动,末项回绕到首项', () => {
    expect(moveActive(2, 5, 1)).toBe(3)
    expect(moveActive(4, 5, 1)).toBe(0)
  })
  it('向上移动,首项回绕到末项', () => {
    expect(moveActive(0, 5, -1)).toBe(4)
    expect(moveActive(2, 5, -1)).toBe(1)
  })
  it('单元素列表原地不动', () => {
    expect(moveActive(0, 1, 1)).toBe(0)
    expect(moveActive(0, 1, -1)).toBe(0)
  })
  it('空列表归零', () => {
    expect(moveActive(3, 0, 1)).toBe(0)
    expect(moveActive(3, 0, -1)).toBe(0)
  })
})
