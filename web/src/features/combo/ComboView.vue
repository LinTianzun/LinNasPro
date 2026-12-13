<script setup lang="ts">
// 合集 / 收藏夹 详情页:打开后直接浏览其中的文件与文件夹。
// 这两个容器都是「按 vpath 归组」,条目可能分散在不同存储库与不同目录,
// 因此元信息由服务端按 vpath 直接解析(/api/collections/entries、/api/favfolders/entries)。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { captureFlip, playFlip } from './flip'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnField from '@/components/ui/LnField.vue'
import { collectionAddEntries, collectionDelete, collectionEntries, collectionMedia, collectionRename, collectionRemoveEntries, collectionReorder } from '@/api/modules/collection'
import type { IndexHit, MediaType } from '@/api/modules/media'
import ComboAddModal from './ComboAddModal.vue'
import { comboStats, moveItem, rankEntries, sortGrouped } from './comboOrder'
import { ls, rawDownloadUrl, thumbUrl } from '@/api/modules/files'
import type { FolderEntryMeta } from '@/api/modules/favorites'
import { useFavFolderStore } from '@/stores/favfolder'
import { useBrowseStore } from '@/stores/browse'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { useAppStore } from '@/stores/app'
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import { fileIcon, fileKind, fmtSize, fmtTime } from '@/lib/format'
import { compareNatural } from '@/lib/naturalSort'

type ComboKind = 'collection' | 'favfolder'
/** 合集分类:文件夹 / 视频 / 图片 / 音乐,与媒体库 chip 同一套视觉语言。 */
type EntryCategory = 'all' | 'dir' | 'video' | 'image' | 'audio'
const CATEGORIES: { key: EntryCategory; label: string; icon: string }[] = [
  { key: 'all', label: '全部', icon: 'grid' },
  { key: 'dir', label: '文件夹', icon: 'folder' },
  { key: 'video', label: '视频', icon: 'video' },
  { key: 'image', label: '图片', icon: 'image' },
  { key: 'audio', label: '音乐', icon: 'music' },
]
/** 媒体深链负载:交给 BrowseView 切到媒体库并直接进页内播放/查看态。 */
export interface ComboMediaPayload {
  path: string
  name: string
  kind: 'video' | 'image' | 'audio'
  list: { path: string; name: string }[]
}

const props = withDefaults(
  defineProps<{
    /** 嵌入到「我的收藏 / 我的合集」里时,不用路由参数,并隐藏页面级留白。
     *  批 0 调用契约:BrowseView 只负责设 drill ref 与清 ref,不碰路由;
     *  本组件自己 load entries、自己发 back / changed 事件。 */
    embedded?: boolean
    kindProp?: ComboKind
    idProp?: string
    nameProp?: string
  }>(),
  { embedded: false, kindProp: 'collection', idProp: '', nameProp: '' },
)
const emit = defineEmits<{
  (e: 'back'): void
  (e: 'changed'): void
  (e: 'open-media', payload: ComboMediaPayload): void
  /** 单击文件:把该文件的元信息交给父级填右侧详情栏(不选中、不打开)。 */
  (e: 'preview-entry', payload: { name: string; isDir: boolean; size: number; modTime: number; path: string; lib: string }): void
  /** 「最近」按钮:弹层由 BrowseView 的 useRecentDirs 负责,这里只抛事件和锚点坐标。 */
  (e: 'recent', ev: MouseEvent): void
}>()

const route = useRoute()
const router = useRouter()
const favStore = useFavFolderStore()
const browse = useBrowseStore()
const player = usePlayerStore()
const viewer = useImageViewerStore()
const app = useAppStore()

const kind = computed<ComboKind>(() => (props.embedded ? props.kindProp : route.query.kind === 'favfolder' ? 'favfolder' : 'collection'))
const id = computed(() => (props.embedded ? props.idProp : String(route.query.id ?? '')))
const name = ref(props.embedded ? props.nameProp : String(route.query.name ?? ''))

const entries = ref<FolderEntryMeta[]>([])
const loading = ref(false)
const error = ref('')
const filter = ref('')
/** 系列分类筛选:进入子目录 / 返回上级都保留,不因下钻被重置。 */
const kindFilter = ref<EntryCategory>('all')
const selected = ref(new Set<string>())
const renameOpen = ref(false)
const renameValue = ref('')
const renameBusy = ref(false)
const addOpen = ref(false)

/** 合集根视图「合集内所有文件」:文件夹里的剧集也展平列出,双击即可整批播放。 */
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
function openFlat(f: FlatFile): void {
  const source = sortedFlatFiles.value
    .filter((x) => fileKind(x.name) === fileKind(f.name))
    .map((x) => ({ path: x.vpath, name: x.name }))
  openMedia(f.vpath, f.name, source)
}

