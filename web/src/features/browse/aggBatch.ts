// 聚合批量操作的纯逻辑(R05):从选中行汇总 vpath、汇总循环调用的成功/失败。
// 把这部分从 BrowseView 抽出来,便于 Vitest 覆盖「批量 vpath 汇总」而不必挂载巨型组件。
import type { AggRow } from './agg'

/**
 * 取选中行里可批量处理的虚拟路径。
 * - 只收 selected 里的 key(与 useAggSelection 同一份 Set);
 * - 只收带 vpath 的行(收藏散落条目;收藏夹行 key 是 'favfolder:*',不参与);
 * - 去重并保持列表顺序,避免重复请求同一条收藏。
 */
export function selectedVPaths(rows: readonly AggRow[], selected: ReadonlySet<string>): string[] {
  const out: string[] = []
  const seen = new Set<string>()
  for (const row of rows) {
    if (!selected.has(row.key)) continue
    const vp = row.vpath
    if (!vp || seen.has(vp)) continue
    seen.add(vp)
    out.push(vp)
  }
  return out
}

/** 循环调用类批量操作的结果汇总(供 toast 文案使用,不改入参)。 */
export interface BatchResult {
  ok: number
  fail: number
}

export function summarizeBatchResult(result: BatchResult, action: string): string {
  const { ok, fail } = result
  if (fail === 0) return `已${action} ${ok} 项`
  if (ok === 0) return `${action}失败:${fail} 项`
  return `已${action} ${ok} 项,${fail} 项失败`
}
