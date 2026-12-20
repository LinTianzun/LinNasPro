// 对话空间的纯逻辑：会话分组/排序、未读汇总、会话标题生成、多选集合增删、
// 附件签名 URL 兜底与批量下载汇总。全部为无副作用的纯函数，便于 Vitest 覆盖。
// 与 docs/SPACE_CONVERSATIONS.md 的多会话契约对应。
import type {
  SpaceAttachment,
  SpaceConversation,
  SpaceConversationMember,
  SpaceMessage,
  SpacePeerAccount,
} from '@/api/modules/space'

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

/**
 * 计算需要在哪条消息之前插入日期分隔条：与本组上一条消息日期不同时为起点。
 * created 是 Unix 秒；无效值按同一天处理，避免分隔条泛滥。
 * 返回 Map<message.seq, 展示文案>。
 */
export function dayDividers(messages: SpaceMessage[]): Map<number, string> {
  const out = new Map<number, string>()
  let lastDay = ''
  const fmt = new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric',
    month: 'long',
    day: 'numeric',
    weekday: 'long',
  })
  for (const m of messages) {
    const sec = Number(m.created) || 0
    const day = sec > 0 ? new Date(sec * 1000).toDateString() : ''
    if (day && day !== lastDay) {
      out.set(m.seq, fmt.format(new Date(sec * 1000)))
      lastDay = day
    }
  }
  return out
}

/**
 * 会话筛选（纯前端）：按标题 / 最近消息 / 副标题 / 成员名匹配，大小写不敏感。
 * 空白关键词返回原列表（保持引用，避免无谓重渲染）。
 */
export function filterConversations(list: SpaceConversation[], query: string): SpaceConversation[] {
  const q = query.trim().toLocaleLowerCase()
  if (!q) return list
  return list.filter((c) => {
    const hay = [
      conversationTitle(c),
      lastMessageSnippet(c),
      conversationSubtitle(c),
      ...c.members.map((m) => m.name),
    ]
      .join(' ')
      .toLocaleLowerCase()
    return hay.includes(q)
  })
}

/**
 * 进入对话空间时默认打开的会话：取最近活跃（updated 最大）的一条。
 * 不再固定选 self——用户的需求是「进来就看到最新的对话」。
 * updated 相同/缺失时按 last.created、再按数组顺序兜底，保持稳定。
 */
