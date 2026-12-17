/**
 * 合集/收藏夹的纯排序辅助(无 Vue 依赖,便于单测)。
 *
 * 这些函数只处理「条目顺序 → 展示顺序」的映射,副作用(调接口、改 ref)留在组件里:
 * - [moveItem]:拖拽排序时把一项从 from 移到 to;
 * - [rankEntries]:给每个文件算「所属条目」的序号,让「合集内所有文件」按合集顺序铺开;
 * - [comboStats]:合集统计用「文件夹数 + 全部文件数」,不能只数顶层文件;
 * - [sortGrouped]:按 rank 分组、组内用自然序比较。
 */

export interface ComboEntryLike {
  vpath: string
  name?: string
  isDir?: boolean
  kind?: string
}

/** 把 `list` 中 from 位置的一项移到 to 位置(越界或原地不动时原样返回副本)。 */
export function moveItem<T>(list: readonly T[], from: number, to: number): T[] {
  const out = [...list]
  if (from < 0 || to < 0 || from >= out.length || to >= out.length || from === to) return out
  const [item] = out.splice(from, 1)
  out.splice(to, 0, item)
  return out
}

/**
 * 生成 `rank(vpath)`:
 * - 根级文件 → 它在条目列表里的下标;
 * - 文件夹 → 它在条目列表里的下标;
 * - 文件夹里的文件(前缀匹配)→ 该文件夹的下标。
 * 找不到(条目里没有它的上级)时返回 `Number.MAX_SAFE_INTEGER`,排到最后。
 */
export function rankEntries(
  entries: readonly ComboEntryLike[],
  keyOf: (vpath: string) => string,
): (vpath: string) => number {
  const dirs: { key: string; idx: number }[] = []
  const files = new Map<string, number>()
  entries.forEach((e, i) => {
    const key = keyOf(e.vpath)
    if (!key) return
    if (e.isDir || e.kind === 'dir') dirs.push({ key, idx: i })
    else files.set(key, i)
  })
  return (vpath: string): number => {
    const key = keyOf(vpath)
    // 文件夹前缀必须优先于根级文件的精确匹配:合集里同一文件常被双重登记
    // (文件夹 + 直存各一条),去重后只剩一份,但排序必须仍跟所属文件夹走,
    // 否则会被冗余根条目的下标抢走(表现为组内 01/02 跳序)。
    let bestDir: { key: string; idx: number } | null = null
    for (const d of dirs) {
      if (key === d.key || key.startsWith(d.key + '/')) {
        if (!bestDir || d.key.length > bestDir.key.length) bestDir = d
      }
    }
    if (bestDir) return bestDir.idx
    const direct = files.get(key)
    if (direct !== undefined) return direct
    return Number.MAX_SAFE_INTEGER
  }
}

/** 合集统计:文件夹数 = 条目里的文件夹;文件数优先用展开后的真实文件总数。 */
export function comboStats(
  entries: readonly ComboEntryLike[],
  flatFileCount: number,
  collection: boolean,
): { dirs: number; files: number } {
  const dirs = entries.filter((e) => e.isDir || e.kind === 'dir').length
  const directFiles = entries.length - dirs
  const files = collection && flatFileCount > 0 ? flatFileCount : directFiles
  return { dirs, files }
}

/** 先按 rank 分组,组内用 `cmp`(自然序);rank 相同但不同前缀的保持稳定。 */
export function sortGrouped<T extends { vpath: string; name: string }>(
  files: readonly T[],
  rank: (vpath: string) => number,
  cmp: (a: string, b: string) => number,
): T[] {
  return [...files].sort((a, b) => {
    const ra = rank(a.vpath)
    const rb = rank(b.vpath)
    if (ra !== rb) return ra - rb
    return cmp(a.name, b.name)
  })
}
