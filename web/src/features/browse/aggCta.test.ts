import { describe, expect, it } from 'vitest'
import { aggCtaAction, aggScopeCta, type AggCta } from './aggCta'

describe('aggScopeCta (聚合页空态 CTA)', () => {
  it('四个范围各有明确出口', () => {
    expect(aggScopeCta('favorites')).toEqual({ label: '去浏览文件', key: 'browse' })
    expect(aggScopeCta('collections')).toEqual({ label: '新建合集', key: 'newcoll' })
    expect(aggScopeCta('shares')).toEqual({ label: '去创建分享', key: 'browse' })
    expect(aggScopeCta('trash')).toEqual({ label: '去我的文件', key: 'browse' })
  })

  it('未知/空 scope 返回 null(不渲染出口按钮)', () => {
    expect(aggScopeCta(null)).toBeNull()
    expect(aggScopeCta('')).toBeNull()
    expect(aggScopeCta('nope')).toBeNull()
  })

  it('label 与 key 一一对应,key 可映射到动作', () => {
    const cta: AggCta | null = aggScopeCta('collections')
    expect(aggCtaAction(cta)).toBe('newcoll')
    expect(aggCtaAction(aggScopeCta('trash'))).toBe('browse')
    expect(aggCtaAction(null)).toBeNull()
  })
})
