// 离线展示用的 localStorage 缓存:按 key 存最近一次成功结果,带时间戳,LRU 淘汰。
//
// 约束(见任务要求):最多 30 个 key、单条 ≤1MB、总量有上限。超限时按“最近最少访问”
// 淘汰,而不是静默丢新数据。storage 可注入(测试用内存实现),`localStorage` 不可用时
// 全部降级为 no-op,绝不让缓存层把页面拖垮。

/** 一条缓存记录的元信息(存在索引里,避免每次读取都反序列化正文)。 */
export interface CacheMeta {
  key: string
  /** 正文字节大小(以序列化后的字符串长度近似)。 */
  size: number
  /** 写入时间戳。 */
  at: number
  /** 最近一次读取/写入时间戳,LRU 依据。 */
  access: number
}

export interface CacheRecord<T> {
  value: T
  at: number
}

export interface OfflineCacheOptions {
  /** 注入的存储后端;默认用 localStorage(不可用时为 null)。 */
  storage?: Storage | null
  /** 所有 key 的前缀,避免与主题/偏好等其它 localStorage 项冲突。 */
  keyPrefix?: string
  /** 最多保留多少个 key。 */
  maxEntries?: number
  /** 单条最大字节数,超过则不缓存(避免一条巨大目录挤掉其它)。 */
  maxBytesPerEntry?: number
  /** 所有条目总字节上限。 */
  maxTotalBytes?: number
  /** 时间源,便于测试。 */
  now?: () => number
}

const DEFAULT_PREFIX = 'lnp:offline'
const DEFAULT_MAX_ENTRIES = 30
const DEFAULT_MAX_BYTES_PER_ENTRY = 1_000_000 // 1MB
const DEFAULT_MAX_TOTAL_BYTES = 6_000_000 // 6MB
const INDEX_SUFFIX = ':__index__'
const DATA_SUFFIX = ':d:'

function defaultStorage(): Storage | null {
  try {
    if (typeof localStorage !== 'undefined' && localStorage) return localStorage
  } catch {
    /* 隐私模式等可能抛异常 */
  }
  return null
}

export class OfflineCache {
  private readonly storage: Storage | null
  private readonly prefix: string
  private readonly maxEntries: number
  private readonly maxBytesPerEntry: number
  private readonly maxTotalBytes: number
  private readonly now: () => number

  constructor(opts: OfflineCacheOptions = {}) {
    this.storage = opts.storage !== undefined ? opts.storage : defaultStorage()
    this.prefix = opts.keyPrefix ?? DEFAULT_PREFIX
    this.maxEntries = opts.maxEntries && opts.maxEntries > 0 ? opts.maxEntries : DEFAULT_MAX_ENTRIES
    this.maxBytesPerEntry =
      opts.maxBytesPerEntry && opts.maxBytesPerEntry > 0 ? opts.maxBytesPerEntry : DEFAULT_MAX_BYTES_PER_ENTRY
    this.maxTotalBytes =
      opts.maxTotalBytes && opts.maxTotalBytes > 0 ? opts.maxTotalBytes : DEFAULT_MAX_TOTAL_BYTES
    this.now = opts.now ?? (() => Date.now())
  }

  private get indexKey(): string {
    return `${this.prefix}${INDEX_SUFFIX}`
  }

  private dataKey(key: string): string {
    return `${this.prefix}${DATA_SUFFIX}${key}`
  }

  /** 读取索引;损坏或缺失时返回空数组。 */
  private readIndex(): CacheMeta[] {
    if (!this.storage) return []
    try {
      const raw = this.storage.getItem(this.indexKey)
      if (!raw) return []
      const parsed = JSON.parse(raw) as unknown
      if (!Array.isArray(parsed)) return []
      return parsed.filter(
        (m): m is CacheMeta =>
          !!m && typeof m === 'object' && typeof (m as CacheMeta).key === 'string',
      )
    } catch {
      return []
    }
  }

