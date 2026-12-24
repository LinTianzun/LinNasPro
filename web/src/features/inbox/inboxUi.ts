// 上传收集箱纯逻辑:文件类型图标/配色、有效期文案、统一「收件与审核」行构建。
import type { InboxItem, InboxRecord } from '@/api/modules/inbox'

export type InboxKind = 'image' | 'video' | 'audio' | 'doc' | 'archive' | 'other'
export type ReviewStatus = 'pending' | 'archived' | 'rejected'

export interface ReviewRow {
  key: string
  inboxId: string
  inboxName: string
  inboxTarget: string
  name: string
  ext: string
  size: number
  uploader: string
  message: string
  status: ReviewStatus
  time: number
  recordId?: string
  reviewedBy?: string
  storedVpath?: string
  storedName?: string
}

const IMAGE = ['jpg', 'jpeg', 'png', 'gif', 'webp', 'bmp', 'svg', 'heic', 'avif', 'tif', 'tiff']
const VIDEO = ['mp4', 'mov', 'mkv', 'avi', 'webm', 'm4v', 'flv', 'wmv', 'ts', '3gp']
const AUDIO = ['mp3', 'wav', 'flac', 'aac', 'm4a', 'ogg', 'opus', 'wma']
const DOC = ['pdf', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'txt', 'md', 'csv', 'rtf', 'epub', 'odt']
const ARCHIVE = ['zip', 'rar', '7z', 'tar', 'gz', 'bz2', 'xz', 'iso']

export function extOf(name: string): string {
  const i = name.lastIndexOf('.')
  return i > 0 ? name.slice(i + 1).toLowerCase() : ''
}

export function kindOfExt(ext: string): InboxKind {
  const e = ext.toLowerCase().replace(/^\./, '')
  if (IMAGE.includes(e)) return 'image'
  if (VIDEO.includes(e)) return 'video'
  if (AUDIO.includes(e)) return 'audio'
  if (DOC.includes(e)) return 'doc'
  if (ARCHIVE.includes(e)) return 'archive'
  return 'other'
}

const KIND_ICON: Record<InboxKind, string> = {
  image: 'image',
  video: 'video',
  audio: 'music',
  doc: 'file',
  archive: 'archive',
  other: 'file',
}

export function kindIcon(ext: string): string {
  return KIND_ICON[kindOfExt(ext)]
}

/** 有效期剩余文案(基于秒级时间戳)。 */
export function expiryText(expiresAt: number, nowMs = Date.now()): string {
  if (!expiresAt) return '长期有效'
  const diff = expiresAt - nowMs / 1000
  if (diff <= 0) {
    const past = -diff
    if (past >= 86400) return `已过期 ${Math.floor(past / 86400)} 天`
    if (past >= 3600) return `已过期 ${Math.floor(past / 3600)} 小时`
    return '刚刚过期'
  }
  if (diff >= 86400) return `${Math.ceil(diff / 86400)} 天后过期`
  if (diff >= 3600) return `${Math.ceil(diff / 3600)} 小时后过期`
  return `${Math.max(1, Math.ceil(diff / 60))} 分钟后过期`
}

export function isExpiredAt(expiresAt: number, nowMs = Date.now()): boolean {
  return expiresAt > 0 && nowMs / 1000 > expiresAt
}

/** 收件时间:今天 HH:mm / 昨天 HH:mm / MM-DD HH:mm / YYYY-MM-DD。 */
export function reviewTimeText(tsSec: number, nowMs = Date.now()): string {
  if (!tsSec) return '—'
  const d = new Date(tsSec * 1000)
  const now = new Date(nowMs)
  const pad = (n: number) => String(n).padStart(2, '0')
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`
  const dayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime()
  const t = d.getTime()
  if (t >= dayStart) return `今天 ${hm}`
  if (t >= dayStart - 86400000) return `昨天 ${hm}`
  if (d.getFullYear() === now.getFullYear()) return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${hm}`
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

/** 把各收集箱的待审核文件与审核历史合并成统一的「收件与审核」行。 */
export function buildReviewRows(items: InboxItem[]): ReviewRow[] {
  const out: ReviewRow[] = []
  for (const it of items) {
    for (const f of it.pending ?? []) {
      out.push({
        key: `pending:${it.id}:${f.name}`,
        inboxId: it.id,
        inboxName: it.name,
        inboxTarget: it.targetName ?? '',
        name: f.name,
        ext: f.ext || extOf(f.name),
        size: f.size,
        uploader: f.uploader ?? '',
        message: f.message ?? '',
        status: 'pending',
        time: f.modTime || 0,
      })
    }
    for (const r of (it.records ?? []) as InboxRecord[]) {
      out.push({
        key: `${r.status}:${it.id}:${r.id}`,
        inboxId: it.id,
        inboxName: it.name,
        inboxTarget: it.targetName ?? '',
        name: r.name,
        ext: r.ext || extOf(r.name),
        size: r.size,
        uploader: r.uploader ?? '',
        message: r.message ?? '',
        status: r.status,
        time: r.reviewedAt || r.modTime || 0,
        recordId: r.id,
        reviewedBy: r.reviewedBy,
        storedVpath: r.storedVpath,
        storedName: r.storedName,
      })
    }
  }
  // 待审核优先,其次按时间倒序
  return out.sort((a, b) => {
    if (a.status === 'pending' && b.status !== 'pending') return -1
    if (a.status !== 'pending' && b.status === 'pending') return 1
    return b.time - a.time
  })
}