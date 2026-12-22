import { describe, expect, it } from 'vitest'
import { DEFAULT_TRASH_RETENTION_DAYS, remainHeader, remainText, remainTier, trashPolicyText, trashSummary } from './trashPolicy'

const DAY = 86400
const NOW = 1_800_000_000_000 // 固定毫秒时间,避免用例随真实时间漂移
const nowSec = NOW / 1000

describe('回收站剩余时间文案', () => {
  it('刚删除的条目显示完整保留天数', () => {
    expect(remainText(nowSec, 30, NOW)).toBe('30 天')
  })

  it('按传入的保留天数算,不是写死 30', () => {
    // 已删除 23 天:30 天保留还剩 7 天;7 天保留则早已过期。
    const trashedAt = nowSec - 23 * DAY
    expect(remainText(trashedAt, 30, NOW)).toBe('7 天')
    expect(remainText(trashedAt, 7, NOW)).toBe('即将清理')
  })

  it('保留天数为 0 时不倒计时', () => {
    // 0 = 不自动清理,此时不存在「剩余」,必须给「长期保留」而不是天数。
    expect(remainText(nowSec - 400 * DAY, 0, NOW)).toBe('长期保留')
  })

  it('超过保留期显示即将清理', () => {
    expect(remainText(nowSec - 31 * DAY, 30, NOW)).toBe('即将清理')
  })

  it('缺删除时间时返回占位符', () => {
    expect(remainText(undefined, 30, NOW)).toBe('—')
    expect(remainText(0, 30, NOW)).toBe('—')
  })

  it('缺省保留天数与服务端默认一致', () => {
    expect(DEFAULT_TRASH_RETENTION_DAYS).toBe(30)
    expect(remainText(nowSec, DEFAULT_TRASH_RETENTION_DAYS, NOW)).toBe('30 天')
  })
})

describe('回收站紧迫度', () => {
  it('>7 天中性,≤3 提醒,≤1 紧急,过期删除线', () => {
    expect(remainTier(nowSec - 10 * DAY, 30, NOW)).toBe('calm')
    expect(remainTier(nowSec - 28 * DAY, 30, NOW)).toBe('soon')
    expect(remainTier(nowSec - 29 * DAY, 30, NOW)).toBe('urgent')
    expect(remainTier(nowSec - 31 * DAY, 30, NOW)).toBe('expired')
  })

  it('不自动清理时不制造紧迫感', () => {
    expect(remainTier(nowSec - 400 * DAY, 0, NOW)).toBe('calm')
  })
})

describe('回收站策略文案', () => {
  it('有天数时说明天数', () => {
    expect(trashPolicyText(7)).toContain('7 天')
  })

  it('0 时说明不会自动清理', () => {
    expect(trashPolicyText(0)).toContain('不自动清理')
  })

  it('列表头随策略切换', () => {
    expect(remainHeader(30)).toBe('剩余')
    expect(remainHeader(0)).toBe('保留')
  })
})

describe('回收站概览 trashSummary', () => {
  const rows = [
    { size: 1024, time: nowSec - 1 * DAY },
    { size: 2048, time: nowSec - 5 * DAY },
    { size: 4096, time: nowSec - 28 * DAY },
    { size: 0, time: nowSec - 29 * DAY },
    { size: 8192, time: nowSec - 31 * DAY },
  ]

  it('统计项数、占用与紧迫度分布', () => {
    const s = trashSummary(rows, 30, NOW)
    expect(s.count).toBe(5)
    expect(s.size).toBe(15360)
    expect(s.calm).toBe(2)
    expect(s.soon).toBe(1)
    expect(s.urgent).toBe(1)
    expect(s.expired).toBe(1)
    expect(s.expiring).toBe(3)
  })

  it('保留期关闭(0)时全部算 calm,不制造到期提醒', () => {
    const s = trashSummary(rows, 0, NOW)
    expect(s.calm).toBe(5)
    expect(s.expiring).toBe(0)
    expect(s.expired).toBe(0)
    expect(s.size).toBe(15360)
  })

  it('空列表全为 0', () => {
    expect(trashSummary([], 30, NOW)).toEqual({ count: 0, size: 0, expired: 0, urgent: 0, soon: 0, calm: 0, expiring: 0 })
  })
})
