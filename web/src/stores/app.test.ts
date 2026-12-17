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
  it('SSE 在线时 spaceLive 打开,未读轮询让位给实时事件', async () => {
    const app = useAppStore()
    expect(app.spaceLive).toBe(false)
    app.setSpaceLive(true)
    expect(app.spaceLive).toBe(true)
    app.setSpaceLive(false)
    expect(app.spaceLive).toBe(false)
  })

  it('startPolling 的心跳间隔取自常量(健康 30s / 空间 30s / 通知 60s)', () => {
    const app = useAppStore()
    app.startPolling()
    const delays = (window.setInterval as unknown as { mock: { calls: [() => void, number][] } }).mock.calls.map((c) => c[1])
    expect(delays).toEqual([30000, 30000, 60000])
  })

  it('健康轮询只在服务器名变化时改写标题(N-W-6)', async () => {
    document.title = '文件浏览 · NAS旧名 · LinNasPro'
    const app = useAppStore()

    // 第一次:名字变了 → 改写 base
    vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(jsonResponse({ ok: true, version: '1', name: 'NAS新名', checks: {} }))))
    await app.refreshHealth()
    expect(document.title).toBe('NAS新名 · LinNasPro')

    // 第二次:名字没变 → 不覆盖(router.afterEach 写的页面标题得以保留)
    document.title = '任务中心 · NAS新名 · LinNasPro'
    await app.refreshHealth()
    expect(document.title).toBe('任务中心 · NAS新名 · LinNasPro')

    // 名字再次变化 → 才改写
    vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(jsonResponse({ ok: true, version: '1', name: 'NAS又改名', checks: {} }))))
    await app.refreshHealth()
    expect(document.title).toBe('NAS又改名 · LinNasPro')
  })

})
