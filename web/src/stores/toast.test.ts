// toast store 单测:普通提示自动消失、带动作的提示能跑回调并且只跑一次。
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { toast, toastAction, useToastStore } from './toast'

describe('toast store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.useFakeTimers()
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('普通提示到时自动移除', () => {
    toast('已保存', 'ok')
    const store = useToastStore()
    expect(store.items).toHaveLength(1)
    expect(store.items[0]).toMatchObject({ text: '已保存', kind: 'ok' })
    expect(store.items[0].action).toBeUndefined()
    vi.advanceTimersByTime(3300)
    expect(store.items).toHaveLength(0)
  })

  it('带动作的提示保留更久,并携带动作标签', () => {
    toastAction('已删除 2 项(进回收站)', '撤销', () => {})
    const store = useToastStore()
    expect(store.items[0]).toMatchObject({ text: '已删除 2 项(进回收站)', kind: 'ok' })
    expect(store.items[0].action?.label).toBe('撤销')
    // 3.2s 时普通提示已消失,动作提示还在
    vi.advanceTimersByTime(3300)
    expect(store.items).toHaveLength(1)
    vi.advanceTimersByTime(3000)
    expect(store.items).toHaveLength(0)
  })

  it('runAction 执行回调并立刻收回提示(连点只跑一次)', async () => {
    const run = vi.fn(async () => {})
    toastAction('已删除 1 项', '撤销', run)
    const store = useToastStore()
    const id = store.items[0].id
    await store.runAction(id)
    expect(run).toHaveBeenCalledTimes(1)
    expect(store.items).toHaveLength(0)
    // 提示已移除,再点一次不会重复执行
    await store.runAction(id)
    expect(run).toHaveBeenCalledTimes(1)
  })
})
