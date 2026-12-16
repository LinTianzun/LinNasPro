import { collectionEntries, collectionMedia } from '@/api/modules/favorites'
import { ls } from '@/api/modules/files'
import { fileIcon, fileKind, fmtSize, fmtTime } from '@/lib/format'
import { rankEntries, comboStats } from './comboOrder'
import type { Ref } from 'vue'
import type { FolderEntryMeta } from '@/api/modules/favorites'

export function useComboFlat(deps: {
  entries: Ref<FolderEntryMeta[]>
  kind: Ref<string>
  browse: { mode: string }
}) {
export function useComboFlat() {
interface FlatFile {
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
const FLAT_TYPES: MediaType[] = ['video', 'image', 'audio']
/** 与服务端 MediaUnderPaths 上限对齐(>500 会被截到 100)。 */
const FLAT_LIMIT = 500
/** 降级 ls 的并发上限,避免文件夹多时一次打几百个请求。 */
const FLAT_CONCURRENCY = 4
const flatFiles = ref<FlatFile[]>([])
const flatLoading = ref(false)
const flatError = ref('')
/** 按合集 id 缓存展平结果,切进子目录/返回根不重复取数。 */
const flatCache = new Map<string, FlatFile[]>()

/** embedded 下的页内目录栈:只换本组件列表,绝不 push 路由,全程保住 scope 深链与双高亮。 */
interface DirEntry {
  vpath: string
  name: string
  isDir: boolean
  size: number
  modTime: number
}
const dirStack = ref<string[]>([])
const dirEntries = ref<DirEntry[]>([])
const dirLoading = ref(false)
const dirError = ref('')
/** ls 明确返回 exists=false 时与「目录真的为空」区分开,避免把失效路径说成空文件夹。 */
const dirExists = ref(true)
const inDir = computed(() => props.embedded && dirStack.value.length > 0)
const currentDir = computed(() => dirStack.value[dirStack.value.length - 1] ?? '')
/** 面包屑末段用的目录名:只取当前目录路径的最后一段,完整路径仍由 .combo__dirpath 展示。 */
const dirLeaf = computed(() => currentDir.value.split('/').filter(Boolean).pop() ?? '')

/**
 * 把合集/收藏夹里保存的路径归一成 /libN/... 虚拟路径。
 * 历史数据可能是 Windows 绝对路径(盘符大小写、尾斜杠都可能不同),也可能是
 * 少了前导斜杠的虚拟路径;两种都要兜住,否则 /api/ls 拿不到目标目录 → 点文件夹进不去。
 */
function toVPath(p: string): string {
  const raw = (p || '').replace(/\\/g, '/').replace(/\/{2,}/g, '/')
  const trimmed = raw.replace(/\/+$/, '')
  if (!trimmed) return ''
  // 盘符绝对路径:按存储库根做不区分大小写的映射。
  if (/^[A-Za-z]:\//.test(trimmed)) {
    const lower = trimmed.toLowerCase()
    for (const l of app.libs) {
      const root = (l.path || '').replace(/\\/g, '/').replace(/\/+$/, '').toLowerCase()
      if (!root) continue
      if (lower === root) return `/${l.id}`
      if (lower.startsWith(root + '/')) return `/${l.id}/${trimmed.slice(root.length + 1)}`
    }
    return trimmed
  }
  // 已是虚拟路径:补齐前导斜杠,并去掉尾斜杠(ls 目标不能带尾斜杠)。
  return trimmed.startsWith('/') ? trimmed : `/${trimmed}`
}

const isGrid = computed(() => browse.mode === 'grid')
const existingPaths = computed(() => entries.value.map((e) => e.vpath))
const scopeKey = computed(() => (kind.value === 'favfolder' ? 'favorites' : 'collections'))
const kindLabel = computed(() => (kind.value === 'favfolder' ? '收藏夹' : '合集'))
/** 面包屑第 1 段:图标与文案和侧栏/页头的范围一致(我的收藏=star,我的合集=film)。 */
const scopeIcon = computed(() => (scopeKey.value === 'favorites' ? 'star' : 'film'))
const scopeLabel = computed(() => (scopeKey.value === 'favorites' ? '我的收藏' : '我的合集'))

/** 条目归到哪个分类:目录优先(即使名字带 .mp4 也算文件夹)。 */
function categoryOf(item: { name: string; isDir?: boolean; kind?: string }): EntryCategory {
  if (item.isDir || item.kind === 'dir') return 'dir'
  const k = fileKind(item.name)
  return k === 'video' || k === 'image' || k === 'audio' ? k : 'all'
}
function matchCategory(item: { name: string; isDir?: boolean; kind?: string }): boolean {
  return kindFilter.value === 'all' || categoryOf(item) === kindFilter.value
}
const matchKeyword = (name: string, vpath: string): boolean => {
  const kw = filter.value.trim().toLowerCase()
  return !kw || name.toLowerCase().includes(kw) || vpath.toLowerCase().includes(kw)
}
/** 文件夹在上、文件在下,组内按名称自然排序(选集 01/02/10 不会跳序)。 */
function displayOrder<T extends { name: string; isDir: boolean }>(list: T[]): T[] {
  return [...list].sort((a, b) => {
    if (a.isDir !== b.isDir) return a.isDir ? -1 : 1
    return compareNatural(a.name, b.name)
  })
}
/** 条目顺序 → 扁平文件的「第几组」:文件夹取其条目下标,根级文件取自身下标。 */
const entryRankOf = computed(() => rankEntries(entries.value, flatKey))
/** 页头统计:文件夹数 + 文件数(合集把文件夹里的文件也算上)。 */
const entryStats = computed(() => comboStats(entries.value, flatFiles.value.length, kind.value === 'collection'))
const shown = computed(() => {
  const base = entries.value.filter((e) => matchCategory(e) && matchKeyword(e.name, e.vpath))
  // 合集按条目存储顺序展示(拖拽排序的结果就是看到的顺序);收藏夹仍按「文件夹在上 + 名称自然序」。
  return kind.value === 'collection' ? base : displayOrder(base)
})
const shownDir = computed(() =>
  displayOrder(dirEntries.value.filter((e) => matchCategory(e) && matchKeyword(e.name, e.vpath))),
)
/** 只有合集根视图才展平;收藏夹保持原有「条目即全部内容」语义。 */
const showFlat = computed(() => kind.value === 'collection' && !inDir.value)
/** 展平区与播放列表共用同一套自然序,双击播单不会因为接口返回乱序而跳集。 */
const sortedFlatFiles = computed(() => {
  // 「合集内所有文件」按合集条目顺序铺开:第一个文件夹的文件排完再接第二个,
  // 文件夹内部按名称自然序。合集条目拖拽排序后,这里跟着变。
  return sortGrouped(flatFiles.value, entryRankOf.value, compareNatural)
})
const shownFlat = computed(() =>
  sortedFlatFiles.value.filter((f) => matchCategory(f) && matchKeyword(f.name, f.vpath)),
)
const allSelected = computed(() => shown.value.length > 0 && shown.value.every((e) => selected.value.has(e.vpath)))
const missingCount = computed(() => entries.value.filter((e) => e.missing).length)
/** 当前在媒体库页内播放/查看的条目:合集与目录列表都高亮它。 */
const activeMediaPath = computed(() => {
  if (player.open) return player.current?.path || ''
  if (viewer.open) return viewer.current?.path || ''
  return ''
})
function isCurrentMedia(vpath: string): boolean {
  const p = activeMediaPath.value
  if (!p) return false
  // 只按完整路径比对:同名文件在别的目录里不应被误高亮。
  return p === vpath || p === toVPath(vpath)
}

/* ---------- 合集根视图:文件夹内文件展平 ----------
 * 首选 /api/collections/media:一次 SQL 递归命中文件夹内所有媒体(按 name 排序),
 * 不做 N 次 ls。索引未启用 / 接口失败时降级为按文件夹 ls(有并发上限),
 * 再把合集中直接保存的文件条目并进来,按虚拟路径去重。 */
function parentFolder(vpath: string): string {
  return toVPath(vpath).split('/').filter(Boolean).slice(0, -1).pop() ?? ''
}
function flatKey(vpath: string): string {
  return toVPath(vpath).replace(/\/+$/, '').toLowerCase()
}
function hitToFlat(h: IndexHit): FlatFile {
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
function metaToFlat(e: FolderEntryMeta): FlatFile | null {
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
function dedupeFlat(list: FlatFile[]): FlatFile[] {
  const seen = new Set<string>()
  const out: FlatFile[] = []
  for (const f of list) {
    const key = flatKey(f.vpath)
    if (!key || seen.has(key)) continue
    seen.add(key)
    out.push(f)
  }
  return out
}

async function fetchFlatFromMedia(collectionId: string): Promise<FlatFile[]> {
  const groups = await Promise.all(
    FLAT_TYPES.map((t) => collectionMedia(collectionId, t, { sort: 'name', limit: FLAT_LIMIT })),
  )
  const out: FlatFile[] = []
  for (const hits of groups) {
    // 接口异常返回非数组时按空处理,不能让一个错误响应打断整个合集页面。
    if (!Array.isArray(hits)) continue
    for (const h of hits) out.push(hitToFlat(h))
  }
  return out
}

/** 有界并发地图:文件夹很多时也不会一次性打几百个 ls。 */
async function mapWithLimit<T, R>(items: T[], limit: number, task: (item: T) => Promise<R>): Promise<R[]> {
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

async function lsFlatFolder(vpath: string): Promise<FlatFile[]> {
  const target = toVPath(vpath)
  if (!target) return []
  const res = await ls(target, { limit: FLAT_LIMIT })
  if (res.exists === false) return []
  const base = toVPath(res.path || target).replace(/\/+$/, '')
  const out: FlatFile[] = []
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

async function fetchFlatFromLs(): Promise<FlatFile[]> {
  const dirs = entries.value.filter((e) => !e.missing && (e.isDir || e.kind === 'dir'))
  const groups = await mapWithLimit(dirs, FLAT_CONCURRENCY, (e) =>
    lsFlatFolder(e.vpath).catch(() => [] as FlatFile[]),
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
    const direct = entries.value.map(metaToFlat).filter((x): x is FlatFile => !!x)
    let fromFolders: FlatFile[] = []
    let sourceOk = true
    try {
      fromFolders = await fetchFlatFromMedia(collectionId)
      // 接口成功但索引没覆盖到文件夹时,才用受限并发的 ls 兜底。
      // 接口本身失败不在这里补发 ls:那会和下钻目录共用 /api/ls,产生重复请求。
      if (!fromFolders.length) {
        fromFolders = await fetchFlatFromLs().catch(() => [] as FlatFile[])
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

function retryFlat(): void {
  if (!id.value) return
  flatCache.delete(id.value)
  void loadFlat(id.value, true)
}

/** 展平条目双击:播单取同类型全部文件(20 集),而不是只带当前一条。 */

  return {
    flatFiles, flatLoading, flatError, flatCache,
    dirStack, dirEntries, dirLoading, dirError, dirExists, inDir, currentDir, dirLeaf,
    entryRankOf, entryStats, shown, shownDir, showFlat, sortedFlatFiles, shownFlat,
    allSelected, missingCount, activeMediaPath, isCurrentMedia,
    toVPath, categoryOf, matchCategory, matchKeyword, displayOrder,
    flatKey, hitToFlat, metaToFlat, dedupeFlat,
    fetchFlatFromMedia, mapWithLimit, lsFlatFolder, fetchFlatFromLs, loadFlat, retryFlat,
  }
}
