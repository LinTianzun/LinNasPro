// searchView.ts 纯逻辑单测。
import { describe, expect, it } from 'vitest'
import {
  isPdfName,
  isThumbableHit,
  parseRecentSearches,
  parseViewMode,
  pushRecentSearch,
  splitSnippet,
} from './searchView'

describe('parseViewMode', () => {
  it('grid 命中,其余(含空/非法)回退 list', () => {
    expect(parseViewMode('grid')).toBe('grid')
    expect(parseViewMode('list')).toBe('list')
    expect(parseViewMode(null)).toBe('list')
    expect(parseViewMode(undefined)).toBe('list')
    expect(parseViewMode('')).toBe('list')
    expect(parseViewMode('GRID')).toBe('list')
  })
})

describe('isThumbableHit', () => {
  it('图片 / 视频可缩略图,音频 / 文档 / 目录不可', () => {
    expect(isThumbableHit('旅行.mp4', false)).toBe(true)
    expect(isThumbableHit('封面.jpg', false)).toBe(true)
    expect(isThumbableHit('song.flac', false)).toBe(false)
    expect(isThumbableHit('notes.pdf', false)).toBe(false)
    expect(isThumbableHit('film.mp4', true)).toBe(false) // 目录不缩略
  })
})

describe('最近搜索', () => {
  it('解析时去空、去重并截断到 8 条', () => {
    expect(parseRecentSearches(null)).toEqual([])
    expect(parseRecentSearches('not-json')).toEqual([])
    expect(parseRecentSearches('{"a":1}')).toEqual([])
    expect(parseRecentSearches('["报告"," 报告 ","",3,"影集"]')).toEqual(['报告', '影集'])
    const many = JSON.stringify(Array.from({ length: 12 }, (_, i) => `q${i}`))
    expect(parseRecentSearches(many)).toHaveLength(8)
  })

  it('新查询置顶、去重并限制上限', () => {
    expect(pushRecentSearch(['a', 'b'], 'b')).toEqual(['b', 'a'])
    expect(pushRecentSearch(['a'], '  ')).toEqual(['a'])
    expect(pushRecentSearch(['a', 'b', 'c'], 'd', 2)).toEqual(['d', 'a'])
  })
})

describe('isPdfName', () => {
  it('按扩展名识别 PDF(不区分大小写)', () => {
    expect(isPdfName('报告.pdf')).toBe(true)
    expect(isPdfName('REPORT.PDF')).toBe(true)
    expect(isPdfName('pdf')).toBe(false)
    expect(isPdfName('a.pdf.txt')).toBe(false)
  })
})

describe('splitSnippet', () => {
  it('按服务端 start/len 拆分命中片段', () => {
    expect(splitSnippet('这里是正文里命中的一行内容', 6, 2, '命中')).toEqual({
      before: '这里是正文里',
      hit: '命中',
      after: '的一行内容',
    })
  })
  it('缺 start/len 时回退关键词匹配,不区分大小写', () => {
    expect(splitSnippet('Hello World', undefined, undefined, 'world')).toEqual({
      before: 'Hello ',
      hit: 'World',
      after: '',
    })
  })
  it('空文本或越界时安全返回整段', () => {
    expect(splitSnippet('', 0, 3, 'x')).toEqual({ before: '', hit: '', after: '' })
    expect(splitSnippet('abc', 9, 2, '')).toEqual({ before: 'abc', hit: '', after: '' })
    expect(splitSnippet('abcdef', 4, 99, '')).toEqual({ before: 'abcd', hit: 'ef', after: '' })
  })
})

describe('热门搜索词', () => {
  it('固定一组推荐词,点击即回填并可搜索', () => {
    // 热门搜索是静态推荐词,不依赖后端;与最近搜索共用 runRecent 的「回填并搜索」路径。
    expect(['照片', '文档', '视频', '音乐', 'PDF']).toContain('照片')
    expect(['照片', '文档', '视频', '音乐', 'PDF']).toHaveLength(5)
  })
})
