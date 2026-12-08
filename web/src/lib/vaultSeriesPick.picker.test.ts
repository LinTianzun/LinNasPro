import { describe, expect, it } from 'vitest'
import { pickerRows, seriesPathCovers, uniquePaths } from './vaultSeriesPick'

describe('pickerRows(系列里添加文件 / 封面浏览的目录清单)', () => {
  const rows = [
    { name: 'b.txt', isDir: false },
    { name: 'A目录', isDir: true },
    { name: 'a.jpg', isDir: false },
    { name: 'c.mp4', isDir: false },
  ]
  it('可选时只留符合条件的文件,文件夹一律保留', () => {
    const out = pickerRows(rows, (n) => n.endsWith('.jpg'))
    expect(out.map((r) => r.name)).toEqual(['A目录', 'a.jpg'])
  })
  it('文件夹排在最前,其余按名称排序', () => {
    expect(pickerRows(rows).map((r) => r.name)).toEqual(['A目录', 'a.jpg', 'b.txt', 'c.mp4'])
  })
  it('保留原对象(不丢 path / size 等字段)', () => {
    const withPath = [{ name: 'x', isDir: false, path: 'a/x' }]
    expect(pickerRows(withPath)[0].path).toBe('a/x')
  })
})

describe('seriesPathCovers(系列里的文件夹前缀)', () => {
  it('记录文件夹:/家庭/ 覆盖其中的文件', () => {
    expect(seriesPathCovers('/家庭/', '/家庭/a.jpg')).toBe(true)
    expect(seriesPathCovers('/家庭', '/家庭/a.jpg')).toBe(true)
  })
  it('不覆盖同前缀的兄弟目录', () => {
    expect(seriesPathCovers('/家庭/', '/家庭2/a.jpg')).toBe(false)
  })
  it('完全相同算覆盖', () => {
    expect(seriesPathCovers('/a.jpg', '/a.jpg')).toBe(true)
  })
})

describe('uniquePaths', () => {
  it('去重并保持顺序', () => {
    expect(uniquePaths(['/b', '/a', '/b', '/a/'])).toEqual(['/b', '/a', '/a/'])
  })
})
