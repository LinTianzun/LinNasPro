// 我的收藏接口(与 server/favorites.go 契约对应,按账号隔离)。
import { api } from '../client'
import type { PageOpts, Paged } from './paging'
import { pageSuffix } from './paging'

export interface FavoriteItem {
  vpath: string
  name: string
  isDir: boolean
  addedAt: number
  /** Q3 列表角标:GET /api/favorites 由服务端 enrich,旧响应缺省视为 false。 */
  missing?: boolean
  /** 文件字节数;目录/失效项省略(omitempty)。 */
  size?: number
}

interface FavoritesResp {
  items: FavoriteItem[]
}

export async function favoritesList(): Promise<FavoriteItem[]> {
  const r = await api<FavoritesResp>('/api/favorites')
  return r.items ?? []
}

/** 分页版:只有传了 limit 服务端才带 total,老响应/旧 mock 自动退化为「一页装完」。 */
export async function favoritesListPage(opts?: PageOpts): Promise<Paged<FavoriteItem>> {
  const body = await api<FavoriteItem[] | Paged<FavoriteItem>>(pageSuffix('/api/favorites', opts))
  return Array.isArray(body) ? { items: body } : body
}

export async function favoritesAdd(vpath: string): Promise<FavoriteItem[]> {
  const r = await api<FavoritesResp>('/api/favorites', { method: 'POST', body: { vpath } })
  return r.items ?? []
}

export async function favoritesRemove(vpath: string): Promise<FavoriteItem[]> {
  const q = new URLSearchParams({ vpath }).toString()
  const r = await api<FavoritesResp>(`/api/favorites?${q}`, { method: 'DELETE' })
  return r.items ?? []
}

/** 从 vpath 取存储库 id 与库内相对路径(path 参数用)。 */
export function splitVPath(vpath: string): { lib: string; path: string } {
  const clean = vpath.replace(/\\/g, '/').replace(/^\/+/, '')
  const i = clean.indexOf('/')
  if (i < 0) return { lib: clean, path: '' }
  return { lib: clean.slice(0, i), path: clean.slice(i + 1) }
}

// ---- 收藏夹(收藏分组,按账号隔离;数据在服务端 favfolders.json) ----

export interface FavFolderEntry {
  vpath: string
  name: string
  isDir: boolean
  addedAt: number
}

export interface FavFolder {
  id: string
  name: string
  createdAt: number
  updatedAt: number
  entries: FavFolderEntry[]
  /** 条目数(列表接口顺带返回,前端展示用)。 */
  count: number
}

/** 打开收藏夹后按 vpath 解析出的元信息(可能缺失,missing=true)。 */
export interface FolderEntryMeta {
  vpath: string
  name: string
  isDir: boolean
  size: number
  modTime: number
  kind: string
  lib: string
  missing?: boolean
}

export async function favFoldersList(): Promise<FavFolder[]> {
  const r = await api<{ items: FavFolder[] }>('/api/favfolders')
  return (r.items ?? []).map((f) => ({ ...f, count: f.entries?.length ?? 0 }))
}

export function favFoldersCreate(name: string): Promise<FavFolder> {
  return api('/api/favfolders', { method: 'POST', body: { name } })
}

export function favFoldersRename(id: string, name: string): Promise<FavFolder> {
  return api('/api/favfolders/update', { method: 'POST', body: { id, name } })
}

export function favFoldersDelete(id: string): Promise<{ ok: boolean }> {
  return api('/api/favfolders/delete', { method: 'POST', body: { id } })
}

export function favFoldersAdd(id: string, vpaths: string[]): Promise<FavFolder> {
  return api('/api/favfolders/entries', { method: 'POST', body: { id, vpaths } })
}

export function favFoldersRemove(id: string, vpaths: string[]): Promise<FavFolder> {
  return api('/api/favfolders/entries/remove', { method: 'POST', body: { id, vpaths } })
}

/** 把条目从当前收藏夹移入另一个收藏夹(服务端原子操作,目标满时整体拒绝)。 */
export function favFoldersMove(fromId: string, toId: string, vpaths: string[]): Promise<{ from: FavFolder; to: FavFolder }> {
  return api('/api/favfolders/entries/move', { method: 'POST', body: { fromId, toId, vpaths } })
}

export function favFoldersEntries(id: string): Promise<{ id: string; name: string; entries: FolderEntryMeta[] }> {
  return api(`/api/favfolders/entries?id=${encodeURIComponent(id)}`)
}
