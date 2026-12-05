// auth store 单测:锁定即作废会话(单用户口令即 token,不能常驻存储),
// 锁定期间的 401 不把人踢去登录页。
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it } from 'vitest'
import { useAuthStore } from './auth'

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
