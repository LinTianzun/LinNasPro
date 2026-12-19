// 媒体库的「文件夹分组 + 时间轴/相册 + 分帧渲染」:从 MediaView 拆出的第 5 批(纯重构)。
// 分组自动收起、收起预览行、每行列数实测、大列表分帧渲染与时间轴/相册归类都在这里;
// 父组件把数据与视图状态传进来,模板照常绑定,行为不变。
import { computed, nextTick, ref, watch, type Ref } from 'vue'
import type { IndexHit } from '@/api/modules/media'
import type { MediaAlbum, MediaStats } from '@/api/modules/media'
import { buildTimeline } from '@/lib/mediaTimeline'
import type { MediaViewMode } from './useMediaFilters'

/** 父目录聚合:组头可折叠,收起时行末「+N 展开」磁贴。 */
export interface MediaGroup { key: string; name: string; items: { h: IndexHit; i: number }[] }

/** 分组视图的数据载体(由父组件把可见切片喂进来)。 */
interface MediaGroupDeps {
  /** 完整命中列表;可见切片 = hits.slice(0, renderedCount)。 */
  hits: Ref<IndexHit[]>
  /** 文件夹视图的容器(实测每行卡片数)。 */
  groupsWrap: Ref<HTMLElement | null>
  /** 当前收起的分组 key 集合。 */
  collapsed: Ref<Set<string>>
  /** 用户手动收起的分组 key 集合(后续加载新数据不再自动展开)。 */
  userCollapsed: Ref<Set<string>>
  /** 图片统计(相册列表)。 */
  stats: Ref<MediaStats | null>
  /** 相册前缀(进入相册后非空)。 */
  albumPrefix: Ref<string>
  /** 相册名。 */
  albumName: Ref<string>
  /** 年份筛选。 */
  year: Ref<string>
  /** 月份筛选。 */
  month: Ref<string>
  /** 当前视图模式。 */
  view: Ref<MediaViewMode>
  /** 库名解析(组头兜底名)。 */
  libName: (id: string) => string
}

