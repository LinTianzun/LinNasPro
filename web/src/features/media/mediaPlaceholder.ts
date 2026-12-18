// 缺缩略图时的占位类型判定(纯函数,便于单测)。
// 输入媒体类型(视频/图片/音频)与文件名/元数据,输出占位 key。
// 返回 'image' | 'video' | 'audio' | 'file' 四类,未知类型兜底为 'file'。
import { fileKind } from '@/lib/format'
import type { MediaType } from '@/api/modules/media'

export type MediaPlaceholderKey = 'image' | 'video' | 'audio' | 'file'

/**
 * 判定缺缩略图卡片的占位类型。
 *
 * 优先按媒体库类型(type)判定;当类型无法得出时(例如文件在媒体库中被归为
 * 其他类型)再按文件名扩展名兜底,最后回落到 'file'。
 *
 * @param type 媒体库类型(视频/图片/音频),未知传 undefined。
 * @param name 文件名(用于扩展名兜底)。
 * @returns 占位 key。
 */
export function mediaPlaceholderKey(type: MediaType | undefined, name: string): MediaPlaceholderKey {
  if (type === 'image') return 'image'
  if (type === 'video') return 'video'
  if (type === 'audio') return 'audio'
  // 类型未知时按扩展名兜底(与 MediaView 旧逻辑一致)。
  switch (fileKind(name)) {
    case 'image': return 'image'
    case 'video': return 'video'
    case 'audio': return 'audio'
    default: return 'file'
  }
}

/** 占位 key → 图标名(LnIcon 的 name)。 */
export function mediaPlaceholderIcon(key: MediaPlaceholderKey): string {
  switch (key) {
    case 'image': return 'image'
    case 'video': return 'video'
    case 'audio': return 'music'
    default: return 'file'
  }
}

/** 占位 key → 无障碍标签。 */
export function mediaPlaceholderLabel(key: MediaPlaceholderKey): string {
  switch (key) {
    case 'image': return '图片'
    case 'video': return '视频'
    case 'audio': return '音乐'
    default: return '文件'
  }
}
