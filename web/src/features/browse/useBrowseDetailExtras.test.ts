import { describe, expect, it, vi } from 'vitest'
import { createDirCountLoader } from './useBrowseDetailExtras'

describe('createDirCountLoader', () => {
  it('按路径缓存:同一文件夹重复选中只请求一次', async () => {
    const info = vi.fn().mockResolvedValue({ files: 3, dirs: 2 })
    const loader = createDirCountLoader({ info })
    await expect(loader.get('/lib/a')).resolves.toBe(5)
    await expect(loader.get('/lib/a')).resolves.toBe(5)
    expect(info).toHaveBeenCalledTimes(1)
    expect(loader.peek('/lib/a')).toBe(5)
  })

  it('并发请求同一路径时复用 inflight 请求', async () => {
    let resolve!: (v: { files: number; dirs: number }) => void
    const info = vi.fn(() => new Promise<{ files: number; dirs: number }>((r) => (resolve = r)))
    const loader = createDirCountLoader({ info })
    const a = loader.get('/lib/b')
    const b = loader.get('/lib/b')
    expect(info).toHaveBeenCalledTimes(1)
    resolve({ files: 1, dirs: 1 })
    await expect(Promise.all([a, b])).resolves.toEqual([2, 2])
  })

  it('TTL 过期后重新请求,invalidate 可立即失效', async () => {
    let t = 1000
    const info = vi.fn().mockResolvedValueOnce({ files: 1, dirs: 0 }).mockResolvedValueOnce({ files: 4, dirs: 0 }).mockResolvedValueOnce({ files: 9, dirs: 0 })
    const loader = createDirCountLoader({ info, ttlMs: 100, now: () => t })
    await expect(loader.get('/lib/c')).resolves.toBe(1)
    t += 50
    await expect(loader.get('/lib/c')).resolves.toBe(1)
    expect(info).toHaveBeenCalledTimes(1)
    t += 60
    await expect(loader.get('/lib/c')).resolves.toBe(4)
    loader.invalidate('/lib/c')
    await expect(loader.get('/lib/c')).resolves.toBe(9)
    expect(info).toHaveBeenCalledTimes(3)
  })
})