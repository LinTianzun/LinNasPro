// @vitest-environment jsdom
// W-01 回归:回收站时间窗的 from 必须在筛选变更时算一次并冻结。
// 若每次 currentAggQuery() 都调 trashTimeSince(Date.now()),跨秒后 from 会变 →
// aggQueryKey 漂移 → loadAgg 的 current() 守卫把在途响应丢掉(列表看着没筛)、aggCache 也跨秒失效。
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick, ref } from 'vue'
import { useAggScope } from './useAggScope'
import { trashTimeSince } from './trashFilter'
import type { AggRow, AggScope } from './agg'

vi.mock('@/api/modules/favorites', () => ({
  favoritesListPage: vi.fn(),
  favFoldersList: vi.fn(async () => []),
  splitVPath: vi.fn(),
}))
vi.mock('@/api/modules/collection', () => ({ collectionsListPage: vi.fn() }))
vi.mock('@/api/modules/shares', () => ({ sharesListPage: vi.fn() }))
vi.mock('@/api/modules/trash', () => ({ trashListPage: vi.fn() }))

function make() {
  const scope = ref<AggScope | ''>('trash')
  const railLibs = ref([])
  const aggRow = ref<AggRow | null>(null)
  return useAggScope({ scope, railLibs, aggRow } as never)
}

describe('useAggScope 回收站时间窗 from 冻结 (W-01)', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-01-01T12:00:00'))
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('from 在选时间窗那一刻算出并冻结,跨秒不漂移', async () => {
    const api = make()
    expect(api.currentAggQuery().from).toBe(0)

    api.trashTime.value = '7d'
    await nextTick()
    const first = api.currentAggQuery().from
    expect(first).toBe(trashTimeSince('7d'))

    // 跨过秒边界:筛选快照(含 from)必须原样不变,否则在途响应的 key 对不上会被丢
    vi.advanceTimersByTime(1100)
    await nextTick()
    expect(api.currentAggQuery().from).toBe(first)
    expect(api.currentAggQuery()).toEqual({ q: '', kind: 'all', lib: '', from: first, state: '' })
  })

  it('再次改时间窗才重算 from', async () => {
    const api = make()
    api.trashTime.value = '7d'
    await nextTick()
    const first = api.currentAggQuery().from

    vi.advanceTimersByTime(1100)
    api.trashTime.value = '30d'
    await nextTick()
    expect(api.currentAggQuery().from).toBe(trashTimeSince('30d'))
    expect(api.currentAggQuery().from).toBeLessThan(first)
  })

  it('aggViewRows 用同一份冻结的 from 过滤', async () => {
    const api = make()
    const nowSec = Math.floor(Date.now() / 1000)
    api.aggRows.value = [
      { key: 'new', name: '新文件.txt', isDir: false, time: nowSec - 60 },
      { key: 'old', name: '旧文件.txt', isDir: false, time: nowSec - 40 * 86400 },
    ] as AggRow[]

    api.trashTime.value = '7d'
    await nextTick()
    expect(api.aggViewRows.value.map((r) => r.key)).toEqual(['new'])

    vi.advanceTimersByTime(1100)
    await nextTick()
    expect(api.aggViewRows.value.map((r) => r.key)).toEqual(['new'])
  })
})
