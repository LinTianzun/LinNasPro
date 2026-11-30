import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useAppStore } from './app'

function jsonResponse(body: unknown): Response {
  return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })
}

beforeEach(() => {
  setActivePinia(createPinia())
  // 轮询逻辑会读 document.hidden / 设置 document.title,并用 window 定时器与事件监听;
  // node 环境下补一个最小实现。
  vi.stubGlobal('document', { hidden: false, title: '' })
  vi.stubGlobal('window', {
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
    setInterval: vi.fn(),
    clearInterval: vi.fn(),
  })
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('app store 轮询', () => {
  it('上一请求未完成时不会重复发起健康检查', async () => {
    let resolveFetch!: (r: Response) => void
    const fetchMock = vi.fn(() => new Promise<Response>((resolve) => { resolveFetch = resolve }))
    vi.stubGlobal('fetch', fetchMock)
    const app = useAppStore()

    const first = app.refreshHealth()
    await app.refreshHealth() // in-flight 中,应直接返回
    expect(fetchMock).toHaveBeenCalledTimes(1)

    resolveFetch(jsonResponse({ ok: true, version: '9.9.9', name: 'NAS', checks: {} }))
    await first
    expect(app.conn).toBe('ok')
    expect(app.version).toBe('9.9.9')
  })

  it('请求结束后可以继续发起下一次轮询', async () => {
    const fetchMock = vi.fn(() => Promise.resolve(jsonResponse({ unread: 3 })))
    vi.stubGlobal('fetch', fetchMock)
    const app = useAppStore()

    await app.refreshSpaceUnread()
    await app.refreshSpaceUnread()
    expect(fetchMock).toHaveBeenCalledTimes(2)
    expect(app.spaceUnread).toBe(3)
  })

  it('stopPolling 会中止进行中的请求并复位 in-flight 标记', async () => {
    const fetchMock = vi.fn((_url: string, opts: RequestInit) =>
      new Promise<Response>((_resolve, reject) => {
        opts.signal?.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')))
      }),
    )
    vi.stubGlobal('fetch', fetchMock)
    const app = useAppStore()

    const pending = app.refreshSpaceUnread()
    app.stopPolling()
    await pending
    expect(fetchMock).toHaveBeenCalledTimes(1)

    void app.refreshNotifications()
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })
})