async function load(force = false) {
  if (!id.value) {
    error.value = '缺少 id'
    return
  }
  loading.value = true
  error.value = ''
  try {
    if (kind.value === 'favfolder') {
      const r = await favStore.entries(id.value)
      name.value = r.name || name.value
      entries.value = r.entries ?? []
    } else {
      const r = await collectionEntries(id.value)
      name.value = r.name || name.value
      entries.value = r.entries ?? []
    }
    selected.value = new Set()
    // 合集根视图额外取回文件夹内所有文件;收藏夹不展平。
    if (kind.value === 'collection') await loadFlat(id.value, force)
    else {
      flatFiles.value = []
      flatError.value = ''
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}
onMounted(load)

/* ---------- 工具条右端「⋯」更多菜单 ----------
 * 添加内容 / 重命名 / 删除 / 刷新 收进按需挂载的菜单,给胶囊、搜索、视图、全选、最近腾宽度。
 * 菜单 Teleport 到 body:工具条是 overflow-x:auto,菜单留在里面会被裁掉。 */
const moreOpen = ref(false)
const moreBtn = ref<HTMLElement | null>(null)
const morePop = ref<HTMLElement | null>(null)
const morePopStyle = ref<Record<string, string>>({ left: '0px', top: '0px' })

function placeMorePop(): void {
  const b = moreBtn.value
  if (!b) return
  const r = b.getBoundingClientRect()
  morePopStyle.value = { left: `${Math.max(8, r.right - 168)}px`, top: `${r.bottom + 4}px` }
}
function toggleMore(): void {
  moreOpen.value = !moreOpen.value
  if (moreOpen.value) void nextTick(placeMorePop)
}
function closeMore(): void {
  moreOpen.value = false
}
function onMoreDocDown(e: PointerEvent): void {
  if (!moreOpen.value) return
  const t = e.target as Node
  if (moreBtn.value?.contains(t) || morePop.value?.contains(t)) return
  moreOpen.value = false
}
function onMoreKey(e: KeyboardEvent): void {
  if (e.key === 'Escape' && moreOpen.value) {
    e.stopPropagation()
    moreOpen.value = false
  }
}
function runMore(action: 'add' | 'rename' | 'delete' | 'refresh'): void {
  closeMore()
  if (action === 'add') addOpen.value = true
  else if (action === 'rename') renameOpenDialog()
  else if (action === 'delete') void deleteCombo()
  else void load(true)
}
onMounted(() => {
  document.addEventListener('pointerdown', onMoreDocDown)
  document.addEventListener('keydown', onMoreKey)
})
watch(
  () => [kind.value, id.value],
  () => {
    // 不卸载组件就切到另一个合集/收藏夹:清回目录栈与分类,否则会看到上一个容器的筛选态。
    dirRoot()
    kindFilter.value = 'all'
    void load()
  },
)
// embedded 下父组件可能不卸载组件就切换到另一个收藏夹/合集:名称要跟着 props 走,
// 否则在下一次 load 返回前会短暂显示上一个容器的名字。
watch(
  () => props.nameProp,
  (v) => {
    if (props.embedded && v) name.value = v
  },
)

const libName = (libId: string) => app.libs.find((l) => l.id === libId)?.name ?? libId

function toggleSelect(vpath: string) {
  const next = new Set(selected.value)
  if (next.has(vpath)) next.delete(vpath)
  else next.add(vpath)
  selected.value = next
}
function toggleAll() {
  if (allSelected.value) selected.value = new Set()
  else selected.value = new Set(shown.value.map((e) => e.vpath))
}

/* ---------- 条目拖拽排序(仅合集根视图、未筛选时) ----------
 * 拖动的顺序就是「合集内所有文件」的播放顺序:第一个文件夹的文件排完再接第二个。 */
const canReorder = computed(() => kind.value === 'collection' && !inDir.value && !filter.value.trim())
const dragVPath = ref('')
function onRowDragStart(e: FolderEntryMeta, ev: DragEvent): void {
  if (!canReorder.value) return
  dragVPath.value = e.vpath
  if (ev.dataTransfer) {
    ev.dataTransfer.effectAllowed = 'move'
    ev.dataTransfer.setData('text/plain', e.vpath)
  }
}
/** 拖动经过时立即让位:被拖起的条目跟着指针走,其它条目实时让出位置(手机桌面式)。 */
function onRowDragOver(e: FolderEntryMeta, ev: DragEvent): void {
  if (!canReorder.value || !dragVPath.value || dragVPath.value === e.vpath) return
  ev.preventDefault()
  if (ev.dataTransfer) ev.dataTransfer.dropEffect = 'move'
  const order = entries.value.map((x) => x.vpath)
  const fi = order.indexOf(dragVPath.value)
  const ti = order.indexOf(e.vpath)
  if (fi < 0 || ti < 0 || fi === ti) return
  const next = moveItem(order, fi, ti)
  const body = document.querySelector('.combo__body')
  const before = body ? captureFlip('.combo__body .crow') : null
  const byPath = new Map(entries.value.map((x) => [x.vpath, x]))
  entries.value = next.map((p) => byPath.get(p)!).filter(Boolean)
  if (before) void nextTick(() => playFlip('.combo__body .crow', before))
}
async function onRowDrop(ev: DragEvent): Promise<void> {
  if (!canReorder.value) return
  ev.preventDefault()
  if (!dragVPath.value) return
  dragVPath.value = ''
  const next = entries.value.map((x) => x.vpath)
  try {
    await collectionReorder(id.value, next)
    toast('顺序已保存', 'ok')
    emit('changed')
  } catch {
    toast('排序保存失败，已还原', 'err')
    void load(true)
  }
}
function onRowDragEnd(): void {
  dragVPath.value = ''
}
/** 单击文件:只把详情推给右侧面板,不选中也不打开(选中只走勾选框)。 */
function previewFile(it: { name: string; size: number; modTime: number; vpath: string; lib: string }): void {
  emit('preview-entry', { name: it.name, isDir: false, size: it.size, modTime: it.modTime, path: it.vpath, lib: it.lib })
}

function parentPath(vpath: string): { lib: string; path: string } {
  const parts = vpath.split('/').filter(Boolean)
  const lib = parts[0] ?? ''
  const dirs = parts.slice(1, -1)
  return { lib, path: '/' + dirs.join('/') }
}

/* ---------- 单击 / 双击统一入口 ----------
 * 用户反馈「双击文件夹看不到内容」的根因:原来单击直接打开,双击的第二次点击
 * 落在刚渲染出来的子列表上,会误开别的文件/反复 push 目录栈。这里把单击延后
 * 160ms,dblclick 到达时取消单击并只执行一次,单击和双击都稳定。 */
let openTimer: number | undefined
let lastOpen = { key: '', at: 0 }
const OPEN_DELAY = 160
function cancelPendingOpen(): void {
  if (openTimer !== undefined) {
    window.clearTimeout(openTimer)
    openTimer = undefined
  }
}
function armOpen(key: string, run: () => void): void {
  cancelPendingOpen()
  const now = Date.now()
  if (lastOpen.key === key && now - lastOpen.at < 350) return
  lastOpen = { key, at: now }
  openTimer = window.setTimeout(() => {
    openTimer = undefined
    run()
  }, OPEN_DELAY)
}
function commitOpen(key: string, run: () => void): void {
  cancelPendingOpen()
  lastOpen = { key, at: Date.now() }
  run()
}
onBeforeUnmount(() => {
  cancelPendingOpen()
  document.removeEventListener('pointerdown', onMoreDocDown)
  document.removeEventListener('keydown', onMoreKey)
})

/** 媒体条目:embedded 交给媒体库页内播放器;独立 /combo 页维持原有弹窗行为。 */
function openMedia(path: string, name: string, source: { path: string; name: string }[]): void {
  const k = fileKind(name)
  if (k !== 'video' && k !== 'image' && k !== 'audio') {
    window.open(rawDownloadUrl(path), '_blank', 'noopener')
    return
  }
  const list = source.length ? source : [{ path, name }]
  const idx = Math.max(0, list.findIndex((x) => x.path === path))
  if (props.embedded) {
    emit('open-media', { path, name, kind: k, list })
    return
  }
  if (k === 'image') viewer.show(list, idx)
  else player.play(list, idx, k === 'audio' ? 'audio' : 'video')
}

/** 单击/双击打开:目录进所在目录;媒体进页内播放/查看;其它类型走下载。 */
function open(e: FolderEntryMeta) {
  if (e.missing) {
    toast('这个条目已不存在(可能被移动或删除)', 'err')
    return
  }
  if (e.isDir || e.kind === 'dir') {
    goDir({ vpath: toVPath(e.vpath) })
    return
  }
  const source = shown.value
    .filter((x) => !x.isDir && fileKind(x.name) === fileKind(e.name))
    .map((x) => ({ path: toVPath(x.vpath), name: x.name }))
  openMedia(toVPath(e.vpath), e.name, source)
}

function goDir(e: { vpath: string }) {
  // embedded(在 BrowseView 的 scope 内):保持 ?scope= 不变,页内展开子目录。
  // 独立 /combo 页才跳文件浏览,保留 combo.spec.ts 既有契约。
  if (props.embedded) {
    void openDir(e.vpath)
    return
  }
  const p = parentPath(e.vpath)
  router.push({ path: '/browse', query: { lib: p.lib, path: e.vpath } })
}

/** 拉一页子项填进 embedded 目录视图(旧 collDrillFolder 的页内展开语义)。 */
async function loadDirEntries(vpath: string): Promise<void> {
  const target = toVPath(vpath)
  dirLoading.value = true
  dirError.value = ''
  dirEntries.value = []
  dirExists.value = true
  if (!target) {
    dirExists.value = false
    dirError.value = '这个条目的路径为空,可能已被移动或删除'
    dirLoading.value = false
    return
  }
  try {
    const res = await ls(target, { limit: 500 })
    dirExists.value = res.exists !== false
    const base = toVPath(res.path || target).replace(/\/+$/, '')
    dirEntries.value = (res.entries ?? []).map((it) => ({
      // 用 ls 回包的 path 做基准,避免服务端对别名路径归一后我们拼错子路径。
      vpath: `${base}/${it.name}`,
      name: it.name,
      isDir: !!it.isDir,
      size: it.size ?? 0,
      // 老接口可能写 mtime,统一兼容,免得元信息显示成 1970。
      modTime: it.modTime ?? ((it as unknown as { mtime?: number }).mtime ?? 0),
    }))
  } catch (e) {
    dirError.value = e instanceof Error ? e.message : '目录读取失败'
  } finally {
    dirLoading.value = false
  }
}

async function openDir(vpath: string): Promise<void> {
  const target = toVPath(vpath)
  if (!target) {
    toast('这个条目的路径已失效', 'err')
    return
  }
  // 不重置 filter / kindFilter:分类与关键词筛选要在进入子目录、返回上级时保留。
  cancelPendingOpen()
  lastOpen = { key: '', at: 0 }
  dirStack.value = [...dirStack.value, target]
  await loadDirEntries(target)
}

/** 目录读取失败后的重试:不丢目录栈,用户不用退回合集根重新点。 */
function retryDir(): void {
  const target = currentDir.value
  if (target) void loadDirEntries(target)
}

/** 返回上一级;已在第一级则清回合集根。 */
function dirUp(): void {
  if (!dirStack.value.length) return
  cancelPendingOpen()
  lastOpen = { key: '', at: 0 }
  dirStack.value = dirStack.value.slice(0, -1)
  const vpath = currentDir.value
  if (!vpath) {
    dirRoot()
    return
  }
  void loadDirEntries(vpath)
}

function dirRoot(): void {
  cancelPendingOpen()
  lastOpen = { key: '', at: 0 }
  dirStack.value = []
  dirEntries.value = []
  dirError.value = ''
  dirLoading.value = false
  dirExists.value = true
}

/** embedded 目录里的文件:媒体交给媒体库页内播放器,其它走下载;不离开 scope 的深链语义。 */
function openDirEntry(it: DirEntry): void {
  if (it.isDir) {
    void openDir(it.vpath)
    return
  }
  const source = shownDir.value
    .filter((x) => !x.isDir && fileKind(x.name) === fileKind(it.name))
    .map((x) => ({ path: x.vpath, name: x.name }))
  openMedia(it.vpath, it.name, source)
}
/** 网格卡缩略图:仅图片/视频有,失败只隐藏该图,不影响图标兜底。 */
function thumbOf(vpath: string, name: string): string {
  const k = fileKind(name)
  return k === 'image' || k === 'video' ? thumbUrl(toVPath(vpath), 240) : ''
}
function hideThumb(e: Event): void {
  const el = e.target as HTMLImageElement | null
  if (el) el.style.display = 'none'
}

function goBack() {
  // 页内目录里时左上角先退回上级;到根后再点才回 scope 列表。
  if (props.embedded && inDir.value) {
    dirUp()
    return
  }
  if (props.embedded) {
    emit('back')
    return
  }
  router.push({ path: '/browse', query: { scope: scopeKey.value } })
}

function renameOpenDialog() {
  renameValue.value = name.value
  renameOpen.value = true
}
async function submitRename() {
  const v = renameValue.value.trim()
  if (!v || renameBusy.value) return
  renameBusy.value = true
  try {
    if (kind.value === 'favfolder') await favStore.rename(id.value, v)
    else await collectionRename(id.value, v)
    name.value = v
    renameOpen.value = false
    // 嵌入模式下父级列表的标题/计数可能缓存了旧名称,统一发 changed 让它刷新。
    emit('changed')
    toast(`已重命名为「${v}」`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '重命名失败', 'err')
  } finally {
    renameBusy.value = false
  }
}

async function removeSelected() {
  // 展平区里的文件不一定是本级条目:只移除真正存在于合集/收藏夹里的路径。
  const list = Array.from(selected.value).filter((v) => existingPaths.value.includes(v))
  if (!list.length) {
    toast('所选文件不是合集条目,不能从这里移除', 'info')
    return
  }
  if (!(await askConfirm(`从${kindLabel.value}「${name.value}」中移除 ${list.length} 项?(不会删除文件)`))) return
  try {
    if (kind.value === 'favfolder') await favStore.removeEntries(id.value, list)
    else await collectionRemoveEntries(id.value, list)
    toast(`已移除 ${list.length} 项`, 'ok')
    emit('changed')
    await load(true)
  } catch (e) {
    toast(e instanceof Error ? e.message : '移除失败', 'err')
  }
}

async function addEntries(vpaths: string[]) {
  if (!vpaths.length) return
  try {
    if (kind.value === 'favfolder') await favStore.addEntries(id.value, vpaths)
    else await collectionAddEntries(id.value, vpaths)
    toast(`已加入 ${vpaths.length} 项`, 'ok')
    emit('changed')
    await load(true)
  } catch (e) {
    toast(e instanceof Error ? e.message : '加入失败', 'err')
  }
}

async function removeOne(e: FolderEntryMeta) {
  // 单条移除也不允许「hover 一个裸 X 就误删」:统一走确认框。
  const ok = await askConfirm({
    title: `从${kindLabel}移除`,
    text: `将「${e.name}」从「${name.value}」中移除,原文件不会被删除。`,
    confirmText: '移除',
  })
  if (!ok) return
  try {
    if (kind.value === 'favfolder') await favStore.removeEntries(id.value, [e.vpath])
    else await collectionRemoveEntries(id.value, [e.vpath])
    entries.value = entries.value.filter((x) => x.vpath !== e.vpath)
    selected.value = new Set(Array.from(selected.value).filter((v) => v !== e.vpath))
    // 移走文件夹后展平结果也要跟着变,不能吃旧缓存。
    flatCache.delete(id.value)
    if (kind.value === 'collection') void loadFlat(id.value, true)
    toast('已移除', 'ok')
    emit('changed')
  } catch (err) {
    toast(err instanceof Error ? err.message : '移除失败', 'err')
  }
}

/** 工具栏「取消选择」:文字按钮,明确表达只清选中、不动数据。 */
function clearSelection(): void {
  selected.value = new Set()
}

async function deleteCombo() {
  if (!(await askConfirm(`删除${kindLabel.value}「${name.value}」?(只删除分组,文件本身不受影响)`))) return
  try {
    if (kind.value === 'favfolder') await favStore.remove(id.value)
    else await collectionDelete(id.value)
    toast(`已删除${kindLabel.value}「${name.value}」`, 'ok')
  emit('changed')
    goBack()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}
</script>

<template>
  <div class="combo" :class="{ 'combo--embedded': props.embedded }" data-testid="combo-root">
    <!-- embedded:返回、面包屑、筛选、批量、操作全部 Teleport 到 BrowseView 顶部工具条;
         工具条分两行:第 1 行「我的收藏 › 容器名」路径,第 2 行才是操作控件。
         内容区只留内容,不再出现「标题一行 + 操作一行」的额外堆叠。 -->
    <Teleport to="#browse-combo-slot" :disabled="!props.embedded" defer>
      <div class="combo__toolbar" :class="{ 'combo__toolbar--embedded': props.embedded }">
        <!-- 第 1 行:返回 + 面包屑(我的收藏 › 容器名 › 当前目录名)。 -->
        <div class="combo__bar-l1" data-testid="combo-path">
          <button
            class="combo__back"
            type="button"
            data-testid="combo-back"
            :title="inDir ? '返回上级目录' : `返回我的${scopeKey === 'favorites' ? '收藏' : '合集'}`"
            @click="goBack"
          >
            <LnIcon name="chevron-left" :size="16" />
          </button>
          <!-- 面包屑首段只在 embedded 出现:独立 /combo 页的标题就是容器名,不需要「上级 ›」。 -->
          <span
            v-if="props.embedded"
            class="combo__crumb combo__crumb--link"
            role="button"
            tabindex="0"
            data-testid="combo-crumb-scope"
            :title="`返回我的${scopeKey === 'favorites' ? '收藏' : '合集'}`"
            @click="goBack"
            @keydown.enter.prevent="goBack"
            @keydown.space.prevent="goBack"
          >
            <LnIcon :name="scopeIcon" :size="15" /><span>{{ scopeLabel }}</span>
          </span>
          <span v-if="props.embedded" class="combo__crumb-sep" aria-hidden="true">›</span>
          <div class="combo__txt">
            <!-- embedded 时页头已经是「我的收藏 / 我的合集」的 h1,这里降成 h2,
                 既不抢标题层级,也不让容器名冒充页面标题。 -->
            <component
              :is="props.embedded ? 'h2' : 'h1'"
              class="combo__title"
              :class="{ 'combo__title--link': inDir }"
              data-testid="combo-title"
              @click="inDir && dirRoot()"
            >{{ name || kindLabel }}</component>
            <!-- 下钻目录时面包屑末段补一级目录名;完整路径仍由第 2 行的 .combo__dirpath 展示。 -->
            <template v-if="inDir">
              <span class="combo__crumb-sep" aria-hidden="true">›</span>
              <span class="combo__title combo__title--leaf" data-testid="combo-title-dir">{{ dirLeaf }}</span>
            </template>
            <p class="combo__sub">
              {{ kindLabel }} · {{ entryStats.dirs }} 个文件夹 · {{ entryStats.files }} 个文件<span v-if="missingCount"> · {{ missingCount }} 项已失效</span>
            </p>
          </div>
        </div>

        <!-- 第 2 行:工具条,顺序与上级页「我的收藏」一致:
             类型胶囊 → 当前目录(如有) → 搜索 → 已选态 → 视图 → 全选 → 最近 → 更多。 -->
        <div class="combo__bar-l2">
          <!-- 左组:分类胶囊 + 当前目录工具,占满剩余宽度、内部横向滚动,靠左。 -->
          <div class="combo__filters">
            <!-- 类型胶囊(最左):与聚合页 .ftb__filters 同位置、同点击语义。 -->
            <div class="combo__cats" role="group" aria-label="内容分类">
              <button
                v-for="c in CATEGORIES"
                :key="c.key"
                type="button"
                class="combo__cat"
                :class="{ on: kindFilter === c.key }"
                :data-testid="'combo-kind-' + c.key"
                @click="kindFilter = c.key"
              >
                <LnIcon :name="c.icon" :size="14" />{{ c.label }}
              </button>
            </div>

            <!-- 目录下钻时的路径工具:紧跟胶囊组,跟着第 2 行一起横向滚动。 -->
            <div v-if="inDir" class="combo__dirhead" data-testid="combo-dir-head">
              <LnBtn variant="ghost" size="sm" data-testid="combo-dir-up" @click="dirUp">返回上级</LnBtn>
              <LnBtn variant="ghost" size="sm" data-testid="combo-dir-root" @click="dirRoot">返回{{ kindLabel }}</LnBtn>
              <span class="combo__dirpath" :title="currentDir">{{ currentDir }}</span>
              <LnBtn v-if="dirError" variant="ghost" size="sm" data-testid="combo-dir-retry" @click="retryDir">重试</LnBtn>
            </div>
          </div>

          <!-- 右组:搜索 / 批量态 / 视图 / 全选 / 最近 / 更多,固定宽度贴齐右边缘。 -->
          <div class="combo__ops-right">
            <!-- 搜索框:固定宽度,不随内容伸缩。 -->
            <LnInput v-model="filter" class="combo__filter" placeholder="筛选名称或路径…" />

            <!-- 批量态:始终保留,搜索框右侧;未选中时不渲染。 -->
            <template v-if="!inDir && selected.size">
              <span class="combo__sel combo__tbtn">已选 {{ selected.size }} 项</span>
              <LnBtn variant="ghost" size="sm" data-testid="combo-clear-selection" @click="clearSelection">取消选择</LnBtn>
              <LnBtn variant="danger" size="sm" data-testid="combo-remove" @click="removeSelected">从{{ kindLabel }}移除</LnBtn>
            </template>

            <!-- 视图切换:图标胶囊,data-testid 契约不变。 -->
            <div class="combo__seg" role="group" aria-label="视图切换">
              <button
                type="button"
                :class="{ on: !isGrid }"
                :data-testid="props.embedded ? 'view-list' : 'combo-list'"
                title="列表视图"
                aria-label="列表视图"
                :aria-pressed="!isGrid"
                @click="browse.setPrefs({ mode: 'list' })"
              ><LnIcon name="list" :size="16" /></button>
              <button
                type="button"
                :class="{ on: isGrid }"
                :data-testid="props.embedded ? 'view-grid' : 'combo-grid'"
                title="网格视图"
                aria-label="网格视图"
                :aria-pressed="isGrid"
                @click="browse.setPrefs({ mode: 'grid' })"
              ><LnIcon name="grid" :size="16" /></button>
            </div>

            <!-- 全选:始终在右侧控件组内,根视图可用(目录内沿用原来的隐藏语义)。 -->
            <label v-if="!inDir" class="combo__all combo__tbtn" data-testid="combo-select-all-label">
              <input type="checkbox" :checked="allSelected" data-testid="combo-select-all" @change="toggleAll">
              全选
            </label>

            <!-- 最近:与上级页同一个按钮、同一个事件,弹层由 BrowseView 的 toggleRecent 负责。 -->
            <button
              v-if="props.embedded"
              class="combo__recent"
              type="button"
              data-testid="recent-btn"
              aria-label="最近访问"
              title="最近访问"
              @click="emit('recent', $event)"
            >
              <LnIcon name="refresh" :size="15" /><span>最近</span>
            </button>

            <!-- 更多:添加内容 / 重命名 / 删除 / 刷新 收进按需菜单,给前排控件让出宽度。 -->
            <div ref="moreBtn" class="combo__morewrap">
              <button
                class="combo__more"
                type="button"
                data-testid="combo-more"
                aria-label="更多操作"
                title="更多操作"
                :aria-expanded="moreOpen"
                @click="toggleMore"
              ><LnIcon name="more" :size="16" /></button>
            </div>
          </div>
        </div>
      </div>
      <Teleport to="body">
        <div
          v-if="moreOpen"
          ref="morePop"
          class="combo__morepop ln-pop"
          data-testid="combo-more-menu"
          role="menu"
          :style="morePopStyle"
        >
          <button type="button" role="menuitem" data-testid="combo-add" @click="runMore('add')">
            <LnIcon name="plus" :size="14" />添加内容
          </button>
          <button type="button" role="menuitem" @click="runMore('rename')">
            <LnIcon name="edit" :size="14" />重命名
          </button>
          <button type="button" role="menuitem" class="combo__moreitem--danger" @click="runMore('delete')">
            <LnIcon name="trash" :size="14" />删除{{ kindLabel }}
          </button>
          <button type="button" role="menuitem" data-testid="combo-refresh" @click="runMore('refresh')">
            <LnIcon name="refresh" :size="14" />刷新
          </button>
        </div>
      </Teleport>
    </Teleport>

    <!-- embedded 目录内:只换本组件列表,全程不改路由、不丢 scope 高亮 -->
    <template v-if="inDir">
      <LnSpinner v-if="dirLoading && !dirEntries.length" class="combo__loading" />
      <div v-else-if="dirError" class="combo__error">{{ dirError }}</div>
      <LnEmptyState
        v-else-if="!shownDir.length"
        compact
        :icon="dirExists ? (kindFilter === 'all' ? 'folder' : 'filter') : 'info'"
        :title="dirExists ? (kindFilter === 'all' ? '这个文件夹是空的' : '这个分类下没有内容') : '路径已失效'"
        :hint="dirExists ? '返回上级 / 换一个分类继续浏览这个系列' : '该文件夹可能已被移动或删除,返回' + kindLabel + '重新添加'"
      />
      <div v-else class="combo__body" :class="{ 'combo__body--grid': isGrid }" data-testid="combo-dir-body">
        <div
          v-for="it in shownDir"
          :key="it.vpath"
          class="crow"
          :class="{ 'crow--current': isCurrentMedia(it.vpath) }"
          :data-testid="'combo-dir-entry'"
          :data-vpath="it.vpath"
          :data-current="isCurrentMedia(it.vpath) ? 'true' : 'false'"
          @click="armOpen(it.vpath, () => openDirEntry(it))"
          @dblclick.stop.prevent="commitOpen(it.vpath, () => openDirEntry(it))"
        >
          <span class="crow__ic" :data-kind="it.isDir ? 'dir' : fileKind(it.name)">
            <LnIcon v-if="!isGrid || !thumbOf(it.vpath, it.name)" :name="it.isDir ? 'folder' : fileIcon(it.name, false)" :size="17" />
            <img
              v-if="isGrid && thumbOf(it.vpath, it.name)"
              class="crow__thumb"
              :src="thumbOf(it.vpath, it.name)"
              alt=""
              loading="lazy"
              decoding="async"
              @error="hideThumb"
            >
          </span>
          <button class="crow__main" type="button" :title="it.vpath" @click.stop="armOpen(it.vpath, () => openDirEntry(it))" @dblclick.stop.prevent="commitOpen(it.vpath, () => openDirEntry(it))">
            <span class="crow__nm">{{ it.name }}</span>
            <span class="crow__meta">{{ it.isDir ? '文件夹' : `${fileKind(it.name)} · ${fmtSize(it.size)} · ${fmtTime(it.modTime)}` }}</span>
          </button>
        </div>
      </div>
    </template>
    <template v-else>
      <LnSpinner v-if="loading && entries.length === 0" class="combo__loading" />
      <LnErrorState v-else-if="error" :hint="error" :busy="loading" @retry="load" />
      <template v-else>
      <LnEmptyState
        v-if="shown.length === 0"
        :icon="kindFilter === 'all' ? 'film' : 'filter'"
        :title="filter ? '没有匹配的条目' : kindFilter !== 'all' ? '这个分类下没有内容' : `${kindLabel}还是空的`"
        :hint="filter ? '换个关键词试试' : '在文件浏览里勾选文件或文件夹,加入这个' + kindLabel"
      />
      <div v-else class="combo__body" :class="{ 'combo__body--grid': isGrid }" data-testid="combo-entry-body">
        <div
          v-for="(e, ei) in shown"
          :key="e.vpath"
          class="crow"
          :class="{
            'crow--sel': selected.has(e.vpath),
            'crow--missing': e.missing,
            'crow--current': isCurrentMedia(e.vpath),
            'crow--dragging': dragVPath === e.vpath,
            'crow--drag': canReorder,
          }"
          :data-flip-key="e.vpath"
          :draggable="canReorder ? 'true' : 'false'"
          :data-testid="'combo-entry'"
          :data-vpath="e.vpath"
          :data-order="ei"
          :data-current="isCurrentMedia(e.vpath) ? 'true' : 'false'"
          @dragstart="onRowDragStart(e, $event)"
          @dragover="onRowDragOver(e, $event)"
          @drop="onRowDrop($event)"
          @dragend="onRowDragEnd"
          @click="armOpen(e.vpath, () => open(e))"
          @dblclick.stop.prevent="commitOpen(e.vpath, () => open(e))"
        >
          <label class="crow__check" @click.stop>
            <input type="checkbox" :checked="selected.has(e.vpath)" @change="toggleSelect(e.vpath)">
          </label>
          <span class="crow__ic" :data-kind="e.isDir ? 'dir' : fileKind(e.name)">
            <LnIcon v-if="!isGrid || !thumbOf(e.vpath, e.name)" :name="e.isDir ? 'folder' : fileIcon(e.name, false)" :size="17" />
            <img
              v-if="isGrid && thumbOf(e.vpath, e.name)"
              class="crow__thumb"
              :src="thumbOf(e.vpath, e.name)"
              alt=""
              loading="lazy"
              decoding="async"
              @error="hideThumb"
            >
          </span>
          <button class="crow__main" type="button" :title="e.vpath" @click.stop="armOpen(e.vpath, () => open(e))" @dblclick.stop.prevent="commitOpen(e.vpath, () => open(e))">
            <span class="crow__nm">{{ e.name }}</span>
            <span class="crow__meta">
              <template v-if="e.missing">已失效</template>
              <template v-else>{{ e.isDir ? '文件夹' : fmtSize(e.size) }} · {{ libName(e.lib) }}<template v-if="!e.isDir"> · {{ fmtTime(e.modTime) }}</template></template>
            </span>
          </button>
          <button
            class="crow__rm"
            type="button"
            :title="`从${kindLabel}移除「${e.name}」`"
            data-testid="combo-entry-remove"
            @click.stop="removeOne(e)"
          >移除</button>
        </div>
      </div>

      <!-- 合集根视图:文件夹下方展平列出合集内所有文件(含文件夹内部剧集),
           双击直接进入媒体库页内播放器,播单为同类型全部文件。收藏夹不展平。 -->
      <template v-if="showFlat && kindFilter !== 'dir'">
        <div v-if="flatLoading && flatFiles.length === 0" class="combo__flat-loading" data-testid="combo-flat-loading">
          <LnSpinner />
        </div>
        <LnErrorState
          v-else-if="flatError && shownFlat.length === 0"
          data-testid="combo-flat-error"
          :hint="flatError"
          :busy="flatLoading"
          @retry="retryFlat"
        />
        <div v-else-if="shownFlat.length" class="combo__flat" data-testid="combo-flat-files">
          <div class="combo__flat-head">
            <span class="combo__flat-title">合集内所有文件 <small>{{ shownFlat.length }} 项</small></span>
            <span class="combo__flat-hint">双击直接播放 / 查看</span>
          </div>
          <div class="combo__body" :class="{ 'combo__body--grid': isGrid }" data-testid="combo-flat-body">
            <div
              v-for="f in shownFlat"
              :key="f.vpath"
              class="crow"
              :class="{
                'crow--sel': selected.has(f.vpath),
                'crow--current': isCurrentMedia(f.vpath),
              }"
              data-testid="combo-flat-file"
              :data-vpath="f.vpath"
              :data-current="isCurrentMedia(f.vpath) ? 'true' : 'false'"
              :title="f.vpath"
              @click="previewFile(f)"
              @dblclick.stop.prevent="commitOpen(f.vpath, () => openFlat(f))"
            >
              <label class="crow__check" @click.stop>
                <input type="checkbox" :checked="selected.has(f.vpath)" @change="toggleSelect(f.vpath)">
              </label>
              <span class="crow__ic" :data-kind="f.kind">
                <LnIcon v-if="!isGrid || !thumbOf(f.vpath, f.name)" :name="fileIcon(f.name, false)" :size="17" />
                <img
                  v-if="isGrid && thumbOf(f.vpath, f.name)"
                  class="crow__thumb"
                  :src="thumbOf(f.vpath, f.name)"
                  alt=""
                  loading="lazy"
                  decoding="async"
                  @error="hideThumb"
                >
              </span>
              <button
                class="crow__main"
                type="button"
                :title="f.vpath"
                @click.stop="previewFile(f)"
                @dblclick.stop.prevent="commitOpen(f.vpath, () => openFlat(f))"
              >
                <span class="crow__nm">{{ f.name }}</span>
                <span class="crow__meta">{{ f.folder }} · {{ fmtSize(f.size) }} · {{ libName(f.lib) }}</span>
              </button>
            </div>
          </div>
        </div>
      </template>
      </template>
    </template>

    <LnModal v-model="renameOpen" :title="`重命名${kindLabel}`" width="380px">
      <LnField :label="`${kindLabel}名称`">
        <LnInput v-model="renameValue" data-testid="combo-rename-input" :maxlength="100" @keyup.enter="submitRename" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="renameOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!renameValue.trim() || renameBusy" data-testid="combo-rename-ok" @click="submitRename">保存</LnBtn>
      </template>
    </LnModal>

    <ComboAddModal
      v-model="addOpen"
      :existing="existingPaths"
      @add="addEntries"
    />
  </div>
</template>

<style scoped>
.combo {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  min-height: 0;
}
/* embedded:工具栏已上移到页头,内容区只留内容。 */
.combo--embedded { gap: 0; }
.combo__toolbar {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  min-width: 0;
}
/* 工具条两行:第 1 行路径(返回 + 我的收藏 › 容器名),第 2 行操作控件。
   竖排靠 .browse__comboslot 的 flex-direction:column 自然生效,两行各自内部 nowrap。 */
.combo__bar-l1 {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-width: 0;
  min-height: 38px;
  overflow: hidden;
}
.combo__bar-l2 {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 4px;
  min-width: 0;
  flex-wrap: nowrap;
}
/* 第 2 行分左右两组:左组(分类/目录)占满剩余宽度并内部横向滚动,右组(操作)固定宽度贴齐右边缘。
   默认竖排(独立 /combo 页),embedded 下由下面 .combo__toolbar--embedded 覆盖成左右横排。 */
.combo__filters {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: var(--sp-2);
  min-width: 0;
  width: 100%;
}
.combo__ops-right {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: var(--sp-2);
  width: 100%;
}
/* embedded:页头上面已经有「我的收藏 / 我的合集」的标题,工具条缩成两行紧凑条。
   横向内边距交给 .browse__comboslot(它已经给了 var(--sp-3)),这里再加会和上方标题错位。 */
.combo__toolbar--embedded { gap: 2px; }
.combo__toolbar--embedded .combo__bar-l1 { padding: 2px 0 0; }
.combo__toolbar--embedded .combo__bar-l2 {
  flex-direction: row;
  align-items: center;
  padding: 2px 0 4px;
}
.combo__toolbar--embedded .combo__back { width: 32px; height: 32px; }
/* 面包屑首段(我的收藏 / 我的合集):弱化颜色,只做范围上下文,不和容器名抢视觉。 */
.combo__crumb {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex: none;
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  white-space: nowrap;
}
.combo__crumb-sep { flex: none; color: var(--l-text-dim); font-size: var(--fs-sm); }
/* 面包屑首段可点:点击回到「我的收藏 / 我的合集」列表。 */
.combo__crumb--link {
  cursor: pointer;
  border-radius: var(--r-sm, 4px);
}
.combo__crumb--link:hover { color: var(--l-accent); }
.combo__crumb--link:focus-visible {
  outline: 2px solid var(--l-accent);
  outline-offset: 2px;
}
/* embedded 第 1 行:容器名与副标题排在同一行,不再各占一行。 */
.combo__toolbar--embedded .combo__txt {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-width: 0;
}
/* embedded 工具行:左组(分类/目录)占满剩余并内部横向滚动,右组(操作)不压缩贴右。
   内容区在 1440 + 右侧详情栏下只有 ~645px:左组横滚、右组固定,保证右端操作始终贴边可见,
   且面包屑行 + 工具行永远只有两行 chrome。 */
.combo__toolbar--embedded .combo__filters {
  flex: 1 1 auto;
  flex-direction: row;
  align-items: center;
  flex-wrap: nowrap;
  overflow-x: auto;
  scrollbar-width: thin;
  width: auto;
  gap: 3px;
}
.combo__toolbar--embedded .combo__ops-right {
  flex: 0 0 auto;
  flex-direction: row;
  align-items: center;
  flex-wrap: nowrap;
  width: auto;
  gap: 3px;
}
/* 目录工具条:路径很长时跟着整条一起横向滚动,不把右侧控件挤走。 */
.combo__toolbar--embedded .combo__dirhead {
  flex: 0 0 auto;
  min-width: 0;
  padding: 0;
  flex-wrap: nowrap;
  gap: 4px;
}
.combo__toolbar--embedded .combo__dirhead > * { flex: 0 0 auto; }
/* 第 2 行收紧内边距腾宽度:按钮 8px、分类胶囊 6px、视图切换 28px。 */
.combo__bar-l2 .combo__filter { width: 160px; flex: 0 0 160px; }
.combo__bar-l2 .ln-btn { padding-left: 8px; padding-right: 8px; }
.combo__bar-l2 .combo__cat { padding: 0 4px; }
.combo__bar-l2 .combo__cats { gap: 2px; flex: 0 0 auto; }
.combo__bar-l2 .combo__seg button { width: 24px; }
/* 「最近」与上级页 browse__recent--tool 同形态:图标 + 文字,固定高度不压缩。 */
.combo__recent {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  gap: 4px;
  height: 32px;
  padding: 0 6px;
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  white-space: nowrap;
}
.combo__recent:hover { color: var(--l-primary); background: var(--l-surface-high); }
/* 更多菜单锚点 + 浮层:浮层 Teleport 到 body,避免被工具条的 overflow-x:auto 裁掉。 */
.combo__morewrap { flex: 0 0 auto; }
.combo__more {
  display: inline-grid;
  place-items: center;
  width: 28px;
  height: 32px;
  flex: none;
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
}
.combo__more:hover, .combo__more[aria-expanded='true'] { color: var(--l-primary); background: var(--l-surface-high); }
.combo__morepop {
  position: fixed;
  z-index: 920;
  display: flex;
  flex-direction: column;
  min-width: 168px;
  padding: 4px;
}
.combo__morepop button {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: 32px;
  padding: 0 10px;
  border-radius: var(--radius-sm);
  color: var(--l-text);
  font-size: var(--fs-sm);
  text-align: left;
  white-space: nowrap;
}
.combo__morepop button:hover { background: var(--l-surface-high); color: var(--l-primary); }
.combo__morepop .combo__moreitem--danger { color: var(--l-danger, #ef4444); }
.combo__morepop .combo__moreitem--danger:hover { background: var(--l-surface-high); }
/* 容器名降为次级标题:页面标题是上面的「我的收藏」,这里不该同字号抢戏。 */
.combo__toolbar--embedded .combo__title { font-size: var(--fs-sm); font-weight: 600; margin: 0; }
.combo__toolbar--embedded .combo__title--leaf { font-weight: 500; color: var(--l-text-dim); }
.combo__toolbar--embedded .combo__sub { margin-top: 0; white-space: nowrap; }
.combo__back {
  width: 30px;
  height: 30px;
  flex: none;
  display: inline-grid;
  place-items: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
  transition: color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.combo__back:hover { color: var(--l-text); background: var(--l-surface-high); }
.combo__txt { min-width: 0; }
.combo__title { font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; line-height: 1.2; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
/* 容器名在「已下钻目录」时可点,点回合集根。 */
.combo__title--link { cursor: pointer; }
.combo__title--link:hover { color: var(--l-accent); }
.combo__sub { margin-top: 3px; font-size: var(--fs-sm); color: var(--l-text-dim); }
.combo__ops { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; min-width: 0; }
.combo__filter { width: 176px; }
/* 视图切换:两个纯图标按钮(无文字),浅色圆角容器 + 选中态主色图标,扁平无阴影。 */
.combo__seg {
  display: inline-flex;
  flex: none;
  gap: 2px;
  padding: 2px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
}
.combo__seg button {
  display: inline-grid;
  place-items: center;
  width: 30px;
  height: 28px;
  padding: 0;
  border-radius: calc(var(--radius-md) - 4px);
  color: var(--l-text-dim);
  transition: color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.combo__seg button:hover { color: var(--l-primary); background: var(--l-surface); }
.combo__seg button.on { color: var(--l-primary); background: var(--l-surface); }
/* 系列分类 chip:与媒体库 chip 同高同色,选中态用主色低透明填充。 */
.combo__cats { display: flex; flex-wrap: wrap; gap: var(--sp-2); min-width: 0; }
/* 第 2 行是 nowrap 的横向条:分类胶囊自己也不许折行,否则整条会变两行高。 */
.combo__toolbar--embedded .combo__cats { flex-wrap: nowrap; flex: none; }
.combo__cat {
  display: inline-flex;
  flex: none;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 10px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  white-space: nowrap;
  transition: color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease),
    background-color var(--dur-fast) var(--ease);
}
.combo__cat:hover { color: var(--l-primary); border-color: var(--l-primary); }
.combo__cat.on {
  color: var(--l-primary);
  border-color: var(--l-primary);
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface));
}
/* 输入框与按钮同高,避免一条工具条里出现 44px 与 32px 两种控件。 */
.combo__all { cursor: pointer; }
.combo__all input { accent-color: var(--l-primary); width: 15px; height: 15px; margin: 0; }
.combo__sel { color: var(--l-primary); font-weight: 600; }
/* 工具条里的 label / 计数与 LnBtn、输入框统一 32px,不再靠文字自然行高。 */
.combo__tbtn { display: inline-flex; align-items: center; min-height: 32px; }
.combo__hint { color: var(--l-text-dim); }
/* 输入框与按钮同高,避免一条工具条里出现 44px 与 32px 两种控件。 */
.combo__toolbar--embedded .combo__filter :deep(.ln-input__el) { min-height: 32px; }
.combo__toolbar--embedded .combo__seg button { height: 26px; }
.combo__loading { margin: var(--sp-6) auto; }
.combo__error { color: var(--l-red); font-size: var(--fs-sm); padding: var(--sp-3); }
/* 合集根视图展平区:紧跟在文件夹列表下方,标题与小提示都用静态 token 回退。 */
.combo__flat { display: flex; flex-direction: column; gap: var(--sp-2); margin-top: var(--sp-2); }
.combo__flat-head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); min-width: 0; }
.combo__flat-title { font-size: var(--fs-sm); font-weight: var(--fw-semibold); color: var(--l-text); }
.combo__flat-title small { font-size: var(--fs-caption); font-weight: 400; color: var(--l-text-dim); }
.combo__flat-hint { font-size: var(--fs-caption); color: var(--l-text-dim); white-space: nowrap; }
.combo__flat-loading { display: flex; justify-content: center; padding: var(--sp-3); }
.combo__body {
  display: flex;
  flex-direction: column;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  overflow: hidden;
}
.combo__body--grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(190px, 1fr));
  gap: var(--sp-3);
  padding: 0;
  border: 0;
  background: none;
  overflow: visible;
}
/* 合集条目可拖拽排序:抓手光标 + 拖动时微透明(不额外加阴影)。 */
.crow--drag { cursor: grab; }
.crow--drag:active { cursor: grabbing; opacity: 0.72; }
.crow {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: 4px var(--sp-3);
  min-height: 40px;
  border-bottom: 1px solid var(--l-outline);
  border-bottom-color: color-mix(in srgb, var(--l-outline) 60%, transparent);
  background: var(--l-surface);
  transition: background-color var(--dur-fast) var(--ease);
}
.crow:last-child { border-bottom: 0; }
.crow:not(.crow--sel):not(.crow--current):hover { background: var(--l-surface-high); }
/* 选中:12% 主色底 + 1px 主色内描边 + 左侧 3px 主色条,松手后仍然显眼。 */
.crow--sel {
  background: var(--l-surface-high); /* fallback */
  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
  box-shadow: inset 3px 0 0 var(--l-primary);
  box-shadow: inset 3px 0 0 color-mix(in srgb, var(--l-primary) 75%, transparent);
}
.crow--sel .crow__nm { color: var(--l-primary); font-weight: var(--fw-semibold); }
/* 被拖起的源卡片:轻微放大 + 抬升阴影 + 半透明 + 虚描边,和「让位中的其它条目」区分开。
   transform / opacity / box-shadow 走与 FLIP 同量级的缓动,抬起与落下都不生硬。 */
