import { ref, type Ref } from 'vue'
import { collectionMedia } from '@/api/modules/collection'
import { ls } from '@/api/modules/files'
import type { IndexHit, MediaType } from '@/api/modules/media'
import type { FolderEntryMeta } from '@/api/modules/favorites'
import { fileKind } from '@/lib/format'
import type { ComboKind } from './comboTypes'

/**
 * 合集根视图「合集内所有文件」:文件夹里的剧集也展平列出,双击即可整批播放。
 *
 * 首选 /api/collections/media:一次 SQL 递归命中文件夹内所有媒体(按 name 排序),
 * 不做 N 次 ls。索引未启用 / 接口失败时降级为按文件夹 ls(有并发上限),
 * 再把合集中直接保存的文件条目并进来,按虚拟路径去重。
 */
export interface ComboFlatFile {
  vpath: string
  name: string
  isDir: false
  size: number
  modTime: number
  kind: string
  lib: string
  /** 来源文件夹名,仅用于列表副标题。 */
  folder: string
}

/** 与服务端 MediaUnderPaths 上限对齐(>500 会被截到 100)。 */
const FLAT_LIMIT = 500
/** 降级 ls 的并发上限,避免文件夹多时一次打几百个请求。 */
const FLAT_CONCURRENCY = 4
const FLAT_TYPES: MediaType[] = ['video', 'image', 'audio']

/**
 * 合集「展平」逻辑(2026-12-17 自 ComboView.vue 拆出)。
 *
 * 展平区的取数有两条来源(索引 media 接口 / 受限并发 ls 兜底)、一层按虚拟路径去重,
 * 还有一个按合集 id 的缓存;自成一块,主组件只关心 flatFiles / flatLoading / flatError。
 */
