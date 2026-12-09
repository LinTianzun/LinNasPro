import { describe, expect, it } from 'vitest'
import { aggDeleteAction, aggDetailQuery, aggRowIndexById, aggStepCursor, drillParam, drillQuery, parseDrillParam } from './aggNav'

describe('aggStepCursor', () => {
  it('空列表返回 -1', () => {
    expect(aggStepCursor(0, 1, 0)).toBe(-1)
  })
  it('未落位时按方向取首/末项', () => {
    expect(aggStepCursor(-1, 1, 4)).toBe(0)
    expect(aggStepCursor(-1, -1, 4)).toBe(3)
  })
  it('两端循环', () => {
    expect(aggStepCursor(3, 1, 4)).toBe(0)
    expect(aggStepCursor(0, -1, 4)).toBe(3)
    expect(aggStepCursor(1, 2, 4)).toBe(3)
  })
})

describe('aggRowIndexById', () => {
  const rows = [{ key: 'a' }, { key: 'b' }, { key: 'c' }]
  it('按 key 精确定位', () => {
    expect(aggRowIndexById(rows, 'b')).toBe(1)
  })
  it('空 id 与未命中都返回 -1', () => {
    expect(aggRowIndexById(rows, '')).toBe(-1)
    expect(aggRowIndexById(rows, 'z')).toBe(-1)
  })
})

describe('aggDeleteAction', () => {
  it('回收站删除键是恢复,其余是撤销/取消', () => {
    expect(aggDeleteAction('trash')).toBe('restore')
    expect(aggDeleteAction('favorites')).toBe('unfav')
    expect(aggDeleteAction('collections')).toBe('revoke')
    expect(aggDeleteAction('shares')).toBe('revoke')
  })
})

describe('aggDetailQuery', () => {
  it('有 id 写入并保留 scope', () => {
    expect(aggDetailQuery({ scope: 'trash' }, 'x')).toEqual({ scope: 'trash', id: 'x' })
  })
  it('无 id 删除且不误伤其它参数', () => {
    expect(aggDetailQuery({ scope: 'trash', id: 'x', lib: 'lib1' }, '')).toEqual({ scope: 'trash', lib: 'lib1' })
  })
})

describe('下钻的 URL 编码', () => {
  it('drillParam 编码 kind:id,空目标给空串', () => {
    expect(drillParam({ kind: 'favfolder', id: 'ff1' })).toBe('favfolder:ff1')
    expect(drillParam({ kind: 'collection', id: 'c1' })).toBe('collection:c1')
    expect(drillParam(null)).toBe('')
  })
  it('parseDrillParam 还原目标;非法值当没有下钻', () => {
    expect(parseDrillParam('favfolder:ff1')).toEqual({ kind: 'favfolder', id: 'ff1' })
    expect(parseDrillParam(['collection:c1'])).toEqual({ kind: 'collection', id: 'c1' })
    expect(parseDrillParam('')).toBeNull()
    expect(parseDrillParam(undefined)).toBeNull()
    expect(parseDrillParam('favfolder:')).toBeNull()
    expect(parseDrillParam('trash:ff1')).toBeNull()
    expect(parseDrillParam(':ff1')).toBeNull()
  })
  it('id 里带冒号时按第一个冒号切分,不丢尾巴', () => {
    expect(parseDrillParam('collection:a:b')).toEqual({ kind: 'collection', id: 'a:b' })
  })
  it('drillQuery 只覆盖 drill,保留 scope 与详情 id', () => {
    expect(drillQuery({ scope: 'collections', id: 'c1' }, 'collection:c1')).toEqual({
      scope: 'collections',
      id: 'c1',
      drill: 'collection:c1',
    })
    expect(drillQuery({ scope: 'collections', id: 'c1', drill: 'collection:c1' }, '')).toEqual({
      scope: 'collections',
      id: 'c1',
    })
  })
})
