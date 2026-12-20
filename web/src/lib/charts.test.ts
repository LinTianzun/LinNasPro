// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { areaChart, multiAreaChart, sparkline } from './charts'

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

describe('multiAreaChart', () => {
  it('空数据返回占位', () => {
    expect(multiAreaChart([])).toContain('暂无数据')
    expect(multiAreaChart([{ name: 'a', color: '#fff', points: [] }])).toContain('暂无数据')
  })
  it('多序列各自渲染折线、面积与图例色,并带悬停数值', () => {
    const svg = multiAreaChart([
      { name: '电影库', color: '#6EA8FE', points: [{ t: 1, v: 100 }, { t: 2, v: 300 }] },
      { name: '备份库', color: '#79E2B6', points: [{ t: 1, v: 50 }, { t: 2, v: 120 }] },
    ])
    expect(svg).toContain('#6EA8FE')
    expect(svg).toContain('#79E2B6')
    expect(svg).toContain('chart-hover')
    expect(svg).toContain('<title>')
    expect(svg).not.toContain('NaN')
  })
  it('文件数单位使用纯数字刻度,不加 GB/MB', () => {
    const svg = multiAreaChart(
      [{ name: 'a', color: '#fff', points: [{ t: 1, v: 1200 }, { t: 2, v: 1500 }] }],
      { unit: 'files' },
    )
    expect(svg).toContain('1,500')
    expect(svg).not.toContain('KB')
  })
  it('单点序列也能居中渲染', () => {
    const svg = multiAreaChart([{ name: 'a', color: '#fff', points: [{ t: 1, v: 10 }] }])
    expect(svg).toContain('<circle')
    expect(svg).not.toContain('NaN')
  })
  it('颜色与自定义标签做 XML 转义,不把原始标签注入 SVG', () => {
    const svg = multiAreaChart(
      [{ name: 'x', color: '#fff" onload="alert(1)', points: [{ t: 1, v: 10 }, { t: 2, v: 20 }] }],
      { label: () => '<img src=x onerror=alert(1)>' },
    )
    expect(svg).not.toContain('onload="')
    expect(svg).not.toContain('<img')
    expect(svg).toContain('&lt;img')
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
