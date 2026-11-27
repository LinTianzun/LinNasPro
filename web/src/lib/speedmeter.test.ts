import { describe, expect, it } from 'vitest'
import { fmtSpeed, SpeedMeter } from './speedmeter'

describe('SpeedMeter', () => {
  it('样本不足时速率为 0', () => {
    const m = new SpeedMeter()
    m.push(100)
    expect(m.speed()).toBe(0)
  })
  it('按窗口首尾差计算速率', () => {
    const m = new SpeedMeter()
    const t0 = Date.now()
    m.push(0)
    // 模拟 1 秒后 1MB(直接构造样本)
    m['samples'] = [
      { t: t0, bytes: 0 },
      { t: t0 + 1000, bytes: 1024 * 1024 },
    ]
    expect(m.speed()).toBeCloseTo(1024 * 1024, 0)
  })
  it('窗口外旧样本被丢弃', () => {
    const m = new SpeedMeter()
    const t0 = Date.now()
    m['samples'] = [
      { t: t0 - 10000, bytes: 0 },
      { t: t0 - 1000, bytes: 5 * 1024 * 1024 },
    ]
    m.push(5 * 1024 * 1024 + 1000)
    // 首(0 字节@10s 前)已被窗口淘汰,速率基于最近 1 秒样本 ≈ 1KB/s
    expect(m.speed()).toBeLessThan(100000)
    expect(m.speed()).toBeGreaterThan(0)
  })
})

describe('fmtSpeed', () => {
  it('KB/s 与 MB/s', () => {
    expect(fmtSpeed(500 * 1024)).toBe('500 KB/s')
    expect(fmtSpeed(2.5 * 1024 * 1024)).toBe('2.5 MB/s')
    expect(fmtSpeed(0)).toBe('0 KB/s')
  })
})