  private writeIndex(metas: CacheMeta[]): void {
    if (!this.storage) return
    try {
      this.storage.setItem(this.indexKey, JSON.stringify(metas))
    } catch {
      /* 配额满等:放弃写索引,下一次 LRU 会重建 */
    }
  }

  /** 所有已缓存 key 的元信息(按最近访问从新到旧)。 */
  entries(): CacheMeta[] {
    return this.readIndex().sort((a, b) => b.access - a.access)
  }

  has(key: string): boolean {
    return this.readIndex().some((m) => m.key === key)
  }

  /**
   * 读取缓存。命中会刷新 LRU 访问时间。
   * 反序列化失败(存储被手工改坏)视作未命中。
   */
  read<T>(key: string): CacheRecord<T> | null {
    if (!this.storage) return null
    try {
      const raw = this.storage.getItem(this.dataKey(key))
      if (!raw) return null
      const payload = JSON.parse(raw) as { value?: T; at?: number }
      const at = typeof payload.at === 'number' ? payload.at : 0
      // 刷新访问时间(仅在索引里已有该 key 时)
      const metas = this.readIndex()
      const meta = metas.find((m) => m.key === key)
      if (meta) {
        meta.access = this.now()
        this.writeIndex(metas)
      }
      return { value: payload.value as T, at }
    } catch {
      return null
    }
  }

  /**
   * 写入缓存。单条超 1MB 直接放弃(返回 false)。
   * 写完后按 maxEntries / maxTotalBytes 做 LRU 淘汰(淘汰最久未访问的)。
   */
  write<T>(key: string, value: T): boolean {
    if (!this.storage) return false
    const at = this.now()
    let json: string
    try {
      json = JSON.stringify({ value, at })
    } catch {
      return false
    }
    const size = json.length
    if (size > this.maxBytesPerEntry) return false

    const metas = this.readIndex().filter((m) => m.key !== key)
    metas.push({ key, size, at, access: at })
    // LRU:按访问时间从旧到新淘汰,直到满足「条数」与「总大小」两个上限。
    metas.sort((a, b) => a.access - b.access)
    let total = metas.reduce((sum, m) => sum + m.size, 0)
    while (metas.length > this.maxEntries || total > this.maxTotalBytes) {
      const victim = metas.shift()
      if (!victim) break
      total -= victim.size
      try {
        this.storage.removeItem(this.dataKey(victim.key))
      } catch {
        /* ignore */
      }
      // 新写入的条目也会被淘汰(极端情况下比旧条目还大,但已受单条上限保护)
      if (victim.key === key) {
        this.writeIndex(metas)
        return false
      }
    }
    try {
      this.storage.setItem(this.dataKey(key), json)
    } catch {
      return false
    }
    this.writeIndex(metas)
    return true
  }

  remove(key: string): void {
    if (!this.storage) return
    try {
      this.storage.removeItem(this.dataKey(key))
      this.writeIndex(this.readIndex().filter((m) => m.key !== key))
    } catch {
      /* ignore */
    }
  }

  /** 按 key 前缀批量删除(如写操作后按 scope 前缀失效整个聚合范围的离线兜底)。 */
  removePrefix(prefix: string): void {
    if (!this.storage) return
    const metas = this.readIndex()
    const kept: CacheMeta[] = []
    for (const m of metas) {
      if (m.key.startsWith(prefix)) {
        try {
          this.storage.removeItem(this.dataKey(m.key))
        } catch {
          /* ignore */
        }
      } else {
        kept.push(m)
      }
    }
    if (kept.length !== metas.length) {
      try {
        this.writeIndex(kept)
      } catch {
        /* ignore */
      }
    }
  }

  clear(): void {
    if (!this.storage) return
    const metas = this.readIndex()
    for (const m of metas) {
      try {
        this.storage.removeItem(this.dataKey(m.key))
      } catch {
        /* ignore */
      }
    }
    try {
      this.storage.removeItem(this.indexKey)
    } catch {
      /* ignore */
    }
  }
}
