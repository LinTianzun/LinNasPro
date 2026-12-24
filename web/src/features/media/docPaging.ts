// 文档分页索引:纯函数,供主线程回退与 Web Worker 共用。
// 每页字数按全书长度在 1200–12000 字之间动态取值(目标约 1200 页,真实页数上限 2000 页),
// Worker 只生成轻量的页引用(refs)与按章段落索引;页正文 text / paras 在主线程按需惰性物化,
// 避免千万字级文本在跨线程克隆时再复制多份正文。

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
  /** 超出真实页数上限、后面的正文未分页时为 true。 */
  truncated?: boolean
}

/** 一页在章节段落中的位置;slice 表示超长单段被硬切出的一段。 */
export interface DocPageRef {
  chapterIndex: number
  chapter: string
  startPara: number
  endPara: number
  slice?: { para: number; from: number; to: number }
}

export interface DocPagedIndex {
  title: string
  refs: DocPageRef[]
  chapterParas: string[][]
  truncated: boolean
}

export interface DocPagingLimits {
  targetPages: number
  maxPages: number
  minChars: number
  maxChars: number
}

export const MIN_CHARS_PER_PAGE = 1200
/** 常规动态分页的软参考值(旧上限),保留导出兼容;真正硬上限见 HARD_MAX_CHARS_PER_PAGE。 */
export const MAX_CHARS_PER_PAGE = 6000
/** 极大书(数千万字)允许把单页放大到的硬上限,换取页数可控。 */
export const HARD_MAX_CHARS_PER_PAGE = 12000
/** 目标页数:按全书字数决定每页字数时使用。 */
export const TARGET_PAGES = 1200
/** 真实页数上限(超过后停止分页并标记 truncated,不再无限膨胀)。 */
export const MAX_PAGES = 2000

export const DEFAULT_PAGING_LIMITS: DocPagingLimits = {
  targetPages: TARGET_PAGES,
  maxPages: MAX_PAGES,
  minChars: MIN_CHARS_PER_PAGE,
  maxChars: HARD_MAX_CHARS_PER_PAGE,
}

export function paragraphsOf(s: string): string[] {
  return s.split(/\n+/).map((x) => x.trim()).filter(Boolean)
}

const DOC_IMAGE_MARKER_RE = /^\[\[img:([A-Za-z0-9_-]{1,80})\]\]$/

/**
 * 服务端 EPUB 解析出的图片占位段落(单独成段)返回 assetID;普通段落返回空串。
 * 客户端按 assetID 通过 /api/media/doc/asset 拉取图片,听书 / 搜索会跳过这些段落。
 */
export function docImageId(para: string): string {
  const m = DOC_IMAGE_MARKER_RE.exec((para || '').trim())
  return m ? m[1] : ''
}

export function chaptersOf(doc: { name: string; text?: string; chapters?: DocChapterLike[] } | null | undefined): DocChapterLike[] {
  if (!doc) return []
  if (doc.chapters?.length) return doc.chapters
  return [{ title: doc.name.replace(/\.[^.]+$/, ''), text: doc.text || '' }]
}

/** 只生成章节段落 + 页引用,不拼每页正文。 */
export function buildDocPageIndex(
  chapters: DocChapterLike[],
  bookName: string,
  limits?: Partial<DocPagingLimits>,
): DocPagedIndex {
  const L: DocPagingLimits = { ...DEFAULT_PAGING_LIMITS, ...limits }
  const chapterParas = chapters.map((c) => paragraphsOf(c.text || ''))
  const totalLen = chapters.reduce((n, c) => n + (c.text || '').length, 0)
  const title = bookName.replace(/\.[^.]+$/, '')
  const refs: DocPageRef[] = []
  if (!totalLen || !chapters.some((c) => (c.text || '').trim())) {
    return { title, refs, chapterParas, truncated: false }
  }

  const per = Math.min(
    Math.max(L.minChars, L.maxChars),
    Math.max(L.minChars, Math.ceil(totalLen / Math.max(1, L.targetPages))),
  )
  let truncated = false
  const full = () => refs.length >= L.maxPages
  const push = (ref: DocPageRef) => {
    if (full()) { truncated = true; return }
    refs.push(ref)
  }

  let chapterNo = 0
  outer: for (let ci = 0; ci < chapters.length; ci++) {
    const ch = chapters[ci]
    chapterNo++
    const chapter = ch.title || `第 ${chapterNo} 章`
    const paras = chapterParas[ci]
    let start = 0
    let bufLen = 0
    const flush = (end: number) => {
      if (end > start) push({ chapterIndex: ci, chapter, startPara: start, endPara: end })
      start = end
      bufLen = 0
    }
    for (let pi = 0; pi < paras.length; pi++) {
      if (full()) { truncated = true; break outer }
      const p = paras[pi]
      if (p.length > per) {
        flush(pi)
        for (let s = 0; s < p.length; s += per) {
          if (full()) { truncated = true; break outer }
          refs.push({
            chapterIndex: ci,
            chapter,
            startPara: pi,
            endPara: pi + 1,
            slice: { para: pi, from: s, to: Math.min(p.length, s + per) },
          })
        }
        start = pi + 1
        bufLen = 0
        continue
      }
      if (bufLen && bufLen + p.length + 1 > per) flush(pi)
      bufLen += (bufLen ? 1 : 0) + p.length
    }
    flush(paras.length)
  }
  return { title, refs, chapterParas, truncated }
}

function sliceParas(ref: DocPageRef, chapterParas: string[][]): string[] {
  if (ref.slice) {
    const src = chapterParas[ref.chapterIndex]?.[ref.slice.para] || ''
    return [src.slice(ref.slice.from, ref.slice.to)]
  }
  return (chapterParas[ref.chapterIndex] || []).slice(ref.startPara, ref.endPara)
}

/** 页对象:chapter / chapterIndex / title / page 立即可读,paras 与 text 首次访问时才从章节段落切片生成。 */
export function lazyPageFromRef(ref: DocPageRef, chapterParas: string[][], title: string, pageNo: number): DocPage {
  let parasCache: string[] | null = null
  let textCache: string | null = null
  const getParas = () => {
    if (!parasCache) parasCache = sliceParas(ref, chapterParas)
    return parasCache
  }
  const page = {
    chapter: ref.chapter,
    chapterIndex: ref.chapterIndex,
    title,
    page: pageNo,
  } as DocPage
  Object.defineProperty(page, 'paras', {
    enumerable: true,
    configurable: true,
    get: getParas,
  })
  Object.defineProperty(page, 'text', {
    enumerable: true,
    configurable: true,
    get: () => {
      if (textCache === null) textCache = getParas().join('\n\n')
      return textCache
    },
  })
  return page
}

export function materializeDocPages(index: DocPagedIndex): DocPagedResult {
  const pages = index.refs.map((ref, i) => lazyPageFromRef(ref, index.chapterParas, index.title, i + 1))
  return { pages, chapterParas: index.chapterParas, truncated: index.truncated || undefined }
}

export function buildDocPages(chapters: DocChapterLike[], bookName: string, limits?: Partial<DocPagingLimits>): DocPagedResult {
  return materializeDocPages(buildDocPageIndex(chapters, bookName, limits))
}