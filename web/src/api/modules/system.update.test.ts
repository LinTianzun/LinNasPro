import { afterEach, describe, expect, it, vi } from 'vitest'
import { setAuthBridge } from '../client'
import {
  applyServerUpdate,
  cleanupServerReleases,
  downloadServerUpdate,
  rollbackServerUpdate,
  serverUpdate,
  ServerUpdateDownloadSession,
} from './system'

afterEach(() => {
  vi.unstubAllGlobals()
  setAuthBridge({ getToken: () => null, onUnauthorized: () => {} })
})

describe('serverUpdate', () => {
  it('默认请求不带 refresh，手动刷新带 refresh=1，并走 X-Token', async () => {
    const payload = {
      currentVersion: '2.0.73',
      latestVersion: '2.0.74',
      hasUpdate: true,
      source: 'local',
      downloadUrl: '/api/app/server?file=linNasPro-server-2.0.74-windows-amd64.exe',
      fileName: 'linNasPro-server-2.0.74-windows-amd64.exe',
    }
    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(
        new Response(JSON.stringify(payload), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }),
      ),
    )
    vi.stubGlobal('fetch', fetchMock)
    setAuthBridge({ getToken: () => 'tok-123', onUnauthorized: () => {} })

    const res = await serverUpdate(false)
    expect(res.hasUpdate).toBe(true)
    expect(res.source).toBe('local')
    expect(String(fetchMock.mock.calls[0][0])).toBe('/api/app/server-version')
    const headers0 = fetchMock.mock.calls[0][1].headers as Record<string, string>
    expect(headers0['X-Token']).toBe('tok-123')

    await serverUpdate(true)
    expect(String(fetchMock.mock.calls[1][0])).toBe('/api/app/server-version?refresh=1')
  })
})

describe('downloadServerUpdate', () => {
  it('流式读取字节、解析文件名并把进度回报给调用方', async () => {
    const body = new Uint8Array([0x4d, 0x5a, 1, 2, 3, 4])
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(body.slice(0, 3))
        controller.enqueue(body.slice(3))
        controller.close()
      },
    })
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(stream, {
          status: 200,
          headers: {
            'Content-Length': String(body.length),
            'Content-Disposition': "attachment; filename*=UTF-8''linNasPro-server-2.0.74-windows-amd64.exe",
          },
        }),
      ),
    )
    const progress: number[] = []
    const res = await downloadServerUpdate('/api/app/server?file=x', (loaded) => progress.push(loaded))
    expect(new Uint8Array(await res.blob.arrayBuffer())).toEqual(body)
    expect(res.fileName).toBe('linNasPro-server-2.0.74-windows-amd64.exe')
    expect(res.bytes).toBe(6)
    expect(progress).toEqual([3, 6])
  })

  it('服务端返回 JSON 错误时抛出可读消息', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ error: '服务端安装包不存在: x.exe' }), {
          status: 404,
          headers: { 'Content-Type': 'application/json' },
        }),
      ),
    )
    await expect(downloadServerUpdate('/api/app/server?file=x.exe')).rejects.toThrow('服务端安装包不存在')
  })
})

describe('serverUpdate beta 与更新治理接口', () => {
  it('抢先通道带 channel=beta，刷新与通道可同时携带', async () => {
    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(new Response(JSON.stringify({ hasUpdate: false, source: 'none' }), { status: 200 })),
    )
    vi.stubGlobal('fetch', fetchMock)
    await serverUpdate(false, 'stable')
    expect(String(fetchMock.mock.calls[0][0])).toBe('/api/app/server-version')
    await serverUpdate(true, 'beta')
    expect(String(fetchMock.mock.calls[1][0])).toBe('/api/app/server-version?refresh=1&channel=beta')
  })

  it('应用/回滚/清理旧包都走 POST 且带 X-Token', async () => {
    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(new Response(JSON.stringify({ ok: true, message: 'ok' }), { status: 200 })),
    )
    vi.stubGlobal('fetch', fetchMock)
    setAuthBridge({ getToken: () => 'tok-9', onUnauthorized: () => {} })
    await applyServerUpdate('local', 'linNasPro-server-2.0.74-windows-amd64.exe')
    await rollbackServerUpdate()
    await cleanupServerReleases()
    const calls = fetchMock.mock.calls
    expect(String(calls[0][0])).toBe('/api/app/server/apply')
    expect(calls[0][1].method).toBe('POST')
    expect(JSON.parse(String(calls[0][1].body))).toEqual({ source: 'local', fileName: 'linNasPro-server-2.0.74-windows-amd64.exe' })
    expect((calls[0][1].headers as Record<string, string>)['X-Token']).toBe('tok-9')
    expect(String(calls[1][0])).toBe('/api/app/server/rollback')
    expect(String(calls[2][0])).toBe('/api/app/server/cleanup')
  })
})

