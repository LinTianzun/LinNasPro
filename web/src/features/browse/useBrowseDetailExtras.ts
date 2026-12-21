// 详情面板的补充状态:文件夹「包含 N 项」异步统计 + 空态「操作」提示。
import { computed, ref, watch, type Ref } from 'vue'
import * as filesApi from '@/api/modules/files'
import type { LsEntry } from '@/api/modules/files'

export interface DirCountLoader {
  /** 同步读未过期缓存,命中时详情面板可立即显示数字,不再闪「—」。 */
  peek(vpath: string): number | undefined
  /** 命中缓存 / 并发去重 / 30s TTL,避免反复选中同一文件夹重复请求 /api/info。 */
  get(vpath: string): Promise<number>
  invalidate(vpath?: string): void
}

/**
 * 可独立测试的目录项数加载器。
 * 缓存按 vpath 存,同一次浏览会话里反复点选同一文件夹只请求一次;
 * 30s TTL 避免上传 / 新建 / 删除后长期显示旧数量。
 */
export function createDirCountLoader(options: {
  info?: (vpath: string) => Promise<{ files?: number; dirs?: number }>
  ttlMs?: number
  now?: () => number
} = {}): DirCountLoader {
  const load = options.info ?? ((vp: string) => filesApi.info(vp))
  const ttlMs = options.ttlMs ?? 30_000
  const now = options.now ?? (() => Date.now())
  const cache = new Map<string, { count: number; at: number }>()
  const inflight = new Map<string, Promise<number>>()

  function peek(vpath: string): number | undefined {
    const hit = cache.get(vpath)
    if (!hit) return undefined
    if (now() - hit.at > ttlMs) {
      cache.delete(vpath)
      return undefined
    }
    return hit.count
  }

  function get(vpath: string): Promise<number> {
    const cached = peek(vpath)
    if (cached !== undefined) return Promise.resolve(cached)
    const pending = inflight.get(vpath)
    if (pending) return pending
    let p: Promise<number>
    try {
      // 同步发起请求:同一 tick 内连续调用 get 也能命中 inflight,不会重复发。
      p = Promise.resolve(load(vpath))
        .then((info) => {
          const count = (info.files ?? 0) + (info.dirs ?? 0)
          cache.set(vpath, { count, at: now() })
          return count
        })
        .finally(() => {
          inflight.delete(vpath)
        })
    } catch (e) {
      return Promise.reject(e)
    }
    inflight.set(vpath, p)
    return p
  }

  function invalidate(vpath?: string): void {
    if (vpath === undefined) cache.clear()
    else cache.delete(vpath)
  }

  return { peek, get, invalidate }
}

export function useBrowseDetailExtras(deps: {
  detailEntry: Ref<LsEntry | null>
  joinPath: (name: string) => string
  aggScope: Ref<string>
  typeKind: Ref<string>
  /** 测试可注入共享加载器;默认每次挂载独立缓存。 */
  dirCountLoader?: DirCountLoader
}) {
  const loader = deps.dirCountLoader ?? createDirCountLoader()
  const detailDirCount = ref<number | null>(null)
  let seq = 0

  watch(deps.detailEntry, async (e) => {
    const mySeq = ++seq
    detailDirCount.value = null
    if (!e || !e.isDir) return
    const cur = e
    const vp = deps.joinPath(e.name)
    const cached = loader.peek(vp)
    if (cached !== undefined) {
      detailDirCount.value = cached
      return
    }
    try {
      const n = await loader.get(vp)
      if (mySeq === seq && deps.detailEntry.value === cur) detailDirCount.value = n
    } catch {
      /* 统计失败保留「—」占位 */
    }
  })

  /** 详情空态「操作」行提示 */
  const idleHint = computed(() => (deps.aggScope.value || deps.typeKind.value ? '单击查看详情' : '双击可打开'))
  return { detailDirCount, idleHint, dirCountLoader: loader }
}