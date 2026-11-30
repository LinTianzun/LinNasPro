/** 重复文件「保留 / 勾选」规则(纯函数,便于单测)。 */

export interface DupFileLike {
  path: string
}

/** 路径层级(非空段数),作为同长度时的次级比较。 */
function depthOf(path: string): number {
  return path.split('/').filter(Boolean).length
}

/**
 * 默认保留的路径:优先路径更长(层级更深)的文件。
 * 例如 t/backup/other/1.jpg 会保留,而不是根目录下重新备份产生的 t/backup/1.jpg。
 * 长度相同时保留层级更深者;仍相同则取先出现的一项,保持结果稳定。
 */
export function pickKeepPath<T extends DupFileLike>(files: readonly T[]): string {
  let best = ''
  let bestDepth = -1
  for (const f of files) {
    const p = f?.path ?? ''
    if (!p) continue
    const depth = depthOf(p)
    if (p.length > best.length || (p.length === best.length && depth > bestDepth)) {
      best = p
      bestDepth = depth
    }
  }
  return best
}

/** 某组中除保留项外、可以勾选清理的路径(去重且保持顺序)。 */
export function selectablePaths<T extends DupFileLike>(files: readonly T[], keep: string): string[] {
  const out: string[] = []
  const seen = new Set<string>()
  for (const f of files) {
    const p = f?.path ?? ''
    if (!p || p === keep || seen.has(p)) continue
    seen.add(p)
    out.push(p)
  }
  return out
}
