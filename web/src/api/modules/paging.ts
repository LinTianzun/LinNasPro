/** 聚合列表共用的可选分页参数与响应形状(与 server/pagination.go 对应)。 */
export interface PageOpts {
  limit?: number
  offset?: number
  /** 聚合列表的服务端筛选(与 server/aggregate_filter.go 对应)。 */
  q?: string
  kind?: string
  lib?: string
  /** 分享列表的状态筛选(active / expired / disabled / password / onetime / nodl)。 */
  state?: string
  /** Unix 秒起始时间,目前用于回收站删除时间窗。 */
  from?: number
  to?: number
}

export interface Paged<T> {
  items: T[]
  /** 老后端 / mock 可能不返回 total;前端按 items.length 兜底。 */
  total?: number
  offset?: number
  limit?: number
}

export function pageQuery(opts?: PageOpts): string {
  const q = new URLSearchParams()
  if (opts?.limit && opts.limit > 0) q.set('limit', String(opts.limit))
  if (opts?.offset && opts.offset > 0) q.set('offset', String(opts.offset))
  if (opts?.q) q.set('q', opts.q)
  if (opts?.kind && opts.kind !== 'all') q.set('kind', opts.kind)
  if (opts?.lib) q.set('lib', opts.lib)
  if (opts?.state && opts.state !== 'all') q.set('state', opts.state)
  if (opts?.from && opts.from > 0) q.set('from', String(opts.from))
  if (opts?.to && opts.to > 0) q.set('to', String(opts.to))
  return q.toString()
}

export function pageSuffix(path: string, opts?: PageOpts): string {
  const q = pageQuery(opts)
  return q ? `${path}?${q}` : path
}
