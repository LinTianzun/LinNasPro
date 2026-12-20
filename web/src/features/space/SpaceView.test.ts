// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createApp, nextTick, type App } from 'vue'
import { createPinia, setActivePinia } from 'pinia'

const mocks = vi.hoisted(() => {
  const listSpaceMessages = vi.fn()
  const conversations = vi.fn(async () => ({ items: [] }))
  return { listSpaceMessages, conversations }
})
vi.mock('@/api/modules/space', async (importOriginal) => {
  const mod = (await importOriginal()) as Record<string, unknown>
  return {
    ...mod,
    ...mocks,
    readCursor: vi.fn(async () => ({ unread: 0 })),
    spacePeers: vi.fn(async () => ({ accounts: [] })),
    openSpaceEvents: vi.fn(() => new Promise(() => {})),
    getSpaceStatus: vi.fn(async () => ({ unread: 0 })),
    markSpaceRead: vi.fn(async () => ({ unread: 0 })),
  }
})

import SpaceView from './SpaceView.vue'

async function flush(ms = 30) {
  await nextTick()
  await new Promise((r) => setTimeout(r, ms))
  await nextTick()
}

describe('SpaceView N2-W-1：同步恢复后清除 loadError', () => {
  let app: App | null = null

  afterEach(() => {
    app?.unmount()
    app = null
    document.body.innerHTML = ''
    vi.clearAllMocks()
  })

  it('pull 失败显示同步失败提示，下一次成功 pull 必须清掉它', async () => {
    // 收藏面板与消息区都会读消息列表：先给一个默认返回，再让本用例覆盖具体时序。
    mocks.listSpaceMessages.mockResolvedValue({ messages: [], latest: 0, total: 0 })
    mocks.listSpaceMessages.mockResolvedValueOnce({ messages: [], latest: 0, total: 0 })
    setActivePinia(createPinia())
    const el = document.createElement('div')
    document.body.appendChild(el)
    app = createApp(SpaceView)
    app.use(createPinia())
    app.mount(el)
    await flush()

    const st = (app as unknown as { _instance: { setupState: Record<string, unknown> } })._instance
      .setupState
    expect(st.loadError).toBe('')

    mocks.listSpaceMessages.mockRejectedValueOnce(new Error('offline'))
    await (st.pull as () => Promise<void>)()
    expect(st.syncState).toBe('offline')
    expect(st.loadError).toBe('消息同步失败,稍后自动重试')

    mocks.listSpaceMessages.mockResolvedValueOnce({ messages: [], latest: 0, total: 0 })
    await (st.pull as () => Promise<void>)()
    expect(st.syncState).toBe('idle')
    expect(st.loadError).toBe('')
  })
})
