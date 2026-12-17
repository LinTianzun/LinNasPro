// 存储概览页的「长期未访问」预览卡:从 StorageOverviewTab 拆出的第 2 批(2026-12-17,纯重构)。
// 取数(>1 年未修改)、缩略图 URL 与「查看全部」下钻参数都在这里;
// 父组件负责渲染,并把「打开所在目录」与「查看全部」两个动作接出去。
import { computed, ref } from 'vue'
import { thumbUrl } from '@/api/modules/files'
import * as st from '@/api/modules/storage'

/** 长期未访问的判定阈值(天):超过 1 年没改动的文件。 */
export const STALE_DAYS = 365

export function useStorageOverviewStale(deps: {
  /** 打开文件所在目录(浏览页不定位到文件本身,避免依赖额外参数)。 */
  onOpenStale: (libId: string, path: string) => void
  /** 「查看全部」下钻到大文件页(带长期未访问筛选)。 */
  onDrillLarge: (preset: {
    kind: string
    minMB: number
    olderDays: number
    sort: 'time'
    order: 'asc'
  }) => void
}) {
  const { onOpenStale, onDrillLarge } = deps

  const stalePreview = ref<st.LargeResp | null>(null)
  const staleLoading = ref(false)

  async function loadStalePreview() {
    staleLoading.value = true
    try {
      stalePreview.value = await st.storageLarge({
        olderThanDays: STALE_DAYS,
        sort: 'time',
        order: 'asc',
        limit: 8
      })
    } catch {
      stalePreview.value = null
    } finally {
      staleLoading.value = false
    }
  }

  const staleItems = computed(() =>
    (stalePreview.value?.items ?? []).filter((i) => i.libId && i.path)
  )

  function staleThumb(it: st.LargeItem): string {
    return thumbUrl(it.path, 240)
  }

  function staleHasThumb(it: st.LargeItem): boolean {
    return it.kind === 'image' || it.kind === 'video'
  }

  /** 打开文件所在目录(浏览页不定位到文件本身,避免依赖额外参数)。 */
  function openStale(it: st.LargeItem) {
    const parent = it.path.slice(0, it.path.lastIndexOf('/')) || `/${it.libId}`
    onOpenStale(it.libId, parent)
  }

  function gotoStaleList() {
    onDrillLarge({ kind: '', minMB: 0, olderDays: STALE_DAYS, sort: 'time', order: 'asc' })
  }

  return {
    stalePreview,
    staleLoading,
    staleItems,
    loadStalePreview,
    staleThumb,
    staleHasThumb,
    openStale,
    gotoStaleList
  }
}
