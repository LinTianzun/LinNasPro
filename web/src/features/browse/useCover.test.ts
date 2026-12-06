import { describe, expect, it } from 'vitest'
import { coverUrlOf, isThumbableName, isThumbablePath } from './useCover'

describe('封面策略', () => {
  it('只有图片/视频能生成缩略图 URL', () => {
    expect(isThumbableName('a.jpg')).toBe(true)
    expect(isThumbableName('b.mp4')).toBe(true)
    expect(isThumbableName('c.pdf')).toBe(false)
    expect(isThumbableName('d.mp3')).toBe(false)
    expect(isThumbableName('no-extension')).toBe(false)
  })

  it('目录路径与空路径回退图标，不发请求', () => {
    expect(isThumbablePath('/lib1/家庭照片')).toBe(false)
    expect(isThumbablePath('')).toBe(false)
    expect(coverUrlOf('/lib1/家庭照片')).toBe('')
    expect(coverUrlOf('')).toBe('')
  })

  it('生成的 URL 带缩略图宽度参数', () => {
    const url = coverUrlOf('/lib1/照片/a.jpg', 160)
    expect(url).toContain('/api/thumb?')
    expect(url).toContain('w=160')
    expect(url).toContain(encodeURIComponent('/lib1/照片/a.jpg'))
  })
})
