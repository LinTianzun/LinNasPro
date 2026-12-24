// 分享链接接口(与 server/security.go shareStore 契约对应)。
import { api } from '../client'
import type { PageOpts, Paged } from './paging'
import { pageSuffix } from './paging'
import type { ShareAccessResp } from '../../lib/shareAccess'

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
  /** 最近一次访问的设备标识(服务端截断至 120 字符)。 */
  lastVisitUa?: string
  expired: boolean
  /** 自定义分享码(/s/<code>);为空表示用 id。 */
  code?: string
  url: string
  /** 自定义分享页品牌标题 / 副标题 / 封面图虚拟路径。 */
  brandTitle?: string
  brandTagline?: string
  coverVPath?: string
  hasCover?: boolean
}

/** 分享列表状态筛选键(与 server/share 的 ValidShareState 对应)。 */
export type ShareStateFilter = '' | 'active' | 'expired' | 'disabled' | 'password' | 'onetime' | 'nodl'

export interface ShareCreateResult {
  id: string
  url: string
  name: string
  isDir: boolean
  expiresAt: number
  hasPassword: boolean
  brandTitle?: string
  brandTagline?: string
  coverVPath?: string
}

export function sharesList(): Promise<ShareItem[]> {
  return api('/api/shares')
}

export async function sharesListPage(opts?: PageOpts): Promise<Paged<ShareItem>> {
  const body = await api<ShareItem[] | Paged<ShareItem>>(pageSuffix('/api/shares', opts))
  return Array.isArray(body) ? { items: body } : body
}

/** 按分享 id 出二维码 PNG:链接只在服务端拼,不会把分享码写进访问日志。 */
export function shareQrUrl(id: string, size = 256): string {
  return `/api/shares/qr?id=${encodeURIComponent(id)}&size=${size}`
}

export function sharesCreate(req: {
  vpath: string
  expiresHours: number // 0 = 永久
  password: string
  allowDownload: boolean
  maxDownloads: number // 0 = 不限
  oneTime: boolean
  brandTitle?: string
  brandTagline?: string
  coverVPath?: string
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

export interface ShareEditPatch {
  expiresHours?: number
  /** "" 取消密码(公开访问);非空设置新密码;不传保持原密码。 */
  password?: string
  allowDownload?: boolean
  maxDownloads?: number
  oneTime?: boolean
  /** 自定义分享码;"" 恢复默认(使用 id);不传保持原值。 */
  code?: string
}

export interface ShareEditResult {
  id: string
  code: string
  url: string
  hasPassword: boolean
  expiresAt: number
  allowDownload: boolean
  maxDownloads: number
  oneTime: boolean
  disabled: boolean
  disabledReason?: string
}

/** 编辑分享的访问策略:有效期 / 公开或密码 / 下载权限 / 次数上限 / 单次链接。 */
export function sharesEdit(id: string, patch: ShareEditPatch): Promise<ShareEditResult> {
  return api('/api/shares/update', { method: 'POST', body: { id, ...patch } })
}

/** 更新分享页品牌 / 封面(不传 code 时分享码保持不变)。 */
export function sharesUpdateBrand(
  id: string,
  patch: { brandTitle: string; brandTagline: string; coverVPath: string },
): Promise<{ id: string; url: string; brandTitle: string; brandTagline: string; coverVPath: string; hasCover?: boolean }> {
  return api('/api/shares/update', { method: 'POST', body: { id, ...patch } })
}

/** 某个分享的最近访问明细 + 每日统计(仅管理员/创建者可见,服务端最多保留 50 条明细 / 30 天按天统计)。 */
export function shareAccessLog(id: string, days = 14): Promise<ShareAccessResp> {
  return api(`/api/shares/access?id=${encodeURIComponent(id)}&days=${days}`)
}
