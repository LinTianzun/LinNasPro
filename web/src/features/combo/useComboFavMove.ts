import { ref, type Ref } from 'vue'
import { toast } from '@/stores/toast'

/** 收藏夹根视图「移入其它收藏夹」的状态与提交后刷新(从 ComboView 拆出,防主文件回涨)。 */
export function useComboFavMove(deps: {
  kind: Ref<'collection' | 'favfolder'>
  id: Ref<string>
  existingPaths: Ref<string[]>
  selected: Ref<Set<string>>
  load: (force?: boolean) => Promise<void>
  invalidateFlat: (id: string) => void
  changed: () => void
}) {
  const moveOpen = ref(false)
  const moveVPaths = ref<string[]>([])
  function openMove(list: string[]) {
    if (deps.kind.value !== 'favfolder') return
    const existing = list.filter((v) => deps.existingPaths.value.includes(v))
    if (!existing.length) {
      toast('请选择当前收藏夹里的条目', 'info')
      return
    }
    moveVPaths.value = existing
    moveOpen.value = true
  }
  function openMoveSelected() {
    openMove(Array.from(deps.selected.value).filter((v) => deps.existingPaths.value.includes(v)))
  }
  async function onMoved() {
    deps.selected.value = new Set()
    deps.invalidateFlat(deps.id.value)
    deps.changed()
    await deps.load(true)
  }
  return { moveOpen, moveVPaths, openMove, openMoveSelected, onMoved }
}