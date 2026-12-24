import { afterEach, describe, expect, it, vi } from 'vitest'
import { setAuthBridge } from '../client'
import { downloadServerUpdate, serverUpdate } from './system'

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