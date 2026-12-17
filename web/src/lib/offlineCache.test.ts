import { beforeEach, describe, expect, it } from 'vitest'
import { OfflineCache } from './offlineCache'

/** 内存 Storage 实现(仅覆盖 OfflineCache 用到的方法)。 */
class MemoryStorage implements Storage {
  private map = new Map<string, string>()
  get length(): number {
    return this.map.size
  }
  clear(): void {
    this.map.clear()
  }
  getItem(key: string): string | null {
    return this.map.has(key) ? (this.map.get(key) as string) : null
  }
  key(index: number): string | null {
    return Array.from(this.map.keys())[index] ?? null
  }
  removeItem(key: string): void {
    this.map.delete(key)
  }
  setItem(key: string, value: string): void {
    this.map.set(key, value)
  }
}

let storage: MemoryStorage
beforeEach(() => {
  storage = new MemoryStorage()
})

describe('OfflineCache 基本读写', () => {
  it('写入后可读回值与时间戳', () => {
    const t = 1000
    const c = new OfflineCache({ storage, now: () => t })
    expect(c.write('dir:/lib1/a', { entries: [1, 2, 3] })).toBe(true)
    const rec = c.read<{ entries: number[] }>('dir:/lib1/a')
    expect(rec).not.toBeNull()
    expect(rec!.value.entries).toEqual([1, 2, 3])
    expect(rec!.at).toBe(1000)
  })

  it('未命中的 key 返回 null,has 报 false', () => {
    const c = new OfflineCache({ storage })
    expect(c.read('nope')).toBeNull()
    expect(c.has('nope')).toBe(false)
  })

  it('remove / clear 清除数据与索引', () => {
    const c = new OfflineCache({ storage })
    c.write('a', 1)
    c.write('b', 2)
    c.remove('a')
    expect(c.has('a')).toBe(false)
    expect(c.has('b')).toBe(true)
    c.clear()
    expect(c.has('b')).toBe(false)
    expect(storage.length).toBe(0)
  })

  it('removePrefix 按 key 前缀批量失效,不误伤其它前缀(W-03)', () => {
    const c = new OfflineCache({ storage })
    c.write('trash|q=', { rows: [1] })
    c.write('trash|q=春', { rows: [2] })
    c.write('favorites|q=', { rows: [3] })
    c.write('collections|q=', { rows: [4] })
    c.removePrefix('trash|')
    expect(c.has('trash|q=')).toBe(false)
    expect(c.has('trash|q=春')).toBe(false)
    expect(c.has('favorites|q=')).toBe(true)
    expect(c.has('collections|q=')).toBe(true)
    // 索引也同步收缩:读回 favorites 仍命中,且索引里没有 trash 残留
    expect(c.read<{ rows: number[] }>('favorites|q=')?.value.rows).toEqual([3])
    expect(c.entries().some((m) => m.key.startsWith('trash|'))).toBe(false)
  })

  it('注入 null storage 时全部降级为 no-op,不抛异常', () => {
    const c = new OfflineCache({ storage: null })
    expect(c.write('a', 1)).toBe(false)
    expect(c.read('a')).toBeNull()
    expect(() => c.clear()).not.toThrow()
  })
})

describe('OfflineCache LRU 淘汰', () => {
  it('超过 maxEntries 时淘汰最久未访问的 key', () => {
    let t = 0
    const c = new OfflineCache({ storage, maxEntries: 3, now: () => ++t })
    c.write('k1', 'v1') // access 1
    c.write('k2', 'v2') // access 2
    c.write('k3', 'v3') // access 3
    c.read('k1') // 刷新 k1 -> access 4
    c.write('k4', 'v4') // access 5,应淘汰最久的 k2
    expect(c.has('k2')).toBe(false)
    expect(c.has('k1')).toBe(true)
    expect(c.has('k3')).toBe(true)
    expect(c.has('k4')).toBe(true)
    expect(c.entries()).toHaveLength(3)
  })

  it('单条超过 maxBytesPerEntry 直接拒绝写入', () => {
    const c = new OfflineCache({ storage, maxBytesPerEntry: 20 })
    const big = 'x'.repeat(100)
    expect(c.write('big', big)).toBe(false)
    expect(c.has('big')).toBe(false)
  })

  it('总大小超过 maxTotalBytes 时从最旧开始淘汰', () => {
    let t = 0
    // 每条约 20+ 字节;上限 60 只能放 ~2 条
    const c = new OfflineCache({ storage, maxTotalBytes: 60, now: () => ++t })
    c.write('a', 'aaaa')
    c.write('b', 'bbbb')
    c.write('c', 'cccc')
    const keys = c.entries().map((m) => m.key)
    expect(keys).toContain('c')
    const total = c.entries().reduce((s, m) => s + m.size, 0)
    expect(total).toBeLessThanOrEqual(60)
  })
})

describe('OfflineCache 索引健壮性', () => {
  it('索引损坏时读取返回 null,后续写入可自愈', () => {
    storage.setItem('lnp:offline:__index__', '{not json')
    const c = new OfflineCache({ storage })
    expect(c.entries()).toEqual([])
    expect(c.write('a', 1)).toBe(true)
    expect(c.read('a')).not.toBeNull()
  })
})
