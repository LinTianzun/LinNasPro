// 归档预览的纯选择逻辑:把勾选状态换算成解压接口的 entries、全选/反选、按钮文案。
// 抽成纯函数便于 Vitest 单测,不依赖 Vue / DOM。

/** 目录或文件是否已被某个已选条目覆盖(选中目录即覆盖其下所有条目)。 */
export function coveredBySelection(name: string, selected: Iterable<string>): boolean {
  const n = name.replace(/\/+$/, '')
  for (const raw of selected) {
    const s = raw.replace(/\/+$/, '')
    if (!s) continue
    if (n === s || n.startsWith(s + '/')) return true
  }
  return false
}

/**
 * 把 Set 里选中的归档内相对路径转成解压接口的 entries 数组。
 * 去重并按字典序排序,保证请求稳定可复现;空选择保持空数组(= 全量解压)。
 */
export function selectionToEntries(selected: Iterable<string>): string[] {
  return [...new Set(selected)].filter((s) => s.length > 0).sort()
}

/**
 * 全选 / 反选当前目录:
 * - allSelected=true(反选):从选择里移除当前目录的所有可选条目;
 *   若选择里有覆盖当前目录的上级条目,一并移除,避免进入已选目录后无法取消。
 * - allSelected=false(全选):把未被已有选择覆盖的条目并入。
 * 不影响选择里其它目录的条目。
 */
export function toggleAllSelection(
  selected: Iterable<string>,
  names: string[],
  allSelected: boolean,
  dir = '',
): Set<string> {
  const next = new Set(selected)
  if (allSelected) {
    for (const n of names) next.delete(n)
    if (dir) {
      for (const sel of [...next]) {
        const base = sel.replace(/\/+$/, '')
        if (dir === base || dir.startsWith(base + '/')) next.delete(sel)
      }
    }
  } else {
    for (const n of names) {
      if (n && !coveredBySelection(n, next)) next.add(n)
    }
  }
  return next
}

/** 解压按钮文案:有勾选时为「解压选中 (N)」,否则「全部解压」。 */
export function extractButtonLabel(count: number): string {
  return count > 0 ? `解压选中 (${count})` : '全部解压'
}