export function useComboFlat(deps: {
  kind: Ref<ComboKind>
  id: Ref<string>
  entries: Ref<FolderEntryMeta[]>
  toVPath: (p: string) => string
}) {
  const { kind, id, entries, toVPath } = deps

  const flatFiles = ref<ComboFlatFile[]>([])
  const flatLoading = ref(false)
  const flatError = ref('')
  /** 按合集 id 缓存展平结果,切进子目录/返回根不重复取数。 */
  const flatCache = new Map<string, ComboFlatFile[]>()

  function parentFolder(vpath: string): string {
    return toVPath(vpath).split('/').filter(Boolean).slice(0, -1).pop() ?? ''
  }

  /** 虚拟路径归一后的比较键(去重 / 排序分组都用它)。 */
  function flatKey(vpath: string): string {
    return toVPath(vpath).replace(/\/+$/, '').toLowerCase()
  }

  function hitToFlat(h: IndexHit): ComboFlatFile {
    const vpath = toVPath(h.path)
    return {
      vpath,
      name: h.name || vpath.split('/').pop() || '',
      isDir: false,
      size: h.size ?? 0,
      modTime: h.modTime ?? 0,
      kind: h.kind || fileKind(h.name),
      lib: h.libId || vpath.split('/')[1] || '',
      folder: parentFolder(vpath),
    }
  }

  function metaToFlat(e: FolderEntryMeta): ComboFlatFile | null {
    if (e.missing || e.isDir || e.kind === 'dir') return null
    const k = fileKind(e.name)
    if (k !== 'video' && k !== 'image' && k !== 'audio') return null
    const vpath = toVPath(e.vpath)
    return {
      vpath,
      name: e.name,
      isDir: false,
      size: e.size ?? 0,
      modTime: e.modTime ?? 0,
      kind: k,
      lib: e.lib || vpath.split('/')[1] || '',
      folder: parentFolder(vpath),
    }
  }

  function dedupeFlat(list: ComboFlatFile[]): ComboFlatFile[] {
    const seen = new Set<string>()
    const out: ComboFlatFile[] = []
    for (const f of list) {
      const key = flatKey(f.vpath)
      if (!key || seen.has(key)) continue
      seen.add(key)
      out.push(f)
    }
    return out
  }

  async function fetchFlatFromMedia(collectionId: string): Promise<ComboFlatFile[]> {
    const groups = await Promise.all(
      FLAT_TYPES.map((t) => collectionMedia(collectionId, t, { sort: 'name', limit: FLAT_LIMIT })),
    )
    const out: ComboFlatFile[] = []
    for (const hits of groups) {
      // 接口异常返回非数组时按空处理,不能让一个错误响应打断整个合集页面。
      if (!Array.isArray(hits)) continue
      for (const h of hits) out.push(hitToFlat(h))
    }
    return out
  }

  /** 有界并发地图:文件夹很多时也不会一次性打几百个 ls。 */
  async function mapWithLimit<T, R>(
    items: T[],
    limit: number,
    task: (item: T) => Promise<R>,
  ): Promise<R[]> {
    const results: R[] = new Array(items.length)
    let cursor = 0
    const worker = async (): Promise<void> => {
      while (cursor < items.length) {
        const i = cursor++
        results[i] = await task(items[i])
      }
    }
    await Promise.all(Array.from({ length: Math.min(limit, Math.max(1, items.length)) }, () => worker()))
    return results
  }

  async function lsFlatFolder(vpath: string): Promise<ComboFlatFile[]> {
    const target = toVPath(vpath)
    if (!target) return []
    const res = await ls(target, { limit: FLAT_LIMIT })
    if (res.exists === false) return []
    const base = toVPath(res.path || target).replace(/\/+$/, '')
    const out: ComboFlatFile[] = []
    for (const it of res.entries ?? []) {
      if (it.isDir) continue
      const k = fileKind(it.name)
      if (k !== 'video' && k !== 'image' && k !== 'audio') continue
      const child = `${base}/${it.name}`
      out.push({
        vpath: child,
        name: it.name,
        isDir: false,
        size: it.size ?? 0,
        modTime: it.modTime ?? ((it as unknown as { mtime?: number }).mtime ?? 0),
        kind: k,
        lib: child.split('/')[1] || '',
        folder: parentFolder(child),
      })
    }
    return out
  }

  async function fetchFlatFromLs(): Promise<ComboFlatFile[]> {
    const dirs = entries.value.filter((e) => !e.missing && (e.isDir || e.kind === 'dir'))
    const groups = await mapWithLimit(dirs, FLAT_CONCURRENCY, (e) =>
      lsFlatFolder(e.vpath).catch(() => [] as ComboFlatFile[]),
    )
    return groups.flat()
  }

  async function loadFlat(collectionId: string, force = false): Promise<void> {
    if (kind.value !== 'collection' || !collectionId) return
    // 整个合集没有可用条目时不去请求,也不渲染加载/失败壳,保持原有空态文案。
    const hasFlattenable = entries.value.some(
      (e) => !e.missing && (e.isDir || e.kind === 'dir' || ['video', 'image', 'audio'].includes(fileKind(e.name))),
    )
    if (!hasFlattenable) {
      flatFiles.value = []
      flatError.value = ''
      flatCache.set(collectionId, [])
      return
    }
    if (!force && flatCache.has(collectionId)) {
      flatFiles.value = flatCache.get(collectionId) ?? []
      flatError.value = ''
      return
    }
    flatLoading.value = true
    flatError.value = ''
    try {
      const direct = entries.value.map(metaToFlat).filter((x): x is ComboFlatFile => !!x)
      let fromFolders: ComboFlatFile[] = []
      let sourceOk = true
      try {
        fromFolders = await fetchFlatFromMedia(collectionId)
        // 接口成功但索引没覆盖到文件夹时,才用受限并发的 ls 兜底。
        // 接口本身失败不在这里补发 ls:那会和下钻目录共用 /api/ls,产生重复请求。
        if (!fromFolders.length) {
          fromFolders = await fetchFlatFromLs().catch(() => [] as ComboFlatFile[])
        }
      } catch {
        sourceOk = false
      }
      const merged = dedupeFlat([...fromFolders, ...direct])
      flatFiles.value = merged
      flatCache.set(collectionId, merged)
      if (!sourceOk && !merged.length) flatError.value = '展平合集文件失败'
    } catch (e) {
      flatError.value = e instanceof Error ? e.message : '展平合集文件失败'
      flatFiles.value = []
    } finally {
      flatLoading.value = false
    }
  }

  /** 展平失败后的重试:丢掉缓存强制重拉。 */
  function retryFlat(): void {
    if (!id.value) return
    flatCache.delete(id.value)
    void loadFlat(id.value, true)
  }

  /** 条目被移走 / 换合集时丢掉缓存,避免吃旧结果。 */
  function invalidateFlat(collectionId: string): void {
    flatCache.delete(collectionId)
  }

  /** 收藏夹不展平:清掉残留的展平结果与错误。 */
  function clearFlat(): void {
    flatFiles.value = []
    flatError.value = ''
  }

  return {
    flatFiles,
    flatLoading,
    flatError,
    flatKey,
    loadFlat,
    retryFlat,
    invalidateFlat,
    clearFlat,
  }
}
