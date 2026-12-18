// @vitest-environment jsdom
// W-02 回归:跨设备写入/写操作后行被去重(长度不增长)时,「继续加载」必须用独立
// 服务端游标 aggServerOffset 而非 aggRows.length,否则会卡死在同几行上、aggHasMore 恒 true。
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import { useAggScope, aggCache } from './useAggScope'
import type { AggRow, AggScope } from './agg'

const favPage = vi.fn()
vi.mock('@/api/modules/favorites', () => ({
  favoritesListPage: (...a: unknown[]) => favPage(...a),
  favFoldersList: vi.fn(async () => []),
  splitVPath: vi.fn((v: string) => ({ lib: 'lib1', path: v.split('/').slice(2).join('/') })),
}))
vi.mock('@/api/modules/collection', () => ({ collectionsListPage: vi.fn() }))
vi.mock('@/api/modules/shares', () => ({ sharesListPage: vi.fn() }))
vi.mock('@/api/modules/trash', () => ({ trashListPage: vi.fn() }))

function make() {
  const scope = ref<AggScope | ''>('favorites')
  const railLibs = ref([])
  const aggRow = ref<AggRow | null>(null)
  return useAggScope({ scope, railLibs, aggRow } as never)
}

function rows(n: number, start = 0): AggRow[] {
  return Array.from({ length: n }, (_, i) => ({
    key: `vpath:/lib1/row-${start + i}.mp4`,
    vpath: `vpath:/lib1/row-${start + i}.mp4`,
    name: `row-${start + i}.mp4`,
    isDir: false,
    time: start + i,
  })) as AggRow[]
}

describe('useAggScope 服务端分页游标 (W-02)', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    favPage.mockReset()
    aggCache.clear()
  })
  afterEach(() => {
    vi.clearAllMocks()
  })

  it('loadMoreAgg 用独立游标,写操作去重后长度不增长仍能翻页', async () => {
    const api = make()
    // 首页 50 条。
    favPage.mockResolvedValueOnce({ items: rows(50), total: 150 })
    await api.loadAgg()
    expect(api.aggRows.value.length).toBe(50)
    expect(api.aggTotal.value).toBe(150)
    expect(api.aggHasMore.value).toBe(true)

    // 模拟跨设备写入:第二页只返回 1 条新的(其余 49 条与第一页重复,被去重)。
    // 旧实现用 aggRows.length(50) 当 offset,再拉下一页仍返回同样 50 条旧行 →
    // fresh 恒空 → 长度不增长 → hasMore 恒 true → 「继续加载」空转。
    // 新实现用 aggServerOffset(50) 当 offset,返回 offset=50 起的真实下一页。
    favPage.mockResolvedValueOnce({ items: rows(50, 50), total: 150 })
    await api.loadMoreAgg()
    expect(api.aggRows.value.length).toBe(100)
    expect(api.aggServerOffset()).toBe(100)
    expect(api.aggHasMore.value).toBe(true)

    // 再翻一页应到达 offset=100 的内容。
    favPage.mockResolvedValueOnce({ items: rows(50, 100), total: 150 })
    await api.loadMoreAgg()
    expect(api.aggRows.value.length).toBe(150)
    expect(api.aggServerOffset()).toBe(150)
    expect(api.aggHasMore.value).toBe(false)
  })

  it('切换筛选后游标归零,重新从首页拉', async () => {
    const api = make()
    favPage.mockResolvedValueOnce({ items: rows(50), total: 150 })
    await api.loadAgg()
    favPage.mockResolvedValueOnce({ items: rows(50, 50), total: 150 })
    await api.loadMoreAgg()
    expect(api.aggServerOffset()).toBe(100)

    // 改筛选 → watch 归零 + 重新 loadAgg。
    api.aggKeyword.value = 'abc'
    await new Promise((r) => setTimeout(r, 250))
    expect(api.aggServerOffset()).toBe(0)
  })
})
