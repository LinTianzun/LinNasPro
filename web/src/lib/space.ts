// 对话空间的纯逻辑辅助:消息合并、游标与附件类型判断。
import type { SpaceAttachment, SpaceMessage } from '@/api/modules/space'

/**
 * 合并两批消息:按 seq 去重并升序排列。
 * 初次加载、增量补齐、向前翻历史三种场景都走这里,避免重复气泡。
 */
export function mergeMessages(prev: SpaceMessage[], incoming: SpaceMessage[]): SpaceMessage[] {
  if (incoming.length === 0) return prev
  const map = new Map<number, SpaceMessage>()
  for (const m of prev) map.set(m.seq, m)
  for (const m of incoming) map.set(m.seq, m)
  return [...map.values()].sort((a, b) => a.seq - b.seq)
}

/** 当前列表里最大的 seq;空列表返回 0。 */
export function maxSeq(messages: SpaceMessage[]): number {
  let max = 0
  for (const m of messages) {
    if (m.seq > max) max = m.seq
  }
  return max
}

/** 导航角标最多显示 99+,非法值与 0 不显示。 */
export function unreadBadge(count: number): string {
  if (!Number.isFinite(count) || count <= 0) return ''
  return count > 99 ? '99+' : String(Math.floor(count))
}

/** 附件是否按图片内联展示。 */
export function isImageAttachment(a: SpaceAttachment): boolean {
  return a.mime.toLowerCase().startsWith('image/')
}

/** 附件是否按音频播放器内联展示。 */
export function isAudioAttachment(a: SpaceAttachment): boolean {
  return a.mime.toLowerCase().startsWith('audio/')
}

/** 附件是否按视频播放器内联展示。 */
export function isVideoAttachment(a: SpaceAttachment): boolean {
  return a.mime.toLowerCase().startsWith('video/')
}

/** 复制用的纯文本:正文优先;纯附件消息返回附件名;没有内容时返回空串。 */
export function messageCopyText(m: SpaceMessage): string {
  const text = (m.text || '').trim()
  if (text) return text
  return (m.attachments ?? []).map((a) => a.name).join('、')
}

/** 多选复制:按消息顺序拼接非空文本,消息之间空一行。 */
export function joinCopiedMessages(list: SpaceMessage[]): string {
  return list
    .map(messageCopyText)
    .filter((t) => t.length > 0)
    .join('\n\n')
}

/** 单行摘要:合并空白并截断,用于引用条与搜索结果。 */
export function messageSnippet(m: SpaceMessage, max = 60): string {
  const raw = (m.text || '').trim() || (m.attachments ?? []).map((a) => a.name).join(' ')
  const text = raw ? raw.replace(/\s+/g, ' ') : '[附件]'
  const runes = Array.from(text)
  return runes.length > max ? `${runes.slice(0, max).join('')}…` : text
}

/**
 * 消息是否由本机设备发出。
 * 优先按 deviceId 精确匹配；deviceId 变化（清了 localStorage / 换浏览器）时，
 * 用持久化在 clientId 里的设备前缀兜底，避免「我发的消息也跑左边」。
 * 更早的历史消息没有 deviceId：仅在完全缺失时用设备名做宽松兜底（前缀包含），
 * 让升级前自己发的消息也能落在右侧。
 */
export function isMine(m: SpaceMessage, myDeviceId: string, myDeviceName = ''): boolean {
  if (!myDeviceId) return false
  if (m.deviceId && m.deviceId === myDeviceId) return true
  if (clientIdIsMine(m.clientId, myDeviceId)) return true
  if (!m.deviceId && myDeviceName) {
    const a = (m.deviceName || '').trim().toLowerCase()
    const b = myDeviceName.trim().toLowerCase()
    if (a && b && (a === b || a.startsWith(b) || b.startsWith(a))) return true
  }
  return false
}

/** 来源端展示文案,例如「PC · Chrome · Windows」「Android · Pixel 7」。 */
export function sourceLabel(m: SpaceMessage): string {
  const platform = (m.platform || '').trim() || '其他'
  const name = (m.deviceName || '').trim()
  return name ? `${platform} · ${name}` : platform
}

/**
 * 生成一次发送的幂等 ID。优先用 crypto.randomUUID,
 * 旧浏览器回退到时间戳 + 随机串。
 */
export function newClientId(): string {
  const c = globalThis.crypto as Crypto | undefined
  if (c && typeof c.randomUUID === 'function') return c.randomUUID()
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
}

/**
 * 本机发出的 clientId 前缀：把稳定设备 ID 编进 clientId 一起持久化到服务端，
 * 这样即使浏览器 localStorage 被清、deviceId 变化，历史消息仍能靠 clientId 认出「我发的」。
 * 用冒号分隔且只取前 12 位，避免过长；设备 ID 本身是 UUID/随机串，冒号不会出现在其中。
 */
export function clientIdForDevice(myDeviceId: string): string {
  return `d:${myDeviceId.slice(0, 12)}:${newClientId()}`
}

/** clientId 是否由指定本机发出（兼容旧格式：不含设备前缀时不误判）。 */
export function clientIdIsMine(clientId: string | undefined, myDeviceId: string): boolean {
  if (!clientId || !myDeviceId) return false
  const prefix = `d:${myDeviceId.slice(0, 12)}:`
  return clientId.startsWith(prefix)
}
