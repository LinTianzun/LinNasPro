// 保险箱多选:Ctrl/⌘ 点选、Shift 连续选、Ctrl+A 全选。
// 只记 path,不持条目引用;范围切换后由调用方 clear(),避免旧路径留在选中集里。
import { computed, ref } from 'vue'
import type { VaultEntry } from '@/api/modules/vault'

export function useVaultSelection(getRows: () => VaultEntry[]) {
  const selected = ref<string[]>([])
  const anchor = ref(-1)
  const selectedSet = computed(() => new Set(selected.value))

  function indexOf(e: VaultEntry): number {
    return getRows().findIndex((r) => r.path === e.path)
  }

  function isSelected(e: VaultEntry): boolean {
    return selectedSet.value.has(e.path)
  }

  function selectOnly(e: VaultEntry) {
    selected.value = [e.path]
    anchor.value = indexOf(e)
  }

  function toggle(e: VaultEntry) {
    const i = indexOf(e)
    anchor.value = i
    if (selectedSet.value.has(e.path)) {
      selected.value = selected.value.filter((p) => p !== e.path)
    } else {
      selected.value = [...selected.value, e.path]
    }
  }

  function rangeTo(e: VaultEntry) {
    const rows = getRows()
    const to = indexOf(e)
    if (to < 0) return
    const from = anchor.value >= 0 && anchor.value < rows.length ? anchor.value : to
    const lo = Math.min(from, to)
    const hi = Math.max(from, to)
    selected.value = rows.slice(lo, hi + 1).map((r) => r.path)
  }

  /** 单击 / Ctrl / Shift 三种点击态;触屏长按由调用方映射为 toggle。 */
  function pick(e: VaultEntry, ev?: MouseEvent) {
    if (ev?.shiftKey) rangeTo(e)
    else if (ev?.ctrlKey || ev?.metaKey) toggle(e)
    else selectOnly(e)
  }

  function selectAll() {
    selected.value = getRows().map((r) => r.path)
    anchor.value = selected.value.length ? 0 : -1
  }

  function clear() {
    selected.value = []
    anchor.value = -1
  }

  /** 按当前列表顺序返回选中条目,批量操作的 paths/names 顺序与展示一致。 */
  function entries(): VaultEntry[] {
    return getRows().filter((e) => selectedSet.value.has(e.path))
  }

  return { selected, isSelected, pick, selectOnly, toggle, rangeTo, selectAll, clear, entries }
}
