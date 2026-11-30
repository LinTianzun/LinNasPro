// 对话空间:同一账号的 Web 与 Android 之间的私人收件箱。
// 消息持久化在服务端 space.db,附件走独立文件区,不进入普通存储库。
import { api, authHeaders, ApiError } from '../client'
import { parseSseChunk, type SpaceEvent } from '@/lib/spaceEvents'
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
  /** 引用回复的目标 seq 与发送时生成的引用快照。 */
  replyTo?: number
  replySender?: string
  replyText?: string
  attachments?: SpaceAttachment[]
}

export interface SpaceListResult {
  messages: SpaceMessage[]
  latest: number
  serverTime: number
  /** 搜索时服务端回显查询词与命中总数。 */
  query?: string
  total?: number
}

export interface SpaceListParams {
  after?: number
  before?: number
  limit?: number
  q?: string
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

export function getSpaceStatus(signal?: AbortSignal): Promise<SpaceStatus> {
  return api('/api/space/status', { signal })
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

/** 按游标拉取消息;after 用于增量补齐,before 用于向前翻历史,q 用于搜索。 */
export function listSpaceMessages(params: SpaceListParams = {}): Promise<SpaceListResult> {
  const q = new URLSearchParams()
  if (params.after && params.after > 0) q.set('after', String(params.after))
  if (params.before && params.before > 0) q.set('before', String(params.before))
  if (params.limit && params.limit > 0) q.set('limit', String(params.limit))
  const query = (params.q ?? '').trim()
  if (query) q.set('q', query)
  const qs = q.toString()
  return api(`/api/space/messages${qs ? `?${qs}` : ''}`)
}

export interface SendSpaceMessage {
  text?: string
  clientId?: string
  attachments?: string[]
  replyTo?: number
}

export function sendSpaceMessage(body: SendSpaceMessage): Promise<SpaceMessage> {
  return api('/api/space/messages', { method: 'POST', body })
}

/**
 * 把存储库里的文件作为链接附件发送到对话空间:不复制文件、不占配额。
 * vpath 必须是已存在的文件(文件夹会返回 400);保险箱 / 回收站文件返回 403。
 */
export function shareSpaceFile(vpath: string, clientId?: string): Promise<SpaceMessage> {
  return api('/api/space/share', { method: 'POST', body: { vpath, clientId } })
}

/**
 * 订阅对话空间 SSE。用 fetch 读取 ReadableStream 并逐行解析,
 * 以便带 X-Token(EventSource 无法自定义请求头)。
 * onOpen 在连接建立后调用;连接结束/出错时 Promise 结束,由调用方决定重连或回退轮询。
 */
export async function openSpaceEvents(
  after: number,
  onEvent: (ev: SpaceEvent) => void,
  signal: AbortSignal,
  onOpen?: () => void,
): Promise<void> {
  let res: Response
  try {
    res = await fetch(`/api/space/events?after=${Math.max(0, Math.floor(after))}`, {
      headers: { Accept: 'text/event-stream', ...authHeaders() },
      signal,
    })
  } catch (e) {
    if (e instanceof DOMException && e.name === 'AbortError') throw e
    throw new ApiError(0, '实时连接失败')
  }
  if (!res.ok || !res.body) {
    throw new ApiError(res.status, res.status === 401 ? '未登录或登录已过期' : `实时连接失败(HTTP ${res.status})`)
  }
  onOpen?.()
  const reader = res.body.getReader()
  const decoder = new TextDecoder()
  let buf = ''
  for (;;) {
    const { value, done } = await reader.read()
    if (done) return
    buf += decoder.decode(value, { stream: true })
    const parsed = parseSseChunk(buf)
    buf = parsed.rest
    for (const ev of parsed.events) onEvent(ev)
  }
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
