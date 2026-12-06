import { describe, expect, it } from 'vitest'
import {
  MAX_SCALE,
  MIN_SCALE,
  clampScale,
  fitTransform,
  panBy,
  pinchTransform,
  rotateBy,
  swipeDirection,
  touchDistance,
  touchMidpoint,
  zoomAt,
  type Transform,
} from './imageGestures'

const t = (scale = 1, tx = 0, ty = 0, rotation = 0): Transform => ({ scale, tx, ty, rotation })

describe('clampScale / fitTransform', () => {
  it('缩放夹取在 0.2~6,非法值回退 1', () => {
    expect(clampScale(0.01)).toBe(MIN_SCALE)
    expect(clampScale(99)).toBe(MAX_SCALE)
    expect(clampScale(Number.NaN)).toBe(1)
    expect(fitTransform()).toEqual(t())
  })
})

describe('zoomAt', () => {
  it('锚点下的图像点在缩放后保持不动', () => {
    const start = t(1, 30, -20)
    const point = { x: 100, y: 40 }
    const next = zoomAt(start, 2, point)
    expect(next.scale).toBe(2)
    // p === translate + scale * local ⇒ local 不变时 newTranslate 满足同一等式
    const localX = (point.x - start.tx) / start.scale
    const localY = (point.y - start.ty) / start.scale
    expect(next.tx + next.scale * localX).toBeCloseTo(point.x)
    expect(next.ty + next.scale * localY).toBeCloseTo(point.y)
  })

  it('旋转后锚点补偿仍成立', () => {
    const start = t(1.5, 10, 5, 90)
    const point = { x: -80, y: 25 }
    const next = zoomAt(start, 1 / 1.15, point)
    expect(next.rotation).toBe(90)
    expect(next.tx).toBeCloseTo(point.x - (point.x - start.tx) * (next.scale / start.scale))
    expect(next.ty).toBeCloseTo(point.y - (point.y - start.ty) * (next.scale / start.scale))
  })

  it('触顶时不再放大,但平移量保持', () => {
    expect(zoomAt(t(6, 12, 8), 2, { x: 0, y: 0 })).toEqual(t(6, 12, 8))
  })
})

describe('panBy / rotateBy', () => {
  it('平移叠加,旋转 90 度累加并规范化', () => {
    expect(panBy(t(2, 1, 2), 5, -3)).toEqual(t(2, 6, -1))
    expect(rotateBy(t()).rotation).toBe(90)
    expect(rotateBy(t(1, 0, 0, 270)).rotation).toBe(0)
    expect(rotateBy(t(1, 0, 0, 10), -90).rotation).toBe(280)
  })
})

describe('pinchTransform', () => {
  it('双指放大以中点缩放,并补偿中点位移', () => {
    const start = t(1, 0, 0)
    const a = { x: -40, y: 0 }
    const b = { x: 40, y: 0 }
    const mid = touchMidpoint(a, b)
    const next = pinchTransform(start, touchDistance(a, b), 160, mid, { x: 10, y: 5 })
    expect(next.scale).toBe(2)
    expect(next.tx).toBe(10)
    expect(next.ty).toBe(5)
  })

  it('双指缩小夹取在最小缩放,不会变成 0', () => {
    const a = { x: -40, y: 0 }
    const b = { x: 40, y: 0 }
    const mid = touchMidpoint(a, b)
    const next = pinchTransform(t(0.3), 80, 1, mid, mid)
    expect(next.scale).toBe(MIN_SCALE)
  })
})

describe('swipeDirection', () => {
  it('横向超阈值且占优才切图', () => {
    expect(swipeDirection(-80, 10)).toBe('next')
    expect(swipeDirection(80, 10)).toBe('prev')
    expect(swipeDirection(-30, 5)).toBeNull()
    expect(swipeDirection(-80, 70)).toBeNull()
  })
})
