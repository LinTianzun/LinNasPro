import { describe, expect, it } from 'vitest'
import { HOT_SEARCHES, searchHotTestId, searchHotWords } from './searchHotWords'

describe('searchHotWords', () => {
  it('默认热门词覆盖常见媒体/文档类型,且与渲染的 testid 契约一致', () => {
    expect(HOT_SEARCHES).toEqual(['照片', '文档', '视频', '音乐', 'PDF'])
    expect(searchHotWords()).toEqual(['照片', '文档', '视频', '音乐', 'PDF'])
  })

  it('每次调用返回新数组,不被外部改动污染', () => {
    const a = searchHotWords()
    const b = searchHotWords()
    a.push('改动')
    expect(b).toEqual(['照片', '文档', '视频', '音乐', 'PDF'])
  })

  it('testid 按词生成,点击即回填该词', () => {
    expect(searchHotTestId('照片')).toBe('search-hot-照片')
    expect(searchHotTestId('PDF')).toBe('search-hot-PDF')
  })
})
