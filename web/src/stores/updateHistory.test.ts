import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useUpdateStore } from './update'

function memoryStorage(): Storage {
  const map = new Map<string, string>()
  return {
    get length() {
      return map.size
    },
    clear: () => map.clear(),
    getItem: (k: string) => (map.has(k) ? map.get(k)! : null),
    key: (i: number) => Array.from(map.keys())[i] ?? null,
    removeItem: (k: string) => void map.delete(k),
    setItem: (k: string, v: string) => void map.set(k, String(v)),
  }
}

describe('更新历史记录', () => {
  const store = useUpdateStore()

  beforeEach(() => {
    vi.stubGlobal('localStorage', memoryStorage())
    store.clearUpdateHistory()
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('记录后新记录在前，并写入本地存储', () => {
    store.recordUpdateHistory({ action: 'check', ok: true, version: '2.0.76', detail: '发现新版本' })
    store.recordUpdateHistory({ action: 'download', ok: true, version: '2.0.76', detail: '已保存' })
    expect(store.state.history.length).toBe(2)
    expect(store.state.history[0].action).toBe('download')
    expect(store.state.history[1].action).toBe('check')
    const raw = localStorage.getItem('linnas_update_history') || ''
    expect(raw).toContain('download')
    expect(raw).toContain('2.0.76')
  })

  it('最多保留 20 条，旧记录被裁剪', () => {
    for (let i = 0; i < 25; i++) {
      store.recordUpdateHistory({ action: 'check', ok: true, detail: `#${i}` })
    }
    expect(store.state.history.length).toBe(20)
    expect(store.state.history[0].detail).toBe('#24')
    expect(store.state.history.every((e) => e.id && e.time > 0)).toBe(true)
  })

  it('上次更新结果只取最近一次 apply / rollback（含失败原因）', () => {
    expect(store.lastUpdateResult.value).toBeNull()
    store.recordUpdateHistory({ action: 'check', ok: true, detail: '检查' })
    store.recordUpdateHistory({ action: 'apply', ok: false, version: '2.0.76', detail: '等待服务端重启超时' })
    store.recordUpdateHistory({ action: 'download', ok: true, version: '2.0.76' })
    expect(store.lastUpdateResult.value?.action).toBe('apply')
    expect(store.lastUpdateResult.value?.ok).toBe(false)
    expect(store.lastUpdateResult.value?.detail).toContain('超时')
    store.recordUpdateHistory({ action: 'rollback', ok: true, version: '2.0.75', detail: '已重启' })
    expect(store.lastUpdateResult.value?.action).toBe('rollback')
    expect(store.lastUpdateResult.value?.ok).toBe(true)
  })

  it('清空后本地存储同步清空', () => {
    store.recordUpdateHistory({ action: 'cleanup', ok: true, detail: '已清理' })
    store.clearUpdateHistory()
    expect(store.state.history.length).toBe(0)
    expect(localStorage.getItem('linnas_update_history')).toBe('[]')
  })
})