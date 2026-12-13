import { describe, expect, it } from 'vitest'
import {
  coveredBySelection,
  extractButtonLabel,
  selectionToEntries,
  toggleAllSelection,
} from './zipSelect'

describe('zipSelect', () => {
  it('selectionToEntries 去重、排序并忽略空串', () => {
    expect(selectionToEntries(new Set(['b.txt', 'a.txt', 'a.txt', '']))).toEqual(['a.txt', 'b.txt'])
    expect(selectionToEntries([])).toEqual([])
  })

  it('全选把当前目录条目并入,反选移除', () => {
    const all = toggleAllSelection(new Set(['other/z.txt']), ['a.txt', 'sub/b.txt'], false)
    expect([...all].sort()).toEqual(['a.txt', 'other/z.txt', 'sub/b.txt'])
    const none = toggleAllSelection(all, ['a.txt', 'sub/b.txt'], true)
    expect([...none]).toEqual(['other/z.txt'])
  })

  it('反选同时移除覆盖当前目录的上级选择', () => {
    const next = toggleAllSelection(new Set(['sub']), ['sub/b.txt'], true, 'sub')
    expect([...next]).toEqual([])
  })

  it('全选不重复添加已被目录覆盖的条目', () => {
    const next = toggleAllSelection(new Set(['sub']), ['sub/b.txt'], false)
    expect([...next]).toEqual(['sub'])
  })

  it('coveredBySelection 识别目录前缀,不误伤相似目录名', () => {
    expect(coveredBySelection('sub/b.txt', ['sub/'])).toBe(true)
    expect(coveredBySelection('subway/b.txt', ['sub/'])).toBe(false)
    expect(coveredBySelection('a.txt', [])).toBe(false)
  })

  it('extractButtonLabel 按勾选数量切换文案', () => {
    expect(extractButtonLabel(0)).toBe('全部解压')
    expect(extractButtonLabel(1)).toBe('解压选中 (1)')
    expect(extractButtonLabel(3)).toBe('解压选中 (3)')
  })
})
