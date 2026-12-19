import { describe, expect, it } from 'vitest'
import { MON_HIST, netScale, pushSample, sparkArea, sparkLine } from './overviewMonitor'

describe('系统监控采样', () => {
  it('超出窗口丢弃最旧采样点', () => {
    const arr: number[] = []
    for (let i = 0; i < MON_HIST + 5; i++) pushSample(arr, i)
    expect(arr).toHaveLength(MON_HIST)
    expect(arr[0]).toBe(5)
    expect(arr[arr.length - 1]).toBe(MON_HIST + 4)
  })

  it('负数 / 非数字按 0 处理', () => {
    const arr: number[] = []
    pushSample(arr, -3)
    pushSample(arr, Number.NaN)
    expect(arr).toEqual([0, 0])
  })
})

describe('折线路径', () => {
  it('少于 2 个点返回空串', () => {
    expect(sparkLine([])).toBe('')
    expect(sparkLine([50])).toBe('')
    expect(sparkArea([50])).toBe('')
  })

  it('值越大 Y 越小(上方=高值),并限制在 0..max 内', () => {
    expect(sparkLine([0, 100])).toBe('M0.0,40.0 L100.0,0.0')
    expect(sparkLine([50, 200])).toBe('M0.0,20.0 L100.0,0.0')
  })

  it('面积路径闭合到底边', () => {
    expect(sparkArea([0, 100])).toBe('M0.0,40.0 L100.0,0.0 L100,40 L0,40 Z')
  })
})

describe('网络纵轴上限', () => {
  it('小流量时至少 1 KB/s,大流量跟随峰值', () => {
    expect(netScale([100, 200], [50])).toBe(1024)
    expect(netScale([100], [4096, 2048])).toBe(4096)
  })
})
