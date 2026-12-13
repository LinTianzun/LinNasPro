// 存储页 · 清理建议的纯逻辑:按 kind 分组、可回收汇总、全选/反选、删除目标计算。
// 与组件解耦,便于 vitest 直接覆盖。口径与服务端 /api/storage/suggestions 对齐:
//   - totalReclaimBytes 只累计 duplicate + stale,大文件不计入「可回收」;
//   - duplicate 建议的 bytes = 组内总和 - 保留一份(浪费字节),清理时保留 1 份、删其余。
import type { SuggestItem, SuggestKind } from '@/api/modules/storage'

/** 分组顺序:重复文件 → 长期未改动 → 大文件。 */
export const SUGGEST_KIND_ORDER: SuggestKind[] = ['duplicate', 'stale', 'large']

export const SUGGEST_KIND_LABEL: Record<SuggestKind, string> = {
  duplicate: '重复文件',
  stale: '长期未改动',
  large: '大文件'
}

export interface SuggestGroup {
  kind: SuggestKind
  label: string
  items: SuggestItem[]
}

/** 按 kind 分组(固定顺序),空组不返回。 */
export function groupSuggestions(items: SuggestItem[]): SuggestGroup[] {
  const by = new Map<SuggestKind, SuggestItem[]>()
  for (const kind of SUGGEST_KIND_ORDER) by.set(kind, [])
  for (const it of items) {
    const list = by.get(it.kind)
    if (list) list.push(it)
    else by.set(it.kind, [it])
  }
  const order = [...SUGGEST_KIND_ORDER, ...[...by.keys()].filter((k) => !SUGGEST_KIND_ORDER.includes(k))]
  return order
    .map((kind) => ({
      kind,
      label: SUGGEST_KIND_LABEL[kind] ?? String(kind),
      items: by.get(kind) ?? []
    }))
    .filter((g) => g.items.length > 0)
}

/**
 * 选中一条建议时真正要移入回收站的虚拟路径。
 * - duplicate: 保留 1 份(服务端已按路径升序排好,保留 paths[0]),其余清理;
 * - stale / large: 本身是单文件,全部清理。
 */
export function suggestDeletePaths(item: SuggestItem): string[] {
  if (item.kind === 'duplicate') return item.paths.length > 1 ? item.paths.slice(1) : []
  return item.paths
}

export interface SuggestSummary {
  /** 选中的建议条目数(含大文件) */
  selectedCount: number
  /** 将移入回收站的文件数(duplicate 已扣除保留份) */
  fileCount: number
  /** 可回收字节:仅 duplicate + stale 计量(与服务端 totalReclaimBytes 口径一致) */
  reclaimBytes: number
  /** 选中条目涉及文件的总体积(含大文件,用于确认弹窗) */
  totalBytes: number
  /** 选中的大文件条目数(不计入可回收) */
  largeCount: number
  /** 目标存储库 id(按首次出现顺序去重) */
  targetLibIds: string[]
}

/** 从虚拟路径(/lib1/...)取存储库 id。 */
export function libIdFromVpath(vpath: string): string {
  const m = /^\/([^/]+)/.exec(vpath || '')
  return m ? m[1] : ''
}

/** 汇总勾选结果:选中条目数 / 待删文件数 / 可回收 / 总体积 / 目标库。 */
export function suggestSelectionSummary(
  items: SuggestItem[],
  selectedIds: Iterable<string>
): SuggestSummary {
  const sel = new Set(selectedIds)
  let selectedCount = 0
  let fileCount = 0
  let reclaimBytes = 0
  let totalBytes = 0
  let largeCount = 0
  const libSeen = new Set<string>()
  const targetLibIds: string[] = []
  for (const it of items) {
    if (!sel.has(it.id)) continue
    selectedCount += 1
    const del = suggestDeletePaths(it)
    fileCount += del.length
    totalBytes += it.bytes
    if (it.kind === 'large') largeCount += 1
    else reclaimBytes += it.bytes
    for (const p of del) {
      const lib = libIdFromVpath(p)
      if (lib && !libSeen.has(lib)) {
        libSeen.add(lib)
        targetLibIds.push(lib)
      }
    }
  }
  return { selectedCount, fileCount, reclaimBytes, totalBytes, largeCount, targetLibIds }
}

/** 全部建议条目 id(全选)。 */
export function allSuggestIds(items: SuggestItem[]): string[] {
  return items.map((it) => it.id)
}

/** 全选 / 反选:返回新的选中 id 数组。 */
export function invertSelection(items: SuggestItem[], selectedIds: Iterable<string>): string[] {
  const sel = new Set(selectedIds)
  return items.filter((it) => !sel.has(it.id)).map((it) => it.id)
}

/** 刷新后把选中集合收敛到仍存在的条目。 */
export function pruneSelection(items: SuggestItem[], selectedIds: Iterable<string>): string[] {
  const alive = new Set(items.map((it) => it.id))
  return [...new Set(selectedIds)].filter((id) => alive.has(id))
}

/** 整组是否全选。 */
export function isGroupSelected(group: SuggestGroup, selectedIds: Iterable<string>): boolean {
  if (group.items.length === 0) return false
  const sel = new Set(selectedIds)
  return group.items.every((it) => sel.has(it.id))
}

/** 切换整组的选中状态,返回新的选中 id 数组。 */
export function toggleGroupSelection(
  group: SuggestGroup,
  selectedIds: Iterable<string>
): string[] {
  const sel = new Set(selectedIds)
  const ids = group.items.map((it) => it.id)
  if (isGroupSelected(group, sel)) return [...sel].filter((id) => !ids.includes(id))
  return [...new Set([...sel, ...ids])]
}
