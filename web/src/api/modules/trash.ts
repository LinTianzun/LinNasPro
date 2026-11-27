// 回收站接口(与 server/trash.go 契约对应)。
import { api, streamUrl } from '../client'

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

export function trashRestore(id: string, lib: string): Promise<{ restored: string }> {
  return api('/api/trash/restore', { method: 'POST', body: { id, lib } })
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
