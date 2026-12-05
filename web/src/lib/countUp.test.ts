import { describe, expect, it } from 'vitest'
import { easeOutCubic, interpolateCount } from './countUp'

describe('easeOutCubic', () => {
  it('端点取值正确', () => {
    expect(easeOutCubic(0)).toBe(0)
    expect(easeOutCubic(1)).toBe(1)
  })
  it('单调不减', () => {
    let prev = -1
    for (let t = 0; t <= 1.0001; t += 0.05) {
      const v = easeOutCubic(Math.min(1, t))
      expect(v).toBeGreaterThanOrEqual(prev)
      prev = v
    }
  })
  it('起步快于末段(ease-out 形状)', () => {
    // 前 10% 进度已走完 27.1%,明显快于线性(0.1)
    expect(easeOutCubic(0.1)).toBeCloseTo(0.271, 3)
    expect(easeOutCubic(0.1)).toBeGreaterThan(0.1)
    // 后 10% 进度只剩 0.1%((1-0.9)³)
    expect(1 - easeOutCubic(0.9)).toBeCloseTo(0.001, 3)
    expect(1 - easeOutCubic(0.9)).toBeLessThan(0.01)
  })
})

describe('interpolateCount', () => {
  it('起点与终点直接取整', () => {
    expect(interpolateCount(10, 99, 0)).toBe(10)
    expect(interpolateCount(10, 99, 1)).toBe(99)
  })
  it('中间进度四舍五入', () => {
    // from=0 to=10 t=0.5:ease(0.5)=0.875 → 8.75 → 9
    expect(interpolateCount(0, 10, 0.5)).toBe(9)
  })
  it('from===to 时恒等于该值', () => {
    expect(interpolateCount(42, 42, 0.3)).toBe(42)
  })
  it('递减动画同样成立', () => {
    expect(interpolateCount(100, 0, 0.5)).toBe(Math.round(100 * (1 - easeOutCubic(0.5))))
  })
})
