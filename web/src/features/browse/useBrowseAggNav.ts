// 文件浏览「聚合范围」键盘导航与深链回填(我的收藏 / 文件分享 / 集合 / 回收站)。
// 从 BrowseView.vue 拆出(2026-12-21,纯重构):↑↓ 移动选中 / Enter 打开 / Delete 删除或恢复 / Ctrl+A 全选,
// 以及 ?scope=xx&id=xxx 深链自动翻页并还原选中行。
import { computed, nextTick, ref, watch, type Ref } from 'vue'
import type { RouteLocationNormalizedLoaded, Router } from 'vue-router'
import { useHotkeys } from '@/lib/hotkeys'
import type { AggRow, AggScope } from './agg'
import {
  aggDeleteAction,
  aggDetailQuery,
  aggRowIndexById,
  aggStepCursor,
  newAggAutoLoadBudget,
  resetAggAutoLoadBudget,
  takeAggAutoLoad,
} from './aggNav'
import type { AggQuery } from './useAggScope'

export interface BrowseAggNavDeps {
  route: RouteLocationNormalizedLoaded
  router: Router
  /** 弹窗 / 播放器 / 看图器 任一打开时为真。 */
  modalOpen: () => boolean
  aggScope: Ref<AggScope | ''>
  aggViewRows: Ref<AggRow[]>
  aggLoading: Ref<boolean>
  aggHasMore: Ref<boolean>
  aggLoadingMore: Ref<boolean>
  aggRow: Ref<AggRow | null>
  openAggRow: (row: AggRow) => void
  runAggAction: (row: AggRow, key: string) => Promise<void>
  selectAllAgg: () => void
  loadMoreAgg: () => Promise<void>
  currentAggQuery: () => AggQuery
  hasAggQuery: (f: AggQuery) => boolean
  comboDrill: () => unknown
}

export function useBrowseAggNav(deps: BrowseAggNavDeps) {
  const {
    route,
    router,
    modalOpen,
    aggScope,
    aggViewRows,
    aggLoading,
    aggHasMore,
    aggLoadingMore,
    aggRow,
    openAggRow,
    runAggAction,
    selectAllAgg,
    loadMoreAgg,
    currentAggQuery,
    hasAggQuery,
    comboDrill,
  } = deps

  // ---------- 聚合范围键盘导航(↑↓ 移动选中 / Enter 打开 / Delete 删除或恢复 / Ctrl+A 全选) ----------
  // 与文件浏览共用 useHotkeys 与同一套手感,但作用域互斥:aggNavEnabled 只在四个聚合范围里为真,
  // 上面的文件导航已加 !aggScope 条件,两套不会同时抢按键。
  const aggCursor = ref(-1)
  const aggNavEnabled = computed(
    () =>
      !!aggScope.value && aggViewRows.value.length > 0 && !aggLoading.value &&
      !modalOpen() && !comboDrill(),
  )

  function scrollAggCursorIntoView(key: string): void {
    void nextTick(() => {
      const cell = Array.from(document.querySelectorAll<HTMLElement>('[data-agg-key]')).find(
        (el) => el.dataset.aggKey === key,
      )
      cell?.scrollIntoView({ block: 'nearest' })
    })
  }

  /** 聚合光标落位:同时更新详情选中、深链 id 与滚动位置。 */
  function setAggCursor(index: number): void {
    const rows = aggViewRows.value
    if (!rows.length) return
    const next = Math.max(0, Math.min(index, rows.length - 1))
    aggCursor.value = next
    const row = rows[next]
    aggRow.value = row
    syncAggDetailQuery(row.key)
    scrollAggCursorIntoView(row.key)
  }

  function moveAggCursor(delta: number): void {
    const next = aggStepCursor(aggCursor.value, delta, aggViewRows.value.length)
    if (next < 0) return
    setAggCursor(next)
  }

  /** 详情深链:?scope=trash&id=xxx 刷新后仍能还原选中行。 */
  function syncAggDetailQuery(id: string): void {
    void router.replace({ query: aggDetailQuery(route.query, id) })
  }

  useHotkeys(
    () => ({
      ArrowDown: () => moveAggCursor(1),
      ArrowUp: () => moveAggCursor(-1),
      Home: () => setAggCursor(0),
      End: () => setAggCursor(aggViewRows.value.length - 1),
      Enter: () => { if (aggRow.value) openAggRow(aggRow.value) },
      Delete: () => {
        if (!aggRow.value || !aggScope.value) return
        void runAggAction(aggRow.value, aggDeleteAction(aggScope.value))
      },
      'ctrl+a': () => selectAllAgg(),
    }),
    { enabled: () => aggNavEnabled.value },
  )

  // N-W-7:深链自动翻页的进度预算(跨 watch 回调保持);换 id / 找到行后 reset。
  const deepLinkAutoLoad = newAggAutoLoadBudget()

  /** 深链回填:行数据到达后按 id 还原选中;id 无效时清掉参数,不留僵尸链接。 */
  watch(
    [() => route.query.id, aggViewRows, aggLoading, aggLoadingMore, aggHasMore],
    ([idRaw, rows, loading, loadingMore, hasMore]) => {
      if (!aggScope.value || loading || loadingMore) return
      const id = String(idRaw ?? '')
      if (!id) { resetAggAutoLoadBudget(deepLinkAutoLoad); return }
      const idx = aggRowIndexById(rows, id)
      if (idx < 0) {
        // 深链指向还没翻到的行:未筛选时继续翻页;筛选后的结果集里没有就是没有。
        // N-W-7:去重零增长时 hasMore 不会变 false —— 连续 2 页零增长/累计 20 次即停。
        if (hasMore && !hasAggQuery(currentAggQuery()) && takeAggAutoLoad(deepLinkAutoLoad, rows.length)) {
          void loadMoreAgg()
          return
        }
        resetAggAutoLoadBudget(deepLinkAutoLoad)
        syncAggDetailQuery('')
        return
      }
      resetAggAutoLoadBudget(deepLinkAutoLoad)
      if (aggRow.value?.key === id) return
      setAggCursor(idx)
    },
  )

  return { aggCursor, aggNavEnabled, setAggCursor, moveAggCursor, syncAggDetailQuery }
}