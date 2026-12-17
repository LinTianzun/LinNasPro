import { computed, nextTick, ref, type Ref } from 'vue'
import { collectionReorder } from '@/api/modules/collection'
import type { FolderEntryMeta } from '@/api/modules/favorites'
import { toast } from '@/stores/toast'
import { moveItem } from './comboOrder'
import { captureFlip, playFlip } from './flip'
import type { ComboKind } from './comboTypes'

/**
 * 合集条目拖拽排序(2026-12-17 自 ComboView.vue 拆出)。
 *
 * 拖动的顺序就是「合集内所有文件」的播放顺序:第一个文件夹的文件排完再接第二个。
 * 拖拽经过时立即让位(手机桌面式),落点后调 /api/collections/entries/reorder 落库;
 * 落库失败要还原并重新拉取,否则界面顺序与服务端不一致。
 */
export function useComboDrag(deps: {
  entries: Ref<FolderEntryMeta[]>
  kind: Ref<ComboKind>
  inDir: Ref<boolean>
  filter: Ref<string>
  id: Ref<string>
  /** 排序落库失败时要回滚,需要重新拉一次条目。 */
  load: (force?: boolean) => Promise<void>
  /** 排序落库成功后通知父级刷新计数。 */
  onChanged: () => void
}) {
  const { entries, kind, inDir, filter, id, load, onChanged } = deps

  /** 只有合集根视图、未筛选时才能拖:筛选态下拖拽会让「看到的顺序」和「存的顺序」对不上。 */
  const canReorder = computed(() => kind.value === 'collection' && !inDir.value && !filter.value.trim())
  const dragVPath = ref('')

  function onRowDragStart(e: FolderEntryMeta, ev: DragEvent): void {
    if (!canReorder.value) return
    dragVPath.value = e.vpath
    if (ev.dataTransfer) {
      ev.dataTransfer.effectAllowed = 'move'
      ev.dataTransfer.setData('text/plain', e.vpath)
    }
  }

  /** 拖动经过时立即让位:被拖起的条目跟着指针走,其它条目实时让出位置(手机桌面式)。 */
  function onRowDragOver(e: FolderEntryMeta, ev: DragEvent): void {
    if (!canReorder.value || !dragVPath.value || dragVPath.value === e.vpath) return
    ev.preventDefault()
    if (ev.dataTransfer) ev.dataTransfer.dropEffect = 'move'
    const order = entries.value.map((x) => x.vpath)
    const fi = order.indexOf(dragVPath.value)
    const ti = order.indexOf(e.vpath)
    if (fi < 0 || ti < 0 || fi === ti) return
    const next = moveItem(order, fi, ti)
    const body = document.querySelector('.combo__body')
    const before = body ? captureFlip('.combo__body .crow') : null
    const byPath = new Map(entries.value.map((x) => [x.vpath, x]))
    entries.value = next.map((p) => byPath.get(p)!).filter(Boolean)
    if (before) void nextTick(() => playFlip('.combo__body .crow', before))
  }

  async function onRowDrop(ev: DragEvent): Promise<void> {
    if (!canReorder.value) return
    ev.preventDefault()
    if (!dragVPath.value) return
    dragVPath.value = ''
    const next = entries.value.map((x) => x.vpath)
    try {
      await collectionReorder(id.value, next)
      toast('顺序已保存', 'ok')
      onChanged()
    } catch {
      toast('排序保存失败，已还原', 'err')
      void load(true)
    }
  }

  function onRowDragEnd(): void {
    dragVPath.value = ''
  }

  return {
    canReorder,
    dragVPath,
    onRowDragStart,
    onRowDragOver,
    onRowDrop,
    onRowDragEnd,
  }
}
