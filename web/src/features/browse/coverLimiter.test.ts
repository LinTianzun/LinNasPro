import { describe, expect, it } from 'vitest'
import { createBudget, createLimiter } from './coverLimiter'

describe('并发闸门', () => {
  it('最多同时跑 max 个任务', async () => {
    const limiter = createLimiter(2)
    let peak = 0
    let running = 0
    const task = async (): Promise<void> => {
      running++
      peak = Math.max(peak, running)
      await new Promise((r) => setTimeout(r, 5))
      running--
    }
    await Promise.all(Array.from({ length: 7 }, () => limiter.run(task)))
    expect(peak).toBe(2)
    expect(limiter.active()).toBe(0)
  })

  it('任务抛错也释放槽位', async () => {
    const limiter = createLimiter(1)
    await expect(limiter.run(async () => { throw new Error('boom') })).rejects.toThrow('boom')
    expect(limiter.active()).toBe(0)
    await expect(limiter.run(async () => 42)).resolves.toBe(42)
  })
})

describe('首屏预算', () => {
  it('用尽后不再放行', () => {
    const budget = createBudget(12)
    let granted = 0
    for (let i = 0; i < 30; i++) if (budget.trySpend()) granted++
    expect(granted).toBe(12)
    expect(budget.used()).toBe(12)
  })
})
