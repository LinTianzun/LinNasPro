// 上传收集箱:只上传、不浏览的收集入口(创建 / 列表 / 审核归档 / 丢弃 / 删除)。
import { api } from '../client'

export interface InboxFile {
  name: string
  size: number
  modTime: number
}

export interface InboxItem {
  id: string
  name: string
  targetVpath: string
  targetName?: string
  createdBy: string
  createdAt: number
  expiresAt: number
  maxFiles: number
  maxFileMb: number
  allowedExts: string[]
  hasPassword: boolean
  received: number
  lastUploadAt?: number
  pending: InboxFile[]
  pendingBytes: number
}

export interface InboxCreateInput {
  name?: string
  targetVpath: string
  expiresHours?: number
  maxFiles?: number
  maxFileMb?: number
  allowedExts?: string[]
  password?: string
}

export interface InboxCreateResp {
  id: string
  name: string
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

export function deleteInbox(id: string): Promise<{ ok: boolean }> {
  return api(`/api/inbox?id=${encodeURIComponent(id)}`, { method: 'DELETE' })
}

export function archiveInbox(id: string, names: string[]): Promise<{ ok: boolean; moved: number; errors: string[] }> {
  return api('/api/inbox/archive', { method: 'POST', body: { id, names } })
}

export function discardInbox(id: string, names: string[]): Promise<{ ok: boolean; removed: number }> {
  return api('/api/inbox/discard', { method: 'POST', body: { id, names } })
}
