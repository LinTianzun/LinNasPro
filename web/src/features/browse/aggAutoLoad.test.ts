import { describe, expect, it } from 'vitest'
import {
  AGG_AUTO_LOAD_MAX,
  newAggAutoLoadBudget,
  resetAggAutoLoadBudget,
  takeAggAutoLoad,
} from './aggNav'

describe('N-W-7 深链自动翻页进度预算', () => {
  it('连续 2 页零增长即停', () => {
    const b = newAggAutoLoadBudget()
    expect(takeAggAutoLoad(b, 50)).toBe(true)
    expect(takeAggAutoLoad(b, 50)).toBe(true)
    expect(takeAggAutoLoad(b, 50)).toBe(false)
  })

  it('有新行进来就重置零增长计数', () => {
    const b = newAggAutoLoadBudget()
    expect(takeAggAutoLoad(b, 50)).toBe(true)
    expect(takeAggAutoLoad(b, 100)).toBe(true)
    expect(takeAggAutoLoad(b, 100)).toBe(true)
    expect(takeAggAutoLoad(b, 150)).toBe(true)
  })

  it('累计自动翻页次数有上限', () => {
    const b = newAggAutoLoadBudget()
    for (let i = 0; i < AGG_AUTO_LOAD_MAX; i++) expect(takeAggAutoLoad(b, i + 1)).toBe(true)
    expect(takeAggAutoLoad(b, AGG_AUTO_LOAD_MAX + 1)).toBe(false)
  })

  it('reset 后可重新开始', () => {
    const b = newAggAutoLoadBudget()
    takeAggAutoLoad(b, 50)
    takeAggAutoLoad(b, 50)
    expect(takeAggAutoLoad(b, 50)).toBe(false)
    resetAggAutoLoadBudget(b)
    expect(takeAggAutoLoad(b, 50)).toBe(true)
  })
})
