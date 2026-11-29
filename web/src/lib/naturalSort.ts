// 名称自然排序:数字段按数值比较(01 < 02 < 10,1 < 2 < 10),中文按拼音。
// 合集的媒体列表与播放器「选集」都依赖它,避免服务端/索引返回顺序造成跳集。
const collator = new Intl.Collator('zh-CN', { numeric: true, sensitivity: 'base' })

export function compareNatural(a: string, b: string): number {
  return collator.compare(a, b)
}

/** 返回按名称自然排序的新数组(不修改入参)。 */
export function sortByName<T extends { name: string }>(list: T[]): T[] {
  return [...list].sort((a, b) => compareNatural(a.name, b.name))
}
