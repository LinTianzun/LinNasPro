// format.ts 单元测试(Vitest)。
import { describe, expect, it } from 'vitest'
import { fileIcon, fileKind, fileTypeLabel, fmtSize, fmtTime } from './format'

describe('fmtSize', () => {
  it('处理 0 / 负数 / 非法值', () => {
    expect(fmtSize(0)).toBe('0 B')
    expect(fmtSize(-5)).toBe('0 B')
    expect(fmtSize(Number.NaN)).toBe('0 B')
  })
  it('字节与各单位换算', () => {
    expect(fmtSize(1)).toBe('1 B')
    expect(fmtSize(1023)).toBe('1023 B')
    expect(fmtSize(1024)).toBe('1.0 KB')
    expect(fmtSize(5 * 1024 * 1024)).toBe('5.0 MB')
    expect(fmtSize(3.5 * 1024 * 1024 * 1024)).toBe('3.5 GB')
  })
  it('大数值减少小数位', () => {
    expect(fmtSize(123.4 * 1024 * 1024 * 1024)).toBe('123 GB')
  })
})

describe('fmtTime', () => {
  const now = new Date(2026, 10, 27, 12, 0) // 2026-11-27 12:00
  it('同年显示 MM-DD HH:mm', () => {
    const t = Math.floor(new Date(2026, 10, 27, 9, 5).getTime() / 1000)
    expect(fmtTime(t, now)).toBe('11-27 09:05')
  })
  it('跨年显示 YYYY-MM-DD HH:mm', () => {
    const t = Math.floor(new Date(2025, 0, 2, 8, 30).getTime() / 1000)
    expect(fmtTime(t, now)).toBe('2025-01-02 08:30')
  })
  it('非法值返回 —', () => {
    expect(fmtTime(0)).toBe('—')
  })
})

describe('fileKind / fileIcon', () => {
  it('按扩展名分类', () => {
    expect(fileKind('movie.mkv')).toBe('video')
    expect(fileKind('photo.JPG')).toBe('image')
    expect(fileKind('song.flac')).toBe('audio')
    expect(fileKind('pack.7z')).toBe('archive')
    expect(fileKind('notes.md')).toBe('doc')
    expect(fileKind('unknown.xyz')).toBe('other')
  })
  it('图标映射', () => {
    expect(fileIcon('a', true)).toBe('folder')
    expect(fileIcon('b.mp4', false)).toBe('video')
    expect(fileIcon('c.txt', false)).toBe('file')
  })
})

describe('fileTypeLabel', () => {
  it('扩展名大写后加「文件」', () => {
    expect(fileTypeLabel('movie.mkv')).toBe('MKV 文件')
    expect(fileTypeLabel('photo.JPG')).toBe('JPG 文件')
  })
  it('无扩展名或隐藏文件回落「文件」', () => {
    expect(fileTypeLabel('README')).toBe('文件')
    expect(fileTypeLabel('.gitignore')).toBe('文件')
  })
})
