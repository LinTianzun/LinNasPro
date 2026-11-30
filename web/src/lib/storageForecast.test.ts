import { describe, expect, it } from 'vitest'
import { forecastCapacity, forecastHeadline, formatForecastDate, SAFE_HORIZON_DAYS } from './storageForecast'

const GB = 1024 ** 3
const DAY = 86400

describe('forecastCapacity', () => {
  it('数据点不足两个时返回数据不足', () => {
    const f = forecastCapacity([{ t: 0, bytes: 0 }], 100 * GB, 50 * GB)
    expect(f.status).toBe('insufficient')
    expect(f.dailyBytes).toBe(0)
    expect(f.pointCount).toBe(1)
  })

  it('总容量未知时返回数据不足', () => {
    const f = forecastCapacity(
      [
        { t: 0, bytes: 0 },
        { t: 10 * DAY, bytes: 10 * GB },
      ],
      0,
      0,
    )
    expect(f.status).toBe('insufficient')
  })

  it('增长趋缓时返回 flat', () => {
    const f = forecastCapacity(
      [
        { t: 0, bytes: 10 * GB },
        { t: 10 * DAY, bytes: 10 * GB },
      ],
      100 * GB,
      50 * GB,
    )
    expect(f.status).toBe('flat')
    expect(f.dailyBytes).toBe(0)
  })

  it('按首尾点计算日均增长与写满日期', () => {
    const now = 1_700_000_000
    const f = forecastCapacity(
      [
        { t: 0, bytes: 0 },
        { t: 10 * DAY, bytes: 10 * GB },
      ],
      100 * GB,
      50 * GB,
      { now, windowDays: 30 },
    )
    expect(f.status).toBe('risk')
    expect(f.dailyBytes).toBeCloseTo(GB, 5)
    expect(f.daysToFull).toBeCloseTo(50, 5)
    expect(f.fullAt).toBe(now + 50 * DAY)
    expect(f.remainingBytes).toBe(50 * GB)
    expect(f.windowDays).toBe(30)
  })

  it('超过 5 年时判定短期无风险', () => {
    const f = forecastCapacity(
      [
        { t: 0, bytes: 0 },
        { t: 10 * DAY, bytes: 1 },
      ],
      100 * GB,
      50 * GB,
    )
    expect(f.status).toBe('safe')
    expect(f.daysToFull).not.toBeNull()
    expect(f.daysToFull as number).toBeGreaterThan(SAFE_HORIZON_DAYS)
  })

  it('剩余空间为 0 时立即写满', () => {
    const f = forecastCapacity(
      [
        { t: 0, bytes: 0 },
        { t: 10 * DAY, bytes: 10 * GB },
      ],
      100 * GB,
      100 * GB,
      { now: 1_800_000_000 },
    )
    expect(f.status).toBe('risk')
    expect(f.daysToFull).toBe(0)
  })
})

describe('forecastHeadline / formatForecastDate', () => {
  it('按状态输出文案', () => {
    expect(forecastHeadline(forecastCapacity([], 1, 0))).toBe('数据不足')
    expect(
      forecastHeadline(
        forecastCapacity(
          [
            { t: 0, bytes: 5 },
            { t: DAY, bytes: 5 },
          ],
          1,
          0,
        ),
      ),
    ).toBe('增长趋缓')
    expect(
      forecastHeadline(
        forecastCapacity(
          [
            { t: 0, bytes: 0 },
            { t: DAY, bytes: 1 },
          ],
          1_000_000 * GB,
          0,
        ),
      ),
    ).toBe('短期无写满风险')
  })

  it('格式化日期补齐两位', () => {
    const d = new Date(2026, 0, 5, 12, 0, 0)
    expect(formatForecastDate(d.getTime() / 1000)).toBe('2026-01-05')
  })

  it('预计写满文案包含日期与「写满」', () => {
    const f = forecastCapacity(
      [
        { t: 0, bytes: 0 },
        { t: 10 * DAY, bytes: 10 * GB },
      ],
      100 * GB,
      50 * GB,
      { now: 1_700_000_000 },
    )
    const text = forecastHeadline(f)
    expect(text.startsWith('预计 ')).toBe(true)
    expect(text.endsWith(' 写满')).toBe(true)
  })
})
