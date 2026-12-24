// 上传收集箱:只上传、不浏览的收集入口(创建 / 列表 / 编辑 / 审核归档 / 撤销 / 丢弃 / 删除)。
import { api } from '../client'

export type InboxRecordStatus = 'archived' | 'rejected'

export interface InboxFile {
  name: string
  size: number
  modTime: number
  ext?: string
  uploader?: string
  message?: string
  status?: 'pending'
}

export interface InboxRecord {
  id: string
  name: string
  size: number
  ext?: string
  uploader?: string
  message?: string
  status: InboxRecordStatus
  modTime: number
  reviewedAt: number
  reviewedBy?: string
  storedVpath?: string
  storedName?: string
}

export interface InboxItem {
  id: string
  name: string
  description?: string
  targetVpath: string
  targetName?: string
  createdBy: string
  createdAt: number
  expiresAt: number
  maxFiles: number
  maxFileMb: number
  allowedExts: string[]
  hasPassword: boolean
  autoApprove: boolean
  disabled: boolean
  received: number
  lastUploadAt?: number
  pending: InboxFile[]
  pendingBytes: number
  records: InboxRecord[]
}

export interface InboxCreateInput {
  name?: string
  description?: string
  targetVpath: string
  expiresHours?: number
  maxFiles?: number
  maxFileMb?: number
  allowedExts?: string[]
  password?: string
  autoApprove?: boolean
}

export interface InboxUpdateInput {
  id: string
  name?: string
  description?: string
  targetVpath?: string
  /** 留空/不传 = 不修改有效期;0 = 永久;>0 = 从保存时刻重新计算。 */
  expiresHours?: number
  maxFiles?: number
  maxFileMb?: number
  allowedExts?: string[]
  password?: string
  clearPassword?: boolean
  autoApprove?: boolean
  disabled?: boolean
}

export interface InboxCreateResp {
  id: string
  name: string
  description?: string
  autoApprove?: boolean
  url: string
  targetVpath: string
  expiresAt: number
  maxFiles: number
  maxFileMb: number
  allowedExts: string[]
  hasPassword: boolean
}

export function listInboxes(): Promise<{ items: InboxItem[] }> {
  return api('/api/inbox')
}

export function createInbox(input: InboxCreateInput): Promise<InboxCreateResp> {
  return api('/api/inbox', { method: 'POST', body: input })
}

export function updateInbox(input: InboxUpdateInput): Promise<{ ok: boolean; item: InboxItem }> {
  return api('/api/inbox/update', { method: 'POST', body: input })
}

export function deleteInbox(id: string): Promise<{ ok: boolean }> {
  return api(`/api/inbox?id=${encodeURIComponent(id)}`, { method: 'DELETE' })
}

export function archiveInbox(id: string, names: string[]): Promise<{ ok: boolean; moved: number; errors: string[] }> {
  return api('/api/inbox/archive', { method: 'POST', body: { id, names } })
}

export function discardInbox(id: string, names: string[]): Promise<{ ok: boolean; removed: number }> {
  return api('/api/inbox/discard', { method: 'POST', body: { id, names } })
}

export function restoreInbox(id: string, recordId: string): Promise<{ ok: boolean }> {
  return api('/api/inbox/restore', { method: 'POST', body: { id, recordId } })
}

/** 按 id 生成的收集链接二维码(服务端拼链接,不把 id 放进日志)。 */
export function inboxQrUrl(id: string, size = 320): string {
  return `/api/inbox/qr/view?id=${encodeURIComponent(id)}&size=${size}`
}

/** 管理端下载待审核文件(name)或已入库文件(record)。 */
export function inboxDownloadUrl(id: string, file: { name?: string; record?: string }): string {
  const q = new URLSearchParams({ id })
  if (file.record) q.set('record', file.record)
  else if (file.name) q.set('name', file.name)
  return `/api/inbox/file/download?${q.toString()}`
}