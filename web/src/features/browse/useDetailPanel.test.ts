import { describe, expect, it } from 'vitest'
import { useDetailPanel } from './useDetailPanel'

describe('右侧详情面板状态', () => {
  it('四类详情互斥:赋值其一即清掉其它', () => {
    const p = useDetailPanel<{ id: string }, { id: string }, { id: string }, { id: string }>()
    p.detailEntry.value = { id: 'e1' }
    expect(p.detailTag.value).toBe('entry')
    p.typeRow.value = { id: 'k1' }
    expect(p.detailEntry.value).toBeNull()
    expect(p.detailTag.value).toBe('type')
    p.detailLib.value = { id: 'lib1' }
    expect(p.typeRow.value).toBeNull()
    expect(p.detailTag.value).toBe('lib')
  })

  it('置空收起;clearDetail 只收起指定类', () => {
    const p = useDetailPanel<{ id: string }, { id: string }, { id: string }, { id: string }>()
    p.aggRow.value = { id: 'a1' }
    p.clearDetail('entry') // 不是当前类,不应收起
    expect(p.detailTag.value).toBe('agg')
    p.clearDetail('agg')
    expect(p.detailTag.value).toBeNull()
    p.detailEntry.value = { id: 'e2' }
    p.detailEntry.value = null
    expect(p.detailTag.value).toBeNull()
  })
})
