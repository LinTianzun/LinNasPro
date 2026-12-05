// BrowseView 的纯计算:虚拟滚动窗口与键盘导航的光标数学。
// 从 3760 行的 BrowseView.vue 里抽出来单独成模块并补单测——
// 这些计算此前内联在 computed 里,既不可测,也让人改滚动 / 导航时不敢下手。

export const VIRTUAL_MIN = 120
export const VIRTUAL_OVERSCAN = 6

export type ViewMode = 'list' | 'grid'

export interface VirtualWindowInput {
  /** 条目总数(store.viewEntries.length)。 */
  count: number
  mode: ViewMode
  /** 网格列数(列表恒为 1)。 */
  cols: number
  scrollTop: number
  /** 可视区高度。 */
  viewH: number
  /** 行高(列表:行;网格:一行卡片 + 行间距)。 */
  itemH: number
  /** 是否启用虚拟滚动(条目数 > VIRTUAL_MIN 且不在聚合范围)。 */
  virtualOn: boolean
}

export interface VirtualWindow {
  startRow: number
  endRow: number
  startIndex: number
  endIndex: number
  padTop: number
  padBottom: number
}

/**
 * 虚拟滚动窗口:只渲染 [startIndex, endIndex) 的条目,上下用等高占位撑起滚动高度。
 * 小目录(virtualOn=false)全量渲染,窗口退化为整段,行为与全量渲染一致。
 */
export function virtualWindow(in_: VirtualWindowInput): VirtualWindow {
  const totalRows = in_.mode === 'grid'
    ? Math.ceil(in_.count / Math.max(1, in_.cols))
    : in_.count
  const startRow = in_.virtualOn
    ? Math.max(0, Math.floor(in_.scrollTop / in_.itemH) - VIRTUAL_OVERSCAN)
    : 0
  let endRow = totalRows
  if (in_.virtualOn && in_.itemH > 0) {
    endRow = Math.min(totalRows, Math.ceil((in_.scrollTop + in_.viewH) / in_.itemH) + VIRTUAL_OVERSCAN)
  }
  const startIndex = in_.mode === 'grid' ? startRow * in_.cols : startRow
  const endIndex = in_.mode === 'grid'
    ? Math.min(in_.count, endRow * in_.cols)
    : Math.min(in_.count, endRow)
  return {
    startRow,
    endRow,
    startIndex,
    endIndex,
    padTop: in_.virtualOn ? startRow * in_.itemH : 0,
    padBottom: in_.virtualOn ? (totalRows - endRow) * in_.itemH : 0,
  }
}

export interface CursorInput {
  /** 当前光标,-1 表示未落定。 */
  cursor: number
  delta: number
  count: number
}

/**
 * 键盘导航的下一个光标:未落定时 ↑ 从 0 起、↓ 从 -1 起(首项上方再按 ↑ 留在 0),
 * 落定后按 delta 移动并夹在 [0, count-1]。
 */
export function nextCursorIndex(in_: CursorInput): number {
  if (in_.count === 0) return -1
  const base = in_.cursor < 0 ? (in_.delta > 0 ? -1 : 0) : in_.cursor
  return Math.max(0, Math.min(base + in_.delta, in_.count - 1))
}

/**
 * Shift+方向键扩选的闭区间 [from, to](按条目序号);anchor 未落定时以目标为锚。
 */
export function cursorRange(anchor: number, cursor: number): { from: number; to: number } {
  const a = anchor < 0 ? cursor : anchor
  return { from: Math.min(a, cursor), to: Math.max(a, cursor) }
}
