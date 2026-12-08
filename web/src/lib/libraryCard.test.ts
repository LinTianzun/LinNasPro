import { describe, expect, it } from 'vitest'
import { LIB_HIGH_PCT, LIB_WARN_PCT, libCapacity, libInitial } from './libraryCard'

describe('libCapacity', () => {
  it('算出已用 / 可用 / 占比', () => {
    const v = libCapacity({ totalMB: 2048, freeMB: 512, files: 120 })
    expect(v.usedMB).toBe(1536)
    expect(v.freeMB).toBe(512)
    expect(v.pct).toBe(75)
    expect(v.filesLabel).toBe('120 个文件')
  })

  it('容量未知时占比为 0 且不报红', () => {
    const v = libCapacity({ totalMB: 0, freeMB: 0 })
    expect(v.pct).toBe(0)
    expect(v.level).toBe('none')
    expect(v.filesLabel).toBe('—')
  })

  it('剩余小于 1MB 时保留真实占比', () => {
    const v = libCapacity({ totalMB: 1000, freeMB: 0.004, files: 1 })
    expect(v.pct).toBe(100)
    expect(v.level).toBe('high')
  })

  it('free 大于 total 这类脏数据不产生负数已用', () => {
    const v = libCapacity({ totalMB: 100, freeMB: 500 })
    expect(v.usedMB).toBe(0)
    expect(v.pct).toBe(0)
  })

  it('告警分档', () => {
    expect(libCapacity({ totalMB: 100, freeMB: 50 }).level).toBe('ok')
    expect(libCapacity({ totalMB: 100, freeMB: 100 - LIB_WARN_PCT }).level).toBe('warn')
    expect(libCapacity({ totalMB: 100, freeMB: 100 - LIB_HIGH_PCT }).level).toBe('high')
  })
})

describe('libInitial', () => {
  it('中文取第一个汉字', () => {
    expect(libInitial('  电影库')).toBe('电')
  })
  it('英文大写', () => {
    expect(libInitial('media')).toBe('M')
  })
  it('空名回落', () => {
    expect(libInitial('   ')).toBe('?')
  })
})
