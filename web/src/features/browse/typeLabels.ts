// 按类型的文案表(文件浏览「按类型」视图与页头概要共用)。
export const TYPE_LABELS: Record<string, string> = {
  doc: '文档', image: '图片', video: '视频', audio: '音乐', archive: '压缩包', other: '其他文件',
}

export function typeLabel(kind: string): string {
  return TYPE_LABELS[kind] ?? kind
}
