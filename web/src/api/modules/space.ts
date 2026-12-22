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
  /** 非图片附件的缩略图直链(与 url 同签名/同 TTL)；图片为空。 */
  thumbUrl?: string
}

/** 一条表情回应:emoji + 回应过的设备 ID(按设备去重,含本机即 mine)。 */
export interface SpaceReaction {
  emoji: string
  devices: string[]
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
  /** 交互态(持久化):收藏 / 置顶 / 撤回 / 表情回应。 */
  starred?: boolean
  pinned?: boolean
  recalled?: boolean
  reactions?: SpaceReaction[]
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
  /** 只取当前会话的全部收藏消息（服务端跨分页，不受前端已加载页限制）。 */
  starred?: boolean
  /** 会话 ID；省略等价账号默认会话（self，UI 显示「我的设备」）。 */
  conv?: string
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

/** 附件落盘目录(按账号):相对数据目录 space/drop,不进 Nas 文件索引但系统可见。 */
export interface SpaceDropDir {
  dir: string
  default?: string
}
export function getSpaceDropDir(signal?: AbortSignal): Promise<SpaceDropDir> {
  return api('/api/space/drop-dir', { signal })
}
export function setSpaceDropDir(dir: string): Promise<{ dir: string; ok: boolean }> {
  return api('/api/space/drop-dir', { method: 'POST', body: { dir } })
}

/** 落盘目录选择器里的一级目录项（相对落盘根）。 */
export interface SpaceDropDirEntry {
  name: string
  path: string
}

export interface SpaceDropDirListing {
  /** 当前浏览的相对路径；空串表示落盘根。 */
  path: string
  /** 上一级相对路径；已在根时为空串。 */
  parent: string
  root: boolean
  /** 落盘根在数据目录下的位置，仅用于展示（如 space/drop/id_xxx）。 */
  base: string
  dirs: SpaceDropDirEntry[]
  /** 账号当前生效的落盘目录。 */
  current: string
}

/** GET /api/space/drop-dir/list?path= — 浏览落盘根下的子目录（目录选择器用）。 */
export function listSpaceDropDirs(path = '', signal?: AbortSignal): Promise<SpaceDropDirListing> {
  const q = path ? `?path=${encodeURIComponent(path)}` : ''
  return api(`/api/space/drop-dir/list${q}`, { signal })
}

/** POST /api/space/drop-dir/mkdir {dir} — 在落盘根下新建子目录（不改变当前设置）。 */
export function mkdirSpaceDropDir(dir: string): Promise<{ dir: string; ok: boolean }> {
  return api('/api/space/drop-dir/mkdir', { method: 'POST', body: { dir } })
}

/** 按 attachment id 把服务端落盘副本移入回收目录（可恢复）。 */
export function deleteSpaceDropFile(attachmentId: string): Promise<{ ok: boolean; attachmentId: string }> {
  return api('/api/space/drop-files/delete', { method: 'POST', body: { attachmentId } })
}

/** 撤销删除：从回收目录恢复服务端落盘副本。 */
export function restoreSpaceDropFile(attachmentId: string): Promise<{ ok: boolean; attachmentId: string }> {
  return api('/api/space/drop-files/restore', { method: 'POST', body: { attachmentId } })
}

/** 按游标拉取消息;after 用于增量补齐,before 用于向前翻历史,q 用于搜索。 */
export function listSpaceMessages(params: SpaceListParams = {}): Promise<SpaceListResult> {
  const q = new URLSearchParams()
  if (params.after && params.after > 0) q.set('after', String(params.after))
  if (params.before && params.before > 0) q.set('before', String(params.before))
  if (params.limit && params.limit > 0) q.set('limit', String(params.limit))
  const query = (params.q ?? '').trim()
  if (query) q.set('q', query)
  if (params.starred) q.set('starred', '1')
  if (params.conv) q.set('conv', params.conv)
  const qs = q.toString()
  return api(`/api/space/messages${qs ? `?${qs}` : ''}`)
}

export interface SendSpaceMessage {
  text?: string
  clientId?: string
  attachments?: string[]
  replyTo?: number
  /** 目标会话；省略等价账号默认会话（self）。 */
  conv?: string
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

/**
 * 批量删除消息：`POST /api/space/messages/delete { conv, seqs[] }`。
 * 单条仍可继续用上面的 `deleteSpaceMessage(seq)`（服务端兼容 `{ seq }`）。
 * conv 省略等价账号默认会话（self）。
 */
export function deleteSpaceMessages(conv: string | undefined, seqs: number[]): Promise<{ ok: boolean; deleted?: number }> {
  return api('/api/space/messages/delete', { method: 'POST', body: { conv: conv || undefined, seqs } })
}

/**
 * 转发消息到目标会话：`POST /api/space/messages/forward { fromConv, seqs[], toConv }`。
 * 服务端复制消息与附件（附件复制文件并计入配额）。fromConv / toConv 省略均等价 self。
 */
export function forwardSpaceMessages(body: {
  fromConv?: string
  seqs: number[]
  toConv?: string
}): Promise<{ ok: boolean; messages?: SpaceMessage[] }> {
  return api('/api/space/messages/forward', {
    method: 'POST',
    body: { fromConv: body.fromConv || undefined, seqs: body.seqs, toConv: body.toConv || undefined },
  })
}

export interface SpaceZipDownload {
  blob: Blob
  /** 原始 Content-Disposition，交由调用方用 spaceModel.parseZipFilename 解析文件名。 */
  disposition: string | null
}

/**
 * 批量打包下载：`POST /api/space/attachments/zip { conv, seqs[] }`，响应为 zip 二进制。
 * 走裸 fetch（api() 只解析 JSON），沿用 X-Token 鉴权；失败时尽力读取 JSON error。
 */
export async function downloadSpaceZip(conv: string | undefined, seqs: number[]): Promise<SpaceZipDownload> {
  let res: Response
  try {
    res = await fetch('/api/space/attachments/zip', {
      method: 'POST',
      headers: {
        Accept: 'application/zip, application/octet-stream',
        'Content-Type': 'application/json',
        ...authHeaders(),
      },
      body: JSON.stringify({ conv: conv || undefined, seqs }),
    })
  } catch {
    throw new ApiError(0, navigator.onLine === false ? '网络已断开,请检查网络后重试' : '网络请求失败,请检查服务连接')
  }
  if (res.status === 401) throw new ApiError(401, '未登录或登录已过期')
  if (!res.ok) {
    let msg = `打包下载失败(HTTP ${res.status})`
    try {
      const data: unknown = await res.json()
      if (data && typeof data === 'object' && typeof (data as Record<string, unknown>).error === 'string') {
        msg = (data as Record<string, unknown>).error as string
      }
    } catch {
      /* 错误体不是 JSON，沿用状态码文案 */
    }
    throw new ApiError(res.status, msg)
  }
  return { blob: await res.blob(), disposition: res.headers.get('Content-Disposition') }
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

// ---------- 会话 / 群聊（第四批：多账号会话） ----------
// 与 docs/SPACE_CONVERSATIONS.md 契约一致：会话分 self（我的设备）/ direct（单聊）/ group（群聊），
// 旧消息一律归 self。所有接口沿用 request 封装（X-Token）。

export interface SpaceConversationMember {
  key: string
  name: string
  isMe: boolean
}

export interface SpaceConversationLast {
  seq: number
  text: string
  kind: string
  created: number
  sender: string
}

export interface SpaceConversation {
  id: string
  kind: 'self' | 'direct' | 'group'
  title: string
  members: SpaceConversationMember[]
  last: SpaceConversationLast | null
  unread: number
  updated: number
  /** 会话置顶标记(按账号+设备持久化)。 */
  pinned?: boolean
}

export interface SpaceConversationList {
  items: SpaceConversation[]
}

export interface SpaceConversationCreate {
  kind: 'direct' | 'group'
  /** 其他成员 accountKey（不含自己，服务端自动加入自己）。 */
  members: string[]
  title?: string
}

export interface SpaceConversationUpdate {
  id: string
  title?: string
  addMembers?: string[]
  removeMembers?: string[]
}

export interface SpacePeerDevice {
  id: string
  name: string
  platform: string
  lastSeen: number
  /** 最近一次访问在在线窗口内（设备管理口径）。 */
  online?: boolean
}

export interface SpacePeerAccount {
  key: string
  name: string
  /** 当前登录账号本身（不能拉自己）。 */
  self: boolean
  /** 头像地址(服务端 /api/auth/avatar 路径,未设置头像为空串)。 */
  avatarUrl?: string
  devices: SpacePeerDevice[]
}

export interface SpacePeerList {
  accounts: SpacePeerAccount[]
}

export interface SpaceDownloadRecord {
  id: number
  attachment: string
  account: string
  ip: string
  ua: string
  at: number
}

/** 会话列表：服务端按 updated 降序返回，分组由前端 spaceModel 完成。 */
export function conversations(signal?: AbortSignal): Promise<SpaceConversationList> {
  return api('/api/space/conversations', { signal })
}

/** 新建会话：direct 只能 1 人（幂等）；group 至少 2 人。members 不含自己。 */
export function createConversation(body: SpaceConversationCreate): Promise<SpaceConversation> {
  return api('/api/space/conversations', { method: 'POST', body })
}

/** 更新会话：仅 owner；可改标题、增删成员。 */
export function updateConversation(body: SpaceConversationUpdate): Promise<SpaceConversation> {
  return api('/api/space/conversations/update', { method: 'POST', body })
}

/** 退出会话：成员退出；owner 退出即删除群。self 不可退（服务端 400）。 */
export function leaveConversation(id: string): Promise<{ ok: boolean }> {
  return api('/api/space/conversations/leave', { method: 'POST', body: { id } })
}

/** 删除会话：仅 owner；self 返回 400。 */
export function deleteConversation(id: string): Promise<{ ok: boolean }> {
  return api(`/api/space/conversations?id=${encodeURIComponent(id)}`, { method: 'DELETE' })
}

/** 可发起会话的账号与设备候选（新建单聊/群聊选人用）。 */
export function spacePeers(signal?: AbortSignal): Promise<SpacePeerList> {
  return api('/api/space/peers', { signal })
}

/** 已读游标：只更新自己在该会话的游标；conv 省略等价 self。 */
export function readCursor(conv: string, seq: number): Promise<SpaceStatus> {
  return api('/api/space/read', { method: 'POST', body: { conv: conv || undefined, seq } })
}

/** 附件下载审计：管理员看全部，普通用户只看自己。 */
export function spaceDownloads(limit = 50, signal?: AbortSignal): Promise<{ items: SpaceDownloadRecord[] }> {
  const q = limit > 0 ? `?limit=${limit}` : ''
  return api(`/api/space/downloads${q}`, { signal })
}

// ---------- 交互态（收藏 / 置顶 / 表情 / 撤回 / 撤销 / 会话标记） ----------
// 全部落服务端 space.db,刷新与换设备不丢失;变更经 SSE 广播给会话成员。

export interface SpaceMsgAction {
  conv?: string
  seq: number
}

/** 定点读取一条消息(SSE 交互事件刷新用:seq 不变,after 游标拉不到)。 */
export function getSpaceMessage(seq: number, conv?: string): Promise<SpaceMessage> {
  const q = new URLSearchParams({ seq: String(seq) })
  if (conv) q.set('conv', conv)
  return api(`/api/space/message?${q.toString()}`)
}

/** 收藏 / 取消收藏消息。 */
export function starSpaceMessage(conv: string | undefined, seq: number, starred: boolean): Promise<SpaceMessage> {
  return api('/api/space/messages/star', { method: 'POST', body: { conv: conv || undefined, seq, starred } })
}

/** 会话内置顶消息(同一会话仅一条);pinned=false 取消。 */
export function pinSpaceMessage(conv: string | undefined, seq: number, pinned: boolean): Promise<SpaceMessage> {
  return api('/api/space/messages/pin', { method: 'POST', body: { conv: conv || undefined, seq, pinned } })
}

/** 表情回应:add=true 追加本机回应(幂等),false 取消本机回应。 */
export function reactSpaceMessage(conv: string | undefined, seq: number, emoji: string, add: boolean): Promise<SpaceMessage> {
  return api('/api/space/messages/reaction', { method: 'POST', body: { conv: conv || undefined, seq, emoji, add } })
}

/** 撤回自己 2 分钟内发送的消息(仅本人可见地替换为占位)。 */
export function recallSpaceMessage(conv: string | undefined, seq: number): Promise<{ ok: boolean; seq: number }> {
  return api('/api/space/messages/recall', { method: 'POST', body: { conv: conv || undefined, seq } })
}

/** 软删除消息(可在 5 分钟内撤销);与硬删除接口并存。 */
export function softDeleteSpaceMessage(conv: string | undefined, seq: number): Promise<{ ok: boolean; seq: number; undoUntil: number }> {
  return api('/api/space/messages/soft-delete', { method: 'POST', body: { conv: conv || undefined, seq } })
}

/** 撤销删除 / 撤回(5 分钟内)。 */
export function restoreSpaceMessage(conv: string | undefined, seq: number): Promise<{ ok: boolean; seq: number }> {
  return api('/api/space/messages/restore', { method: 'POST', body: { conv: conv || undefined, seq } })
}

/** 会话置顶 / 标为未读(按账号+设备持久化);未提供的字段保持不变。 */
export function setSpaceConvFlags(conv: string | undefined, flags: { pinned?: boolean; unread?: boolean }): Promise<{
  conv: string
  pinned: boolean
  unread: boolean
}> {
  return api('/api/space/conversations/flags', {
    method: 'POST',
    body: { conv: conv || undefined, ...flags },
  })
}

// ---- 归档合集:服务端同步(按账号隔离,Web / Android 共用同一份) ----

/** 归档集合的上传结构:SpaceArchive + 归属会话(空串 = 我的设备)。 */
export interface SpaceArchivePayload {
  id: string
  conv: string
  title: string
  targetName: string
  type: 'archive' | 'forward'
  created: number
  items: SpaceMessage[]
}

/** 拉当前账号的全部归档(服务端按 created 倒序返回)。 */
export function listSpaceArchives(signal?: AbortSignal): Promise<{ archives: SpaceArchivePayload[] }> {
  return api('/api/space/archives', { signal })
}

/** 新建 / 重命名 / 导入归档:按 id 幂等 upsert。 */
export function saveSpaceArchives(archives: SpaceArchivePayload[]): Promise<{ saved: number }> {
  return api('/api/space/archives', { method: 'POST', body: { archives } })
}

/** 删除一个归档(按账号隔离)。 */
export function deleteSpaceArchive(id: string): Promise<{ deleted: number }> {
  return api('/api/space/archives/delete', { method: 'POST', body: { id } })
}