.crow--dragging {
  position: relative;
  z-index: 3;
  opacity: 0.86;
  transform: scale(1.015);
  outline: 1px dashed var(--l-primary);
  outline-offset: -1px;
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 7%, var(--l-surface));
  box-shadow: 0 8px 22px rgba(0, 0, 0, 0.16);
  box-shadow: 0 8px 22px color-mix(in srgb, var(--l-ink) 16%, transparent);
  transition: transform var(--dur) var(--ease), opacity var(--dur) var(--ease),
    box-shadow var(--dur) var(--ease);
}
.crow--dragging .crow__nm { color: var(--l-primary); }
.crow--missing .crow__nm { color: var(--l-text-dim); text-decoration: line-through; }
/* 当前在媒体库播放/查看的条目:左侧主色竖条 + 名称着色,扁平无阴影。 */
.crow--current {
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 6%, var(--l-surface));
  box-shadow: inset 3px 0 0 var(--l-primary);
  box-shadow: inset 3px 0 0 color-mix(in srgb, var(--l-primary) 80%, transparent);
}
.crow--current .crow__nm { color: var(--l-primary); font-weight: var(--fw-semibold); }
.combo__body--grid .crow--current { box-shadow: inset 0 3px 0 var(--l-primary); box-shadow: inset 0 3px 0 color-mix(in srgb, var(--l-primary) 80%, transparent); }
.combo__body--grid .crow__thumb { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.combo__body--grid .crow__ic { position: relative; overflow: hidden; }
.combo__body--grid .crow__ic .ln-ic { position: relative; z-index: 1; }
.combo__body--grid .crow__ic .crow__thumb { z-index: 0; opacity: 0.88; }
.combo__body--grid .crow {
  position: relative;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--sp-2);
  min-height: 112px;
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  min-width: 0;
}
.combo__body--grid .crow:not(.crow--sel):not(.crow--current):hover { border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline)); }
.combo__body--grid .crow:last-child { border-bottom: var(--stroke) solid var(--l-outline); }
.combo__body--grid .crow--sel {
  border-color: var(--l-primary);
  box-shadow: none;
  outline: 2px solid var(--l-primary);
  outline-offset: -2px;
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
}
.combo__body--grid .crow--sel .crow__nm { color: var(--l-primary); font-weight: var(--fw-semibold); }
.combo__body--grid .crow__ic { width: 36px; height: 36px; }
.combo__body--grid .crow__main { width: 100%; flex: 1 1 auto; }
/* 勾选框:默认隐藏(visibility + opacity 双保险,不占焦点),仅在行 hover / 键盘聚焦 /
   已选中时显示;网格模式同样规则。回收站/分享的勾选各自在 TrashRow / ShareCard 内,同样默认隐藏。 */
