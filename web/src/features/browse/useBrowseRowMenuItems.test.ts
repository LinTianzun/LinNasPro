import { describe, expect, it } from 'vitest'
import { buildRowMenuItems } from './useBrowseRowMenuItems'
import type { LsEntry } from '@/api/modules/files'

function base(over: Partial<LsEntry> = {}): LsEntry {
  return { name: 'demo.mp4', isDir: false, size: 1, modTime: 0, ...over }
}

describe('行内更多菜单分组', () => {
  it('普通文件按 传输 / 组织 / 管理 / 危险 分组,删除单独落在危险组', () => {
    const items = buildRowMenuItems(base(), {
      vp: '/lib1/demo.mp4', hidden: false, isArchive: false, readonly: false, faved: false,
    })
    expect(items.map((i) => i.key)).toEqual([
      'download', 'zip', 'share', 'spaceshare',
      'collect', 'fav', 'mediahide',
      'rename', 'move', 'copy', 'vault', 'info',
      'delete',
    ])
    expect(items.map((i) => i.group)).toEqual([
      '传输', '传输', '传输', '传输',
      '组织', '组织', '组织',
      '管理', '管理', '管理', '管理', '管理',
      '危险',
    ])
    const del = items[items.length - 1]
    expect(del.danger).toBe(true)
    expect(del.group).toBe('危险')
  })

  it('压缩包在传输组追加「预览 / 解压」', () => {
    const items = buildRowMenuItems(base({ name: 'a.zip' }), {
      vp: '/lib1/a.zip', hidden: false, isArchive: true, readonly: false, faved: false,
    })
    expect(items.map((i) => i.key).slice(0, 3)).toEqual(['download', 'unzip', 'zip'])
  })

  it('只读目录只保留查看类动作,不出现危险组', () => {
    const items = buildRowMenuItems(base({ name: 'docs', isDir: true }), {
      vp: '/lib1/docs', hidden: false, isArchive: false, readonly: true, faved: true,
    })
    const keys = items.map((i) => i.key)
    expect(keys).toEqual(['zip', 'share', 'collect', 'fav', 'info'])
    expect(keys).not.toContain('delete')
    expect(keys).not.toContain('rename')
    expect(keys).not.toContain('mediahide')
    expect(items.find((i) => i.key === 'fav')?.label).toBe('取消收藏')
  })
})