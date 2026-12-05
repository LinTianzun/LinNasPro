// 命令面板的纯逻辑:结果过滤(按关键词匹配标签/提示)与键盘导航的循环位移。
// 从 CommandPalette.vue 抽出,便于单测;组件只保留副作用(路由 / 搜索请求 / DOM)。

export interface PaletteCmd {
  id: string
  group: '文件' | '设置' | '动作' | '最近'
  label: string
  hint: string
  icon: string
  run: () => unknown
}

/** 空查询时展示的默认项(常用动作 + 前几个设置项),由组件按权限拼装后传入。 */
export function filterPaletteCmds(all: PaletteCmd[], query: string, defaults: PaletteCmd[]): PaletteCmd[] {
  const q = query.trim().toLowerCase()
  if (!q) return [...defaults]
  return all.filter((c) => [c.label, c.hint].some((f) => f.toLowerCase().includes(q)))
}

/** 方向键移动选中项:越界回绕;列表为空时归零。dir=1 向下,-1 向上。 */
export function moveActive(active: number, len: number, dir: 1 | -1): number {
  if (!len) return 0
  return (active + dir + len) % len
}
