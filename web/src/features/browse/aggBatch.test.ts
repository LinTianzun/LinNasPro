import { describe, expect, it } from 'vitest'
import type { AggRow } from './agg'
import { selectedVPaths, summarizeBatchResult } from './aggBatch'

const row = (key: string, vpath?: string): AggRow => ({
  key,
  name: key,
  isDir: false,
  vpath,
})

describe('selectedVPaths', () => {
  const rows = [
    row('/lib1/a.jpg', '/lib1/a.jpg'),
    row('favfolder:f1'),
    row('/lib1/b.mp4', '/lib1/b.mp4'),
    row('/lib1/a.jpg.dup', '/lib1/a.jpg'),
  ]

  it('只取选中且带 vpath 的行', () => {
    expect(selectedVPaths(rows, new Set(['/lib1/a.jpg']))).toEqual(['/lib1/a.jpg'])
  })

  it('去重并保持原顺序', () => {
    const all = new Set(rows.map((r) => r.key))
    expect(selectedVPaths(rows, all)).toEqual(['/lib1/a.jpg', '/lib1/b.mp4'])
  })

  it('空选择返回空数组,不改动入参', () => {
    const before = rows.slice()
    expect(selectedVPaths(rows, new Set())).toEqual([])
    expect(rows).toEqual(before)
  })
})

describe('summarizeBatchResult', () => {
  it('全成功 / 部分失败 / 全失败分别给出明确文案', () => {
    expect(summarizeBatchResult({ ok: 3, fail: 0 }, '取消收藏')).toBe('已取消收藏 3 项')
    expect(summarizeBatchResult({ ok: 2, fail: 1 }, '取消收藏')).toBe('已取消收藏 2 项,1 项失败')
    expect(summarizeBatchResult({ ok: 0, fail: 2 }, '恢复')).toBe('恢复失败:2 项')
  })
})
