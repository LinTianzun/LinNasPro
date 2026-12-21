// 详情面板的补充状态:文件夹「包含 N 项」异步统计 + 空态「操作」提示。
import { computed, ref, watch, type Ref } from 'vue'
import * as filesApi from '@/api/modules/files'
import type { LsEntry } from '@/api/modules/files'

export function useBrowseDetailExtras(deps: {
  detailEntry: Ref<LsEntry | null>
  joinPath: (name: string) => string
  aggScope: Ref<string>
  typeKind: Ref<string>
}) {
  const detailDirCount = ref<number | null>(null)
  watch(deps.detailEntry, async (e) => {
    detailDirCount.value = null
    if (!e || !e.isDir) return
    const cur = e
    const vp = deps.joinPath(e.name)
    try {
      const info = await filesApi.info(vp)
      if (deps.detailEntry.value === cur) detailDirCount.value = (info.files ?? 0) + (info.dirs ?? 0)
    } catch {
      /* 统计失败保留「—」占位 */
    }
  })

  /** 详情空态「操作」行提示 */
  const idleHint = computed(() => (deps.aggScope.value || deps.typeKind.value ? '单击查看详情' : '双击可打开'))
  return { detailDirCount, idleHint }
}