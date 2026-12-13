import { describe, expect, it } from 'vitest'
import { shouldOpenOnClick } from './vaultClick'

describe('shouldOpenOnClick(保险箱单击意图)', () => {
  it('鼠标单击只选中并展示详情,不打开', () => {
    expect(shouldOpenOnClick('mouse', false)).toBe(false)
  })

  it('触摸屏单击直接打开(无双击手势)', () => {
    expect(shouldOpenOnClick('touch', false)).toBe(true)
  })

  it('触屏设备外接鼠标时仍走「选中」', () => {
    expect(shouldOpenOnClick('mouse', true)).toBe(false)
  })

  it('拿不到 pointerType 时退回 pointer: coarse 媒体查询', () => {
    expect(shouldOpenOnClick(undefined, true)).toBe(true)
    expect(shouldOpenOnClick(undefined, false)).toBe(false)
  })
})
