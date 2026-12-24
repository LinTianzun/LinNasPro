import { describe, expect, it } from 'vitest'
import { MAX_CHARS_PER_PAGE, MAX_PAGES, buildDocPages, chaptersOf, paragraphsOf } from './docPaging'

describe('docPaging', () => {
  it('paragraphsOf trims and drops blank lines', () => {
    expect(paragraphsOf('  a  \n\n b\r\n  \n c ')).toEqual(['a', 'b', 'c'])
  })

  it('chaptersOf falls back to single chapter titled by file name without extension', () => {
    const chs = chaptersOf({ name: '帝尊.txt', text: '正文' })
    expect(chs).toEqual([{ title: '帝尊', text: '正文' }])
    expect(chaptersOf(null)).toEqual([])
  })

  it('returns no pages for empty or blank content but keeps chapter paragraphs', () => {
    const res = buildDocPages([{ title: '序', text: '   \n ' }, { title: '空' }], '空书.txt')
    expect(res.pages).toEqual([])
    expect(res.chapterParas).toEqual([[], []])
  })

  it('splits paragraphs into pages, strips extension from book title and keeps page numbers', () => {
    const p1 = '甲'.repeat(700)
    const p2 = '乙'.repeat(700)
    // 总长 1400 -> 每页 1400 字;两段合计 1402 字(含连接空行)需要分两页。
    const res = buildDocPages([{ title: '第一章 起', text: `${p1}\n\n${p2}` }], '我的书.txt')
    expect(res.pages.length).toBe(2)
    expect(res.pages[0]).toMatchObject({ chapter: '第一章 起', chapterIndex: 0, title: '我的书', page: 1, text: p1 })
    expect(res.pages[1]).toMatchObject({ chapter: '第一章 起', chapterIndex: 0, title: '我的书', page: 2, text: p2 })
    expect(res.pages[1].paras).toEqual([p2])
    expect(res.chapterParas).toEqual([[p1, p2]])
  })

  it('hard-splits an overlong paragraph and preserves chapter index; blank title gets numbered fallback', () => {
    const long = '字'.repeat(1300)
    const res = buildDocPages([
      { title: '', text: long },
      { title: '第二章 承', text: '短章正文' },
    ], 'test.book.txt')
    // 总长 1304 -> 每页 1200 字;第一章被切成 1200 + 100,第二章独占一页。
    expect(res.pages.map((p) => p.page)).toEqual([1, 2, 3])
    expect(res.pages.map((p) => p.chapterIndex)).toEqual([0, 0, 1])
    expect(res.pages.map((p) => p.chapter)).toEqual(['第 1 章', '第 1 章', '第二章 承'])
    expect(res.pages[0].text.length + res.pages[1].text.length).toBe(1300)
    expect(res.pages[2].paras).toEqual(['短章正文'])
    // 只去掉最后一个扩展名。
    expect(res.pages[0].title).toBe('test.book')
  })

  it('caps dynamic page size and page count for very large books', () => {
    const huge = '文'.repeat(MAX_CHARS_PER_PAGE * 2)
    // 700 个 12000 字的章节 -> 总长超过 MAX_PAGES * MAX_CHARS_PER_PAGE,每页固定 6000 字。
    const chapters = Array.from({ length: MAX_PAGES + 40 }, (_, i) => ({ title: `第${i + 1}章`, text: huge }))
    const res = buildDocPages(chapters, 'megabook.txt')
    expect(res.pages.length).toBeGreaterThan(MAX_PAGES)
    expect(Math.max(...res.pages.map((p) => p.text.length))).toBeLessThanOrEqual(MAX_CHARS_PER_PAGE)
    expect(res.pages[0].text.length).toBe(MAX_CHARS_PER_PAGE)
    expect(res.pages.every((p, i) => p.page === i + 1)).toBe(true)
    // 章节段落按章预计算,每章 1 段。
    expect(res.chapterParas.length).toBe(MAX_PAGES + 40)
    expect(res.chapterParas[0]).toHaveLength(1)
  })
})