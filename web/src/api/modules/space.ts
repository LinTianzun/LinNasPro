// 对话空间:同一账号的 Web 与 Android 之间的私人收件箱。
// 消息持久化在服务端 space.db,附件走独立文件区,不进入普通存储库。
import { api } from '../client'
import { uploadChunk, type UploadInitResult } from './upload'

export interface SpaceAttachment {
  id: string
  name: string
  size: number
  mime: string
  created: number
  url: string
}

export interface SpaceMessage {
  seq: number
  kind: 'text' | 'image' | 'file'
  text: string
  sender: string
  clientId?: string
  /** 发送端稳定标识与可读名称,用于区分本机/对端。 */
  deviceId?: string
  deviceName?: string
  platform?: string
  created: number
  attachments?: SpaceAttachment[]
}

export interface SpaceListResult {
  messages: SpaceMessage[]
  latest: number
  serverTime: number
}

export interface SpaceListParams {
  after?: number
  before?: number
  limit?: number
}

export interface SpaceStatus {
  latest: number
  readSeq: number
  unread: number
  messageCount: number
  attachmentBytes: number
  quotaBytes: number
  maxFileBytes: number
  retentionDays: number
}

export function getSpaceStatus(): Promise<SpaceStatus> {
  return api('/api/space/status')
}

export function markSpaceRead(seq: number): Promise<SpaceStatus> {
  return api('/api/space/read', { method: 'POST', body: { seq } })
}

export interface SpaceCleanupResult {
  ok: boolean
  deletedMessages: number
  deletedAttachments: number
  freedBytes: number
  status: SpaceStatus
}

export function cleanupSpace(all = true): Promise<SpaceCleanupResult> {
  return api('/api/space/cleanup', { method: 'POST', body: { all } })
}

/** 按游标拉取消息;after 用于增量补齐,before 用于向前翻历史。 */
export function listSpaceMessages(params: SpaceListParams = {}): Promise<SpaceListResult> {
  const q = new URLSearchParams()
  if (params.after && params.after > 0) q.set('after', String(params.after))
  if (params.before && params.before > 0) q.set('before', String(params.before))
  if (params.limit && params.limit > 0) q.set('limit', String(params.limit))
  const qs = q.toString()
  return api(`/api/space/messages${qs ? `?${qs}` : ''}`)
}

export interface SendSpaceMessage {
  text?: string
  clientId?: string
  attachments?: string[]
}

export function sendSpaceMessage(body: SendSpaceMessage): Promise<SpaceMessage> {
  return api('/api/space/messages', { method: 'POST', body })
}

export function deleteSpaceMessage(seq: number): Promise<{ ok: boolean }> {
  return api('/api/space/messages/delete', { method: 'POST', body: { seq } })
}

/** 把附件显式保存到普通存储库目录(vpath 形如 /lib1/子目录)。 */
export function saveSpaceAttachment(id: string, vpath: string): Promise<{ ok: boolean; vpath: string; name: string }> {
  return api('/api/space/attachments/save', { method: 'POST', body: { id, vpath } })
}

/**
 * 上传一个对话附件:init 走对话空间专用接口,分块与完成复用通用上传协议。
 * onProgress 回调参数为 0–1 的比例。
 */
export async function uploadSpaceAttachment(
  file: File,
  onProgress?: (ratio: number) => void,
  signal?: AbortSignal,
): Promise<SpaceAttachment> {
  const init = await api<UploadInitResult>('/api/space/upload/init', {
    method: 'POST',
    body: { name: file.name, size: file.size, mime: file.type || '' },
    signal,
  })
  let offset = init.received
  const chunkSize = init.chunkSize > 0 ? init.chunkSize : 5 << 20
  while (offset < file.size) {
    const end = Math.min(offset + chunkSize, file.size)
    const chunk = file.slice(offset, end)
    const r = await uploadChunk(init.uploadId, offset, chunk, signal)
    offset = r.received
    onProgress?.(file.size > 0 ? Math.min(1, offset / file.size) : 1)
  }
  const done = await api<{ attachment: SpaceAttachment }>('/api/upload/complete', {
    method: 'POST',
    body: { uploadId: init.uploadId },
    signal,
  })
  onProgress?.(1)
  return done.attachment
}
