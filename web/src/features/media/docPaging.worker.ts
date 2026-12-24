// 大文档分章 / 分页 / 段落索引计算 Worker:避免主线程在打开大 TXT / EPUB 时同步卡顿。
import { buildDocPages, type DocChapterLike, type DocPage } from './docPaging'

interface PagingRequest {
  id: number
  name: string
  chapters: DocChapterLike[]
}

interface PagingResponse {
  id: number
  pages: DocPage[]
  chapterParas: string[][]
  error?: string
}

const scope = self as unknown as {
  onmessage: ((ev: MessageEvent<PagingRequest>) => void) | null
  postMessage: (msg: PagingResponse) => void
}

scope.onmessage = (ev) => {
  const { id, name, chapters } = ev.data
  try {
    const res = buildDocPages(chapters, name)
    scope.postMessage({ id, pages: res.pages, chapterParas: res.chapterParas })
  } catch (e) {
    scope.postMessage({ id, pages: [], chapterParas: [], error: e instanceof Error ? e.message : '分页失败' })
  }
}

export {}