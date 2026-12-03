// 通用格式化工具 —— 移植自旧版 app.js 的 fmtSize / fmtTime / 文件类型判断。

/** 字节数转人类可读(B/KB/MB/GB/TB,1 位小数)。负数与非法值原样返回 "0 B"。 */
export function fmtSize(n: number): string {
  if (!Number.isFinite(n) || n <= 0) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB', 'PB']
  let i = 0
  let v = n
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024
    i++
  }
  const s = i === 0 ? String(v) : v.toFixed(v >= 100 ? 0 : 1)
  return `${s} ${units[i]}`
}

function pad(n: number): string {
  return n < 10 ? `0${n}` : String(n)
}

/** unix 秒 → 本地时间文本:同年 "MM-DD HH:mm",跨年 "YYYY-MM-DD HH:mm"。 */
export function fmtTime(unix: number, now = new Date()): string {
  if (!Number.isFinite(unix) || unix <= 0) return '—'
  const d = new Date(unix * 1000)
  const hm = `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
  if (d.getFullYear() === now.getFullYear()) return hm
  return `${d.getFullYear()}-${hm}`
}

export type FileKind = 'video' | 'image' | 'audio' | 'archive' | 'doc' | 'other'

const VIDEO_EXT = new Set(['mp4', 'mkv', 'avi', 'mov', 'wmv', 'flv', 'rmvb', 'rm', 'webm', 'm4v', 'ts', 'mpg', 'mpeg', '3gp'])
const IMAGE_EXT = new Set(['jpg', 'jpeg', 'png', 'gif', 'webp', 'bmp', 'heic', 'heif', 'svg', 'ico'])
const AUDIO_EXT = new Set(['mp3', 'flac', 'wav', 'aac', 'ogg', 'm4a', 'wma', 'opus', 'ape'])
const ARCHIVE_EXT = new Set(['zip', 'rar', '7z', 'tar', 'gz', 'bz2', 'xz'])
const DOC_EXT = new Set(['txt', 'md', 'pdf', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'csv', 'json', 'xml', 'html', 'srt', 'ass', 'vtt'])

/** 按扩展名判断文件类型(与旧版 fileIcon 的分类一致)。 */
export function fileKind(name: string): FileKind {
  const i = name.lastIndexOf('.')
  const ext = i >= 0 ? name.slice(i + 1).toLowerCase() : ''
  if (VIDEO_EXT.has(ext)) return 'video'
  if (IMAGE_EXT.has(ext)) return 'image'
  if (AUDIO_EXT.has(ext)) return 'audio'
  if (ARCHIVE_EXT.has(ext)) return 'archive'
  if (DOC_EXT.has(ext)) return 'doc'
  return 'other'
}

/** 文件类型对应的图标名。 */
export function fileIcon(name: string, isDir: boolean): string {
  if (isDir) return 'folder'
  switch (fileKind(name)) {
    case 'video': return 'video'
    case 'image': return 'image'
    case 'audio': return 'music'
    case 'archive': return 'archive'
    default: return 'file'
  }
}

/** 详情面板的「类型」文案:按扩展名取大写类型名,无扩展名回落到「文件」。 */
export function fileTypeLabel(name: string): string {
  const i = name.lastIndexOf('.')
  return i > 0 ? `${name.slice(i + 1).toUpperCase()} 文件` : '文件'
}

/** 整数千分位（全站数字统一用它，不依赖系统 locale）。 */
export function fmtInt(n: number): string {
  if (!Number.isFinite(n)) return '—'
  const s = String(Math.round(n))
  return s.replace(/\B(?=(\d{3})+(?!\d))/g, ',')
}

/** 百分比：默认取整，可指定小数位。 */
export function fmtPct(n: number, digits = 0): string {
  if (!Number.isFinite(n)) return '—'
  return `${n.toFixed(digits)}%`
}

/** unix 秒 → "YYYY-MM-DD HH:mm:ss"（详情类弹窗用完整时间）。 */
export function fmtDateTime(unix: number): string {
  if (!Number.isFinite(unix) || unix <= 0) return '—'
  const d = new Date(unix * 1000)
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}
