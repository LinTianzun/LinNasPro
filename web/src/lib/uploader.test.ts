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

  it('背压:pending 队列满员后新文件直接标错,不无限排队', async () => {
    // init 永不返回:被 pump 领走的 3 个任务停在 uploading,pending 不再被排空。
    fetchMock = () => new Promise(() => {})
    const engine = new UploadEngine(() => {})
    engine.add(Array.from({ length: 100 }, (_, i) => fakeFile(64, `f${i}.bin`)), '/lib1')
    await new Promise((r) => setTimeout(r, 20)) // 等 pump 领走 3 个(running 上限)
    expect(engine.snapshot().filter((t) => t.status === 'uploading').length).toBe(3)

    // pending 97 → 再添 50:前 3 个补满到 100,其余 47 个直接标错。
    const ids = engine.add(Array.from({ length: 50 }, (_, i) => fakeFile(64, `g${i}.bin`)), '/lib1')
    const snap = engine.snapshot()
    const errored = snap.filter((t) => t.status === 'error')
    expect(errored.length).toBe(47)
    expect(errored[0]?.error).toContain('上传队列已满')
    expect(snap.filter((t) => t.status === 'pending').length).toBe(100)
    expect(ids.length).toBe(50)
  })
})

describe('上传并发数动态跟随服务端设置', () => {
  it('调高立即起更多排队任务,调低后新任务按新上限排队', async () => {
    // init 永不返回 → 领走的任务停在 uploading,方便数并发。
    fetchMock = () => new Promise(() => {})
    const engine = new UploadEngine(() => {})
    engine.setConcurrency(1)
    engine.add(Array.from({ length: 4 }, (_, i) => fakeFile(64, `c${i}.bin`)), '/lib1')
    await new Promise((r) => setTimeout(r, 20))
    expect(engine.snapshot().filter((t) => t.status === 'uploading')).toHaveLength(1)

    engine.setConcurrency(3)
    await new Promise((r) => setTimeout(r, 20))
    expect(engine.snapshot().filter((t) => t.status === 'uploading')).toHaveLength(3)
    expect(engine.getConcurrency()).toBe(3)

    // 非法值不把队列卡死
    engine.setConcurrency(0)
    expect(engine.getConcurrency()).toBe(1)
  })
})
