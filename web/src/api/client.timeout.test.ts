import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError, api, setAuthBridge } from './client'

type FetchMock = ReturnType<typeof vi.fn>

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

beforeEach(() => {
  setAuthBridge({ getToken: () => 'tok-1', onUnauthorized: () => {} })
})

afterEach(() => {
  vi.unstubAllGlobals()
  vi.useRealTimers()
  setAuthBridge({ getToken: () => null, onUnauthorized: () => {} })
})

describe('api() 超时归一(N-W-2)', () => {
  it('内部超时 → 中文 ApiError(0) 且计入离线统计,不抛裸 AbortError', async () => {
    vi.useFakeTimers()
    const fetchMock = vi.fn((_url: string, opts: RequestInit) =>
      new Promise<Response>((_resolve, reject) => {
        opts.signal?.addEventListener('abort', () => reject(new DOMException('The operation was aborted', 'AbortError')))
      }),
    )
    vi.stubGlobal('fetch', fetchMock)

    // 调用方不传 signal——旧实现靠「opts.signal 未 abort」反推,恒假 → 抛裸 AbortError。
    const p = api('/api/health')
    const assertion = expect(p).rejects.toMatchObject({ name: 'ApiError', status: 0, message: '请求超时,请检查服务端是否响应' })
    await vi.advanceTimersByTimeAsync(30_000)
    await assertion
  })

  it('调用方主动 abort → 原样抛 AbortError,不计入离线统计', async () => {
    const ctl = new AbortController()
    const fetchMock = vi.fn((_url: string, opts: RequestInit) =>
      new Promise<Response>((_resolve, reject) => {
        opts.signal?.addEventListener('abort', () => reject(new DOMException('The operation was aborted', 'AbortError')))
      }),
    )
    vi.stubGlobal('fetch', fetchMock)

    const p = api('/api/health', { signal: ctl.signal })
    const assertion = expect(p).rejects.toSatisfy((e: unknown) => {
      const err = e as Error
      return err.name === 'AbortError' && !(err instanceof ApiError)
    })
    ctl.abort()
    await assertion
  })

  it('opts.headers 不能覆盖鉴权头(X-Token / X-Device-*),白名单头可注入', async () => {
    let seen: Record<string, string> | undefined
    const fetchMock = vi.fn((_url: string, opts: RequestInit) => {
      seen = opts.headers as Record<string, string>
      return Promise.resolve(jsonResponse({ ok: 1 }))
    })
    vi.stubGlobal('fetch', fetchMock)

    await api('/api/health', {
      headers: {
        'X-Token': 'evil',
        'X-Device-Id': 'evil',
        'X-Device-Name': 'evil',
        'X-Vault-Token': 'vt-9',
        Accept: 'text/plain',
      },
    })
    expect(seen?.['X-Token']).toBe('tok-1')
    expect(seen?.['X-Device-Id']).not.toBe('evil')
    expect(seen?.['X-Device-Name']).not.toBe('evil')
    expect(seen?.['X-Vault-Token']).toBe('vt-9')
    expect(seen?.['Accept']).toBe('text/plain')
  })
})
