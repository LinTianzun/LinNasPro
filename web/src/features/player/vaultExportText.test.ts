import { describe, expect, it } from 'vitest'
import { exportProgressSuffix, formatByteRate, formatBytes, formatEta } from './vaultExportText'

describe('保险箱导出进度文案', () => {
  it('formatBytes 按 B/KB/MB/GB 缩放', () => {
    expect(formatBytes(0)).toBe('0 B')
    expect(formatBytes(512)).toBe('512 B')
    expect(formatBytes(1536)).toBe('1.5 KB')
    expect(formatBytes(12 * 1024 * 1024)).toBe('12.0 MB')
    expect(formatBytes(3 * 1024 * 1024 * 1024)).toBe('3.00 GB')
  })

  it('formatByteRate / formatEta 处理边界值', () => {
    expect(formatByteRate(0)).toBe('')
    expect(formatByteRate(Number.NaN)).toBe('')
    expect(formatByteRate(2 * 1024 * 1024)).toBe('2.0 MB/s')
    expect(formatEta(0)).toBe('')
    expect(formatEta(45)).toBe('45 秒')
    expect(formatEta(80)).toBe('1 分 20 秒')
    expect(formatEta(3600)).toBe('1 小时')
    expect(formatEta(3900)).toBe('1 小时 5 分')
  })

  it('后缀按状态组合排队位次 / 速率 / ETA', () => {
    expect(exportProgressSuffix(undefined)).toBe('')
    expect(exportProgressSuffix({ state: 'pending', queuePosition: 2 })).toBe(' · 排队第 2 位')
    expect(
      exportProgressSuffix({ state: 'running', speedBps: 10 * 1024 * 1024, etaSeconds: 80 }),
    ).toBe(' · 10.0 MB/s · 剩余约 1 分 20 秒')
    expect(exportProgressSuffix({ state: 'running' })).toBe('')
  })
})