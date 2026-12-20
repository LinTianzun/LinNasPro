// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createApp, nextTick, type App } from 'vue'
import { createPinia, setActivePinia } from 'pinia'

const api = vi.hoisted(() => ({ vaultLs: vi.fn(), vaultTranscodeUrl: vi.fn() }))

vi.mock('@/api/modules/vault', async (importOriginal) => {
  const mod = (await importOriginal()) as Record<string, unknown>
  return {
    ...mod,
    vaultLs: api.vaultLs,
    vaultTranscodeUrl: api.vaultTranscodeUrl,
    vaultStatus: vi.fn(async () => ({
      exists: true,
      unlocked: true,
      expires: Math.floor(Date.now() / 1000) + 3600,
    })),
    vaultSeriesList: vi.fn(async () => ({ items: [] })),
    vaultRoots: vi.fn(async () => ({ roots: [] })),
    vaultMigrate: vi.fn(async () => ({ files: 0 })),
  }
})

import VaultView from './VaultView.vue'
import { usePlayerStore } from '@/stores/player'

/**
 * 保险箱视频转码兜底(Web 侧)。
 *
 * 直链(/api/vault/raw)只发原生字节,浏览器解不了的容器(HEVC / AVI / WMV / RMVB /
 * 盘点多帧 MKV)必然播不出来。进入播放前必须先把文件导出成一次性临时地址并改走
 * /api/stream?force=1;导出失败时退回直链(与修复前行为一致,不能卡住播放)。
 */
describe('VaultView 保险箱视频:进入播放前接上转码兜底', () => {
  let app: App | null = null

  beforeEach(() => {
    localStorage.clear()
    localStorage.setItem('linnas_vault_token', 't')
    setActivePinia(createPinia())
    api.vaultLs.mockReset()
    api.vaultTranscodeUrl.mockReset()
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

  function enter(st: Record<string, unknown>, e: Record<string, unknown>) {
    ;(st.enter as (v: unknown) => void)(e)
  }

  function videoEntry(name: string) {
    return { name, path: `/v/${name}`, isDir: false, size: 1024, mtime: 1 }
  }

  it('导出成功:播放项换成 /api/stream?vpath=<临时地址>&force=1', async () => {
    api.vaultLs.mockResolvedValue([
      videoEntry('a.mkv'),
      videoEntry('b.avi'),
      { name: 'pic.jpg', path: '/v/pic.jpg', isDir: false, size: 1, mtime: 1 },
    ])
    api.vaultTranscodeUrl.mockResolvedValue(
      '/api/stream?vpath=' + encodeURIComponent('/api/temp?sid=abc') + '&force=1',
    )
    const st = await mountView()
    const player = usePlayerStore()

    enter(st, videoEntry('b.avi'))
    await new Promise((r) => setTimeout(r, 10))

    expect(api.vaultTranscodeUrl).toHaveBeenCalledWith(expect.any(String), '/v/b.avi')
    expect(player.open).toBe(true)
    expect(player.list.map((it) => it.path)).toEqual(['/v/a.mkv', '/v/b.avi'])
    expect(player.index).toBe(1)
    expect(player.list[1].src).toContain('/api/stream?vpath=')
    expect(player.list[1].src).toContain('force=1')
    // 其它条目保持直链,不被顺手改成同一条临时地址
    expect(player.list[0].src).not.toBe(player.list[1].src)
  })

  it('导出失败:退回直链播放,不阻塞', async () => {
    api.vaultLs.mockResolvedValue([videoEntry('a.mkv')])
    api.vaultTranscodeUrl.mockResolvedValue('')
    const st = await mountView()
    const player = usePlayerStore()

    enter(st, videoEntry('a.mkv'))
    await new Promise((r) => setTimeout(r, 10))

    expect(player.open).toBe(true)
    expect(player.list[0].path).toBe('/v/a.mkv')
    expect(player.list[0].src ?? '').not.toContain('/api/stream')
    expect(player.list[0].src).toContain('/api/vault/raw')
  })

  it('连续点两个视频:只认最后一次,先发起的导出结果被丢弃', async () => {
    api.vaultLs.mockResolvedValue([videoEntry('a.mkv'), videoEntry('b.avi')])
    let resolveFirst: (v: string) => void = () => {}
    api.vaultTranscodeUrl
      .mockImplementationOnce(() => new Promise<string>((r) => (resolveFirst = r)))
      .mockResolvedValueOnce('/api/stream?vpath=%2Fapi%2Ftemp%3Fsid%3Dsecond&force=1')
    const st = await mountView()
    const player = usePlayerStore()

    enter(st, videoEntry('a.mkv'))
    enter(st, videoEntry('b.avi'))
    await new Promise((r) => setTimeout(r, 10))
    expect(player.index).toBe(1)

    // 早先那次导出这时才完成,不得把播放项改回 a.mkv
    resolveFirst('/api/stream?vpath=%2Fapi%2Ftemp%3Fsid%3Dfirst&force=1')
    await new Promise((r) => setTimeout(r, 10))
    expect(player.index).toBe(1)
    expect(player.list[1].path).toBe('/v/b.avi')
    expect(player.list[1].src).toContain('sid%3Dsecond')
  })
})
