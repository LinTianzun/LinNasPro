// 搜索结果展示相关的纯逻辑(便于 Vitest 覆盖):视图模式解析、命中是否可缩略图。
import { fileKind } from './format'

export type SearchViewMode = 'list' | 'grid'

/** 从 localStorage / 任意来源解析视图模式,非法值回退到列表。 */
export function parseViewMode(v: string | null | undefined): SearchViewMode {
  return v === 'grid' ? 'grid' : 'list'
}

/** 搜索结果是否可展示缩略图:图片 / 视频,且不是目录。 */
export function isThumbableHit(name: string, isDir: boolean): boolean {
  return !isDir && ['video', 'image'].includes(fileKind(name))
}
