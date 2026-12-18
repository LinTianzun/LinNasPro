// 搜索页「热门搜索词」:空关键词时的静态推荐(无需后端,点击即回填并搜索)。
// 从 SearchView.vue 抽成纯函数模块,便于单测与后续扩展(最近搜索已单独走 storage)。
export const HOT_SEARCHES: readonly string[] = ['照片', '文档', '视频', '音乐', 'PDF'] as const

/** 热门搜索词列表(返回新数组,避免调用方误改常量)。 */
export function searchHotWords(): string[] {
  return [...HOT_SEARCHES]
}

/** 热门搜索词对应的 data-testid(与 SearchView 渲染契约一致)。 */
export function searchHotTestId(word: string): string {
  return `search-hot-${word}`
}