export function pickDefaultConvId(list: SpaceConversation[]): string {
  if (list.length === 0) return ''
  let best = list[0]
  let bestUpdated = Number(best.updated) || 0
  let bestCreated = Number(best.last?.created) || 0
  for (const c of list.slice(1)) {
    const updated = Number(c.updated) || 0
    const created = Number(c.last?.created) || 0
    const newer = updated > bestUpdated || (updated === bestUpdated && created > bestCreated)
    if (newer) {
      best = c
      bestUpdated = updated
      bestCreated = created
    }
  }
  return best.id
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

/**
 * 会话列表行右侧的时间标签（对齐设计稿）：
 * 今天 → HH:MM；昨天 → 昨天；今年内 → M-D；更早 → YYYY-M-D。
 * 无效时间返回空串（不渲染占位）。
 */
export function convTimeLabel(ts: number, nowSec: number = Math.floor(Date.now() / 1000)): string {
  const sec = Number(ts)
  if (!Number.isFinite(sec) || sec <= 0) return ''
  const d = new Date(sec * 1000)
  const n = new Date(nowSec * 1000)
  const sameDay =
    d.getFullYear() === n.getFullYear() && d.getMonth() === n.getMonth() && d.getDate() === n.getDate()
  if (sameDay) return `${pad2(d.getHours())}:${pad2(d.getMinutes())}`
  const y = new Date(n.getFullYear(), n.getMonth(), n.getDate() - 1)
  if (d.getFullYear() === y.getFullYear() && d.getMonth() === y.getMonth() && d.getDate() === y.getDate()) {
    return '昨天'
  }
  if (d.getFullYear() === n.getFullYear()) return `${d.getMonth() + 1}-${pad2(d.getDate())}`
  return `${d.getFullYear()}-${d.getMonth() + 1}-${pad2(d.getDate())}`
}

/** 会话列表行的时间来源：优先最后一条消息时间，其次会话 updated。 */
export function convTimeOf(conv: SpaceConversation): number {
  const last = Number(conv.last?.created) || 0
  if (last > 0) return last
  return Number(conv.updated) || 0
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

// ---------- 设备级会话 / 转发 / 批量下载（第五批） ----------

/**
 * 同账号设备会话的成员键：`dev:<account>:<deviceID>`。
 * 与服务端约定的设备维度成员值一致；账号维度仍直接用 accountKey。
 */
export function deviceMemberKey(accountKey: string, deviceId: string): string {
  return `dev:${accountKey}:${deviceId}`
}

export interface AccountCandidate {
  /** 账号维度成员值，直接作为成员键提交。 */
  key: string
  name: string
}

export interface DeviceCandidate {
  /** 设备维度成员值 `dev:<account>:<deviceID>`。 */
  key: string
  accountKey: string
  deviceId: string
  name: string
  platform: string
}

export interface NewConversationCandidates {
  /** 「账号」组：peers 里 Self=false 的其他账号，按 key 选择。 */
  accounts: AccountCandidate[]
  /** 「我的设备」组：peers 里 Self=true 项下的 devices，成员值 `dev:<account>:<deviceID>`。 */
  devices: DeviceCandidate[]
}

/**
 * 新建会话候选分组：账号组排除自己（Self=false），
 * 「我的设备」组取自己名下所有设备，构造成 `dev:<account>:<deviceID>` 成员键。
 * 设备项保留名称与平台用于展示（设备名 + 平台）。
 */
export function newConversationCandidates(peers: SpacePeerAccount[]): NewConversationCandidates {
  const accounts: AccountCandidate[] = []
  const devices: DeviceCandidate[] = []
  for (const peer of peers) {
    if (!peer.self) {
      accounts.push({ key: peer.key, name: peer.name || peer.key })
      continue
    }
    for (const d of peer.devices ?? []) {
      devices.push({
        key: deviceMemberKey(peer.key, d.id),
        accountKey: peer.key,
        deviceId: d.id,
        name: d.name || d.id,
        platform: d.platform || '',
      })
    }
  }
  return { accounts, devices }
}

/**
 * 从当前消息列表里收集被选中消息的 seq（按列表顺序、去重、忽略已不存在的选中项）。
 * 批量转发 / 删除 / 打包下载都用同一套 seqs，避免三处各写一遍。
 */
export function collectSeqs(messages: SpaceMessage[], selected: number[]): number[] {
  const want = new Set(selected)
  const out: number[] = []
  const seen = new Set<number>()
  for (const m of messages) {
    if (!want.has(m.seq) || seen.has(m.seq)) continue
    seen.add(m.seq)
    out.push(m.seq)
  }
  return out.sort((a, b) => a - b)
}

function pad2(n: number): string {
  return n < 10 ? `0${n}` : String(n)
}

/** 打包下载缺省文件名：`space-<conv>-<yyyymmdd-hhmmss>.zip`。 */
export function defaultZipFilename(conv: string, at: number): string {
  const d = new Date(at)
  const stamp = `${d.getFullYear()}${pad2(d.getMonth() + 1)}${pad2(d.getDate())}-${pad2(d.getHours())}${pad2(
    d.getMinutes(),
  )}${pad2(d.getSeconds())}`
  const safe = (conv || 'space').replace(/[^A-Za-z0-9._-]+/g, '_').replace(/^_+|_+$/g, '') || 'space'
  return `space-${safe}-${stamp}.zip`
}

/**
 * 从 `Content-Disposition` 解析 zip 文件名：优先 RFC 5987 的 `filename*=UTF-8''...`，
 * 其次普通 `filename="..."`；都取不到时回落 `space-<conv>-<时间>.zip`。
 */
export function parseZipFilename(
  disposition: string | null | undefined,
  opts: { conv: string; at?: number },
): string {
  const fallback = defaultZipFilename(opts.conv, opts.at ?? Date.now())
  if (!disposition) return fallback
  const star = /filename\*\s*=\s*([^;]+)/i.exec(disposition)
  if (star) {
    let v = star[1].trim().replace(/^["']|["']$/g, '')
    const ext = /^[A-Za-z0-9._-]+'[A-Za-z0-9._-]*'(.*)$/.exec(v)
    if (ext) v = ext[1]
    if (v) {
      try {
        return decodeURIComponent(v)
      } catch {
        return v
      }
    }
  }
  const plain = /filename\s*=\s*(?:"([^"]*)"|([^;]+))/i.exec(disposition)
  if (plain) {
    const v = (plain[1] ?? plain[2] ?? '').trim()
    if (v) return v
  }
  return fallback
}

// ---------- 视图纯逻辑（2026-12-21 从 SpaceView.vue 抽出，便于单测与行数收敛） ----------

/** 头像底色按名字哈希取，保证同一设备/成员颜色稳定。 */
export const AV_TONES = [
  'linear-gradient(135deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 55%, #7c3aed))',
  'linear-gradient(135deg, var(--l-success), color-mix(in srgb, var(--l-success) 55%, #0ea5e9))',
  'linear-gradient(135deg, var(--l-amber), color-mix(in srgb, var(--l-amber) 55%, #f97316))',
  'linear-gradient(135deg, color-mix(in srgb, var(--l-primary) 70%, var(--l-ink)), var(--l-primary))',
]

export function avTone(name: string): string {
  let h = 0
  for (let i = 0; i < name.length; i += 1) h = (h * 31 + name.charCodeAt(i)) % 9973
  return AV_TONES[h % AV_TONES.length]
}

/** 设备平台归类：android / pc；未知时用设备名兜底判断。 */
export function platformKind(platform: string, name: string): 'android' | 'pc' {
  const p = (platform || '').toLowerCase()
  if (p.includes('android') || p.includes('ios')) return 'android'
  if (p.includes('web') || p.includes('pc') || p.includes('desktop') || p.includes('windows')) return 'pc'
  return /真我|手机|android|iphone/i.test(name) ? 'android' : 'pc'
}

/** 消息发送者显示名：单聊/群聊取成员名（找不到回落 sender），我的设备会话落款用设备/「我」。 */
export function senderLabelFor(
  conv: Pick<SpaceConversation, 'kind' | 'members'> | null | undefined,
  sender: string,
): string {
  if (conv && conv.kind !== 'self') return memberName(conv.members, sender)
  return sender || '我'
}

/** 消息落款：群聊/单聊显示「发送者名 · 设备名」，我的设备保持设备维度。 */
export function metaWhoFor(
  conv: Pick<SpaceConversation, 'kind' | 'members'> | null | undefined,
  m: Pick<SpaceMessage, 'sender' | 'deviceName'>,
): string {
  const who = senderLabelFor(conv, m.sender)
  const dev = (m.deviceName || '').trim()
  if (!conv || conv.kind === 'self') return who
  return dev ? `${who} · ${dev}` : who
}