// ticker 单测:验证幂等启停、重复 start 不叠加、卸载后可彻底停止。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createTicker } from './ticker'

beforeEach(() => {
  vi.useFakeTimers()
})

afterEach(() => {
  vi.useRealTimers()
})

describe('createTicker', () => {
  it('start 后按周期回调,stop 后不再回调', () => {
    const fn = vi.fn()
    const t = createTicker(fn, 1000)
    expect(t.running).toBe(false)

    t.start()
    expect(t.running).toBe(true)
    vi.advanceTimersByTime(3000)
    expect(fn).toHaveBeenCalledTimes(3)

    t.stop()
    expect(t.running).toBe(false)
    vi.advanceTimersByTime(3000)
    expect(fn).toHaveBeenCalledTimes(3)
  })

  it('重复 start 不会叠加定时器', () => {
    const fn = vi.fn()
    const t = createTicker(fn, 1000)
    t.start()
    t.start()
    t.start()
    vi.advanceTimersByTime(1000)
    // 叠加的话这里会被调用 3 次
    expect(fn).toHaveBeenCalledTimes(1)
    t.stop()
  })

  it('stop 幂等,且可再次 start', () => {
    const fn = vi.fn()
    const t = createTicker(fn, 500)
    t.stop()
    expect(t.running).toBe(false)

    t.start()
    vi.advanceTimersByTime(500)
    expect(fn).toHaveBeenCalledTimes(1)

    t.stop()
    t.stop()
    expect(t.running).toBe(false)

    t.start()
    vi.advanceTimersByTime(500)
    expect(fn).toHaveBeenCalledTimes(2)
    t.stop()
  })

  it('默认周期为 1000ms', () => {
    const fn = vi.fn()
    const t = createTicker(fn)
    t.start()
    vi.advanceTimersByTime(999)
    expect(fn).not.toHaveBeenCalled()
    vi.advanceTimersByTime(1)
    expect(fn).toHaveBeenCalledTimes(1)
    t.stop()
  })
})