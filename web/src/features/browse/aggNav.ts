// 聚合范围(收藏/合集/分享/回收站)的键盘导航与深链纯逻辑。
// 与文件浏览共用「↑↓ 移动 + Enter 打开 + Ctrl+A 全选」的手感,但四个范围的
// 删除键语义不同(回收站是恢复,其余是撤销/取消收藏),所以动作映射单独放这里。
import type { AggScope } from './aggRows'

/** 删除键在各范围里对应的动作 key(与 aggActionList 的 key 对齐)。 */
const DELETE_ACTION: Record<AggScope, string> = {
  favorites: 'unfav',
  collections: 'revoke',
  shares: 'revoke',
  trash: 'restore',
}

export function aggDeleteAction(scope: AggScope): string {
  return DELETE_ACTION[scope]
}

/** 光标步进:count=0 返回 -1;光标未落位时按方向取首/末项;其余循环夹取。 */
export function aggStepCursor(cursor: number, delta: number, count: number): number {
  if (count <= 0) return -1
  if (cursor < 0) return delta > 0 ? 0 : count - 1
  return ((cursor + delta) % count + count) % count
}

/** 深链 id 定位:优先按 row.key 精确匹配;没有命中时返回 -1(不擅自打开第一项)。 */
export function aggRowIndexById<T extends { key: string }>(rows: readonly T[], id: string): number {
  if (!id) return -1
  return rows.findIndex((r) => r.key === id)
}

/** N-W-7:深链自动翻页的进度预算。
 *  深链 id 在已加载行里找不到且还有更多页时,不能只看 hasMore ——
 *  去重零增长(分页位移)时 hasMore 恒 true,会无限 loadMoreAgg。
 *  连续 2 页零增长,或累计 20 次自动翻页,就必须停下并清掉无效 id。 */
export const AGG_AUTO_LOAD_MAX = 20
export const AGG_AUTO_LOAD_ZERO_GROWTH = 2
export interface AggAutoLoadBudget {
  pages: number
  lastLen: number
  zeroGrowth: number
}

export function newAggAutoLoadBudget(): AggAutoLoadBudget {
  return { pages: 0, lastLen: -1, zeroGrowth: 0 }
}

export function resetAggAutoLoadBudget(b: AggAutoLoadBudget): void {
  b.pages = 0
  b.lastLen = -1
  b.zeroGrowth = 0
}

/** 返回是否还允许再自动翻一页。调用一次即记一次尝试。 */
export function takeAggAutoLoad(b: AggAutoLoadBudget, rowCount: number): boolean {
  if (b.lastLen === rowCount) b.zeroGrowth += 1
  else {
    b.zeroGrowth = 0
    b.lastLen = rowCount
  }
  if (b.zeroGrowth >= AGG_AUTO_LOAD_ZERO_GROWTH || b.pages >= AGG_AUTO_LOAD_MAX) return false
  b.pages += 1
  return true
}

/** 详情深链写入查询串:有 id 就带上,没有就删掉,同时保留 scope 等既有参数。
 *  入参按 Vue Router 的 LocationQuery 形状收(string | string[] | null),输出只留字符串。 */
export function aggDetailQuery(query: Record<string, unknown>, id: string): Record<string, string | undefined> {
  const next: Record<string, string | undefined> = {}
  for (const [k, v] of Object.entries(query)) {
    if (k === 'id') continue
    if (typeof v === 'string') next[k] = v
    else if (Array.isArray(v) && typeof v[0] === 'string') next[k] = v[0]
  }
  if (id) next.id = id
  return next
}

/** 页内下钻的目标:收藏夹 / 合集。 */
export type DrillTarget = { kind: 'favfolder' | 'collection'; id: string }

/** 下钻的查询串编码:`kind:id`。用单参数而不是两个键,避免 id 与详情深链的 `id` 抢名字。 */
export function drillParam(t: DrillTarget | null): string {
  return t ? `${t.kind}:${t.id}` : ''
}

/** 解析 `drill` 参数;非法值一律当没有下钻(不猜、不抛错)。 */
export function parseDrillParam(raw: unknown): DrillTarget | null {
  const s =
    typeof raw === 'string' ? raw : Array.isArray(raw) && typeof raw[0] === 'string' ? raw[0] : ''
  const i = s.indexOf(':')
  if (i <= 0 || i === s.length - 1) return null
  const kind = s.slice(0, i)
  const id = s.slice(i + 1)
  if (kind !== 'favfolder' && kind !== 'collection') return null
  return { kind, id }
}

/** 下钻写入查询串:只覆盖 drill,scope / id 等既有参数原样保留(退出下钻后选中态还在)。 */
export function drillQuery(query: Record<string, unknown>, drill: string): Record<string, string | undefined> {
  const next: Record<string, string | undefined> = {}
  for (const [k, v] of Object.entries(query)) {
    if (k === 'drill') continue
    if (typeof v === 'string') next[k] = v
    else if (Array.isArray(v) && typeof v[0] === 'string') next[k] = v[0]
  }
  if (drill) next.drill = drill
  return next
}
