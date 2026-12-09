import { describe, expect, it, vi } from 'vitest'
import { useBrowseBatch } from './useBrowseBatch'

describe('useBrowseBatch', () => {
  it('单请求操作:进行中是不确定态,结束后收起', async () => {
    const { batch, withBatchRunning } = useBrowseBatch()
    let seen: unknown = null
    await withBatchRunning('移动 3 项', async () => {
      seen = JSON.parse(JSON.stringify(batch.value))
      return 'ok'
    })
    expect(seen).toEqual({ label: '移动 3 项', total: 0, done: 0, failed: 0, indeterminate: true })
    expect(batch.value).toBeNull()
  })

  it('失败也一定收起(不把不确定态留在屏幕上)', async () => {
    const { batch, withBatchRunning } = useBrowseBatch()
    await expect(withBatchRunning('复制 1 项', async () => { throw new Error('boom') })).rejects.toThrow('boom')
    expect(batch.value).toBeNull()
  })

  it('条目级操作全部成功:进度走到 total,然后收起', async () => {
    const { batch, runPerItem } = useBrowseBatch()
    const done: string[] = []
    await runPerItem('删除', ['a', 'b'], async (vp) => { done.push(vp) }, () => {})
    expect(done).toEqual(['a', 'b'])
    expect(batch.value).toBeNull()
  })

  it('有失败项时不收起,留住失败清单', async () => {
    const { batch, runPerItem } = useBrowseBatch()
    const errs: string[] = []
    await runPerItem('删除', ['a', 'b', 'c'], async (vp) => {
      if (vp === 'b') throw new Error('磁盘忙')
    }, (vp) => { errs.push(vp) })
    expect(errs).toEqual(['b'])
    expect(batch.value?.failed).toBe(1)
    expect(batch.value?.done).toBe(3)
    expect(batch.value?.failedPaths).toEqual(['b'])
    expect(typeof batch.value?.retry).toBe('function')
  })

  it('重试只重跑失败项,成功后收起', async () => {
    const { batch, runPerItem } = useBrowseBatch()
    const calls: string[] = []
    let failOnce = true
    const run = async (vp: string) => {
      calls.push(vp)
      if (vp === 'b' && failOnce) { failOnce = false; throw new Error('一次失败') }
    }
    await runPerItem('删除', ['a', 'b'], run, () => {})
    expect(calls).toEqual(['a', 'b'])

    await batch.value!.retry!()
    // 只重跑 b;a 不会被再删一次
    expect(calls).toEqual(['a', 'b', 'b'])
    expect(batch.value).toBeNull()
  })

  it('重试再失败时,失败清单收窄为这次失败的项', async () => {
    const { batch, runPerItem } = useBrowseBatch()
    const run = vi.fn(async (vp: string) => {
      if (vp === 'b') throw new Error('还是不行')
    })
    await runPerItem('删除', ['a', 'b'], run, () => {})
    await batch.value!.retry!()
    expect(batch.value?.failedPaths).toEqual(['b'])
    expect(batch.value?.total).toBe(1)
  })
})
