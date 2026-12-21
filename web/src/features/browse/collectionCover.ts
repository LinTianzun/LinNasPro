// 合集封面候选:优先显式封面图,否则取合集内前几张可缩略的图片 / 视频条目做拼贴。
// 列表卡片(AggCard)与右侧详情预览共用这一份,保证两处封面一致。
import * as filesApi from '@/api/modules/files'
import { fileKind } from '@/lib/format'
import type { AggRow } from './agg'

export function collectionCoverUrls(row: AggRow, max = 4): string[] {
  if (row.cover) return [filesApi.thumbUrl(row.cover, 480)]
  const out: string[] = []
  for (const en of row.collEntries ?? []) {
    if (out.length >= max) break
    const v = en?.vpath
    // 目录 / 失效 / 缺路径条目不可能有可渲染缩略图,直接跳过(避免必然 404 的请求)。
    if (!v || en.isDir || en.missing) continue
    const kind = fileKind(en.name || v)
    if (kind !== 'image' && kind !== 'video') continue
    out.push(filesApi.thumbUrl(v, 240))
  }
  return out
}