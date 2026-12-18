// 媒体库的筛选/视图选项(W-06):从 MediaView 抽出的一组纯派生数据。
// 这些选项只依赖类型、已启用存储库、统计与当前年月,不触碰播放器/分组内部状态。
import { computed } from 'vue'
import type { Ref } from 'vue'
import type { MediaStats, MediaType } from '@/api/modules/media'
import type { useAppStore } from '@/stores/app'

export type MediaViewMode = 'timeline' | 'grid' | 'folder' | 'albums'

const MEDIA_VIEWS: { key: MediaViewMode; label: string }[] = [
  { key: 'timeline', label: '时间轴' },
  { key: 'grid', label: '网格' },
  { key: 'folder', label: '文件夹' },
  { key: 'albums', label: '相册' },
]

export const MEDIA_SORT_OPTIONS = [
  { value: 'taken', label: '最新' },
  { value: 'name', label: '名称' },
  { value: 'size', label: '大小' },
]

export const MEDIA_SIZE_OPTIONS = [
  { value: 0, label: '全部大小' },
  { value: 2, label: '大于 2MB' },
  { value: 10, label: '大于 10MB' },
  { value: 50, label: '大于 50MB' },
]

export function useMediaFilters(deps: {
  type: Ref<MediaType>
  year: Ref<string>
  stats: Ref<MediaStats | null>
  app: ReturnType<typeof useAppStore>
}) {
  const visibleViews = computed(() =>
    deps.type.value === 'image'
      ? MEDIA_VIEWS
      : MEDIA_VIEWS.filter((v) => v.key === 'folder' || v.key === 'grid'),
  )

  const libOptions = computed(() => [
    { value: '', label: '全部存储库' },
    ...deps.app.enabledLibs.map((l) => ({ value: l.id, label: l.name })),
  ])

  const yearOptions = computed(() => [
    { value: '', label: '全部年份' },
    ...(deps.stats.value?.years ?? []).map((y) => ({ value: y.year, label: `${y.year} (${y.count})` })),
  ])

  const monthOptions = computed(() => {
    const all = [{ value: '', label: '全部月份' }]
    if (!deps.year.value) return all
    const months = (deps.stats.value?.months ?? []).filter((m) => m.year === deps.year.value)
    return all.concat(months.map((m) => ({ value: String(m.month), label: `${m.month}月 (${m.count})` })))
  })

  return { visibleViews, libOptions, yearOptions, monthOptions, sortOptions: MEDIA_SORT_OPTIONS, sizeOptions: MEDIA_SIZE_OPTIONS }
}
