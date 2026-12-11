// 保险箱「我的系列」的条目管理:上移/下移与拖拽重排(先本地生效再整表持久化)、
// 多选移除(文件夹记录与展开条目统一映射回真实记录路径)、加入系列、系列内下钻。
// 系列数据(series ref)与打开状态由调用方持有;本模块只改它们的值。
import { computed, ref, watch } from 'vue'
import { vaultLs } from '@/api/modules/vault'
import {
  vaultSeriesAdd, vaultSeriesMove, vaultSeriesReorder, vaultSeriesRemove,
} from '@/api/modules/vault'
import { moveItem, seriesPathCovers } from '@/lib/vaultSeriesPick'
import { toast } from '@/stores/toast'
import type { VaultEntry, VaultSeriesItem } from '@/api/modules/vault'

export function useSeriesEntries(deps: {
  vault: { vt: string | null }
  series: { value: VaultSeriesItem[] }
  seriesId: { value: string }
  seriesEntries: { value: VaultEntry[] }
  seriesIndexOf: (pth: string) => number
  seriesTarget: { value: VaultEntry | VaultEntry[] | null }
  seriesOpen: { value: boolean }
  seriesFilter: { value: string }
  sel: { value: string }
  cursor: { value: number }
  scope: { value: string }
  flat: { value: VaultEntry[] }
  loadFlat: () => void | Promise<void>
  loadSeries: () => void | Promise<void>
  replaceSeries: (next: VaultSeriesItem) => void
  seriesRecordPath: (e: VaultEntry) => string
  errText: (e: unknown, fallback: string) => string
  /** 拖拽重排的拖动条目路径(与保险箱目录拖拽共用同一个 ref)。 */
  dragPath: { value: string }
  /** 打开系列时清掉「进入目录前的来源」(返回键据此回原处)。 */
  clearDirReturn: () => void
  /** 内部拖拽开始的通用处理(记 dragPath 由本模块负责,其余交回调用方)。 */
  onDragStart: (e: VaultEntry, ev: DragEvent) => void
  onDragEnd: () => void
}) {
  /** 拖拽重排:当前悬停的目标文件夹。 */
  const dragOverSeriesPath = ref('')

  /** 系列里点开的文件夹(系列内下钻);返回键先回到系列列表。 */
  const seriesDrillStack = ref<VaultEntry[]>([])
  const seriesDrill = computed<VaultEntry | null>(() => seriesDrillStack.value[seriesDrillStack.value.length - 1] ?? null)
  /**
   * 系列内下钻目录的真实清单:直接向服务端 ls,不依赖 walkVault(其有 2000 项/深度 5 上限,大库会漏)。
   * 以前只 watch computed 的对象引用:重复进同一目录时 push 的可能是同一个对象,watch 不触发,
   * 上一次失败留下的 [] 就被当成「空文件夹」。现在由 enter()/backToSeries() 显式调用,
   * 并用请求序号做竞态防护(连点两次只认最后一次结果)。
   */
  const seriesDrillEntries = ref<VaultEntry[]>([])
  const seriesDrillLoading = ref(false)
  const seriesDrillError = ref('')
  let drillSeq = 0
  let stopVtWatch: (() => void) | null = null

  function cancelVtWatch(): void {
    stopVtWatch?.()
    stopVtWatch = null
  }

  /** vt(解锁 token)还没就绪:等它就绪后重试,不用空数组冒充「空文件夹」。 */
  function waitForVt(seq: number, dirPath: string): void {
    cancelVtWatch()
    stopVtWatch = watch(
      () => deps.vault.vt,
      (vt) => {
        if (!vt) return
        cancelVtWatch()
        if (seq === drillSeq) void loadSeriesDrill(dirPath)
      },
    )
    window.setTimeout(() => {
      if (seq !== drillSeq || deps.vault.vt) return
      cancelVtWatch()
      seriesDrillLoading.value = false
      seriesDrillError.value = '保险箱尚未解锁，无法读取文件夹'
    }, 5000)
  }

  async function loadSeriesDrill(dirPath: string): Promise<void> {
    cancelVtWatch()
    const seq = ++drillSeq
    if (!dirPath) {
      seriesDrillEntries.value = []
      seriesDrillLoading.value = false
      seriesDrillError.value = ''
      return
    }
    seriesDrillEntries.value = []
    seriesDrillError.value = ''
    seriesDrillLoading.value = true
    if (!deps.vault.vt) {
      waitForVt(seq, dirPath)
      return
    }
    try {
      const list = await vaultLs(deps.vault.vt, dirPath)
      if (seq !== drillSeq) return
      seriesDrillEntries.value = list
    } catch (err) {
      if (seq !== drillSeq) return
      seriesDrillError.value = deps.errText(err, '读取文件夹失败')
    } finally {
      if (seq === drillSeq) seriesDrillLoading.value = false
    }
  }

  /** 清空整个下钻栈及上一次的 entries/错误,避免旧目录内容闪现。 */
  function clearDrill(): void {
    cancelVtWatch()
    drillSeq++
    seriesDrillStack.value = []
    seriesDrillEntries.value = []
    seriesDrillLoading.value = false
    seriesDrillError.value = ''
  }

  // 只在「路径字符串」变化时补一次加载;重复进入同一路径由 enter() 显式调用 loadSeriesDrill。
  watch(() => seriesDrill.value?.path ?? '', (p) => { void loadSeriesDrill(p) })

  /** 系列内上移 / 下移(触屏和键盘可用的替代拖拽)。 */
  async function moveSeriesEntry(e: VaultEntry, delta: number) {
    if (!deps.vault.vt || !deps.seriesId.value) return
    const from = deps.seriesIndexOf(e.path)
    const to = from + delta
    if (from < 0 || to < 0 || to >= deps.seriesEntries.value.length) return
    const order = moveItem(
      deps.seriesEntries.value.map((x) => x.path),
      from,
      to,
    )
    deps.series.value = deps.series.value.map((it) => (it.id === deps.seriesId.value ? { ...it, paths: order } : it))
    try {
      deps.replaceSeries(await vaultSeriesMove(deps.vault.vt, deps.seriesId.value, e.path, delta))
    } catch (err) {
      toast(deps.errText(err, '排序失败'), 'err')
      void deps.loadSeries()
    }
  }

  /** 拖拽落点:把 dragPath 挪到 target 的位置后整表提交。 */
  async function dropSeriesOn(target: VaultEntry) {
    const from = deps.dragPath.value
    deps.dragPath.value = ''
    dragOverSeriesPath.value = ''
    if (!deps.vault.vt || !deps.seriesId.value || !from || from === target.path) return
    const cur = deps.series.value.find((it) => it.id === deps.seriesId.value)
    if (!cur) return
    const to = cur.paths.indexOf(target.path)
    if (to < 0) return // 目标不在系列里(理论上不会发生)
    const order = moveItem(cur.paths, cur.paths.indexOf(from), to)
    // 先本地生效再持久化,拖完立刻看到结果
    deps.series.value = deps.series.value.map((it) => (it.id === cur.id ? { ...it, paths: order } : it))
    try {
      deps.replaceSeries(await vaultSeriesReorder(deps.vault.vt, deps.seriesId.value, order))
    } catch (err) {
      toast(deps.errText(err, '排序失败'), 'err')
      void deps.loadSeries()
    }
  }

  function onSeriesDragStart(e: VaultEntry, ev: DragEvent) {
    deps.dragPath.value = e.path
    deps.onDragStart(e, ev)
  }

  function onSeriesDragOver(e: VaultEntry, ev: DragEvent) {
    if (!deps.dragPath.value) return
    ev.preventDefault()
    dragOverSeriesPath.value = e.path
  }

  function onSeriesDragEnd() {
    deps.dragPath.value = ''
    dragOverSeriesPath.value = ''
    deps.onDragEnd()
  }

  /** 系列内多选移除:先本地生效再整表补删,失败时回读服务端。 */
  async function batchRemoveFromSeries(targets: VaultEntry[]) {
    const id = deps.seriesId.value
    const cur = deps.series.value.find((it) => it.id === id)
    if (!deps.vault.vt || !cur || !targets.length) return
    // 系列里可能是「文件夹记录 + 展开出来的文件」:统一映射回真正记录的那条路径,否则服务端按路径精确匹配会删不掉。
    const keys = [...new Set(targets.map((t) => seriesRemoveKey(id, t)))]
    const gone = new Set(keys)
    deps.series.value = deps.series.value.map((it) => (it.id === id ? { ...it, paths: it.paths.filter((p) => !gone.has(p)) } : it))
    deps.sel.value = ''
    try {
      let next = cur
      for (let i = 0; i < keys.length; i += 50) {
        next = await vaultSeriesRemove(deps.vault.vt, id, keys.slice(i, i + 50))
      }
      deps.replaceSeries(next)
      toast(`已从系列移除 ${targets.length} 项`, 'ok')
    } catch (err) {
      toast(deps.errText(err, '移除失败'), 'err')
      void deps.loadSeries()
    }
  }

  async function addToSeries(id: string) {
    const target = deps.seriesTarget.value
    const targets = Array.isArray(target) ? target : target ? [target] : []
    if (!targets.length || !deps.vault.vt) return
    try {
      const next = await vaultSeriesAdd(deps.vault.vt, id, targets.map(deps.seriesRecordPath))
      deps.replaceSeries(next)
      deps.seriesOpen.value = false
      toast(`已加入「${next.name}」${targets.length} 项`, 'ok')
    } catch (err) {
      toast(err instanceof Error ? err.message : '加入失败', 'err')
    }
  }

  /** 移出系列时要删的键:直接加入的条目用原路径;文件夹展开出来的条目只能用「文件夹/子路径」删它自己。 */
  function seriesRemoveKey(id: string, e: VaultEntry): string {
    const cur = deps.series.value.find((it) => it.id === id)
    if (!cur) return e.path
    const raw = e.path.replace(/\\/g, '/').replace(/^\/+/, '')
    // 服务端存的是「前导 / + 目录结尾 /」的规范化路径,前端条目可能是四种写法之一;
    // 不逐一试一遍就会「点了从系列移除但文件夹还在」(尤其是直接加入的文件夹本身)。
    const cands = raw.endsWith('/') ? [`/${raw}`, raw, `/${raw.replace(/\/+$/, '')}`] : [`/${raw}`, raw, `/${raw}/`]
    const exact = cands.find((c) => cur.paths.includes(c))
    if (exact) return exact
    const owner = cur.paths.find((p) => p.endsWith('/') && seriesPathCovers(p, `/${raw}`))
    return owner ?? e.path
  }

  async function removeFromSeries(e: VaultEntry) {
    if (!deps.seriesId.value || !deps.vault.vt) return
    try {
      const next = await vaultSeriesRemove(deps.vault.vt, deps.seriesId.value, [seriesRemoveKey(deps.seriesId.value, e)])
      deps.replaceSeries(next)
      deps.sel.value = ''
      toast('已从系列移除', 'ok')
    } catch (err) {
      toast(err instanceof Error ? err.message : '移除失败', 'err')
    }
  }

  /** 系列内「移出系列」:批量移除(vaultSeriesRemove 按 50 个一批补删,失败回读服务端)。 */
  async function removeSelectedFromSeries(targets: VaultEntry[]) {
    await batchRemoveFromSeries(targets)
  }

  function openSeries(id: string) {
    clearDrill()
    deps.clearDirReturn()
    deps.seriesId.value = id
    deps.scope.value = `s:${id}`
    deps.seriesFilter.value = ''
    deps.sel.value = ''
    deps.cursor.value = -1
    if (!deps.flat.value.length) void deps.loadFlat()
  }

  function backToSeries() {
    if (seriesDrillStack.value.length) {
      seriesDrillStack.value = seriesDrillStack.value.slice(0, -1)
      deps.sel.value = ''
      deps.cursor.value = -1
      // 回到上一级:显式重拉上一级目录,而不是指望 watch 对象引用变化(同一个对象不会触发)。
      void loadSeriesDrill(seriesDrill.value?.path ?? '')
      return
    }
    clearDrill()
    deps.scope.value = 'series'
    deps.seriesFilter.value = ''
    deps.seriesId.value = ''
    deps.sel.value = ''
    deps.cursor.value = -1
  }

  return {
    dragOverSeriesPath,
    seriesDrillStack, seriesDrill, seriesDrillEntries, seriesDrillLoading, seriesDrillError,
    loadSeriesDrill, clearDrill,
    moveSeriesEntry, dropSeriesOn, onSeriesDragStart, onSeriesDragOver, onSeriesDragEnd,
    batchRemoveFromSeries, addToSeries, seriesRemoveKey, removeFromSeries, removeSelectedFromSeries,
    openSeries, backToSeries,
  }
}
