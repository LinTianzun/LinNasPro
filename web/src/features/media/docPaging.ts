// 文档分页索引:纯函数,供主线程回退与 Web Worker 共用。
// 每页 1200–6000 字(按全书长度动态放大,设上限避免超大 TXT 单页过长导致渲染卡顿),
// 段落数组与按章段落随索引一起预计算,阅读滚动时不再重复 split / 分配数组。

export interface DocChapterLike {
  title?: string
  text?: string
  /** 目录层级(EPUB 嵌套目录 / TXT 卷章),分页索引不改变它。 */
  level?: number
}

export interface DocPage {
  chapter: string
  chapterIndex: number
  title: string
  text: string
  paras: string[]
  page: number
}

export interface DocPagedResult {
  pages: DocPage[]
  chapterParas: string[][]
}

export const MAX_CHARS_PER_PAGE = 6000
export const MIN_CHARS_PER_PAGE = 1200
export const MAX_PAGES = 300

export function paragraphsOf(s: string): string[] {
  return s.split(/\n+/).map((x) => x.trim()).filter(Boolean)
}

export function chaptersOf(doc: { name: string; text?: string; chapters?: DocChapterLike[] } | null | undefined): DocChapterLike[] {
  if (!doc) return []
  if (doc.chapters?.length) return doc.chapters
  return [{ title: doc.name.replace(/\.[^.]+$/, ''), text: doc.text || '' }]
}

export function buildDocPages(chapters: DocChapterLike[], bookName: string): DocPagedResult {
  const chapterParas = chapters.map((c) => paragraphsOf(c.text || ''))
  const out: DocPage[] = []
  const totalLen = chapters.reduce((n, c) => n + (c.text || '').length, 0)
  if (!totalLen || !chapters.some((c) => (c.text || '').trim())) return { pages: out, chapterParas }

  const per = Math.min(MAX_CHARS_PER_PAGE, Math.max(MIN_CHARS_PER_PAGE, Math.ceil(totalLen / MAX_PAGES)))
  const bookTitle = bookName.replace(/\.[^.]+$/, '')
  const pushPage = (chapter: string, chapterIndex: number, text: string) => {
    const body = text.trim()
    if (!body) return
    out.push({ chapter, chapterIndex, title: bookTitle, text: body, paras: paragraphsOf(body), page: out.length + 1 })
  }
  let chapterNo = 0
  for (let ci = 0; ci < chapters.length; ci++) {
    const ch = chapters[ci]
    chapterNo++
    const chapter = ch.title || `第 ${chapterNo} 章`
    const paras = chapterParas[ci]
    let buf = ''
    const flush = () => {
      if (!buf.trim()) return
      pushPage(chapter, ci, buf)
      buf = ''
    }
    for (const p of paras) {
      if (p.length > per) {
        flush()
        for (let s = 0; s < p.length; s += per) {
          pushPage(chapter, ci, p.slice(s, s + per))
        }
        continue
      }
      if (buf && buf.length + p.length + 1 > per) flush()
      buf += (buf ? '\n\n' : '') + p
    }
    flush()
  }
  return { pages: out, chapterParas }
}