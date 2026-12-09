// 回收站接口(与 server/trash.go 契约对应)。
import { api, streamUrl } from '../client'
import type { PageOpts, Paged } from './paging'
import { pageQuery } from './paging'

export interface TrashItem {
  id: string
  name: string
  origPath: string
  libId: string
  size: number
  modTime: number
  isDir: boolean
  trashedAt: number
}

export function trashList(lib: string): Promise<TrashItem[]> {
  const q = lib ? `?lib=${encodeURIComponent(lib)}` : ''
  return api(`/api/trash${q}`)
}

/** 分页版:兼容不分页的裸数组(旧服务端与 e2e mock)和 {items,total} 新形状。 */
export async function trashListPage(lib: string, opts?: PageOpts): Promise<Paged<TrashItem>> {
  const parts: string[] = []
  if (lib) parts.push(`lib=${encodeURIComponent(lib)}`)
  const page = pageQuery(opts)
  if (page) parts.push(page)
  const suffix = parts.length ? `?${parts.join('&')}` : ''
  const body = await api<TrashItem[] | Paged<TrashItem>>(`/api/trash${suffix}`)
  return Array.isArray(body) ? { items: body } : body
}

/** dest 为空回原位置,否则为目标目录虚拟路径(如 /lib1/归档)。 */
export function trashRestore(id: string, lib: string, dest?: string): Promise<{ restored: string }> {
  return api('/api/trash/restore', { method: 'POST', body: dest ? { id, lib, dest } : { id, lib } })
}

export function trashDelete(id: string, lib: string): Promise<{ ok: boolean }> {
  return api('/api/trash/delete', { method: 'POST', body: { id, lib } })
}

export function trashEmpty(lib: string): Promise<{ count: number }> {
  return api('/api/trash/empty', { method: 'POST', body: { lib } })
}

/** 回收站缩略图地址(<img> src,含 token)。 */
export function trashThumbUrl(id: string, lib: string): string {
  return streamUrl(`/api/trash/thumb?lib=${encodeURIComponent(lib)}&id=${encodeURIComponent(id)}`)
}
