import { describe, expect, it } from 'vitest'
import {
  coverUrlOf,
  filterFailedUrls,
  isThumbableName,
  isThumbablePath,
  pickCollageChildren,
} from './useCover'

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

describe('文件夹拼贴纯函数', () => {
  it('从 ls 结果挑可缩略图子项:跳过目录/文档/音频,最多 4 张', () => {
    const urls = pickCollageChildren(
      [
        { name: '1.jpg', isDir: false },
        { name: '子目录', isDir: true },
        { name: '说明.txt', isDir: false },
        { name: '2.mp4', isDir: false },
        { name: 'song.mp3', isDir: false },
        { name: '3.png', isDir: false },
        { name: '4.webp', isDir: false },
        { name: '5.jpeg', isDir: false },
      ],
      '/lib1/家庭照片',
      160,
    )
    expect(urls).toHaveLength(4)
    expect(urls[0]).toContain(encodeURIComponent('/lib1/家庭照片/1.jpg'))
    expect(urls[1]).toContain(encodeURIComponent('/lib1/家庭照片/2.mp4'))
    expect(urls.every((u) => u.includes('w=160'))).toBe(true)
  })

  it('同名子项去重、空名忽略,父路径末尾斜杠规范化', () => {
    const urls = pickCollageChildren(
      [
        { name: 'a.jpg', isDir: false },
        { name: 'a.jpg', isDir: false },
        { name: '', isDir: false },
        { name: 'b.jpg', isDir: false },
      ],
      '/lib1/album/',
    )
    expect(urls).toHaveLength(2)
    expect(urls[0]).toContain(encodeURIComponent('/lib1/album/a.jpg'))
    expect(urls[1]).toContain(encodeURIComponent('/lib1/album/b.jpg'))
  })

  it('全是不可拼贴子项时返回空数组(卡片回退文件夹图标)', () => {
    expect(pickCollageChildren([{ name: 'x.pdf', isDir: false }, { name: 'dir', isDir: true }], '/lib1/d')).toEqual([])
  })

  it('失败项从拼贴过滤,且最多保留 4 张', () => {
    const urls = ['a', 'b', 'c', 'd', 'e']
    expect(filterFailedUrls(urls, new Set())).toEqual(['a', 'b', 'c', 'd'])
    expect(filterFailedUrls(urls, new Set(['b', 'd']))).toEqual(['a', 'c', 'e'])
    expect(filterFailedUrls(['', 'a', 'b'], new Set())).toEqual(['a', 'b'])
  })
})
