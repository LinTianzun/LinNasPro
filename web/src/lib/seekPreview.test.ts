import { describe, expect, it } from 'vitest'
import { seekClamp01, seekPreviewRatio, seekPreviewTime } from './seekPreview'

const rect = { left: 100, width: 400 }

describe(' seekPreview 纯函数', () => {
  it('clamp01 夹取边界并处理非有限值', () => {
    expect(seekClamp01(-2)).toBe(0)
    expect(seekClamp01(0)).toBe(0)
    expect(seekClamp01(0.5)).toBe(0.5)
    expect(seekClamp01(2)).toBe(1)
    expect(seekClamp01(Number.NaN)).toBe(0)
    expect(seekClamp01(Number.POSITIVE_INFINITY)).toBe(0)
  })

  it('位置比例:最左 0 / 最右 1 / 中点 0.5', () => {
    expect(seekPreviewRatio(rect.left, rect)).toBe(0)
    expect(seekPreviewRatio(rect.left + rect.width / 2, rect)).toBe(0.5)
    expect(seekPreviewRatio(rect.left + rect.width, rect)).toBe(1)
  })

  it('越界位置夹取到 0 或 1', () => {
    expect(seekPreviewRatio(0, rect)).toBe(0)
    expect(seekPreviewRatio(9999, rect)).toBe(1)
  })

  it('非法轨道宽度 / 坐标返回 0,不产生 Infinity', () => {
    expect(seekPreviewRatio(150, { left: 100, width: 0 })).toBe(0)
    expect(seekPreviewRatio(150, { left: 100, width: -10 })).toBe(0)
    expect(seekPreviewRatio(Number.NaN, rect)).toBe(0)
  })

  it('时间映射:起点 0、终点 duration、中点一半', () => {
    expect(seekPreviewTime(rect.left, rect, 120)).toBe(0)
    expect(seekPreviewTime(rect.left + rect.width, rect, 120)).toBe(120)
    expect(seekPreviewTime(rect.left + rect.width / 2, rect, 120)).toBe(60)
  })

  it('时间映射越界夹取、duration 非法返回 0', () => {
    expect(seekPreviewTime(50, rect, 120)).toBe(0)
    expect(seekPreviewTime(9999, rect, 120)).toBe(120)
    expect(seekPreviewTime(rect.left + rect.width / 2, rect, 0)).toBe(0)
    expect(seekPreviewTime(rect.left + rect.width / 2, rect, Number.NaN)).toBe(0)
    expect(seekPreviewTime(rect.left + rect.width / 2, rect, -5)).toBe(0)
  })
})
