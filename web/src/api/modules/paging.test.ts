import { describe, expect, it } from 'vitest'
import { pageQuery, pageSuffix } from './paging'

describe('聚合分页查询参数', () => {
  it('不传分页参数时不加查询串,保持老接口形状', () => {
    expect(pageQuery()).toBe('')
    expect(pageSuffix('/api/favorites')).toBe('/api/favorites')
  })

  it('limit 与 offset 都写入查询串', () => {
    expect(pageQuery({ limit: 50, offset: 100 })).toBe('limit=50&offset=100')
    expect(pageSuffix('/api/trash', { limit: 50, offset: 100 })).toBe('/api/trash?limit=50&offset=100')
  })

  it('非正数被忽略,非法偏移不会发到服务端', () => {
    expect(pageQuery({ limit: 0, offset: -5 })).toBe('')
    expect(pageSuffix('/api/shares', { limit: 20, offset: 0 })).toBe('/api/shares?limit=20')
  })

  it('服务端筛选参数按固定顺序下发,kind=all 不发', () => {
    expect(pageQuery({ q: '报告', kind: 'doc', lib: 'lib1', from: 100, to: 200 })).toBe(
      'q=%E6%8A%A5%E5%91%8A&kind=doc&lib=lib1&from=100&to=200',
    )
    expect(pageQuery({ kind: 'all' })).toBe('')
  })
})
