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
 * 保险箱视频先直链、失败再转码(Web 侧)。
 *
 * 直链(/api/vault/raw)按块解密 + Range,Chrome 能直接解码的 H.264/MP4 应当秒开。
 * 之前一进播放就先 /api/vault/temp 整文件导出:5GB 的文件要等 5 分钟才起播,
 * 连能直链播的也要白等。现在 VaultView 直接 player.play(直链),只有 PlayerModal
 * 收到 video error(HEVC / AVI / WMV / RMVB / 多帧 MKV 等)才导出临时源转码。
 */
describe('VaultView 保险箱视频:先直链播放,不阻塞等导出', () => {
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

  it('进入播放立刻打开直链,不调用整文件导出', async () => {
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
    await nextTick()

    expect(api.vaultTranscodeUrl).not.toHaveBeenCalled()
    expect(player.open).toBe(true)
    expect(player.list.map((it) => it.path)).toEqual(['/v/a.mkv', '/v/b.avi'])
    expect(player.index).toBe(1)
    expect(player.list[1].src).toContain('/api/vault/raw')
    expect(player.list[1].src ?? '').not.toContain('/api/stream')
  })

  it('系列连续播放入口同样走直链', async () => {
    api.vaultLs.mockResolvedValue([videoEntry('a.mp4')])
    const st = await mountView()
    const player = usePlayerStore()

    enter(st, videoEntry('a.mp4'))
    await nextTick()

    expect(api.vaultTranscodeUrl).not.toHaveBeenCalled()
    expect(player.open).toBe(true)
    expect(player.list[0].src).toContain('/api/vault/raw')
  })

  it('PlayerModal 的 video error 兜底必须接入保险箱导出', async () => {
    // 源码级护栏:直链出错后要能在播放器里改走 /api/vault/temp → /api/stream?force=1。
    const fs = await import('node:fs')
    const path = await import('node:path')
    const src = fs.readFileSync(
      path.resolve(process.cwd(), 'src/features/player/PlayerModal.vue'),
      'utf8',
    )
    expect(src).toContain("import { vaultTranscodeUrl } from '@/api/modules/vault'")
    expect(src).toContain('tryVaultRawFallback()')
    expect(src).toContain("item.src.includes('/api/vault/raw')")
    // 2.5.78:导出改异步轮询,带进度回调与取消信号,切集/关窗时取消服务端任务。
    expect(src).toContain('vaultTranscodeUrl(vault.vt, item.path, {')
    expect(src).toContain('signal: ctrl?.signal')
    expect(src).toContain('正在导出临时源 ${p}%')
    expect(src).toContain('function cancelVaultExport')
    // 2.5.79:进度提示带「取消」动作(中止轮询 + 通知服务端取消),并展示排队位次/速率/ETA。
    expect(src).toContain("label: '取消'")
    expect(src).toContain('exportProgressSuffix(info)')
    expect(src).toContain('vaultExportCancelled')
    // 导出成功后换掉当前项的 src(带入当前清晰度档位),由 loadedmetadata 恢复进度续播。
    expect(src).toContain('player.list[idx] = { ...player.list[idx], src: withProfile }')
    // 2.5.80:保险箱接入清晰度/滤镜,切档走临时源 + profile 参数,原画切回直链。
    expect(src).toContain('async function switchVaultQuality')
    expect(src).toContain('async function exportVaultTempSource')
    expect(src).toContain('exportVaultTempSource(item, seq)')
  })
})