// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { areaChart, sparkline } from './charts'

describe('areaChart', () => {
  it('空数据返回占位', () => {
    const svg = areaChart([])
    expect(svg).toContain('暂无数据')
  })
  it('包含面积与折线路径', () => {
    const svg = areaChart([
      { t: 1, bytes: 100 },
      { t: 2, bytes: 200 },
      { t: 3, bytes: 150 },
    ])
    expect(svg).toContain('chart-area')
    expect(svg).toContain('chart-line')
    expect(svg).toContain('M')
  })
  it('数值标注使用人类可读单位', () => {
    const svg = areaChart([
      { t: 1, bytes: 2 * 1024 ** 3 },
      { t: 2, bytes: 3 * 1024 ** 3 },
    ])
    expect(svg).toContain('GB')
  })
})

describe('sparkline', () => {
  it('空数据返回占位', () => {
    expect(sparkline([])).toContain('暂无趋势数据')
  })
  it('生成折线与末端点', () => {
    const svg = sparkline([{ t: 1, bytes: 10 }, { t: 2, bytes: 20 }, { t: 3, bytes: 15 }])
    expect(svg).toContain('<path')
    expect(svg).toContain('<circle')
    expect(svg).toContain('M')
  })
  it('单点也能渲染且不产生 NaN', () => {
    const svg = sparkline([{ t: 1, bytes: 5 }])
    expect(svg).not.toContain('NaN')
  })
})
