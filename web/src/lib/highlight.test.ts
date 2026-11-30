import { describe, expect, it } from 'vitest'
import { highlightParts } from './highlight'

describe('highlightParts', () => {
  it('不区分大小写切分命中段', () => {
    expect(highlightParts('Abcabc', 'aB')).toEqual([
      { text: 'Ab', hit: true },
      { text: 'c', hit: false },
      { text: 'ab', hit: true },
      { text: 'c', hit: false },
    ])
  })

  it('无命中 / 空查询时整段返回', () => {
    expect(highlightParts('abc', 'z')).toEqual([{ text: 'abc', hit: false }])
    expect(highlightParts('abc', ' ')).toEqual([{ text: 'abc', hit: false }])
    expect(highlightParts('', 'a')).toEqual([{ text: '', hit: false }])
  })

  it('命中在开头与结尾', () => {
    expect(highlightParts('abc', 'abc')).toEqual([{ text: 'abc', hit: true }])
    expect(highlightParts('xab', 'ab')).toEqual([
      { text: 'x', hit: false },
      { text: 'ab', hit: true },
    ])
  })
})
