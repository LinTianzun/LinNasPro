import { captureFlip, playFlip } from './flip'
import { moveItem } from './comboOrder'
import type { Ref } from 'vue'
import type { FolderEntryMeta } from '@/api/modules/favorites'

export function useComboDrag(deps: {
  entries: Ref<FolderEntryMeta[]>
  kind: Ref<string>
  inDir: Ref<boolean>
  filter: Ref<string>
  load: () => Promise<void>
}) {
export function useComboDrag() {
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
    emit('changed')
  } catch {
    toast('排序保存失败，已还原', 'err')
    void load(true)
  }
}
function onRowDragEnd(): void {
  dragVPath.value = ''
}
/** 单击文件:只把详情推给右侧面板,不选中也不打开(选中只走勾选框)。 */

  return {
    canReorder, dragVPath,
    onRowDragStart, onRowDragOver, onRowDrop, onRowDragEnd,
  }
}
