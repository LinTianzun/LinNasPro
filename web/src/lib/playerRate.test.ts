import { describe, expect, it } from 'vitest'
import { clampRate, isPresetRate, MAX_RATE, MIN_RATE, SPEEDS, stepRate } from './playerRate'

describe('playerRate / R21 倍速统一到预设', () => {
  it('菜单预设与边界符合方案', () => {
    expect([...SPEEDS]).toEqual([0.75, 1, 1.25, 1.5, 2, 3])
    expect(MIN_RATE).toBe(0.75)
    expect(MAX_RATE).toBe(3)
  })

  it('逐步减速/加速每一步都落在菜单预设内', () => {
    for (const rate of SPEEDS) {
      const slower = stepRate(rate, -1)
      const faster = stepRate(rate, 1)
      expect(isPresetRate(slower)).toBe(true)
      expect(isPresetRate(faster)).toBe(true)
    }
  })

  it('下界不再减,上界不再增', () => {
    expect(stepRate(MIN_RATE, -1)).toBe(MIN_RATE)
    expect(stepRate(MAX_RATE, 1)).toBe(MAX_RATE)
  })

  it('从 1× 连续按 ] 依次经过全部预设并在 3× 停住', () => {
    const seen: number[] = []
    let rate = 1
    for (let i = 0; i < 10; i++) {
      rate = stepRate(rate, 1)
      seen.push(rate)
    }
    expect(seen).toEqual([1.25, 1.5, 2, 3, 3, 3, 3, 3, 3, 3])
  })

  it('从 1× 连续按 [ 依次经过全部预设并在 0.75× 停住', () => {
    const seen: number[] = []
    let rate = 1
    for (let i = 0; i < 10; i++) {
      rate = stepRate(rate, -1)
      seen.push(rate)
    }
    expect(seen).toEqual([0.75, 0.75, 0.75, 0.75, 0.75, 0.75, 0.75, 0.75, 0.75, 0.75])
  })

  it('回归:不再产出旧裸算术的 0.5 / 1.75 / 2.25 / 2.75', () => {
    const all = new Set<number>()
    for (const rate of SPEEDS) {
      all.add(stepRate(rate, -1))
      all.add(stepRate(rate, 1))
    }
    for (const bad of [0.5, 1.75, 2.25, 2.75]) expect(all.has(bad)).toBe(false)
  })

  it('菜单外的值夹取后向目标方向落到最近预设', () => {
    expect(stepRate(1.75, 1)).toBe(2)
    expect(stepRate(1.75, -1)).toBe(1.5)
    expect(stepRate(0.5, -1)).toBe(MIN_RATE)
    expect(stepRate(3.5, 1)).toBe(MAX_RATE)
  })

  it('非法数值回退为 1×,不污染播放器', () => {
    expect(clampRate(Number.NaN)).toBe(1)
    expect(clampRate(Number.POSITIVE_INFINITY)).toBe(1)
    expect(stepRate(Number.NaN, 1)).toBe(1.25)
  })
})
