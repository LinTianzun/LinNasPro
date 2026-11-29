import { describe, expect, it } from 'vitest'
import { compareNatural, sortByName } from './naturalSort'

const names = (list: { name: string }[]) => list.map((x) => x.name)

describe('compareNatural', () => {
  it('数字按数值排序:1 < 2 < 10', () => {
    const input = [{ name: '10 终章.mkv' }, { name: '2 第二集.mkv' }, { name: '1 第一集.mkv' }]
    expect(names(sortByName(input))).toEqual(['1 第一集.mkv', '2 第二集.mkv', '10 终章.mkv'])
  })

  it('两位编号顺序正确且不跳集', () => {
    const input = ['05', '06', '04', '02', '03', '01', '11', '10', '07', '08', '09', '12'].map((n) => ({ name: `${n} 我.mkv` }))
    expect(names(sortByName(input))).toEqual([
      '01 我.mkv', '02 我.mkv', '03 我.mkv', '04 我.mkv', '05 我.mkv', '06 我.mkv',
      '07 我.mkv', '08 我.mkv', '09 我.mkv', '10 我.mkv', '11 我.mkv', '12 我.mkv',
    ])
  })

  it('中文按拼音,英文忽略大小写', () => {
    expect(compareNatural('阿凡达.mkv', '变形金刚.mkv')).toBeLessThan(0)
    expect(compareNatural('Movie.mkv', 'movie.mkv')).toBe(0)
  })

  it('sortByName 不修改原数组', () => {
    const input = [{ name: '2' }, { name: '1' }]
    sortByName(input)
    expect(names(input)).toEqual(['2', '1'])
  })
})