describe('ServerUpdateDownloadSession', () => {
  const full = new Uint8Array([1, 2, 3, 4, 5, 6])

  function abortableFirstResponse(signal: AbortSignal): Response {
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(full.slice(0, 3))
        signal.addEventListener('abort', () => {
          try {
            controller.error(new DOMException('aborted', 'AbortError'))
          } catch {
            /* 流已关闭 */
          }
        })
      },
    })
    return new Response(stream, { status: 200, headers: { 'Content-Length': '6' } })
  }

  it('暂停保留已收字节，继续时带 Range 并从 206 追加，最终 SHA-256 与整包一致', async () => {
    const fetchMock = vi.fn().mockImplementation((_url: string, init: RequestInit) => {
      if (fetchMock.mock.calls.length === 1) {
        return Promise.resolve(abortableFirstResponse(init.signal as AbortSignal))
      }
      return Promise.resolve(
        new Response(full.slice(3), {
          status: 206,
          headers: {
            'Content-Length': '3',
            'Content-Range': 'bytes 3-5/6',
            'Content-Disposition': "attachment; filename*=UTF-8''linNasPro-server-2.0.74-windows-amd64.exe",
          },
        }),
      )
    })
    vi.stubGlobal('fetch', fetchMock)
    let markLoaded!: () => void
    const loaded3 = new Promise<void>((r) => {
      markLoaded = r
    })
    const events: Array<{ loaded: number; total: number; resumed: boolean }> = []
    const session = new ServerUpdateDownloadSession('/api/app/server?file=x', (loaded, total, resumed) => {
      events.push({ loaded, total, resumed })
      if (loaded === 3) markLoaded()
    })
    const first = session.start()
    await loaded3
    session.pause()
    await expect(first).rejects.toBeTruthy()
    expect(session.bytes).toBe(3)
    expect(session.isPaused).toBe(true)

    const done = await session.start()
    const secondHeaders = fetchMock.mock.calls[1][1].headers as Record<string, string>
    expect(secondHeaders.Range).toBe('bytes=3-')
    expect(new Uint8Array(await done.blob.arrayBuffer())).toEqual(full)
    expect(done.bytes).toBe(6)
    expect(done.fileName).toBe('linNasPro-server-2.0.74-windows-amd64.exe')
    expect(events[events.length - 1]).toEqual({ loaded: 6, total: 6, resumed: true })
  })

  it('服务端忽略 Range 返回 200 时自动归零重下，不拼接重复字节', async () => {
    const fetchMock = vi.fn().mockImplementation((_url: string, init: RequestInit) => {
      if (fetchMock.mock.calls.length === 1) {
        return Promise.resolve(abortableFirstResponse(init.signal as AbortSignal))
      }
      return Promise.resolve(new Response(full, { status: 200, headers: { 'Content-Length': '6' } }))
    })
    vi.stubGlobal('fetch', fetchMock)
    let markLoaded!: () => void
    const loaded3 = new Promise<void>((r) => {
      markLoaded = r
    })
    const session = new ServerUpdateDownloadSession('/api/app/server?file=x', (loaded) => {
      if (loaded === 3) markLoaded()
    })
    const first = session.start()
    await loaded3
    session.pause()
    await expect(first).rejects.toBeTruthy()
    const done = await session.start()
    expect(new Uint8Array(await done.blob.arrayBuffer())).toEqual(full)
    expect(done.bytes).toBe(6)
  })

  it('提供流式写入端时边收边写盘，校验通过后 commit，取消/失败 abort 不留半成品', async () => {
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(full.slice(0, 2))
        controller.enqueue(full.slice(2, 5))
        controller.enqueue(full.slice(5))
        controller.close()
      },
    })
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response(stream, { status: 200, headers: { 'Content-Length': '6' } })),
    )
    const written: number[] = []
    let resets = 0
    let commits = 0
    let aborts = 0
    const sink = {
      write: vi.fn(async (c: Uint8Array) => {
        written.push(...c)
      }),
      reset: vi.fn(async () => {
        written.length = 0
        resets++
      }),
      commit: vi.fn(async () => {
        commits++
      }),
      abort: vi.fn(async () => {
        aborts++
      }),
    }
    const session = new ServerUpdateDownloadSession('/api/app/server?file=x', undefined, sink)
    const done = await session.start()
    expect(done.streamed).toBe(true)
    expect(done.blob.size).toBe(0)
    expect(done.bytes).toBe(6)
    expect(written).toEqual([...full])
    expect(commits).toBe(0)
    await session.commitSink()
    expect(commits).toBe(1)
    expect(aborts).toBe(0)

    // 校验失败 / 取消：abort 写入端，不提交
    const stream2 = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(full.slice(0, 3))
        controller.close()
      },
    })
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response(stream2, { status: 200, headers: { 'Content-Length': '3' } })),
    )
    const failedSink = { ...sink, commit: vi.fn(async () => {}), abort: vi.fn(async () => { aborts++ }) }
    const s2 = new ServerUpdateDownloadSession('/api/app/server?file=x', undefined, failedSink)
    await s2.start()
    s2.cancel()
    await Promise.resolve()
    expect(aborts).toBeGreaterThanOrEqual(1)
    expect(failedSink.commit).not.toHaveBeenCalled()
    expect(resets).toBe(0)
  })
})