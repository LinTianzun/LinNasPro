import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api, clearApiCache, setAuthBridge } from './client'
import { clearTtlCache } from '../lib/ttl'
import { overview, overviewFresh } from './modules/storage'

function jsonResponse(body: unknown): Response {
  return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })
}

beforeEach(() => {
  clearApiCache()
  clearTtlCache()
  setAuthBridge({ getToken: () => 'tok-cache', onUnauthorized: () => {} })
})

afterEach(() => {
  clearApiCache()
  clearTtlCache()
  vi.unstubAllGlobals()
  vi.useRealTimers()
  setAuthBridge({ getToken: () => null, onUnauthorized: () => {} })
})

describe('api() GET 短期缓存与并发合并', () => {
  it('1.2 秒内相同 GET 复用缓存,写请求立即失效', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(jsonResponse({ n: 1 }))
      .mockResolvedValueOnce(jsonResponse({ ok: true }))
      .mockResolvedValueOnce(jsonResponse({ n: 2 }))
    vi.stubGlobal('fetch', fetchMock)

    expect(await api<{ n: number }>('/api/list?x=1')).toEqual({ n: 1 })
    expect(await api<{ n: number }>('/api/list?x=1')).toEqual({ n: 1 })
    expect(fetchMock).toHaveBeenCalledTimes(1)

    await api('/api/delete', { method: 'POST', body: { id: 1 } })
    expect(await api<{ n: number }>('/api/list?x=1')).toEqual({ n: 2 })
    expect(fetchMock).toHaveBeenCalledTimes(3)
  })

  it('并发的同 URL GET 只发一次真实请求', async () => {
    let resolveFetch: ((r: Response) => void) | undefined
    const fetchMock = vi.fn(() => new Promise<Response>((resolve) => { resolveFetch = resolve }))
    vi.stubGlobal('fetch', fetchMock)

    const p1 = api<{ v: number }>('/api/stats')
    const p2 = api<{ v: number }>('/api/stats')
    expect(fetchMock).toHaveBeenCalledTimes(1)
    resolveFetch?.(jsonResponse({ v: 7 }))
    expect(await p1).toEqual({ v: 7 })
    expect(await p2).toEqual({ v: 7 })
  })

  it('缓存返回副本,调用方改动不会污染后续结果', async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse({ items: [1, 2] }))
    vi.stubGlobal('fetch', fetchMock)

    const first = await api<{ items: number[] }>('/api/items')
    first.items.push(3)
    const second = await api<{ items: number[] }>('/api/items')
    expect(second.items).toEqual([1, 2])
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('带 signal 的请求不进入缓存(便于页面卸载时取消)', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(jsonResponse({ ok: 1 }))
      .mockResolvedValueOnce(jsonResponse({ ok: 2 }))
    vi.stubGlobal('fetch', fetchMock)

    const ctl = new AbortController()
    expect(await api('/api/search?q=a', { signal: ctl.signal })).toEqual({ ok: 1 })
    expect(await api('/api/search?q=a', { signal: ctl.signal })).toEqual({ ok: 2 })
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })

  it('noCache 请求不进入缓存(目录列表 / 同步拉取必须新鲜)', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(jsonResponse({ n: 1 }))
      .mockResolvedValueOnce(jsonResponse({ n: 2 }))
    vi.stubGlobal('fetch', fetchMock)

    expect(await api<{ n: number }>('/api/ls?vpath=/lib1', { noCache: true })).toEqual({ n: 1 })
    expect(await api<{ n: number }>('/api/ls?vpath=/lib1', { noCache: true })).toEqual({ n: 2 })
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })

  it('overviewFresh 同时绕过 TTL 与 API 1.2 秒缓存(容量校验必须拿到最新值)', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(jsonResponse({ libs: [{ id: 'lib1', freeMB: 768000 }, { id: 'lib2', freeMB: 768000 }] }))
      .mockResolvedValueOnce(jsonResponse({ libs: [{ id: 'lib1', freeMB: 768000 }, { id: 'lib2', freeMB: 10 }] }))
    vi.stubGlobal('fetch', fetchMock)

    expect((await overview()).libs[1].freeMB).toBe(768000)
    expect((await overview()).libs[1].freeMB).toBe(768000)
    expect((await overviewFresh()).libs[1].freeMB).toBe(10)
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })

  it('>1.2 秒后重新请求', async () => {
    const nowSpy = vi.spyOn(Date, 'now').mockReturnValue(1_000)
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(jsonResponse({ n: 1 }))
      .mockResolvedValueOnce(jsonResponse({ n: 2 }))
    vi.stubGlobal('fetch', fetchMock)

    expect(await api<{ n: number }>('/api/media/stats')).toEqual({ n: 1 })
    nowSpy.mockReturnValue(2_400)
    expect(await api<{ n: number }>('/api/media/stats')).toEqual({ n: 2 })
    expect(fetchMock).toHaveBeenCalledTimes(2)
    nowSpy.mockRestore()
  })
})