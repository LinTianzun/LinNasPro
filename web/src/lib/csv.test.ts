import { describe, expect, it } from 'vitest'
import { toCsv } from './csv'

describe('toCsv', () => {
  it('拼接表头与行', () => {
    const csv = toCsv(['名称', '大小'], [['a.mp4', 1024], ['b.mp4', 2048]])
    expect(csv).toBe('名称,大小\r\na.mp4,1024\r\nb.mp4,2048')
  })
  it('逗号、引号、换行会被正确转义', () => {
    const csv = toCsv(['path'], [['/lib1/a,"b"\nc.mp4']])
    expect(csv).toBe('path\r\n"/lib1/a,""b""\nc.mp4"')
  })
  it('空值输出空字符串', () => {
    const csv = toCsv(['a', 'b'], [[null, undefined]])
    expect(csv).toBe('a,b\r\n,')
  })
})
