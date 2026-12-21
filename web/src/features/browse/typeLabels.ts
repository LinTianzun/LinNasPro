// 按类型的文案表(文件浏览「按类型」视图与页头概要共用)。
export const TYPE_LABELS: Record<string, string> = {
  doc: '文档', image: '图片', video: '视频', audio: '音乐', archive: '压缩包', other: '其他文件',
}

export function typeLabel(kind: string): string {
  return TYPE_LABELS[kind] ?? kind
}

/** 按类型页页头图标:与图标表键一致,未知类型回落文件图标。 */
export function typeIcon(kind: string): string {
  switch (kind) {
    case 'video':
      return 'video'
    case 'image':
      return 'image'
    case 'audio':
      return 'music'
    case 'archive':
      return 'archive'
    default:
      return 'file'
  }
}
