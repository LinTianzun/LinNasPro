import { describe, expect, it } from 'vitest'
import { PollBackoff } from './poll'

describe('PollBackoff', () => {
  it('成功时保持快节奏（隐藏页拉长）', () => {
    const b = new PollBackoff()
    expect(b.next(false, true)).toBe(500)
    expect(b.next(true, true)).toBe(3000)
  })

  it('连续失败指数退避并封顶', () => {
    const b = new PollBackoff()
    const seq = [b.next(false, false), b.next(false, false), b.next(false, false), b.next(false, false)]
    expect(seq).toEqual([1000, 2000, 4000, 8000])
    // 长连败封顶 30s
    for (let i = 0; i < 10; i++) b.next(false, false)
    expect(b.next(false, false)).toBe(30000)
  })

  it('一次成功即复位回快节奏', () => {
    const b = new PollBackoff()
    b.next(false, false)
    b.next(false, false)
    expect(b.next(false, true)).toBe(500)
    expect(b.next(false, false)).toBe(1000)
  })

  it('隐藏页失败也在隐藏档上退避', () => {
    const b = new PollBackoff()
    expect(b.next(true, false)).toBe(6000)
    expect(b.next(true, true)).toBe(3000)
  })
})
