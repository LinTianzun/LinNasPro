// 文本命中高亮:把文本按关键词(不区分大小写)切成普通段与命中段。

export interface HighlightPart {
  text: string
  hit: boolean
}

/** 按 query 切分 text;query 为空时返回整段普通文本。 */
export function highlightParts(text: string, query: string): HighlightPart[] {
  const q = query.trim()
  if (!q || !text) return [{ text, hit: false }]
  const lower = text.toLowerCase()
  const needle = q.toLowerCase()
  const parts: HighlightPart[] = []
  let from = 0
  for (;;) {
    const idx = lower.indexOf(needle, from)
    if (idx < 0) {
      if (from < text.length) parts.push({ text: text.slice(from), hit: false })
      break
    }
    if (idx > from) parts.push({ text: text.slice(from, idx), hit: false })
    parts.push({ text: text.slice(idx, idx + q.length), hit: true })
    from = idx + q.length
  }
  return parts
}
