// 大文档分章 / 分页 / 段落索引计算 Worker:避免主线程在打开大 TXT / EPUB 时同步卡顿。
// 只回传轻量页引用(refs)与按章段落,页正文由主线程按需惰性生成,减少千万字级文本的跨线程克隆量。
import { buildDocPageIndex, type DocChapterLike, type DocPagedIndex, type DocPagingLimits } from './docPaging'

interface PagingRequest {
  id: number
  name: string
  chapters: DocChapterLike[]
  limits?: Partial<DocPagingLimits>
}

interface PagingResponse {
  id: number
  index?: DocPagedIndex
  error?: string
}

const scope = self as unknown as {
  onmessage: ((ev: MessageEvent<PagingRequest>) => void) | null
  postMessage: (msg: PagingResponse) => void
}

scope.onmessage = (ev) => {
  const { id, name, chapters, limits } = ev.data
  try {
    const index = buildDocPageIndex(chapters, name, limits)
    scope.postMessage({ id, index })
  } catch (e) {
    scope.postMessage({ id, error: e instanceof Error ? e.message : '分页失败' })
  }
}

export {}