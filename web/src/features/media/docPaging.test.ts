import { describe, expect, it } from 'vitest'
import {
  HARD_MAX_CHARS_PER_PAGE,
  MAX_CHARS_PER_PAGE,
  MAX_PAGES,
  buildDocPageIndex,
  buildDocPages,
  chaptersOf,
  materializeDocPages,
  paragraphsOf,
} from './docPaging'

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

  it('caps dynamic page size and enforces a real page limit with truncated flag', () => {
    const huge = '文'.repeat(MAX_CHARS_PER_PAGE * 2)
    // 60 章 × 12000 字:用小上限验证每页字数封顶、真实页数上限与截断标记。
    const chapters = Array.from({ length: 60 }, (_, i) => ({ title: `第${i + 1}章`, text: huge }))
    const res = buildDocPages(chapters, 'megabook.txt', { targetPages: 20, maxPages: 12, minChars: 100, maxChars: 600 })
    expect(res.pages.length).toBe(12)
    expect(res.truncated).toBe(true)
    expect(Math.max(...res.pages.map((p) => p.text.length))).toBeLessThanOrEqual(600)
    expect(res.pages.every((p, i) => p.page === i + 1)).toBe(true)
    expect(res.chapterParas.length).toBe(60)
    expect(res.chapterParas[0]).toHaveLength(1)
    expect(res.pages[4].chapterIndex).toBe(0)
    expect(res.pages[4].chapter).toBe('第1章')
  })

  it('百万字级默认分页保持页数有界、每页不超过硬上限', () => {
    // 100 章 × 30000 字 = 300 万字:目标约 1200 页,不会退化成一页几万字或无限多页。
    const chapters = Array.from({ length: 100 }, (_, i) => ({ title: `第${i + 1}章`, text: '文'.repeat(30000) }))
    const res = buildDocPages(chapters, 'huge.txt')
    expect(res.pages.length).toBeLessThanOrEqual(MAX_PAGES)
    expect(res.pages.length).toBeGreaterThan(1000)
    expect(res.truncated).toBeUndefined()
    expect(Math.max(...res.pages.map((p) => p.text.length))).toBeLessThanOrEqual(HARD_MAX_CHARS_PER_PAGE)
    // 300 万字 / 目标 1200 页 -> 每页约 2500 字,不再固定 1200 字导致页数暴涨。
    expect(res.pages[0].text.length).toBe(2500)
    expect(res.pages[0].text.length).toBeLessThanOrEqual(MAX_CHARS_PER_PAGE)
  })

  it('页正文惰性物化:索引用轻量 ref 描述,访问 text / paras 才生成', () => {
    const para = '甲'.repeat(1300)
    const idx = buildDocPageIndex([{ title: '第一章', text: para }], '书.txt')
    expect(idx.refs).toHaveLength(2)
    expect(idx.refs[0]).toEqual({
      chapterIndex: 0,
      chapter: '第一章',
      startPara: 0,
      endPara: 1,
      slice: { para: 0, from: 0, to: 1200 },
    })
    expect(idx.refs[1].slice).toEqual({ para: 0, from: 1200, to: 1300 })
    // 索引自身不含页面正文,Worker 回传时只需克隆 refs + chapterParas。
    expect(JSON.stringify(idx.refs)).not.toContain('甲')
    const res = materializeDocPages(idx)
    expect(res.pages).toHaveLength(2)
    expect(res.pages[0].page).toBe(1)
    expect(Object.getOwnPropertyDescriptor(res.pages[0], 'text')?.get).toBeTypeOf('function')
    expect(Object.getOwnPropertyDescriptor(res.pages[0], 'paras')?.get).toBeTypeOf('function')
    expect(res.pages[0].text).toBe('甲'.repeat(1200))
    expect(res.pages[0].paras).toEqual(['甲'.repeat(1200)])
    expect(res.pages[1].text).toBe('甲'.repeat(100))
    // 同一页重复读取命中缓存,返回同一数组引用。
    expect(res.pages[1].paras).toBe(res.pages[1].paras)
  })

  it('正常段落按章切页时共享 chapterParas 的段落下标', () => {
    const idx = buildDocPageIndex([{ title: '章', text: '甲'.repeat(700) + '\n' + '乙'.repeat(700) }], '书.txt')
    expect(idx.refs).toEqual([
      { chapterIndex: 0, chapter: '章', startPara: 0, endPara: 1 },
      { chapterIndex: 0, chapter: '章', startPara: 1, endPara: 2 },
    ])
    const res = materializeDocPages(idx)
    expect(res.pages[0].text).toBe('甲'.repeat(700))
    expect(res.pages[1].paras).toEqual(['乙'.repeat(700)])
  })
})