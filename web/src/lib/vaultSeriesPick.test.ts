import { describe, expect, it } from 'vitest'
import {
  coverCandidates,
  filterSeriesEntries,
  isCoverMedia,
  moveItem,
  planSeriesCover,
  seriesAbsPath,
  seriesRelPath,
} from './vaultSeriesPick'

describe('vaultSeriesPick', () => {
  it('seriesRelPath / seriesAbsPath 与服务端的行斜杠口径互转', () => {
    expect(seriesRelPath('/家庭/春节.jpg')).toBe('家庭/春节.jpg')
    expect(seriesRelPath('//a')).toBe('a')
    expect(seriesAbsPath('家庭/春节.jpg')).toBe('/家庭/春节.jpg')
    expect(seriesAbsPath('/a')).toBe('/a')
    expect(seriesAbsPath('')).toBe('')
  })

  it('isCoverMedia 只认图片/视频扩展名', () => {
    expect(isCoverMedia('a.JPG')).toBe(true)
    expect(isCoverMedia('a.mp4')).toBe(true)
    expect(isCoverMedia('a.txt')).toBe(false)
    expect(isCoverMedia('封面')).toBe(false)
  })

  it('coverCandidates 按系列顺序挑媒体,未知路径按文件名后缀判断', () => {
    const known = new Map([
      ['a.mp4', 'a.mp4'],
      ['b.txt', 'b.txt'],
    ])
    const got = coverCandidates(['b.txt', 'a.mp4', '深处/未知.jpg', 'x.bin'], known)
    expect(got.map((c) => c.path)).toEqual(['a.mp4', '深处/未知.jpg'])
    expect(coverCandidates(['a.mp4', 'b.mp4', 'c.mp4'], new Map(), 2)).toHaveLength(2)
  })

  it('planSeriesCover 优先级:外链 > @保险箱 > 纯色 > 自动 > 首字', () => {
    const thumbOf = (rel: string) => `t/${rel}`
    expect(planSeriesCover({ name: '甲', cover: 'https://x/a.jpg', thumbOf }).kind).toBe('url')
    const vault = planSeriesCover({ name: '甲', cover: '@/家庭/c.jpg', color: 'mint', thumbOf })
    expect(vault).toMatchObject({ kind: 'vault', src: 't/家庭/c.jpg' })
    expect(planSeriesCover({ name: '甲', color: 'amber', thumbOf })).toMatchObject({ kind: 'color', color: 'amber' })
    expect(planSeriesCover({ name: '甲', autoThumb: 'auto.jpg', thumbOf })).toMatchObject({ kind: 'auto', src: 'auto.jpg' })
    expect(planSeriesCover({ name: '春节', thumbOf })).toEqual({ kind: 'initial', src: '', color: '', initial: '春' })
    // "@" 后面为空视为没有封面
    expect(planSeriesCover({ name: 'a', cover: '@', autoThumb: 'z.jpg', thumbOf }).kind).toBe('auto')
  })

  it('moveItem 拖拽重排,越界原样返回', () => {
    expect(moveItem(['a', 'b', 'c', 'd'], 0, 2)).toEqual(['b', 'c', 'a', 'd'])
    expect(moveItem(['a', 'b', 'c'], 2, 0)).toEqual(['c', 'a', 'b'])
    expect(moveItem(['a', 'b'], 5, 0)).toEqual(['a', 'b'])
    expect(moveItem(['a', 'b'], 0, 0)).toEqual(['a', 'b'])
    const src = ['a', 'b']
    moveItem(src, 0, 1)
    expect(src).toEqual(['a', 'b'])
  })

  it('filterSeriesEntries 匹配文件名与所在目录,大小写不敏感', () => {
    const list = [
      { name: 'IMG_001.jpg', path: '春节/IMG_001.jpg' },
      { name: '旅行.mp4', path: '2024/旅行.mp4' },
    ]
    expect(filterSeriesEntries(list, '')).toHaveLength(2)
    expect(filterSeriesEntries(list, 'img')).toEqual([list[0]])
    expect(filterSeriesEntries(list, '2024')).toEqual([list[1]])
    expect(filterSeriesEntries(list, '春节')).toEqual([list[0]])
    expect(filterSeriesEntries(list, 'zzz')).toEqual([])
  })
})
