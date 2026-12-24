// 聚合范围的数据层:rows、筛选状态、缓存、在途合并、翻页。
// 渲染与事件转发留在 BrowseView;这里只管「拉哪一页、怎么缓存、怎么去重」。
import { computed, ref, watch, type ComputedRef, type Ref } from 'vue'
import { useBrowseStore } from '@/stores/browse'
import { toast } from '@/stores/toast'
import {
  favoritesListPage,
  favFoldersList,
  splitVPath as splitFavVPath,
  type FavFolder,
} from '@/api/modules/favorites'
import { collectionsListPage } from '@/api/modules/collection'
import { sharesListPage } from '@/api/modules/shares'
import { trashListPage } from '@/api/modules/trash'
import { fmtTime } from '@/lib/format'
import { filterAggRows, filterCollectionRows, sortAggRows, sortTrashRows, type AggFilterKind } from './aggRows'
import { OfflineCache } from '@/lib/offlineCache'
import { shouldUseCache } from '@/lib/offlineState'
import { markCacheServed } from '@/api/offline'
import { filterTrashRowsSince, trashTimeSince, type TrashTimeRange } from './trashFilter'
import type { AggRow, AggScope } from './agg'
import type { OverviewResp } from '@/api/modules/storage'

// 聚合范围的行缓存(key = scope|筛选快照:同一范围换筛选不能复用另一组结果)。
// 写操作后由 BrowseView 按范围前缀清空,避免删掉的条目从缓存里被画回来。
export const aggCache = new Map<string, { rows: AggRow[]; total: number; at: number }>()

/** 合集条目归一:字符串路径兜底成 {vpath,name,isDir,missing}(真实接口已是对象)。 */
function normCollEntries(list: unknown[]): { vpath: string; name: string; isDir: boolean; missing: boolean }[] {
  return list.map((raw) => {
    if (typeof raw === 'string') return { vpath: raw, name: raw.split('/').pop() || raw, isDir: false, missing: false }
    const o = (raw || {}) as { vpath?: string; name?: string; isDir?: boolean; missing?: boolean }
    const vpath = o.vpath || ''
    return { vpath, name: o.name || vpath.split('/').pop() || '', isDir: !!o.isDir, missing: !!o.missing }
  })
}

/** 聚合范围的离线兜底缓存:key 与 aggCache 相同(scope+筛选快照),落 localStorage。 */
const aggOfflineCache = new OfflineCache({ keyPrefix: 'lnp:offline:agg' })

/**
 * 写操作后让某聚合范围的所有缓存(内存 + 离线兜底)一起失效。
 * 只清内存 aggCache 不够:离线兜底仍留着旧页,断网重进会把删掉的条目画回来(W-03)。
 */
export function invalidateAggOffline(sc: AggScope): void {
  for (const k of Array.from(aggCache.keys())) if (k.startsWith(`${sc}|`)) aggCache.delete(k)
  aggOfflineCache.removePrefix(`${sc}|`)
}
export type RailLib = OverviewResp['libs'][number]

export interface AggQuery {
  q: string
  kind: AggFilterKind
  lib: string
  from: number
  /** 分享状态筛选(仅 shares 范围生效,其余恒为空)。 */
  state: string
}

export interface AggScopeLoadInput {
  scope: ComputedRef<AggScope | ''>
  railLibs: Ref<RailLib[]>
  aggRow: Ref<AggRow | null>
}

export interface AggScopeApi {
  aggRows: Ref<AggRow[]>
  aggLoading: Ref<boolean>
  aggError: Ref<string>
  favFolders: Ref<FavFolder[]>
  favFoldersCollapsed: Ref<boolean>
  aggKind: Ref<AggFilterKind>
  aggKeyword: Ref<string>
  /** 分享状态筛选(全部为空串)。 */
  aggShareState: Ref<string>
  trashLib: Ref<string>
  trashTime: Ref<TrashTimeRange>
  hasTrashFilter: ComputedRef<boolean>
  aggViewRows: ComputedRef<AggRow[]>
  trashLibOptions: ComputedRef<{ id: string; name: string }[]>
  aggTotal: Ref<number>
  aggLoadingMore: Ref<boolean>
  aggHasMore: ComputedRef<boolean>
  loadAgg: (opts?: { force?: boolean }) => Promise<void>
  loadMoreAgg: () => Promise<void>
  reloadFavFolders: () => Promise<void>
  onAggKind: (k: AggFilterKind) => void
  onAggFilter: (v: string) => void
  onAggShareState: (v: string) => void
  currentAggQuery: () => AggQuery
  hasAggQuery: (f: AggQuery) => boolean
  /** 服务端分页游标(W-02):loadMoreAgg 用它而非 aggRows.length,供测试断言。 */
  aggServerOffset: () => number
}

