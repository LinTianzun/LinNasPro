// 分享链接接口(与 server/security.go shareStore 契约对应)。
import { api } from '../client'

export interface ShareItem {
  id: string
  name: string
  vpath: string
  isDir: boolean
  createdBy: string
  createdAt: number
  expiresAt: number
  hasPassword: boolean
  allowDownload: boolean
  maxDownloads: number
  oneTime: boolean
  disabled: boolean
  downloads: number
  remaining: number // -1 = 不限
  visits: number
  lastVisitAt: number
  lastVisitIp: string
  expired: boolean
  /** 自定义分享码(/s/<code>);为空表示用 id。 */
  code?: string
  url: string
}

export interface ShareCreateResult {
  id: string
  url: string
  name: string
  isDir: boolean
  expiresAt: number
  hasPassword: boolean
}

export function sharesList(): Promise<ShareItem[]> {
  return api('/api/shares')
}

export function sharesCreate(req: {
  vpath: string
  expiresHours: number // 0 = 永久
  password: string
  allowDownload: boolean
  maxDownloads: number // 0 = 不限
  oneTime: boolean
}): Promise<ShareCreateResult> {
  return api('/api/shares', { method: 'POST', body: req })
}

export function sharesDelete(id: string): Promise<unknown> {
  return api(`/api/shares?id=${encodeURIComponent(id)}`, { method: 'DELETE' })
}

export function sharesDeleteBatch(ids: string[]): Promise<unknown> {
  return api(`/api/shares?ids=${ids.map(encodeURIComponent).join(',')}`, { method: 'DELETE' })
}

/** 修改分享链接的分享码(`/s/<code>`);传空字符串恢复默认(用 id)。 */
export function sharesUpdate(id: string, code: string): Promise<{ id: string; code: string; url: string }> {
  return api('/api/shares/update', { method: 'POST', body: { id, code } })
}