.combo__body--grid .crow__check { position: absolute; top: 8px; right: 8px; }
.combo__body--grid .crow:hover .crow__check,
.combo__body--grid .crow:focus-within .crow__check,
.combo__body--grid .crow--sel .crow__check { opacity: 1; visibility: visible; }
.combo__body--grid .crow__rm { position: absolute; right: 8px; bottom: 8px; }
.crow__check {
  display: inline-flex;
  flex: none;
  opacity: 0;
  visibility: hidden;
  transition: opacity var(--dur-fast) var(--ease), visibility var(--dur-fast) var(--ease);
}
.crow:hover .crow__check,
.crow:focus-within .crow__check,
.crow--sel .crow__check { opacity: 1; visibility: visible; }
@media (hover: none) { .crow__check { opacity: 1; visibility: visible; } }
.crow__ic {
  flex: none;
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-primary);
}
.crow__ic[data-kind='image'] { color: var(--l-green); }
.crow__ic[data-kind='video'] { color: var(--l-rose); }
.crow__ic[data-kind='audio'] { color: var(--l-amber); }
.crow__main {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 0;
  padding: 0;
  text-align: left;
}
.crow__nm { display: block; max-width: 100%; line-height: 1.35; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); }
.crow__meta { display: block; font-size: var(--fs-caption); line-height: 1.3; color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 100%; }
/* 单条移除改为明确的「移除」文字按钮 + 确认框,不再用 hover 出现的裸 X。 */
.crow__rm {
  flex: none;
  height: 28px;
  padding: 0 10px;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  white-space: nowrap;
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.crow:hover .crow__rm,
.crow__rm:focus-visible { opacity: 1; }
.crow__rm:hover {
  color: var(--l-danger);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-danger) 10%, var(--l-surface));
}
/* embedded 页内目录:返回上级 / 返回合集 + 当前路径,扁平无阴影 */
.combo__dirhead {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  padding: 2px 2px var(--sp-1);
}
.combo__dirpath {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
@media (max-width: 720px) {
  .combo__filter { width: 100%; }
  /* 只有窄屏才允许第 2 行折行:再宽就靠横向滚动,保证 chrome 永远是两行。 */
  .combo__bar-l2 { flex-wrap: wrap; }
  .combo__toolbar--embedded .combo__filters,
  .combo__toolbar--embedded .combo__ops-right {
    flex: 1 1 100%;
    flex-wrap: wrap;
    width: 100%;
    overflow-x: visible;
  }
}

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .combo__title { font-size: var(--fs-xl); }
}
</style>
