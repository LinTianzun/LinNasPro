import { describe, expect, it } from 'vitest'
import {
  HIT_DESKTOP,
  HIT_MOBILE,
  HIT_MOBILE_BREAKPOINT,
  hitSize,
} from './storageUiHelpers'

/**
 * 命中区尺寸计算(审核 docs/WEB_UI_AUDIT_2026-12-18.md §三.6):
 * 桌面 ≥36px、移动 ≥44px,纯函数便于测试。
 */
describe('hitSize', () => {
  it('桌面返回 36', () => {
    expect(hitSize(false)).toBe(36)
    expect(hitSize(false)).toBe(HIT_DESKTOP)
  })

  it('移动端返回 44', () => {
    expect(hitSize(true)).toBe(44)
    expect(hitSize(true)).toBe(HIT_MOBILE)
  })

  it('移动端 ≥ 桌面,且均满足审核下限', () => {
    expect(HIT_MOBILE).toBeGreaterThanOrEqual(HIT_DESKTOP)
    expect(HIT_DESKTOP).toBeGreaterThanOrEqual(36)
    expect(HIT_MOBILE).toBeGreaterThanOrEqual(44)
  })

  it('断点为 900px,与 tokens.css --icon-hit-sm 的移动媒体查询一致', () => {
    expect(HIT_MOBILE_BREAKPOINT).toBe(900)
  })
})
