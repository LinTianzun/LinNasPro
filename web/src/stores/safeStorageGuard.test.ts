// W-05 防回退:隐私模式 / 企业策略禁用存储时,localStorage 的任意读写都可能抛
// SecurityError。store 的 state 初始化与动作不得因此抛异常或白屏,必须回退默认值。
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

// ui store 的 setChoice/setSize 会调用 applyTheme/applySize,它们写 document。
// node 环境没有 document,补一个最小桩(只关心不抛,不校验 DOM 效果)。
const docStub = { documentElement: { dataset: {} }, querySelector: () => null }
Object.defineProperty(globalThis, 'document', {
  configurable: true,
  value: docStub,
})
// applyTheme 读 getComputedStyle(document.documentElement) 的 --l-ink。
Object.defineProperty(globalThis, 'getComputedStyle', {
  configurable: true,
  value: () => ({ getPropertyValue: () => '' }),
})

// 让 localStorage 抛异常的 Storage 桩(模拟 Safari 隐私模式 / 禁用存储)。
function throwingStorage(): Storage {
  const boom = () => { throw new DOMException('The operation is insecure.', 'SecurityError') }
  return {
    getItem: boom,
    setItem: boom,
    removeItem: boom,
    clear: boom,
    key: () => null,
    length: 0,
  } as unknown as Storage
}

let origStorage: PropertyDescriptor | undefined

beforeEach(() => {
  setActivePinia(createPinia())
  // 覆盖全局 localStorage 为抛异常版本。
  origStorage = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: throwingStorage(),
  })
})

afterEach(() => {
  if (origStorage) Object.defineProperty(globalThis, 'localStorage', origStorage)
})

describe('stores 在 localStorage 抛异常时安全降级(W-05)', () => {
  it('ui store 初始化与写入不抛,回退默认主题/字号', async () => {
    vi.resetModules()
    const { useUiStore } = await import('./ui')
    const store = useUiStore()
    // 回退:system + normal + 侧栏展开
    expect(store.choice).toBe('system')
    expect(store.size).toBe('normal')
    expect(store.navCollapsed).toBe(false)
    // 写入也不抛
    expect(() => store.setChoice('blue')).not.toThrow()
    expect(() => store.setSize('large')).not.toThrow()
    expect(() => store.setNavCollapsed(true)).not.toThrow()
    expect(store.choice).toBe('blue')
    expect(store.size).toBe('large')
    expect(store.navCollapsed).toBe(true)
  })

  it('auth store 初始化与保存会话/清除不抛', async () => {
    vi.resetModules()
    const { useAuthStore } = await import('./auth')
    const store = useAuthStore()
    expect(store.token).toBe('')
    expect(() => store.saveSession('tok', 'u', 'admin')).not.toThrow()
    expect(store.token).toBe('tok')
    expect(() => store.clearSession()).not.toThrow()
    expect(store.token).toBe('')
    expect(() => store.lock()).not.toThrow()
  })

  it('browse store 保存偏好不抛', async () => {
    vi.resetModules()
    const { useBrowseStore } = await import('./browse')
    const store = useBrowseStore()
    // loadPrefs 已自带 try/catch;savePrefs 现在走 lsSet,同样不抛。
    expect(() => store.setPrefs({ mode: 'grid' })).not.toThrow()
  })
})
