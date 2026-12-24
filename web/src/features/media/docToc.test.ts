import { describe, expect, it } from 'vitest'
import { buildTocView, tocChapterCount, type TocCatalogItem } from './docToc'
import {
  DOC_APPEARANCE_DEFAULTS,
  DOC_CONTENT_WIDTHS,
  normalizeDocAppearance,
  cycleValue,
  themeLabelOf,
  widthLabelOf,
} from './docAppearance'

function item(title: string, index: number, level = 0): TocCatalogItem {
  return { title, index, level, page: index + 1, endPage: index + 1 }
}

const catalog: TocCatalogItem[] = [
  item('第一卷 家有妖狐', 0, 1),
  item('第一章 家有狐妖', 1),
  item('第二章 绝色佳人', 2),
  item('第二卷 吾师吾道', 3, 1),
  item('第六十章 前往中土', 4),
  item('第六十一章 中土风云', 5),
]

describe('buildTocView', () => {
  it('空关键词保持正序且卷标题位于所属章节之前', () => {
    const view = buildTocView(catalog)
    expect(view.map((v) => v.index)).toEqual([0, 1, 2, 3, 4, 5])
    expect(tocChapterCount(view)).toBe(4)
  })

  it('倒序时卷分组与卷内章节都反转，卷标题仍在组首', () => {
    const view = buildTocView(catalog, '', true)
    expect(view.map((v) => v.title)).toEqual([
      '第二卷 吾师吾道', '第六十一章 中土风云', '第六十章 前往中土',
      '第一卷 家有妖狐', '第二章 绝色佳人', '第一章 家有狐妖',
    ])
  })

  it('按章名过滤保留所属卷标题，不匹配的卷不显示', () => {
    const view = buildTocView(catalog, '狐妖')
    expect(view.map((v) => v.title)).toEqual(['第一卷 家有妖狐', '第一章 家有狐妖'])
    expect(tocChapterCount(view)).toBe(1)
  })

  it('按卷名过滤保留该卷全部章节', () => {
    const view = buildTocView(catalog, '吾师吾道')
    expect(view.map((v) => v.title)).toEqual(['第二卷 吾师吾道', '第六十章 前往中土', '第六十一章 中土风云'])
  })

  it('过滤后再倒序同样成立，且空结果返回空数组', () => {
    const view = buildTocView(catalog, '中土', true)
    expect(view.map((v) => v.title)).toEqual(['第二卷 吾师吾道', '第六十一章 中土风云', '第六十章 前往中土'])
    expect(buildTocView(catalog, '不存在的章节')).toEqual([])
  })

  it('无卷文档也能正序 / 倒序', () => {
    const flat = [item('第一章', 0), item('第二章', 1), item('第三章', 2)]
    expect(buildTocView(flat, '', true).map((v) => v.title)).toEqual(['第三章', '第二章', '第一章'])
  })
})

describe('docAppearance', () => {
  it('非法 / 缺失字段回退默认值并夹紧范围', () => {
    expect(normalizeDocAppearance(null)).toEqual(DOC_APPEARANCE_DEFAULTS)
    const a = normalizeDocAppearance({ fontSize: 99, lineHeight: 1.45, paraGap: 1.15, theme: 'x', fontFamily: 'x', contentWidth: 700 })
    expect(a.fontSize).toBe(24)
    expect(a.lineHeight).toBe(1.6)
    expect(a.paraGap).toBe(1.3)
    expect(a.theme).toBe('paper')
    expect(a.fontFamily).toBe('serif')
    expect(a.contentWidth).toBe(760)
  })

  it('合法偏好原样保留，版心宽度吸附到最近档位', () => {
    const a = normalizeDocAppearance({ fontSize: 18, lineHeight: 2.2, paraGap: 1.3, theme: 'night', fontFamily: 'sans', contentWidth: 900 })
    expect(a).toMatchObject({ fontSize: 18, lineHeight: 2.2, paraGap: 1.3, theme: 'night', fontFamily: 'sans', contentWidth: 920 })
    expect(widthLabelOf(a.contentWidth)).toBe('宽')
    expect(themeLabelOf('night')).toBe('夜间')
  })

  it('cycleValue 按固定档位循环，未知值从头开始', () => {
    expect(cycleValue(DOC_CONTENT_WIDTHS.map((w) => w.value), 760)).toBe(920)
    expect(cycleValue(DOC_CONTENT_WIDTHS.map((w) => w.value), 920)).toBe(640)
    expect(cycleValue(['a', 'b'] as const, 'z' as 'a')).toBe('a')
  })
})