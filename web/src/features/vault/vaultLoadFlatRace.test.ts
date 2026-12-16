// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createApp, nextTick, type App } from 'vue'
import { createPinia, setActivePinia } from 'pinia'

const api = vi.hoisted(() => ({ vaultFlat: vi.fn() }))

vi.mock('@/api/modules/vault', async (importOriginal) => {
  const mod = (await importOriginal()) as Record<string, unknown>
  return {
    ...mod,
    vaultFlat: api.vaultFlat,
    vaultStatus: vi.fn(async () => ({
      exists: true,
      unlocked: true,
      expires: Math.floor(Date.now() / 1000) + 3600,
    })),
    vaultLs: vi.fn(async () => []),
    vaultSeriesList: vi.fn(async () => ({ items: [] })),
    vaultRoots: vi.fn(async () => ({ roots: [] })),
    vaultMigrate: vi.fn(async () => ({ files: 0 })),
  }
})

import VaultView from './VaultView.vue'

interface FlatItem {
  name: string
}

function flatResp(name: string) {
  return {
    items: [{ name, path: `/v/${name}`, isDir: false, size: 10, mtime: 1 }],
    total: 1,
    counts: { dirs: 0, files: 1, bytes: 10, kinds: {} },
  }
}

function namesOf(st: Record<string, unknown>): string[] {
  return (st.serverFlat as FlatItem[]).map((e) => e.name)
}

describe('VaultView N2-W-3：loadFlat 的 load-more / reset 竞态', () => {
  let app: App | null = null

  beforeEach(() => {
    localStorage.clear()
    localStorage.setItem('linnas_vault_token', 't')
    setActivePinia(createPinia())
    api.vaultFlat.mockReset()
    api.vaultFlat.mockResolvedValue(flatResp('init'))
  })

  afterEach(() => {
    app?.unmount()
    app = null
    document.body.innerHTML = ''
    localStorage.clear()
    vi.clearAllMocks()
  })

  async function mountView(): Promise<Record<string, unknown>> {
    const el = document.createElement('div')
    document.body.appendChild(el)
    app = createApp(VaultView)
    app.use(createPinia())
    app.mount(el)
    await nextTick()
    await new Promise((r) => setTimeout(r, 30))
    await nextTick()
    return (app as unknown as { _instance: { setupState: Record<string, unknown> } })._instance
      .setupState
  }

  it('reset 成功后旧 load-more 响应晚到：不得把旧页追加进新结果，也不得覆盖 counts', async () => {
    const st = await mountView()
    expect(namesOf(st)).toEqual(['init'])
    api.vaultFlat.mockReset()

    let resolveOld: (v: unknown) => void = () => {}
    let resolveNew: (v: unknown) => void = () => {}
    api.vaultFlat
      .mockImplementationOnce(() => new Promise((r) => (resolveOld = r)))
      .mockImplementationOnce(() => new Promise((r) => (resolveNew = r)))

    const loadFlat = st.loadFlat as (reset?: boolean) => Promise<void>
    const pOld = loadFlat(false)
    expect((api.vaultFlat.mock.calls[0][1] as { offset: number }).offset).toBe(1)
    const pNew = loadFlat(true)
    expect((api.vaultFlat.mock.calls[1][1] as { offset: number }).offset).toBe(0)

    // 新 reset 的响应先回来：新结果就位
    resolveNew(flatResp('new'))
    await pNew
    expect(namesOf(st)).toEqual(['new'])

    // 旧 load-more 的响应这时才到：必须被丢弃
    resolveOld(flatResp('old'))
    await pOld
    expect(namesOf(st)).toEqual(['new'])
    expect((st.flatCounts as { files: number }).files).toBe(1)
    expect(st.flatTotal).toBe(1)
    expect(st.flatOffset).toBe(1)
    expect(st.flatLoading).toBe(false)
    expect(st.flatLoadingMore).toBe(false)
  })

  it('旧 load-more 响应先到：作废后不影响随后到达的 reset 结果', async () => {
    const st = await mountView()
    api.vaultFlat.mockReset()

    let resolveOld: (v: unknown) => void = () => {}
    let resolveNew: (v: unknown) => void = () => {}
    api.vaultFlat
      .mockImplementationOnce(() => new Promise((r) => (resolveOld = r)))
      .mockImplementationOnce(() => new Promise((r) => (resolveNew = r)))

    const loadFlat = st.loadFlat as (reset?: boolean) => Promise<void>
    const pOld = loadFlat(false)
    const pNew = loadFlat(true)

    resolveOld(flatResp('old'))
    await pOld
    expect(namesOf(st)).toEqual(['init']) // 旧响应作废，不动任何状态

    resolveNew(flatResp('new'))
    await pNew
    expect(namesOf(st)).toEqual(['new'])
    expect(st.flatLoading).toBe(false)
    expect(st.flatLoadingMore).toBe(false)
  })
})
