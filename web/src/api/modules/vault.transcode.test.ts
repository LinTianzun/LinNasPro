// 保险箱异步导出客户端(Web):任务创建 → 进度轮询 → 取消 → 完成取流地址。
import { afterEach, describe, expect, it, vi } from 'vitest'

const m = vi.hoisted(() => ({ api: vi.fn() }))

vi.mock('../client', () => ({
  api: m.api,
  streamUrl: (p: string) => p,
}))

import { vaultTranscodeUrl } from './vault'

function flushMicrotasks() {
  return new Promise((resolve) => setTimeout(resolve, 0))
}

describe('vaultTranscodeUrl 异步导出', () => {
  afterEach(() => {
    m.api.mockReset()
    vi.restoreAllMocks()
  })

  it('请求 async=1 后轮询进度,完成时拼出 /api/stream?force=1 地址', async () => {
    m.api
      .mockResolvedValueOnce({ id: 'job1', state: 'pending', percent: 0 })
      .mockResolvedValueOnce({ id: 'job1', state: 'running', percent: 45 })
      .mockResolvedValueOnce({
        id: 'job1',
        state: 'done',
        percent: 100,
        url: '/api/temp?sid=abc123',
        bytes: 2048,
      })
    const progress: number[] = []
    const out = await vaultTranscodeUrl('vt-token', 'movies/a.mkv', {
      pollMs: 100,
      onProgress: (p) => progress.push(p),
    })
    expect(out).toBe(
      `/api/stream?vpath=${encodeURIComponent('/api/temp?sid=abc123')}&force=1`,
    )
    expect(progress).toEqual([0, 45, 100])
    expect(m.api).toHaveBeenCalledTimes(3)
    const firstUrl = m.api.mock.calls[0][0] as string
    expect(firstUrl).toContain('/api/vault/temp?async=1')
    expect(firstUrl).toContain('path=movies%2Fa.mkv')
    const statusUrl = m.api.mock.calls[1][0] as string
    expect(statusUrl).toContain('/api/vault/temp/status')
    expect(statusUrl).toContain('id=job1')
    // vt 经 X-Vault-Token 头发送,不拼进 URL
    const firstOpts = m.api.mock.calls[0][1] as { headers?: Record<string, string> }
    expect(firstOpts.headers?.['X-Vault-Token']).toBe('vt-token')
  })

  it('服务端已复用完成时直接返回,不再轮询', async () => {
    m.api.mockResolvedValueOnce({
      state: 'done',
      percent: 100,
      url: '/api/temp?sid=reuse',
      bytes: 10,
    })
    const progress: number[] = []
    const out = await vaultTranscodeUrl('vt', 'a.mp4', { pollMs: 100, onProgress: (p) => progress.push(p) })
    expect(out).toBe(`/api/stream?vpath=${encodeURIComponent('/api/temp?sid=reuse')}&force=1`)
    expect(m.api).toHaveBeenCalledTimes(1)
    expect(progress).toEqual([100])
  })

  it('任务失败返回空串(失败后自动重试一次,仍失败则放弃)', async () => {
    m.api
      .mockResolvedValueOnce({ id: 'job2', state: 'running', percent: 10 })
      .mockResolvedValueOnce({ id: 'job2', state: 'failed', error: '导出临时文件失败' })
      .mockResolvedValueOnce({ id: 'job2b', state: 'failed', error: '导出临时文件失败' })
    await expect(vaultTranscodeUrl('vt', 'a.mkv', { pollMs: 100 })).resolves.toBe('')
    expect(m.api).toHaveBeenCalledTimes(3)
    expect(m.api.mock.calls[2][0] as string).toContain('/api/vault/temp?async=1')
  })

  it('任务失败后自动重试一次并拿到结果', async () => {
    m.api
      .mockResolvedValueOnce({ id: 'job-f1', state: 'pending', percent: 0 })
      .mockResolvedValueOnce({ id: 'job-f1', state: 'failed', error: '导出临时文件失败' })
      .mockResolvedValueOnce({
        state: 'done',
        percent: 100,
        url: '/api/temp?sid=retry-ok',
        bytes: 99,
      })
    const out = await vaultTranscodeUrl('vt', 'a.mkv', { pollMs: 100 })
    expect(out).toBe(`/api/stream?vpath=${encodeURIComponent('/api/temp?sid=retry-ok')}&force=1`)
    expect(m.api).toHaveBeenCalledTimes(3)
  })

  it('进度回调携带排队位次 / 速率 / ETA', async () => {
    m.api
      .mockResolvedValueOnce({ id: 'job-i', state: 'pending', percent: 0, queuePosition: 2 })
      .mockResolvedValueOnce({
        id: 'job-i',
        state: 'running',
        percent: 30,
        speedBps: 5242880,
        etaSeconds: 12,
      })
      .mockResolvedValueOnce({ id: 'job-i', state: 'done', percent: 100, url: '/api/temp?sid=i' })
    const infos: Array<Record<string, unknown> | undefined> = []
    const out = await vaultTranscodeUrl('vt', 'a.mkv', {
      pollMs: 100,
      onProgress: (_p, info) => infos.push(info as Record<string, unknown> | undefined),
    })
    expect(out).toContain('/api/stream')
    expect(infos[0]).toMatchObject({ percent: 0, state: 'pending', queuePosition: 2 })
    expect(infos[1]).toMatchObject({ percent: 30, state: 'running', speedBps: 5242880, etaSeconds: 12 })
  })

  it('signal 取消后停止轮询并通知服务端取消任务', async () => {
    m.api
      .mockResolvedValueOnce({ id: 'job3', state: 'running', percent: 5 })
      // 取消接口(fire-and-forget)
      .mockResolvedValueOnce({ ok: true })
    const ctl = new AbortController()
    setTimeout(() => ctl.abort(), 30)
    const out = await vaultTranscodeUrl('vt', 'a.mkv', { pollMs: 100, signal: ctl.signal })
    expect(out).toBe('')
    // 第二次调用应是取消接口,而不是状态轮询
    await flushMicrotasks()
    expect(m.api).toHaveBeenCalledTimes(2)
    const cancelUrl = m.api.mock.calls[1][0] as string
    expect(cancelUrl).toContain('/api/vault/temp/cancel')
    expect(cancelUrl).toContain('id=job3')
  })

  it('首次请求异常时返回空串不抛出', async () => {
    m.api.mockRejectedValueOnce(new Error('offline'))
    await expect(vaultTranscodeUrl('vt', 'a.mkv')).resolves.toBe('')
  })
})