// uploader 引擎单测:用受控的 fetch 打桩验证完整流程 / 暂停续传 / 409 偏移对齐。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { UploadEngine } from './uploader'
import { CHUNK_SIZE } from '@/api/modules/upload'

type FetchMock = (url: string, init?: RequestInit) => Promise<{ ok: boolean; status: number; text: () => Promise<string> }>

function jsonResponse(status: number, body: unknown): { ok: boolean; status: number; text: () => Promise<string> } {
  return { ok: status >= 200 && status < 300, status, text: async () => JSON.stringify(body) }
}

/** 构造一个假 File(不真占内存:用 Blob 切片即可)。 */
function fakeFile(size: number, name = 'a.bin'): File {
  return new File([new ArrayBuffer(size)], name)
}

let fetchMock: FetchMock

beforeEach(() => {
  vi.stubGlobal('fetch', (url: string, init?: RequestInit) => fetchMock(String(url), init))
})
afterEach(() => {
  vi.unstubAllGlobals()
})

describe('UploadEngine', () => {
  it('完整流程:两个分块上传并完成', async () => {
    const size = CHUNK_SIZE + 1024 // 6 MiB → 2 块
    const file = fakeFile(size)
    let uploaded = 0
    fetchMock = (url) => {
      if (url.includes('/api/upload/init')) return Promise.resolve(jsonResponse(200, { uploadId: 'u1', received: 0, chunkSize: CHUNK_SIZE }))
      if (url.includes('/api/upload/chunk')) {
        const offset = Number(new URLSearchParams(url.split('?')[1]).get('offset'))
        uploaded = offset + (size - offset >= CHUNK_SIZE ? CHUNK_SIZE : size - offset)
        return Promise.resolve(jsonResponse(200, { received: uploaded }))
      }
      if (url.includes('/api/upload/complete')) return Promise.resolve(jsonResponse(200, { vpath: '/lib1/a.bin', name: 'a.bin' }))
      throw new Error('unexpected ' + url)
    }

    const engine = new UploadEngine(() => {})
    engine.add([file], '/lib1')
    await vi.waitFor(
      () => {
        const t = engine.get('t1')
        expect(t?.status).toBe('done')
      },
      { timeout: 3000 },
    )
    expect(engine.get('t1')?.received).toBe(size)
  })

  it('暂停后可恢复续传', async () => {
    const size = CHUNK_SIZE + 1024
    const file = fakeFile(size)
    // 第二块用受控 promise:先挂起,让测试暂停,再放行
    let releaseChunk2: (() => void) | null = null
    const chunk2Gate = new Promise<void>((r) => (releaseChunk2 = r))
    fetchMock = (url) => {
      if (url.includes('/api/upload/init')) return Promise.resolve(jsonResponse(200, { uploadId: 'u1', received: 0, chunkSize: CHUNK_SIZE }))
      if (url.includes('/api/upload/chunk')) {
        const offset = Number(new URLSearchParams(url.split('?')[1]).get('offset'))
        if (offset === 0) return Promise.resolve(jsonResponse(200, { received: CHUNK_SIZE }))
        // 第二块:等待放行
        return chunk2Gate.then(() => jsonResponse(200, { received: size }))
      }
      if (url.includes('/api/upload/complete')) return Promise.resolve(jsonResponse(200, { vpath: '/lib1/a.bin', name: 'a.bin' }))
      throw new Error('unexpected ' + url)
    }

    const engine = new UploadEngine(() => {})
    engine.add([file], '/lib1')
    await vi.waitFor(() => expect(engine.get('t1')?.received).toBe(CHUNK_SIZE), { timeout: 3000 })
    engine.pause('t1')
    expect(engine.get('t1')?.status).toBe('paused')

    releaseChunk2!() // 即使放行,已暂停的任务也不应继续
    await new Promise((r) => setTimeout(r, 80))
    expect(engine.get('t1')?.status).toBe('paused')

    engine.resume('t1')
    await vi.waitFor(() => expect(engine.get('t1')?.status).toBe('done'), { timeout: 3000 })
    expect(engine.get('t1')?.received).toBe(size)
  })

  it('409 偏移不匹配时向服务端对齐后继续', async () => {
    const size = CHUNK_SIZE + 1024
    const file = fakeFile(size)
    fetchMock = (url) => {
      if (url.includes('/api/upload/init')) return Promise.resolve(jsonResponse(200, { uploadId: 'u1', received: 0, chunkSize: CHUNK_SIZE }))
      if (url.includes('/api/upload/chunk')) {
        const offset = Number(new URLSearchParams(url.split('?')[1]).get('offset'))
        if (offset === 0) return Promise.resolve(jsonResponse(409, { error: 'offset 不匹配,期望 5242880' }))
        return Promise.resolve(jsonResponse(200, { received: size }))
      }
      if (url.includes('/api/upload/status')) return Promise.resolve(jsonResponse(200, { received: CHUNK_SIZE, size, chunkSize: CHUNK_SIZE, done: false }))
      if (url.includes('/api/upload/complete')) return Promise.resolve(jsonResponse(200, { vpath: '/lib1/a.bin', name: 'a.bin' }))
      throw new Error('unexpected ' + url)
    }

    const engine = new UploadEngine(() => {})
    engine.add([file], '/lib1')
    await vi.waitFor(() => expect(engine.get('t1')?.status).toBe('done'), { timeout: 3000 })
    expect(engine.get('t1')?.received).toBe(size)
  })
})
