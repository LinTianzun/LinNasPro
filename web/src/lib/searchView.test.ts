// searchView.ts 纯逻辑单测。
import { describe, expect, it } from 'vitest'
import { isThumbableHit, parseViewMode } from './searchView'

describe('parseViewMode', () => {
  it('grid 命中,其余(含空/非法)回退 list', () => {
    expect(parseViewMode('grid')).toBe('grid')
    expect(parseViewMode('list')).toBe('list')
    expect(parseViewMode(null)).toBe('list')
    expect(parseViewMode(undefined)).toBe('list')
    expect(parseViewMode('')).toBe('list')
    expect(parseViewMode('GRID')).toBe('list')
  })
})

describe('isThumbableHit', () => {
  it('图片 / 视频可缩略图,音频 / 文档 / 目录不可', () => {
    expect(isThumbableHit('旅行.mp4', false)).toBe(true)
    expect(isThumbableHit('封面.jpg', false)).toBe(true)
    expect(isThumbableHit('song.flac', false)).toBe(false)
    expect(isThumbableHit('notes.pdf', false)).toBe(false)
    expect(isThumbableHit('film.mp4', true)).toBe(false) // 目录不缩略
  })
})
