import { describe, expect, it } from 'vitest'
import type { PlaybackInfo } from '@/api/modules/media'
import { fmtRemain, resumeName, resumeRowsOf } from './overviewResume'

function pb(vpath: string, position: number, duration: number, updated: number): PlaybackInfo {
  return { vpath, position, duration, updated, found: true }
}

describe('overviewResume', () => {
  it('resumeName 取虚拟路径末段', () => {
    expect(resumeName('/lib1/anime/第一集.mkv')).toBe('第一集.mkv')
    expect(resumeName('/lib1/只有文件名.mp4')).toBe('只有文件名.mp4')
  })

  it('fmtRemain 按秒 / 分钟 / 小时分档', () => {
    expect(fmtRemain(20)).toBe('20 秒')
    expect(fmtRemain(0)).toBe('0 秒')
    expect(fmtRemain(8 * 60)).toBe('8 分钟')
    expect(fmtRemain(3600 + 5 * 60)).toBe('1 小时 5 分')
  })

  it('只保留视频条目:音频与图片不进入继续观看(与 Android 口径一致)', () => {
    const rows = resumeRowsOf([
      pb('/lib1/歌.mp3', 30, 200, 500),
      pb('/lib2/照片.jpg', 30, 120, 600),
      pb('/lib1/电影.mp4', 120, 600, 100),
    ])
    expect(rows.map((r) => r.name)).toEqual(['电影.mp4'])
    expect(rows[0].icon).toBe('play')
  })

  it('按 updated 倒序取前 3 条,进度与剩余时长正确', () => {
    const rows = resumeRowsOf([
      pb('/lib1/a.mp4', 10, 100, 1),
      pb('/lib1/b.mp4', 20, 100, 4),
      pb('/lib1/c.mp4', 30, 100, 3),
      pb('/lib1/d.mp4', 40, 100, 2),
      pb('/lib1/e.mp4', 50, 100, 5),
    ])
    expect(rows.map((r) => r.name)).toEqual(['e.mp4', 'b.mp4', 'c.mp4'])
    expect(rows[0].pct).toBe(50)
    expect(rows[0].left).toBe('50 秒')
  })

  it('丢弃 position/duration 非法的记录,百分比封顶 100', () => {
    const rows = resumeRowsOf([
      pb('/lib1/zero.mp4', 0, 100, 10),
      pb('/lib1/nodur.mp4', 30, 0, 11),
      pb('/lib1/over.mp4', 120, 100, 12),
    ])
    expect(rows.map((r) => r.name)).toEqual(['over.mp4'])
    expect(rows[0].pct).toBe(100)
    expect(rows[0].left).toBe('0 秒')
  })
})