export function useAggScope(input: AggScopeLoadInput): AggScopeApi {
  const { scope, railLibs, aggRow } = input
  const store = useBrowseStore()

  const aggRows = ref<AggRow[]>([])
  const aggLoading = ref(false)
  /** 聚合列表加载失败文案:空态与失败必须分开,失败要给重试出口。 */
  const aggError = ref('')
  /** 收藏夹(收藏分组):我的收藏范围内的分组条 + 「加入收藏夹」选择器。
   *  必须声明在 loadAgg 之前:聚合视图 immediate watch 会在 setup 期调用 loadAgg → reloadFavFolders。 */
  const favFolders = ref<FavFolder[]>([])
  /** 收藏夹小节折叠态(仅视图状态,不持久化——刷新后默认展开,避免用户以为收藏夹丢了)。 */
  const favFoldersCollapsed = ref(false)

  const aggBaseRows = computed(() =>
    scope.value === 'trash'
      ? sortTrashRows(aggRows.value, store.sortKey, store.sortDir)
      : sortAggRows(aggRows.value, store.sortKey, store.sortDir),
  )
  /** R03/R04:类型 + 关键词过滤状态。筛选条只改这两个 ref,不改动后端数据。 */
  const aggKind = ref<AggFilterKind>('all')
  const aggKeyword = ref('')
  const aggShareState = ref('')
  /** 回收站专属筛选:按库 + 删除时间,与类型/关键词串联(其它 scope 恒为不过滤)。 */
  const trashLib = ref('')
  const trashTime = ref<TrashTimeRange>('all')
  /**
   * 时间窗的 from 只在筛选变更那一刻算一次并冻结。
   * 若每次 currentAggQuery() 都调 trashTimeSince(Date.now()),跨秒时 aggQueryKey 会跟着变 →
   * current() 守卫把在途响应丢弃(列表看着没筛)、aggCache 也跨秒失效。
   */
  const trashSince = ref(0)
  watch(trashTime, (v) => { trashSince.value = trashTimeSince(v) }, { immediate: true })
  const hasTrashFilter = computed(() => scope.value === 'trash' && (!!trashLib.value || trashTime.value !== 'all'))

  /** 一次列表请求的筛选快照:缓存、在途合并、深链判定都按它分区,避免旧筛选结果回灌。 */
  function currentAggQuery(): AggQuery {
    const trash = scope.value === 'trash'
    const shares = scope.value === 'shares'
    return {
      q: aggKeyword.value.trim(),
      // 分享没有类型筛选,统一按 all 传给服务端(状态筛选走 state 参数)。
      kind: shares ? 'all' : aggKind.value,
      lib: trash ? trashLib.value : '',
      from: trash ? trashSince.value : 0,
      state: shares ? aggShareState.value : '',
    }
  }
  function aggQueryKey(sc: AggScope, f: AggQuery): string {
    return [sc, f.kind, f.q.toLowerCase(), f.lib, f.from, f.state].join('|')
  }
  function hasAggQuery(f: AggQuery): boolean {
    return !!(f.q || f.kind !== 'all' || f.lib || f.from || f.state)
  }

  const aggViewRows = computed(() => {
    // 筛选请求失败时保留上一次的结果,并跳过这轮没生效的筛选条件:
    // 否则「关键词没匹配上」的空态会盖住本来还在手上的列表,错误也就无从重试。
    if (aggError.value && aggBaseRows.value.length) return aggBaseRows.value
    // 合集按「内含条目类型」筛选(类型键语义见 filterCollectionRows),其余范围按条目自身类型。
    const rows =
      scope.value === 'shares'
        ? aggBaseRows.value // 分享按服务端 q(关键词) + state(状态) 筛选
        : scope.value === 'collections'
          ? filterCollectionRows(aggBaseRows.value, aggKind.value, aggKeyword.value)
          : filterAggRows(aggBaseRows.value, aggKind.value, aggKeyword.value)
    return scope.value === 'trash'
      ? filterTrashRowsSince(rows, trashLib.value, trashSince.value)
      : rows
  })
  /**
   * 下拉只列实际有回收站内容的库:跨筛选累计见过的库,避免选了 lib1 后
   * 服务端只回 lib1 的行、下拉跟着塌成只剩 lib1 而无法直接切到别的库。
   */
  const trashKnownLibs = ref<string[]>([])
  function rememberTrashLibs(rows: AggRow[]): void {
    if (!rows.some((r) => r.lib && !trashKnownLibs.value.includes(r.lib))) return
    const seen = new Set(trashKnownLibs.value)
    for (const r of rows) if (r.lib) seen.add(r.lib)
    trashKnownLibs.value = Array.from(seen).sort()
  }
  const trashLibOptions = computed(() => {
    const seen = new Set(trashKnownLibs.value)
    if (trashLib.value) seen.add(trashLib.value)
    return Array.from(seen).sort().map((id) => ({ id, name: libNameOf(id) }))
  })
  function onAggKind(k: AggFilterKind): void {
    aggKind.value = k
  }
  function onAggFilter(v: string): void {
    aggKeyword.value = v
  }
  function onAggShareState(v: string): void {
    aggShareState.value = v === 'all' ? '' : v
  }

  /** 服务端时间字段统一为 Unix 秒(见 server/collections.go msThreshold),此处仅把 0/缺省归一为 undefined */
  function toSec(t?: number) {
    return t || undefined
  }
  function libNameOf(id?: string) {
    return railLibs.value.find((l) => l.id === (id || ''))?.name || id || ''
  }

  /**
   * 聚合范围的行缓存。
   * 以前每次切 scope 都全量重拉:来回切四趟 = 8 个请求 + 4 次 loading 闪烁,
   * 而这段时间列表内容其实没变。现在命中缓存先出内容,超过 TTL 再后台静默刷新。
   */
  const AGG_CACHE_TTL = 5 * 60 * 1000
  const aggTotal = ref(0)
  const aggLoadingMore = ref(false)
  const aggHasMore = computed(() => !!scope.value && aggRows.value.length < aggTotal.value)

  function writeAggCache(key: string, rows: AggRow[], total: number): void {
    aggCache.set(key, { rows, total, at: Date.now() })
    // 同时落 localStorage 供离线兜底(超 1MB 的极端结果会被 OfflineCache 拒绝)。
    aggOfflineCache.write(key, { rows, total })
  }

  /** 聚合列表每页条数:与「我的收藏 / 回收站」首屏体感对齐,再靠「继续加载」翻页。 */
  const AGG_PAGE_SIZE = 50
  /**
   * 服务端分页游标(W-02):独立于 aggRows 的长度。
   * 跨设备写入或写操作后行被去重(长度不增长),此时若用 aggRows.length 当 offset,
   * 会永远停在同几行上,aggHasMore 恒 true → 「继续加载」空转。
   * 每次成功请求把游标推进 AGG_PAGE_SIZE,写操作/重置时归零。
   */
  let aggServerOffset = 0
  let aggOffsetKey = ''
  function resetAggOffset(sc: AggScope, f: AggQuery): void {
    const k = aggQueryKey(sc, f)
    if (k !== aggOffsetKey) {
      aggServerOffset = 0
      aggOffsetKey = k
    }
  }

  interface AggPageResult { rows: AggRow[]; total: number }

  /** 拉取某个 scope 的一页原始行(不做缓存与 loading 管理)。 */
  async function fetchAggRows(sc: AggScope, offset: number, f: AggQuery): Promise<AggPageResult> {
    const page = {
      limit: AGG_PAGE_SIZE,
      offset,
      q: f.q || undefined,
      kind: f.kind === 'all' ? undefined : f.kind,
      lib: f.lib || undefined,
      from: f.from || undefined,
      state: f.state || undefined,
    }
    let rows: AggRow[] = []
    let total = 0
    if (sc === 'favorites') {
      // 收藏夹与散落收藏必须等齐再落地,否则 aggLoading=false 时收藏夹还没回来,
      // 内容区会先闪一帧「还没有收藏」。收藏夹不分页,只在首页等它。
      const [p] = await Promise.all([favoritesListPage(page), offset === 0 ? reloadFavFolders() : Promise.resolve()])
      rows = (p.items ?? []).map((f) => {
        const sp = splitFavVPath(f.vpath)
        return {
          key: f.vpath,
          name: f.name,
          isDir: f.isDir,
          time: toSec(f.addedAt),
          // Q3:列表接口 enrich 的 missing/size 直接透传,角标与封面降级共用。
          size: f.size,
          missing: !!f.missing,
          lib: sp.lib,
          libName: libNameOf(sp.lib),
          path: `/${sp.path}`,
          vpath: f.vpath,
        }
      })
      total = p.total ?? rows.length
    } else if (sc === 'trash') {
      const p = await trashListPage('', page)
      rows = (p.items ?? []).map((t) => ({
        key: t.id,
        name: t.name,
        isDir: t.isDir,
        size: t.size,
        time: toSec(t.trashedAt),
        lib: t.libId,
        libName: libNameOf(t.libId),
        path: t.origPath,
        vpath: t.origPath,
      }))
      total = p.total ?? rows.length
      rememberTrashLibs(rows)
    } else if (sc === 'collections') {
      const p = await collectionsListPage(page)
      rows = (p.items || []).map((c) => {
        // 兼容旧数据 / 测试替身:条目可能直接是路径字符串,统一成对象再映射封面与统计。
        const entries = normCollEntries((c.entries || []) as unknown[])
        // Q3:列表接口已给每个条目补 missing/size;合集行不整卡灰阶,只显示失效计数。
        const missingCount = entries.filter((en) => !!en.missing).length
        return {
          key: c.id,
          name: c.name,
          cover: c.cover,
          isDir: true,
          collection: true,
          count: entries.length,
          time: toSec(c.updatedAt),
          sub: `${entries.length} 项内容${missingCount ? ` · ${missingCount} 项失效` : ''}`,
          missingCount,
          lines: entries.map((en) => en.vpath),
          collEntries: entries.map((en) => ({ vpath: en.vpath, isDir: !!en.isDir, name: en.name, missing: !!en.missing })),
          stats: [
            { label: '条目数', value: `${entries.length} 项` },
            { label: '创建时间', value: fmtTime(toSec(c.createdAt) ?? 0) },
            { label: '更新时间', value: fmtTime(toSec(c.updatedAt) ?? 0) },
          ],
        }
      })
      total = p.total ?? rows.length
    } else {
      const p = await sharesListPage(page)
      rows = (p.items ?? []).map((sh) => {
        const sp = splitFavVPath(sh.vpath)
        const remain = sh.remaining < 0 ? '不限' : `${sh.remaining} 次`
        const guard = [sh.hasPassword ? '密码' : '', sh.oneTime ? '一次性' : '', sh.allowDownload ? '' : '禁下载']
          .filter(Boolean)
          .join(' / ')
        return {
          key: sh.id,
          name: sh.name,
          isDir: sh.isDir,
          time: toSec(sh.createdAt),
          lib: sp.lib,
          libName: libNameOf(sp.lib),
          path: `/${sp.path.replace(/^\/+/, '')}`,
          vpath: sh.vpath,
          url: sh.url,
          sub: sh.expired ? '已失效' : `访问 ${sh.visits} · 下载 ${sh.downloads}`,
          share: {
            id: sh.id,
            url: sh.url || '',
            isDir: sh.isDir,
            vpath: sh.vpath,
            code: sh.code || '',
            hasPassword: sh.hasPassword,
            allowDownload: sh.allowDownload,
            oneTime: sh.oneTime,
            maxDownloads: sh.maxDownloads || 0,
            downloads: sh.downloads || 0,
            remaining: typeof sh.remaining === 'number' ? sh.remaining : -1,
            expiresAt: sh.expiresAt || 0,
            expired: sh.expired,
            disabled: sh.disabled,
            visits: sh.visits || 0,
            lastVisitAt: sh.lastVisitAt || 0,
            createdAt: sh.createdAt || 0,
            brandTitle: sh.brandTitle || '',
            brandTagline: sh.brandTagline || '',
            coverVPath: sh.coverVPath || '',
          },
          chips: [
            sh.expired ? '已失效' : sh.disabled ? '已停用' : sh.hasPassword ? '口令' : '公开',
            ...(sh.oneTime ? ['一次性'] : []),
            ...(sh.allowDownload ? [] : ['禁下载']),
          ],
          fields: [
            { label: '链接', value: sh.url || '—' },
            { label: '有效期', value: sh.expiresAt ? fmtTime(toSec(sh.expiresAt) ?? 0) : '长期有效' },
            {
              label: '下载',
              value: `${sh.downloads} / ${sh.remaining < 0 ? '∞' : sh.remaining}`,
            },
            {
              label: '访问',
              value: sh.lastVisitAt
                ? `${sh.visits} 次 · ${fmtTime(toSec(sh.lastVisitAt) ?? 0)}`
                : `${sh.visits} 次`,
            },
          ],
          stats: [
            { label: '状态', value: sh.expired ? '已失效' : sh.disabled ? '已停用' : '有效' },
            { label: '访问次数', value: `${sh.visits} 次` },
            { label: '下载次数', value: `${sh.downloads} 次` },
            { label: '剩余下载', value: remain },
            { label: '有效期', value: sh.expiresAt ? fmtTime(toSec(sh.expiresAt) ?? 0) : '永久' },
            { label: '最近访问', value: sh.lastVisitAt ? `${fmtTime(toSec(sh.lastVisitAt) ?? 0)} · ${sh.lastVisitIp || '-'}` : '暂无' },
            { label: '访问设备', value: sh.lastVisitUa || '—' },
            { label: '保护', value: guard || '无' },
            { label: '来源', value: sh.vpath },
          ],
        }
      })
      total = p.total ?? rows.length
    }
    return { rows, total }
  }

  /**
   * 在途请求去重:开页时 scope watch 与 loadRailLibs 都会调 loadAgg,
   * 缓存还没写入就各发一次,同一个 scope 同一页会并发拉两遍。合并成同一个 Promise。
   */
  const aggInflight = new Map<string, Promise<AggPageResult>>()
  let aggLoadSeq = 0

  function fetchAggPageOnce(sc: AggScope, offset: number, f: AggQuery, key: string): Promise<AggPageResult> {
    const ik = `${key}:${offset}`
    const running = aggInflight.get(ik)
    if (running) return running
    const p = fetchAggRows(sc, offset, f).finally(() => aggInflight.delete(ik))
    aggInflight.set(ik, p)
    return p
  }

  /**
   * 加载当前 scope 的第一页(或命中当前筛选的缓存)。
   * @param opts.force 写操作之后必须传 true:否则会命中旧缓存,删掉的条目还在。
   */
  async function loadAgg(opts: { force?: boolean } = {}): Promise<void> {
    const sc = scope.value
    if (!sc) { aggRows.value = []; aggTotal.value = 0; aggError.value = ''; return }
    const f = currentAggQuery()
    const key = aggQueryKey(sc, f)
    resetAggOffset(sc, f)
    const seq = ++aggLoadSeq
    const current = () => scope.value === sc && aggQueryKey(sc, currentAggQuery()) === key
    const hit = aggCache.get(key)
    if (hit && !opts.force) {
      aggError.value = ''
      aggRows.value = hit.rows
      aggTotal.value = hit.total
      if (Date.now() - hit.at < AGG_CACHE_TTL) return
      // 过期:先让用户看到旧内容,后台静默换新;失败就保持旧数据,不弹错。
      void fetchAggPageOnce(sc, 0, f, key)
        .then((page) => {
          if (seq !== aggLoadSeq || !current()) return
          aggRows.value = page.rows
          aggTotal.value = page.total
          writeAggCache(key, page.rows, page.total)
        })
        .catch(() => {})
      return
    }
    aggLoading.value = true
    try {
      // force 时绕开在途合并:写操作要的是最新数据,不能复用可能已过期的在途请求。
      const page = await (opts.force ? fetchAggRows(sc, 0, f) : fetchAggPageOnce(sc, 0, f, key))
      // 请求在途时切走范围或改了筛选,旧结果一律不落地。
      if (seq !== aggLoadSeq || !current()) return
      aggError.value = ''
      aggRows.value = page.rows
      aggTotal.value = page.total
      aggServerOffset = AGG_PAGE_SIZE
      writeAggCache(key, page.rows, page.total)
    } catch (e) {
      if (seq !== aggLoadSeq || !current()) return
      // 只对网络级失败退化到缓存兜底(权限/404 等真实错误照常报错)。
      if (shouldUseCache(e) && !aggRows.value.length) {
        const cached = aggOfflineCache.read<{ rows: AggRow[]; total: number }>(key)
        if (cached) {
          aggError.value = ''
          aggRows.value = cached.value.rows
          aggTotal.value = cached.value.total
          markCacheServed(cached.at)
          return
        }
      }
      const message = e instanceof Error ? e.message : '加载失败'
      aggError.value = message
      toast(message, 'err')
      // 已有列表时保留它,由 AggStatePane 给一条内联错误;首次加载失败才是整块错误态。
      // aggViewRows 在这段时间跳过新筛选,避免「没匹配上」的空态盖住旧数据。
      if (!aggRows.value.length) {
        aggRows.value = []
        aggTotal.value = 0
      }
    } finally {
      if (seq === aggLoadSeq) aggLoading.value = false
    }
  }

  /** 「继续加载」:把下一页并到当前 scope+筛选;缓存与多选/键盘共用同一份 rows。 */
  async function loadMoreAgg(): Promise<void> {
    const sc = scope.value
    if (!sc || aggLoading.value || aggLoadingMore.value || !aggHasMore.value) return
    const f = currentAggQuery()
    const key = aggQueryKey(sc, f)
    resetAggOffset(sc, f)
    const seq = aggLoadSeq
    aggLoadingMore.value = true
    try {
      // 用独立游标 aggServerOffset 而非 aggRows.length:跨设备写入/写操作去重会让长度
      // 不增长(甚至回退),长度当 offset 会把「继续加载」卡死在同几行上(W-02)。
      const page = await fetchAggPageOnce(sc, aggServerOffset, f, key)
      if (seq !== aggLoadSeq || scope.value !== sc || aggQueryKey(sc, currentAggQuery()) !== key) return
      const seen = new Set(aggRows.value.map((r) => r.key))
      // 写操作后页码可能整体位移,按 key 去重,避免同一条在两侧各出现一次。
      const fresh = page.rows.filter((r) => !seen.has(r.key))
      aggRows.value = [...aggRows.value, ...fresh]
      aggTotal.value = Math.max(page.total, aggRows.value.length)
      aggServerOffset += AGG_PAGE_SIZE
      writeAggCache(key, aggRows.value, aggTotal.value)
    } catch (e) {
      if (seq === aggLoadSeq) toast(e instanceof Error ? e.message : '加载失败', 'err')
    } finally {
      aggLoadingMore.value = false
    }
  }

  /** 筛选变化走服务端:关键词防抖,下拉即时;旧筛选的在途结果由 seq 守卫丢弃。 */
  watch([aggKind, aggKeyword, trashLib, trashTime, aggShareState], (_next, _prev, onCleanup) => {
    if (!scope.value) return
    const timer = window.setTimeout(() => {
      if (!scope.value) return
      aggRow.value = null
      aggServerOffset = 0
      void loadAgg()
    }, 220)
    onCleanup(() => window.clearTimeout(timer))
  })

  async function reloadFavFolders() {
    try {
      favFolders.value = await favFoldersList()
    } catch {
      favFolders.value = []
    }
  }

  return {
    aggRows, aggLoading, aggError, favFolders, favFoldersCollapsed,
    aggKind, aggKeyword, aggShareState, trashLib, trashTime, hasTrashFilter,
    aggViewRows, trashLibOptions, aggTotal, aggLoadingMore, aggHasMore,
    loadAgg, loadMoreAgg, reloadFavFolders, onAggKind, onAggFilter, onAggShareState,
    currentAggQuery, hasAggQuery,
    // W-02:测试可读的服务端分页游标。
    aggServerOffset: () => aggServerOffset,
  }
}
