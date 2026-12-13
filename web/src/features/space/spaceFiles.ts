// 会话内「文件」聚合视图的纯逻辑:把同一会话里所有附件按 图片/视频/文档/其他 分组,
// 并统一定义文件类型判定与体积文案。无副作用,便于 Vitest 覆盖。
// 与 Android 的 ui/space/SpaceFilesModel.kt 保持同一口径。
import type { SpaceAttachment, SpaceMessage } from '@/api/modules/space'

/** 聚合视图的四个文件分组。 */
export type SpaceFileKind = 'image' | 'video' | 'doc' | 'other'

/** 一条附件条目:附带来源消息的发送者/设备与时间,供列表展示。 */
export interface SpaceFileEntry {
  attachment: SpaceAttachment
  /** 来源消息 seq,用于定位/预览。 */
  seq: number
  /** 发送者展示名(为空时回落到设备名)。 */
  sender: string
  /** 发送端设备名(Pixel 7 / Chrome · Windows)。 */
  deviceName: string
  /** 发送时间(unix 秒)。 */
  created: number
}

export interface SpaceFileGroup {
  kind: SpaceFileKind
  label: string
  items: SpaceFileEntry[]
}

const IMAGE_EXT = new Set(['jpg', 'jpeg', 'png', 'gif', 'webp', 'bmp', 'heic', 'heif', 'svg', 'ico', 'avif'])
const VIDEO_EXT = new Set(['mp4', 'mkv', 'avi', 'mov', 'wmv', 'flv', 'rmvb', 'rm', 'webm', 'm4v', 'ts', 'mpg', 'mpeg', '3gp'])
const DOC_EXT = new Set([
  'txt', 'md', 'pdf', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'csv',
  'json', 'xml', 'html', 'htm', 'rtf', 'odt', 'ods', 'odp', 'srt', 'ass', 'vtt', 'log',
])

function extOf(name: string): string {
  const i = name.lastIndexOf('.')
  return i > 0 ? name.slice(i + 1).toLowerCase() : ''
}

/**
 * 判定附件属于哪个分组:
 * 先看 MIME(图片/视频/文档),MIME 缺失或为通用二进制时再按扩展名兜底。
 */
export function fileKindOf(att: Pick<SpaceAttachment, 'name' | 'mime'>): SpaceFileKind {
  const mime = (att.mime || '').toLowerCase().trim()
  if (mime.startsWith('image/')) return 'image'
  if (mime.startsWith('video/')) return 'video'
  if (
    mime.startsWith('text/') ||
    mime === 'application/pdf' ||
    mime === 'application/msword' ||
    mime === 'application/rtf' ||
    mime.startsWith('application/vnd.') || // docx/xlsx/pptx/odt 等 office 系列
    mime.includes('document') ||
    mime.includes('presentation') ||
    mime.includes('spreadsheet')
  ) {
    return 'doc'
  }
  const ext = extOf(att.name)
  if (IMAGE_EXT.has(ext)) return 'image'
  if (VIDEO_EXT.has(ext)) return 'video'
  if (DOC_EXT.has(ext)) return 'doc'
  return 'other'
}

/** 体积文案:1024 进位,0/非法值显示 0 B;≥100 时省略小数(与列表 fmtSize 一致)。 */
export function formatFileSize(n: number): string {
  if (!Number.isFinite(n) || n <= 0) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB', 'PB']
  let i = 0
  let v = n
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024
    i++
  }
  const s = i === 0 ? String(Math.round(v)) : v.toFixed(v >= 100 ? 0 : 1)
  return `${s} ${units[i]}`
}

const GROUP_LABELS: Record<SpaceFileKind, string> = {
  image: '图片',
  video: '视频',
  doc: '文档',
  other: '其他',
}

const GROUP_ORDER: SpaceFileKind[] = ['image', 'video', 'doc', 'other']

/** 把消息列表里所有附件拍平成条目(按消息顺序,同一附件按 id 去重)。 */
export function collectSpaceFiles(messages: SpaceMessage[]): SpaceFileEntry[] {
  const seen = new Set<string>()
  const out: SpaceFileEntry[] = []
  for (const m of messages) {
    for (const a of m.attachments ?? []) {
      if (seen.has(a.id)) continue
      seen.add(a.id)
      out.push({
        attachment: a,
        seq: m.seq,
        sender: m.sender || m.deviceName || '',
        deviceName: m.deviceName || '',
        created: a.created || m.created || 0,
      })
    }
  }
  return out
}

/**
 * 按 图片/视频/文档/其他 分组,保持组内时间倒序(新→旧),丢弃空组。
 * 组本身固定顺序:图片、视频、文档、其他。
 */
export function groupSpaceFiles(messages: SpaceMessage[]): SpaceFileGroup[] {
  const entries = collectSpaceFiles(messages)
  const buckets: Record<SpaceFileKind, SpaceFileEntry[]> = { image: [], video: [], doc: [], other: [] }
  for (const e of entries) buckets[fileKindOf(e.attachment)].push(e)
  const groups: SpaceFileGroup[] = []
  for (const kind of GROUP_ORDER) {
    const items = buckets[kind]
    if (items.length === 0) continue
    items.sort((a, b) => b.created - a.created)
    groups.push({ kind, label: GROUP_LABELS[kind], items })
  }
  return groups
}

/** 附件的缩略图地址:优先用服务端下发的 thumbUrl(签名),否则回落到按 id 拼的接口地址。 */
export function thumbUrlOf(att: SpaceAttachment, width = 320): string {
  const signed = (att.thumbUrl || '').trim()
  if (signed) return signed
  return `/api/space/attachment/thumb?id=${encodeURIComponent(att.id)}&w=${width}`
}
