import { describe, expect, it } from 'vitest'
import { ref } from 'vue'
import { useAggSelection } from './useAggSelection'

describe('useAggSelection', () => {
  it('逐项勾选 / 全选 / 清空与回收站既有语义一致', () => {
    const keys = ['a', 'b', 'c']
    const sel = useAggSelection(() => keys)
    expect(sel.allSelected.value).toBe(false)
    sel.toggle('a')
    expect(sel.selected.value.has('a')).toBe(true)
    expect(sel.someSelected.value).toBe(true)
    sel.toggleAll()
    expect(sel.allSelected.value).toBe(true)
    expect(Array.from(sel.selected.value)).toEqual(keys)
    sel.toggleAll()
    expect(sel.selected.value.size).toBe(0)
  })

  it('getKeys 动态跟随 rows，prune 会丢弃已不存在的 key', () => {
    const keys = ref(['a', 'b'])
    const sel = useAggSelection(() => keys.value)
    sel.selectAll()
    expect(sel.count.value).toBe(2)
    keys.value = ['b', 'c']
    sel.prune()
    expect(Array.from(sel.selected.value)).toEqual(['b'])
    expect(sel.allSelected.value).toBe(false)
  })

  it('空列表不会误判为全选', () => {
    const sel = useAggSelection(() => [])
    expect(sel.allSelected.value).toBe(false)
    sel.toggleAll()
    expect(sel.selected.value.size).toBe(0)
  })
})
