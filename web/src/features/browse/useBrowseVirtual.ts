// 主列表的虚拟滚动与滚动位置记忆:
// - 窗口数学在 browseMath.ts(有单测),这里把响应式状态喂进去;
// - 换目录/换视图记旧位置、回新目录上次的位置;条数变化(静默同步/删除/分页)只量行高,绝不碰滚动。
import { computed, nextTick, onBeforeUnmount, ref, watch, type Ref } from 'vue'
import { useBrowseStore } from '@/stores/browse'
import { VIRTUAL_MIN, virtualWindow } from './browseMath'
import type { KindHit } from '@/api/modules/files'

export function useBrowseVirtual(
  mainRef: Ref<HTMLElement | null>,
  store: ReturnType<typeof useBrowseStore>,
  getAggScope: () => string | null,
  getTypeKind: () => string,
  getTypeItems: () => KindHit[],
  statsRef: Ref<HTMLElement | null>,
) {
  const scrollTop = ref(0)
  const viewH = ref(560)
  const itemH = ref(54) // 列表:行高;网格:一行(卡片 + 行间距)的高度
  const cols = ref(1)

  const virtualOn = computed(() => store.viewEntries.length > VIRTUAL_MIN && !getAggScope())
  const win = computed(() => virtualWindow({
    count: store.viewEntries.length,
    mode: store.mode,
    cols: cols.value,
    scrollTop: scrollTop.value,
    viewH: viewH.value,
    itemH: itemH.value,
    virtualOn: virtualOn.value,
  }))
  const startIndex = computed(() => win.value.startIndex)
  const endIndex = computed(() => win.value.endIndex)
  const windowedEntries = computed(() => store.viewEntries.slice(startIndex.value, endIndex.value))
  const padTop = computed(() => win.value.padTop)
  const padBottom = computed(() => win.value.padBottom)

  // ---------- 按类型页虚拟滚动 ----------
  // 类型页最多能翻到几千项(每次 80,「加载更多」追加),全量渲染时每行都挂一个
  // 320px 缩略图,滚起来既掉帧又打满缩略图接口。复用同一套窗口数学。
  const typeItemH = ref(54)
  const typeCols = ref(1)
  const typeVirtualOn = computed(() => !!getTypeKind() && getTypeItems().length > VIRTUAL_MIN)
  const typeWin = computed(() => virtualWindow({
    count: getTypeItems().length,
    mode: store.mode,
    cols: typeCols.value,
    scrollTop: scrollTop.value,
    viewH: viewH.value,
    itemH: typeItemH.value,
    virtualOn: typeVirtualOn.value,
  }))
  const typeWindowed = computed(() => getTypeItems().slice(typeWin.value.startIndex, typeWin.value.endIndex))

  /** 量行高与列数:行高取自真实渲染的条目,列数取自网格的 grid-template-columns。 */
  function measureRows() {
    const el = mainRef.value
    if (!el) return
    if (el.clientHeight > 0) viewH.value = el.clientHeight
    if (getTypeKind()) {
      measureTypeRows(el)
      return
    }
    const rowEl = el.querySelector<HTMLElement>(store.mode === 'grid' ? '.feg' : '.fe')
    if (!rowEl) return
    const h = rowEl.offsetHeight
    if (h <= 0) return
    if (store.mode === 'grid') {
      const grid = rowEl.parentElement
      const gap = grid ? parseFloat(getComputedStyle(grid).rowGap || '0') || 0 : 0
      const tracks = grid
        ? getComputedStyle(grid).gridTemplateColumns.split(' ').filter(Boolean).length
        : 1
      cols.value = Math.max(1, tracks)
      itemH.value = h + gap
    } else {
      itemH.value = h + 2 /* .flist 的行间距 */
    }
  }

  /** 类型页的行高:列表行自带下边框(算在 offsetHeight 里),网格卡要加行间距。 */
  function measureTypeRows(el: HTMLElement) {
    const rowEl = el.querySelector<HTMLElement>('.tvrow')
    if (!rowEl) return
    const h = rowEl.offsetHeight
    if (h <= 0) return
    if (store.mode === 'grid') {
      const grid = rowEl.parentElement
      const gap = grid ? parseFloat(getComputedStyle(grid).rowGap || '0') || 0 : 0
      const tracks = grid
        ? getComputedStyle(grid).gridTemplateColumns.split(' ').filter(Boolean).length
        : 1
      typeCols.value = Math.max(1, tracks)
      typeItemH.value = h + gap
    } else {
      typeItemH.value = h
    }
  }

  /** 多选栏的底部偏移:贴着统计行上沿,统计行是 sticky 在滚动区底部,按实测位置算。 */
  const selbarOffset = ref(58)
  function syncStatsOffset() {
    const el = statsRef.value
    if (!el) return
    const r = el.getBoundingClientRect()
    if (r.height <= 0) return
    selbarOffset.value = Math.max(28, Math.round(window.innerHeight - r.top) + 6)
  }
  let statsRaf = 0
  onBeforeUnmount(() => {
    if (statsRaf) cancelAnimationFrame(statsRaf)
  })

  // ---------- 滚动位置记忆 ----------
  // 换目录/切视图只在「真正换了」时记位置;定时静默同步/删除/合并分页只改条数,
  // 记下来会把用户往下翻的位置冲掉(表现为「滚条自己跳回上面」)。
  let dirSwitchPending = false
  let restoreTarget: number | null = null
  const savedScroll = new Map<string, number>()
  let restoreTimer = 0

  function scrollKey(): string {
    return `${store.mode}|${store.typeFilter}|${store.path}`
  }

  /** 取回挂载时要恢复的位置(不存在返回 undefined)。 */
  function takeSavedScroll(): number | undefined {
    return savedScroll.get(scrollKey())
  }
  /** 记下当前目录的滚动位置(在跳转「之前」调用:跳转后列表会被清空,位置就没了)。 */
  function rememberScroll() {
    const el = mainRef.value
    if (el) savedScroll.set(scrollKey(), el.scrollTop)
  }
  /** 恢复滚动位置:换目录后列表要等接口返回才渲染,期间浏览器会把 scrollTop 夹回 0;
   *  目标位置先挂着(1.5s),被冲掉就再拉回去;用户自己滚轮/触摸/按键时立刻放弃。 */
  function applyScrollRestore(keep: number) {
    restoreTarget = keep
    const el = mainRef.value
    if (el) {
      el.scrollTop = keep
      scrollTop.value = el.scrollTop
    }
    window.clearTimeout(restoreTimer)
    restoreTimer = window.setTimeout(() => { restoreTarget = null }, 1500)
  }
  function cancelScrollRestore() {
    restoreTarget = null
    window.clearTimeout(restoreTimer)
  }

  function onMainScroll() {
    const el = mainRef.value
    if (el) {
      // 恢复期内被浏览器夹回 0(列表还在加载)就拉回目标位置
      if (restoreTarget !== null && Math.abs(el.scrollTop - restoreTarget) > 2) {
        el.scrollTop = restoreTarget
        scrollTop.value = el.scrollTop
        return
      }
      scrollTop.value = el.scrollTop
    }
    // 滚动事件里读 getBoundingClientRect 会强制同步布局;合并到下一帧。
    if (!statsRaf) {
      statsRaf = requestAnimationFrame(() => {
        statsRaf = 0
        void nextTick(syncStatsOffset)
      })
    }
  }

  /** 让第 i 项进入可视区(键盘移动 / 「定位到所在库」使用)。 */
  function ensureRendered(i: number) {
    const el = mainRef.value
    if (!el || !virtualOn.value || i < 0) return
    const row = store.mode === 'grid' ? Math.floor(i / cols.value) : i
    const top = row * itemH.value
    const view = el.clientHeight || viewH.value
    if (top < el.scrollTop) el.scrollTop = Math.max(0, top - itemH.value)
    else if (top + itemH.value > el.scrollTop + view) el.scrollTop = top + itemH.value - view + itemH.value
    scrollTop.value = el.scrollTop
  }

  // 换目录 / 换视图:记住旧位置、回到新目录上次的位置。
  // flush:'sync' 很关键:必须在 DOM 重渲染(列表被清空、scrollTop 被浏览器夹到 0)之前读旧 scrollTop。
  watch(
    () => [store.mode, store.typeFilter, store.path] as const,
    ([mode, tf, path]) => {
      dirSwitchPending = true
      window.setTimeout(() => { dirSwitchPending = false }, 800)
      const keep = savedScroll.get(`${mode}|${tf}|${path}`) ?? 0
      scrollTop.value = keep
      applyScrollRestore(keep)
    },
    { flush: 'sync' },
  )

  // 条数变化(静默同步 / 删除 / 合并分页):只重新量行高,绝不碰滚动位置。
  watch(
    () => store.viewEntries.length,
    () => {
      void nextTick(() => {
        measureRows()
        if (dirSwitchPending) {
          dirSwitchPending = false
          applyScrollRestore(savedScroll.get(scrollKey()) ?? 0)
        }
      })
    },
  )

  // 类型页:首批到货 / 切视图 / 「加载更多」都要重新量行高与列数,否则窗口按旧行高算会跳。
  watch(
    () => [getTypeItems().length, getTypeKind(), store.mode] as const,
    () => { void nextTick(() => measureRows()) },
  )
  // 换类型 / 换视图:类型页的滚动位置不跨类型沿用,回到顶部(收藏/回收站同理)。
  watch(
    () => [getTypeKind(), store.mode] as const,
    () => {
      if (!getTypeKind()) return
      const el = mainRef.value
      if (el) el.scrollTop = 0
      scrollTop.value = 0
    },
  )

  return {
    scrollTop, viewH, itemH, cols, selbarOffset,
    virtualOn, win, startIndex, endIndex, windowedEntries, padTop, padBottom,
    typeItemH, typeCols, typeWin, typeWindowed, typeVirtualOn,
    measureRows, ensureRendered, rememberScroll, cancelScrollRestore,
    scrollKey, applyScrollRestore, takeSavedScroll, onMainScroll, syncStatsOffset,
  }
}
