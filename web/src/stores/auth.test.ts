// auth store 单测:锁定即作废会话(单用户口令即 token,不能常驻存储),
// 锁定期间的 401 不把人踢去登录页。
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useAuthStore } from './auth'

// ensureInit 用例需要可控的 authMe 结果;锁定语义用例不触碰这些接口。
vi.mock('@/api/modules/system', () => ({
  authStatus: vi.fn(async () => ({ multiUser: false, idleLockMinutes: 10080 })),
  authMe: vi.fn(),
  setupStatus: vi.fn(async () => ({ needsSetup: false })),
}))

// vitest 环境是 node,没有 localStorage;store 的 state 初始化会读它,先补一个内存版。
const storage = new Map<string, string>()
Object.defineProperty(globalThis, 'localStorage', {
  configurable: true,
  value: {
    getItem: (k: string) => storage.get(k) ?? null,
    setItem: (k: string, v: string) => { storage.set(k, String(v)) },
    removeItem: (k: string) => { storage.delete(k) },
    clear: () => storage.clear(),
  },
})

const LS_TOKEN = 'linnas_token'

// node 环境同样没有 window;handleUnauthorized 写 location.hash,补一个可 spy 的桩。
const winLocation: { hash: string } = { hash: '' }
Object.defineProperty(globalThis, 'window', {
  configurable: true,
  value: { location: winLocation },
})

describe('auth store 锁定语义', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
  })

  it('lock() 清掉内存与存储里的 token,锁定才算数', () => {
    const store = useAuthStore()
    store.saveSession('sekret-token', 'alice', 'admin')
    expect(store.token).toBe('sekret-token')

    store.lock()
    expect(store.locked).toBe(true)
    expect(store.token).toBe('')
    expect(localStorage.getItem(LS_TOKEN)).toBeNull()
    // 用户名保留:解锁界面要显示「欢迎, X」,unlock() 会重新换取会话
    expect(store.username).toBe('alice')
  })

  it('锁定期间的 401 不跳登录页(罩层还在,unlock 重新认证)', () => {
    const store = useAuthStore()
    store.saveSession('sekret-token', 'alice', 'admin')
    store.lock()
    winLocation.hash = ''
    store.handleUnauthorized()
    expect(store.token).toBe('')
    expect(winLocation.hash).toBe('')
  })

  it('未锁定时的 401 仍跳登录页', () => {
    const store = useAuthStore()
    store.saveSession('sekret-token', 'alice', 'admin')
    winLocation.hash = ''
    store.handleUnauthorized()
    expect(winLocation.hash).toBe('#/login?reason=expired')
  })
})

describe('auth store ensureInit 网络容错', () => {
  // ensureInit 用模块级 initOnce 做幂等门闩,每个用例都要一份全新的 store 模块。
  async function freshAuth() {
    vi.resetModules()
    localStorage.clear()
    winLocation.hash = ''
    const systemApi = await import('@/api/modules/system')
    // resetModules 后 auth.ts 里的 ApiError 是这一代模块的类,断言异常必须用同一个,
    // 否则 instanceof 会因「同名不同类」失配。
    const { ApiError: freshApiError } = await import('@/api/client')
    const { useAuthStore: freshUseAuthStore } = await import('./auth')
    const { useAppStore: freshUseAppStore } = await import('./app')
    setActivePinia(createPinia())
    return {
      store: freshUseAuthStore(),
      systemApi,
      appStore: freshUseAppStore(),
      apiError: freshApiError,
    }
  }

  it('authMe 网络失败(status=0)时保留 token,只把连接标记为 down', async () => {
    const { store, systemApi, appStore, apiError } = await freshAuth()
    store.saveSession('tok-network', 'alice', 'admin')
    vi.mocked(systemApi.authMe).mockRejectedValueOnce(new apiError(0, '网络已断开'))

    await store.ensureInit()

    expect(store.token).toBe('tok-network')
    expect(store.authed).toBe(true)
    expect(localStorage.getItem(LS_TOKEN)).toBe('tok-network')
    expect(appStore.conn).toBe('down')
    expect(store.ready).toBe(true)
  })

  it('authMe 返回 5xx 时保留 token,不清会话', async () => {
    const { store, systemApi, appStore, apiError } = await freshAuth()
    store.saveSession('tok-5xx', 'alice', 'admin')
    vi.mocked(systemApi.authMe).mockRejectedValueOnce(new apiError(503, '服务暂时不可用'))

    await store.ensureInit()

    expect(store.token).toBe('tok-5xx')
    expect(appStore.conn).toBe('down')
  })

  it('authMe 返回 401 时确认凭据失效,清会话', async () => {
    const { store, systemApi, apiError } = await freshAuth()
    store.saveSession('tok-401', 'alice', 'admin')
    vi.mocked(systemApi.authMe).mockRejectedValueOnce(new apiError(401, '未登录或登录已过期'))

    await store.ensureInit()

    expect(store.token).toBe('')
    expect(localStorage.getItem(LS_TOKEN)).toBeNull()
  })
})
