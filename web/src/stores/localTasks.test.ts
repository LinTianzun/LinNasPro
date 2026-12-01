// localTasks store 单测：登记 / 就地更新 / 移除 / 排序 / 计数。
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it } from 'vitest'
import { useLocalTaskStore } from './localTasks'

describe('localTasks store（统一任务中心的本地任务登记簿）', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
  })

  it('新登记默认 running，并按 startedAt 倒序排列', async () => {
    const s = useLocalTaskStore()
    s.upsert({ id: 'zip:a', kind: 'zip', title: '打包下载 A', startedAt: 1000 })
    s.upsert({ id: 'organize:b', kind: 'organize', title: '自动整理 B', startedAt: 2000 })
    expect(s.items).toHaveLength(2)
    expect(s.items.every((t) => t.state === 'running')).toBe(true)
    expect(s.ordered.map((t) => t.id)).toEqual(['organize:b', 'zip:a'])
    expect(s.runningCount).toBe(2)
  })

  it('同 id 再次登记是就地更新，保留首次登记时间与未传字段', () => {
    const s = useLocalTaskStore()
    s.upsert({ id: 'zip:a', kind: 'zip', title: '打包下载', startedAt: 1000, percent: 10 })
    s.upsert({ id: 'zip:a', kind: 'zip', title: '打包下载', percent: 60, detail: '7/12 项' })
    expect(s.items).toHaveLength(1)
    expect(s.items[0].percent).toBe(60)
    expect(s.items[0].detail).toBe('7/12 项')
    // startedAt 保持首次登记时间，避免「更新一次跳一次位置」
    expect(s.items[0].startedAt).toBe(1000)
  })

  it('结束时只改 state 即可，runningCount 随之下降', () => {
    const s = useLocalTaskStore()
    s.upsert({ id: 'backup:c', kind: 'backup', title: '存储快照备份' })
    s.upsert({ id: 'backup:c', kind: 'backup', title: '存储快照备份', state: 'done', percent: 100 })
    expect(s.runningCount).toBe(0)
    expect(s.items[0].state).toBe('done')
  })

  it('remove 与 clearFinished 分别清除指定条目与已结束条目', () => {
    const s = useLocalTaskStore()
    s.upsert({ id: 'zip:a', kind: 'zip', title: 'A' })
    s.upsert({ id: 'zip:b', kind: 'zip', title: 'B', state: 'failed' })
    s.clearFinished()
    expect(s.items.map((t) => t.id)).toEqual(['zip:a'])
    s.remove('zip:a')
    expect(s.items).toHaveLength(0)
    s.remove('not-exist') // 幂等，不抛错
    expect(s.items).toHaveLength(0)
  })
})