// 媒体合集接口(与 server/collections.go 契约对应)。按账号隔离,viewer 也可管理自己的合集。
import { api } from '../client'
import type { IndexHit, MediaType } from './media'
import type { PageOpts, Paged } from './paging'
import { pageSuffix } from './paging'

export interface CollectionEntry {
  vpath: string
  name: string
  isDir: boolean
  addedAt: number
  /** Q3 列表角标:GET /api/collections 的条目由服务端 enrich,旧响应缺省视为 false。 */
  missing?: boolean
  /** 文件字节数;目录/失效项省略(omitempty)。 */
  size?: number
}

export interface Collection {
  id: string
  name: string
  /** 封面图片的存储库虚拟路径(/libN/...);只存引用,封面图不在 entries 里。 */
  cover?: string
  createdAt: number
  updatedAt: number
  entries: CollectionEntry[]
}

export function collectionsList(): Promise<{ items: Collection[] }> {
  return api('/api/collections')
}

export async function collectionsListPage(opts?: PageOpts): Promise<Paged<Collection>> {
  const body = await api<Collection[] | Paged<Collection>>(pageSuffix('/api/collections', opts))
  return Array.isArray(body) ? { items: body } : body
}

export function collectionCreate(name: string): Promise<Collection> {
  return api('/api/collections', { method: 'POST', body: { name } })
}

export function collectionRename(id: string, name: string): Promise<Collection> {
  return api('/api/collections/update', { method: 'POST', body: { id, name } })
}

/** 合集管理:改名 / 换封面可只传其一;cover 传空串表示清除封面。 */
export function collectionUpdate(id: string, patch: { name?: string; cover?: string }): Promise<Collection> {
  return api('/api/collections/update', { method: 'POST', body: { id, ...patch } })
}

export function collectionDelete(id: string): Promise<{ ok: boolean }> {
  return api('/api/collections/delete', { method: 'POST', body: { id } })
}

export function collectionAddEntries(id: string, vpaths: string[]): Promise<Collection> {
  return api('/api/collections/entries', {
    method: 'POST',
    body: { id, entries: vpaths.map((vpath) => ({ vpath })) },
  })
}

export function collectionRemoveEntries(id: string, vpaths: string[]): Promise<Collection> {
  return api('/api/collections/entries/remove', { method: 'POST', body: { id, vpaths } })
}

/** 按给定顺序重排合集条目(拖拽排序);只调整顺序,不改条目本身。 */
export function collectionReorder(id: string, vpaths: string[]): Promise<Collection> {
  return api('/api/collections/entries/reorder', { method: 'POST', body: { id, vpaths } })
}

export function collectionMedia(
  id: string,
  type: MediaType,
  opts: { sort?: 'name' | 'mtime' | 'size'; offset?: number; limit?: number } = {},
): Promise<IndexHit[]> {
  const p = new URLSearchParams({ id, type })
  if (opts.sort) p.set('sort', opts.sort)
  if (opts.offset !== undefined) p.set('offset', String(opts.offset))
  if (opts.limit !== undefined) p.set('limit', String(opts.limit))
  // 合集展平结果允许用户主动刷新，必须绕过 GET 短期缓存。
  return api(`/api/collections/media?${p.toString()}`, { noCache: true })
}

/** 打开合集:按 vpath 解析出可直接渲染的条目元信息。 */
export function collectionEntries(id: string): Promise<{
  id: string
  name: string
  entries: Array<{
    vpath: string
    name: string
    isDir: boolean
    size: number
    modTime: number
    kind: string
    lib: string
    missing?: boolean
  }>
}> {
  return api(`/api/collections/entries?id=${encodeURIComponent(id)}`, { noCache: true })
}
