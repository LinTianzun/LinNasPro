import { describe, expect, it } from 'vitest'
import { buildTimeline, fmtDuration, mediaTimestamp, monthRange } from './mediaTimeline'

// 用本地时间构造 unix 秒,避免测试受时区影响。
function ts(y: number, mo: number, d: number, h = 12): number {
  return Math.floor(new Date(y, mo - 1, d, h, 0, 0, 0).getTime() / 1000)
}

describe('mediaTimestamp', () => {
  it('优先 EXIF 拍摄时间,缺失回退修改时间', () => {
    expect(mediaTimestamp({ takenTime: 100, modTime: 200 })).toBe(100)
    expect(mediaTimestamp({ takenTime: 0, modTime: 200 })).toBe(200)
    expect(mediaTimestamp({ modTime: 200 })).toBe(200)
    expect(mediaTimestamp({ modTime: 0 })).toBe(0)
  })
})

describe('buildTimeline', () => {
  it('按月份与日期倒序分组,组内保持原顺序', () => {
    const items = [
      { name: 'a', takenTime: ts(2026, 5, 4), modTime: 1 },
      { name: 'b', takenTime: ts(2026, 5, 4, 9), modTime: 1 },
      { name: 'c', takenTime: ts(2026, 4, 30), modTime: 1 },
      { name: 'd', takenTime: 0, modTime: ts(2025, 12, 31) },
    ]
    const months = buildTimeline(items)
    expect(months.map((m) => m.key)).toEqual(['2026-05', '2026-04', '2025-12'])
    expect(months[0].label).toBe('2026年5月')
    expect(months[0].count).toBe(2)
    expect(months[0].days.length).toBe(1)
    expect(months[0].days[0].items.map((i) => i.name)).toEqual(['a', 'b'])
    expect(months[2].days[0].label).toContain('12月31日')
  })

  it('跳过时间为 0 的条目', () => {
    expect(buildTimeline([{ takenTime: 0, modTime: 0 }])).toEqual([])
  })
})

describe('monthRange', () => {
  it('整年范围覆盖 1 月 1 日到 12 月 31 日', () => {
    const { from, to } = monthRange(2026)
    expect(from).toBe(ts(2026, 1, 1, 0))
    expect(to).toBe(ts(2026, 12, 31, 23) + 3599)
    expect(to).toBeGreaterThan(from)
  })

  it('指定月份范围不跨月', () => {
    const { from, to } = monthRange(2026, 5)
    expect(from).toBe(ts(2026, 5, 1, 0))
    expect(to).toBe(ts(2026, 6, 1, 0) - 1)
  })
})

describe('fmtDuration', () => {
  it('按小时 / 分钟格式化', () => {
    expect(fmtDuration(0)).toBe('')
    expect(fmtDuration(45)).toBe('0:45')
    expect(fmtDuration(125)).toBe('2:05')
    expect(fmtDuration(3723)).toBe('1:02:03')
  })
})
