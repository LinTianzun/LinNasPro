import { describe, it, expect } from 'vitest'
import { mediaPlaceholderKey, mediaPlaceholderIcon, mediaPlaceholderLabel } from './mediaPlaceholder'

describe('mediaPlaceholderKey', () => {
  it('按媒体库类型直接判定', () => {
    expect(mediaPlaceholderKey('image', 'x.jpg')).toBe('image')
    expect(mediaPlaceholderKey('video', 'x.mp4')).toBe('video')
    expect(mediaPlaceholderKey('audio', 'x.mp3')).toBe('audio')
  })

  it('类型未知时按扩展名兜底', () => {
    expect(mediaPlaceholderKey(undefined, 'photo.png')).toBe('image')
    expect(mediaPlaceholderKey(undefined, 'clip.mkv')).toBe('video')
    expect(mediaPlaceholderKey(undefined, 'song.flac')).toBe('audio')
  })

  it('未知类型与未知扩展名兜底为 file', () => {
    expect(mediaPlaceholderKey(undefined, 'archive.zip')).toBe('file')
    expect(mediaPlaceholderKey(undefined, 'noext')).toBe('file')
  })

  it('类型优先于扩展名(媒体库归类优先)', () => {
    // 即使扩展名不同,类型仍优先
    expect(mediaPlaceholderKey('video', 'photo.jpg')).toBe('video')
    expect(mediaPlaceholderKey('image', 'clip.mp4')).toBe('image')
  })
})

describe('mediaPlaceholderIcon', () => {
  it('各占位 key 对应图标名', () => {
    expect(mediaPlaceholderIcon('image')).toBe('image')
    expect(mediaPlaceholderIcon('video')).toBe('video')
    expect(mediaPlaceholderIcon('audio')).toBe('music')
    expect(mediaPlaceholderIcon('file')).toBe('file')
  })
})

describe('mediaPlaceholderLabel', () => {
  it('各占位 key 对应无障碍标签', () => {
    expect(mediaPlaceholderLabel('image')).toBe('图片')
    expect(mediaPlaceholderLabel('video')).toBe('视频')
    expect(mediaPlaceholderLabel('audio')).toBe('音乐')
    expect(mediaPlaceholderLabel('file')).toBe('文件')
  })
})