export function useMediaGroups(deps: MediaGroupDeps) {
  const { hits, groupsWrap, collapsed, userCollapsed, stats, albumPrefix, albumName, year, month, view, libName } = deps

  /** 当前网格每行的卡片数;收起时只保留一行预览。 */
  const gridCols = ref(5)
  let gridObserver: ResizeObserver | null = null

  function measureGridCols() {
    const wrap = groupsWrap.value
    if (!wrap) return
    const grid = wrap.querySelector<HTMLElement>('.media__grid')
    if (grid) {
      const cols = getComputedStyle(grid).gridTemplateColumns.split(' ').filter(Boolean).length
      if (cols > 0) {
        gridCols.value = cols
        return
      }
    }
    // 所有分组都收起时页面上没有 .media__grid,退化成用一行卡片实测列数:
    // 只按默认值 5 取切片会在宽屏上只铺半行,看起来就像「收起没生效」。
    const row = wrap.querySelector<HTMLElement>('.media__row')
    const card = row?.querySelector<HTMLElement>('.mcard')
    // 首次渲染时卡片可能还没排版(宽高为 0/极小),此时算出来的列数会离谱,宁可不更新。
    if (row && card && card.offsetWidth >= 60 && row.clientWidth >= 60) {
      const gap = parseFloat(getComputedStyle(row).columnGap) || 0
      const cols = Math.max(1, Math.round((row.clientWidth + gap) / (card.offsetWidth + gap)))
      gridCols.value = cols
    }
  }

  watch(groupsWrap, (el) => {
    gridObserver?.disconnect()
    gridObserver = null
    if (!el) return
    gridObserver = new ResizeObserver(() => measureGridCols())
    gridObserver.observe(el)
    void nextTick(measureGridCols)
  })

  /** 分组占几行:按实际列数计算,避免窄屏 / 宽屏下收起阈值错位。 */
  function groupRows(g: { items: unknown[] }): number {
    return Math.ceil(g.items.length / Math.max(1, gridCols.value))
  }

  /**
   * 超过一行就提供收起(视频 / 音频文件夹常常正好两行,也需要能收起);
   * 只有一行或更少的文件夹不显示无效的收起按钮。
   */
  function groupCollapsible(g: { items: unknown[] }): boolean {
    return groupRows(g) > 1
  }

  // 分帧渲染:大库一次性挂载全部卡片会卡顿,每帧最多追加 80 项,直到全部渲染完。
  const RENDER_BATCH = 80
  /** 列表超过该阈值时分帧渲染(RENDER_BATCH);不再用 content-visibility——
   *  contain-intrinsic-size 估算高度与实际卡片高度不符,图片加载前后会跳变。 */
  const VIRTUAL_THRESHOLD = 200
  const renderedCount = ref(0)
  /** 当前可见(已渲染)的切片;hits 仍是完整数据 */
  const visibleHits = computed(() => hits.value.slice(0, renderedCount.value))
  const denseGrid = computed(() => hits.value.length > VIRTUAL_THRESHOLD)
  let rafId = 0

  function cancelRender() {
    if (rafId) {
      cancelAnimationFrame(rafId)
      rafId = 0
    }
  }

  function pump() {
    rafId = 0
    renderedCount.value = Math.min(renderedCount.value + RENDER_BATCH, hits.value.length)
    if (renderedCount.value < hits.value.length) rafId = requestAnimationFrame(pump)
  }

  /** 列表重建(切标签 / 换库 / 改排序):先渲染首屏一批,其余分帧补齐 */
  function resetRender() {
    cancelRender()
    renderedCount.value = Math.min(RENDER_BATCH, hits.value.length)
    if (renderedCount.value < hits.value.length) rafId = requestAnimationFrame(pump)
  }

  /** 追加数据(加载更多):保留已渲染卡片,只为新增项分帧补齐 */
  function continueRender() {
    if (rafId || renderedCount.value >= hits.value.length) return
    rafId = requestAnimationFrame(pump)
  }

  /** 父目录聚合:组头可折叠,收起时行末「+N 展开」磁贴。 */
  const groups = computed<MediaGroup[]>(() => {
    const map = new Map<string, { h: IndexHit; i: number }[]>()
    visibleHits.value.forEach((h, i) => {
      const idx = h.path.lastIndexOf('/')
      const parent = idx > 0 ? h.path.slice(0, idx) : `/${h.libId}`
      const arr = map.get(parent) ?? []
      arr.push({ h, i })
      map.set(parent, arr)
    })
    return Array.from(map.entries()).map(([key, items]) => ({
      key,
      name: key.slice(key.lastIndexOf('/') + 1) || libName(items[0].h.libId),
      items,
    }))
  })
  /** 原型里分组默认只铺一行、右侧给「展开全部」;这里首次出现某个分组时自动收起。 */
  const seenGroups = new Set<string>()
  watch(
    groups,
    (gs) => {
      for (const g of gs) {
        if (!seenGroups.has(g.key) && groupCollapsible(g)) {
          seenGroups.add(g.key)
          collapsed.value.add(g.key)
        }
      }
      // 分组(或数据)变了之后重新量一次列数:收起态下页面里没有 .media__grid,
      // 只能靠一行卡片实测;量晚了就会沿用默认 5,宽屏上只铺半行。
      void nextTick(measureGridCols)
    },
    { immediate: true },
  )

  function toggleGroup(key: string) {
    // 用新 Set 赋值触发更新,避免原地修改 Set 在某些浏览器 / 版本下不刷新视图。
    const next = new Set(collapsed.value)
    const folded = new Set(userCollapsed.value)
    if (next.has(key)) {
      next.delete(key)
      folded.delete(key)
    } else {
      next.add(key)
      folded.add(key)
    }
    collapsed.value = next
    userCollapsed.value = folded
    // 展开后网格出现、收起后网格消失,两种形态都要重新量一次列数。
    void nextTick(measureGridCols)
  }

  // ---- 时间轴 / 相册 ----
  const timeline = computed(() => buildTimeline(visibleHits.value))
  const albums = computed<MediaAlbum[]>(() => stats.value?.albums ?? [])
  function openAlbum(a: MediaAlbum) {
    albumPrefix.value = a.path
    albumName.value = a.name
    year.value = ''
    month.value = ''
    view.value = 'timeline'
  }
  function exitAlbum() {
    albumPrefix.value = ''
    albumName.value = ''
  }

  /** 重建列表(reset load)时清空「已见过」分组,首次自动收起跟着新列表重来。 */
  function clearSeenGroups() {
    seenGroups.clear()
  }
  /** 加载更多时只把新数据登记为「已见过」,不再自作主张把分组展开。 */
  function noteSeenGroups(newHits: IndexHit[]) {
    for (const h of newHits) {
      const idx = h.path.lastIndexOf('/')
      seenGroups.add(idx > 0 ? h.path.slice(0, idx) : `/${h.libId}`)
    }
  }
  /** 组件卸载:断开列数观察与分帧渲染。 */
  function disposeGroups() {
    gridObserver?.disconnect()
    gridObserver = null
    cancelRender()
  }

  return {
    gridCols, measureGridCols, groupRows, groupCollapsible,
    renderedCount, visibleHits, denseGrid, resetRender, continueRender, cancelRender,
    groups, toggleGroup, timeline, albums, openAlbum, exitAlbum,
    clearSeenGroups, noteSeenGroups, disposeGroups,
  }
}
