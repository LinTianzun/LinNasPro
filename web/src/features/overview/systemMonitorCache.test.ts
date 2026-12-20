import { beforeEach, describe, expect, it } from 'vitest'
import {
  MONITOR_SAMPLE_INTERVAL_MS,
  monitorHistory,
  recordMonitorSample,
  resetMonitorCache,
} from './systemMonitorCache'

const sample = { cpuPct: 12, memPct: 34, upBps: 100, downBps: 200 }

describe('系统监控跨页面缓存', () => {
  beforeEach(() => resetMonitorCache())

  it('首次采样写入真实值，非法值按 0 处理', () => {
    recordMonitorSample({ cpuPct: -5, memPct: Number.NaN, upBps: 100, downBps: 200 }, { now: 1000000 })
    const h = monitorHistory()
    expect(h).toEqual({ cpu: [0], mem: [0], up: [100], down: [200] })
  })

  it('间隔内重复进入只恢复历史，不追加重复点', () => {
    recordMonitorSample(sample, { now: 1000000 })
    const h = recordMonitorSample({ ...sample, cpuPct: 99 }, { now: 1000000 + MONITOR_SAMPLE_INTERVAL_MS - 1 })
    expect(h.cpu).toEqual([12])
    expect(monitorHistory().cpu).toEqual([12])
  })

  it('超过间隔或强制刷新会追加新点', () => {
    recordMonitorSample(sample, { now: 1000000 })
    recordMonitorSample({ ...sample, cpuPct: 20 }, { now: 1000000 + MONITOR_SAMPLE_INTERVAL_MS })
    recordMonitorSample({ ...sample, cpuPct: 30 }, { force: true, now: 1000000 + MONITOR_SAMPLE_INTERVAL_MS })
    expect(monitorHistory().cpu).toEqual([12, 20, 30])
  })

  it('返回副本，组件修改不会污染共享缓存', () => {
    recordMonitorSample(sample, { now: 1000000 })
    const h = monitorHistory()
    h.cpu.push(999)
    expect(monitorHistory().cpu).toEqual([12])
  })
})
