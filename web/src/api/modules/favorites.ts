// 我的收藏接口(与 server/favorites.go 契约对应,按账号隔离)。
import { api } from '../client'

export interface FavoriteItem {
  vpath: string
  name: string
  isDir: boolean
  addedAt: number
}

interface FavoritesResp {
  items: FavoriteItem[]
}

export async function favoritesList(): Promise<FavoriteItem[]> {
  const r = await api<FavoritesResp>('/api/favorites')
  return r.items ?? []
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
