import { describe, expect, it } from 'vitest'
import { auditTargetFromBody } from './client'

describe('auditTargetFromBody', () => {
  it('单个路径字段优先:删除 / 收藏 / 上传完成', () => {
    expect(auditTargetFromBody({ vpath: '/lib1/a.mp4' })).toBe('/lib1/a.mp4')
    expect(auditTargetFromBody({ id: 'c1', name: '春节合集' })).toBe('c1')
    expect(auditTargetFromBody({ dest: '/lib2', name: 'a.mp4' })).toBe('/lib2')
  })

  it('批量接口取首项并标注数量', () => {
    expect(auditTargetFromBody({ vpaths: ['/lib1/a.mp4'] })).toBe('/lib1/a.mp4')
    expect(auditTargetFromBody({ vpaths: ['/lib1/a.mp4', '/lib1/b.mp4'] })).toBe('/lib1/a.mp4 等 2 项')
  })

  it('改名展示「从 → 到」', () => {
    expect(auditTargetFromBody({ from: '/lib1/a.txt', to: '/lib1/b.txt' })).toBe('/lib1/a.txt → /lib1/b.txt')
  })

  it('无可用字段返回空串', () => {
    expect(auditTargetFromBody(null)).toBe('')
    expect(auditTargetFromBody('文本')).toBe('')
    expect(auditTargetFromBody({})).toBe('')
    expect(auditTargetFromBody({ paths: [] })).toBe('')
  })
})
