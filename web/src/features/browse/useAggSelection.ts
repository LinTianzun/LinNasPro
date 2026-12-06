// 聚合视图多选 Set。回收站原来有独立的 trashSel(全选/逐项勾选/批量恢复),
// 这里把它收敛成同一份选择源——否则回收站会出现「工具栏全选」与「表格全选」两套状态。
// 批 2 的收藏/合集批量操作直接复用这个 composable,不再另起炉灶。
import { computed, ref, type ComputedRef, type Ref } from 'vue'

export interface AggSelection {
  /** 当前选中的 key 集合(作用域内 key:收藏 vpath / 回收站 id / 合集 id / 分享 id)。 */
  selected: Ref<Set<string>>
  /** 当前列表的全部 key(由调用方传入 getter,始终跟随 rows 变化)。 */
  keys: ComputedRef<string[]>
  isSelected: (key: string) => boolean
  toggle: (key: string) => void
  toggleAll: () => void
  selectAll: () => void
  clear: () => void
  /** 丢弃已不在当前列表里的 key(切换范围/刷新后调用,避免幽灵选中)。 */
  prune: () => void
  count: ComputedRef<number>
  allSelected: ComputedRef<boolean>
  someSelected: ComputedRef<boolean>
}

/**
 * 创建一份聚合多选状态。getKeys 必须是函数而非数组,否则拿不到最新的 rows。
 * selected 是真实 ref,调用方可以像原 trashSel 一样直接赋值(兼容既有写法)。
 */
export function useAggSelection(getKeys: () => readonly string[]): AggSelection {
  const selected = ref<Set<string>>(new Set())
  const keys = computed(() => getKeys().slice())
  const count = computed(() => selected.value.size)
  const allSelected = computed(() => keys.value.length > 0 && keys.value.every((k) => selected.value.has(k)))
  const someSelected = computed(() => selected.value.size > 0 && !allSelected.value)

  function isSelected(key: string): boolean {
    return selected.value.has(key)
  }

  function toggle(key: string): void {
    const next = new Set(selected.value)
    if (next.has(key)) next.delete(key)
    else next.add(key)
    selected.value = next
  }

  function toggleAll(): void {
    selected.value = allSelected.value ? new Set<string>() : new Set(keys.value)
  }

  function selectAll(): void {
    selected.value = new Set(keys.value)
  }

  function clear(): void {
    if (!selected.value.size) return
    selected.value = new Set<string>()
  }

  function prune(): void {
    const valid = new Set(keys.value)
    const next = new Set(Array.from(selected.value).filter((k) => valid.has(k)))
    if (next.size !== selected.value.size) selected.value = next
  }

  return { selected, keys, isSelected, toggle, toggleAll, selectAll, clear, prune, count, allSelected, someSelected }
}
