// vault store 单测:验证保险箱任务(导入/导出/移动/复制)的标签与接续过滤。
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { VAULT_TASK_KINDS, useVaultStore, vaultTaskLabel } from './vault'

vi.mock('@/api/modules/vault', () => ({
  vaultTasksList: vi.fn(),
  vaultTaskPause: vi.fn(async () => ({ ok: true })),
  vaultTaskResume: vi.fn(async () => ({ ok: true })),
}))

import { vaultTasksList } from '@/api/modules/vault'

const storage = new Map<string, string>()

beforeEach(() => {
  setActivePinia(createPinia())
  storage.clear()
  vi.stubGlobal('localStorage', {
    getItem: (k: string) => storage.get(k) ?? null,
    setItem: (k: string, v: string) => void storage.set(k, String(v)),
    removeItem: (k: string) => void storage.delete(k),
  })
  vi.stubGlobal('document', { visibilityState: 'visible' })
  vi.clearAllMocks()
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('vault 任务标签', () => {
  it('按 task kind 生成页内进度条标签', () => {
    expect(vaultTaskLabel('import', 2)).toBe('移入保险箱(2 项)')
    expect(vaultTaskLabel('export', 3)).toBe('导出保险箱(3 项)')
    expect(vaultTaskLabel('move', 1)).toBe('移动保险箱(1 项)')
    expect(vaultTaskLabel('copy', 4)).toBe('复制保险箱(4 项)')
    expect(VAULT_TASK_KINDS).toEqual(['import', 'export', 'move', 'copy'])
  })
})

describe('vault store attachImportTask', () => {
  it.each(['import', 'export', 'move', 'copy'] as const)('接续未结束的 %s 任务并按其 kind 生成标签', async (kind) => {
    vi.useFakeTimers()
    const store = useVaultStore()
    store.vt = 'vt-token'
    vi.mocked(vaultTasksList)
      .mockResolvedValueOnce({
        tasks: [
          { id: 'other', kind: 'upload', state: 'running' },
          { id: 'mine', kind, state: 'running', totalBytes: 100, doneBytes: 10, items: [{ name: 'a' }, { name: 'b' }] },
        ],
      } as never)
      .mockResolvedValueOnce({
        tasks: [{ id: 'mine', kind, state: 'done', totalBytes: 100, doneBytes: 100, items: [{ name: 'a' }, { name: 'b' }] }],
      } as never)

    store.attachImportTask()
    await vi.advanceTimersByTimeAsync(400)

    expect(vaultTasksList).toHaveBeenCalled()
    expect(store.importTask?.id).toBe('mine')
    expect(store.importTask?.label).toBe(vaultTaskLabel(kind, 2))
  })

  it('没有未结束的保险箱任务时不挂进度条', async () => {
    vi.useFakeTimers()
    const store = useVaultStore()
    store.vt = 'vt-token'
    vi.mocked(vaultTasksList).mockResolvedValueOnce({ tasks: [{ id: 'done', kind: 'export', state: 'done' }] } as never)

    store.attachImportTask()
    await vi.advanceTimersByTimeAsync(400)

    expect(store.importTask).toBeNull()
  })
})
