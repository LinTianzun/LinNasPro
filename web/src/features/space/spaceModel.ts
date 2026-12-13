// 对话空间的纯逻辑：会话分组/排序、未读汇总、会话标题生成、多选集合增删、
// 附件签名 URL 兜底与批量下载汇总。全部为无副作用的纯函数，便于 Vitest 覆盖。
// 与 docs/SPACE_CONVERSATIONS.md 的多会话契约对应。
import type { SpaceAttachment, SpaceConversation, SpaceConversationMember, SpaceMessage } from '@/api/modules/space'

export interface GroupedConversations {
  self: SpaceConversation[]
  direct: SpaceConversation[]
  group: SpaceConversation[]
}

/** 每个分组内按最近活动（updated）降序；self 归「我的设备」。 */
export function groupConversations(list: SpaceConversation[]): GroupedConversations {
  const byRecent = (a: SpaceConversation, b: SpaceConversation) => (b.updated || 0) - (a.updated || 0)
  const pick = (kind: SpaceConversation['kind']) =>
    list.filter((c) => c.kind === kind).slice().sort(byRecent)
  return { self: pick('self'), direct: pick('direct'), group: pick('group') }
}

/** 未读汇总：忽略负值与非数字。 */
export function sumUnread(list: SpaceConversation[]): number {
  return list.reduce((n, c) => n + Math.max(0, Math.floor(c.unread || 0)), 0)
}

/** 会话成员展示名：找不到时回落到 accountKey。 */
export function memberName(members: SpaceConversationMember[], key: string): string {
  const m = members.find((x) => x.key === key)
  return m && m.name ? m.name : key
}

/** 会话里除自己以外的成员。 */
function otherMembers(conv: SpaceConversation): SpaceConversationMember[] {
  return conv.members.filter((m) => !m.isMe)
}

/** 会话标题：self→我的设备；direct→对方名；group→自定义标题或按成员自动生成。 */
export function conversationTitle(conv: SpaceConversation): string {
  if (conv.kind === 'self') return '我的设备'
  if (conv.kind === 'direct') {
    const other = otherMembers(conv)[0]
    return (other && other.name) || (conv.title || '').trim() || '单聊'
  }
  const title = (conv.title || '').trim()
  if (title) return title
  const names = otherMembers(conv)
    .map((m) => m.name)
    .filter(Boolean)
  if (names.length === 0) return '群聊'
  if (names.length <= 3) return names.join('、')
  return `${names.slice(0, 3).join('、')} 等${names.length}人`
}

/** 会话副标题：self 描述设备互通；group 显示人数。 */
export function conversationSubtitle(conv: SpaceConversation): string {
  if (conv.kind === 'self') return '与我的所有设备互通'
  return conv.kind === 'group' ? `${conv.members.length} 人` : '单聊'
}

/** 最后一条消息摘要：正文优先，纯附件用类型占位，无消息返回空串。 */
export function lastMessageSnippet(conv: SpaceConversation, max = 24): string {
  const last = conv.last
  if (!last) return ''
  const text = (last.text || '').trim()
  const raw = text || (last.kind === 'image' ? '[图片]' : last.kind === 'file' ? '[文件]' : '[附件]')
  const runes = Array.from(raw.replace(/\s+/g, ' '))
  return runes.length > max ? `${runes.slice(0, max).join('')}…` : raw
}

/** 多选集合增删，返回新数组（新项追加到末尾，保持稳定顺序）。 */
export function toggleSelected(selected: number[], seq: number): number[] {
  return selected.includes(seq) ? selected.filter((s) => s !== seq) : [...selected, seq]
}

/**
 * 附件签名 URL 兜底：
 * 服务端列表下发带 exp/sig 的 `attachment.url`（TTL 30min），优先用它；
 * 旧响应缺字段时回落到按 id 拼的相对地址（走登录 Cookie 鉴权）。
 * download=true 追加 dl=1 让服务端以附件形式返回。
 */
export function attachmentUrl(att: SpaceAttachment, download = false): string {
  const base =
    att.url && att.url.trim() ? att.url.trim() : `/api/space/attachment?id=${encodeURIComponent(att.id)}`
  if (!download) return base
  return `${base}${base.includes('?') ? '&' : '?'}dl=1`
}

/** 是否具备「把图片写入剪贴板」的能力（需安全上下文 + ClipboardItem + clipboard.write）。 */
export function canCopyImage(
  clipboard: Pick<Clipboard, 'write'> | undefined = globalThis.navigator?.clipboard,
  secure: boolean = typeof window !== 'undefined' ? window.isSecureContext : false,
  ClipboardItemCtor: typeof ClipboardItem | undefined = (globalThis as { ClipboardItem?: typeof ClipboardItem })
    .ClipboardItem,
): boolean {
  if (!secure) return false
  if (!ClipboardItemCtor) return false
  return !!clipboard && typeof clipboard.write === 'function'
}

/** 批量下载的成功/失败汇总文案。 */
export function downloadSummary(ok: number, fail: number): string {
  if (ok > 0 && fail > 0) return `批量下载完成：成功 ${ok} 个，失败 ${fail} 个`
  if (ok > 0) return `批量下载完成：成功 ${ok} 个`
  if (fail > 0) return `批量下载失败：${fail} 个文件都没能下载`
  return '没有可下载的附件'
}

/** 从多选消息里扁平化出所有附件（按 id 去重，保持消息顺序）。 */
export function collectAttachments(messages: SpaceMessage[]): SpaceAttachment[] {
  const seen = new Set<string>()
  const out: SpaceAttachment[] = []
  for (const m of messages) {
    for (const a of m.attachments ?? []) {
      if (seen.has(a.id)) continue
      seen.add(a.id)
      out.push(a)
    }
  }
  return out
}
