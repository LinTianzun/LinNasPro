import { describe, expect, it } from 'vitest'
import type { SuggestItem, SuggestKind } from '@/api/modules/storage'
import {
  allSuggestIds,
  groupSuggestions,
  invertSelection,
  isGroupSelected,
  libIdFromVpath,
  pruneSelection,
  suggestDeletePaths,
  suggestSelectionSummary,
  toggleGroupSelection,
  SUGGEST_KIND_ORDER
} from './suggestLogic'

function item(p: Partial<SuggestItem> & { id: string; kind: SuggestKind; bytes: number }): SuggestItem {
  return {
    title: p.id,
    detail: '',
    count: p.paths ? p.paths.length : 1,
    paths: p.paths ?? [`/lib1/${p.id}`],
    ...p
  } as SuggestItem
}

// 三条典型建议：重复(3 份,浪费 300)、长期未改动(单文件 200)、大文件(单文件 1000)
const dup = item({
  id: 'dup-1',
  kind: 'duplicate',
  bytes: 300,
  paths: ['/lib1/a/dup.mkv', '/lib1/a/dup (1).mkv', '/lib2/b/dup.mkv']
})
const stale = item({ id: 'stale-1', kind: 'stale', bytes: 200, paths: ['/lib2/b/old.zip'] })
const large = item({ id: 'large-1', kind: 'large', bytes: 1000, paths: ['/lib1/big.iso'] })
const all = [dup, large, stale] // 故意乱序，验证分组顺序

describe('groupSuggestions', () => {
  it('按固定顺序 duplicate → stale → large 分组，忽略输入顺序', () => {
    const groups = groupSuggestions(all)
    expect(groups.map((g) => g.kind)).toEqual(['duplicate', 'stale', 'large'])
    expect(groups.map((g) => g.label)).toEqual(['重复文件', '长期未改动', '大文件'])
    expect(groups[0].items.map((i) => i.id)).toEqual(['dup-1'])
  })

  it('空组不返回，空输入返回空数组', () => {
    expect(groupSuggestions([])).toEqual([])
    const onlyDup = groupSuggestions([dup])
    expect(onlyDup.map((g) => g.kind)).toEqual(['duplicate'])
  })

  it('SUGGEST_KIND_ORDER 常量稳定', () => {
    expect(SUGGEST_KIND_ORDER).toEqual(['duplicate', 'stale', 'large'])
  })
})

describe('suggestDeletePaths', () => {
  it('duplicate 保留首份(升序第一)，其余删除', () => {
    expect(suggestDeletePaths(dup)).toEqual(['/lib1/a/dup (1).mkv', '/lib2/b/dup.mkv'])
  })
  it('单路径 duplicate 无可删', () => {
    expect(suggestDeletePaths(item({ id: 'd', kind: 'duplicate', bytes: 0, paths: ['/lib1/x'] }))).toEqual(
      []
    )
  })
  it('stale / large 全部删除', () => {
    expect(suggestDeletePaths(stale)).toEqual(['/lib2/b/old.zip'])
    expect(suggestDeletePaths(large)).toEqual(['/lib1/big.iso'])
  })
})

describe('suggestSelectionSummary', () => {
  it('可回收只计 duplicate + stale，大文件不计入', () => {
    const s = suggestSelectionSummary(all, ['dup-1', 'stale-1', 'large-1'])
    expect(s.selectedCount).toBe(3)
    // 重复删 2 份(保留 1) + 长期未改动 1 份 + 大文件 1 份 = 4 个文件
    expect(s.fileCount).toBe(4)
    expect(s.reclaimBytes).toBe(300 + 200) // 大文件 1000 不计
    expect(s.totalBytes).toBe(300 + 200 + 1000)
    expect(s.largeCount).toBe(1)
  })

  it('只选大文件时：有体积但可回收为 0', () => {
    const s = suggestSelectionSummary(all, ['large-1'])
    expect(s.selectedCount).toBe(1)
    expect(s.fileCount).toBe(1)
    expect(s.reclaimBytes).toBe(0)
    expect(s.totalBytes).toBe(1000)
    expect(s.largeCount).toBe(1)
  })

  it('未勾选时全为 0 / 空', () => {
    const s = suggestSelectionSummary(all, [])
    expect(s).toEqual({
      selectedCount: 0,
      fileCount: 0,
      reclaimBytes: 0,
      totalBytes: 0,
      largeCount: 0,
      targetLibIds: []
    })
  })

  it('目标库按首次出现顺序去重', () => {
    const s = suggestSelectionSummary(all, ['dup-1', 'stale-1', 'large-1'])
    // dup 删除路径跨 lib1、lib2，stale 在 lib2，large 在 lib1
    expect(s.targetLibIds).toEqual(['lib1', 'lib2'])
  })
})

describe('全选 / 反选', () => {
  it('allSuggestIds 返回全部 id', () => {
    expect(allSuggestIds(all)).toEqual(['dup-1', 'large-1', 'stale-1'])
  })
  it('invertSelection 取补集', () => {
    expect(invertSelection(all, ['dup-1']).sort()).toEqual(['large-1', 'stale-1'])
    expect(invertSelection(all, []).sort()).toEqual(['dup-1', 'large-1', 'stale-1'])
    expect(invertSelection(all, allSuggestIds(all))).toEqual([])
  })
})

describe('pruneSelection', () => {
  it('收敛到仍存在的条目并去重', () => {
    expect(pruneSelection([dup, stale], ['dup-1', 'dup-1', 'gone', 'stale-1'])).toEqual([
      'dup-1',
      'stale-1'
    ])
  })
})

describe('整组选择', () => {
  it('isGroupSelected 判定整组全选', () => {
    const [g] = groupSuggestions([dup, item({ id: 'dup-2', kind: 'duplicate', bytes: 1 })])
    expect(isGroupSelected(g, ['dup-1'])).toBe(false)
    expect(isGroupSelected(g, ['dup-1', 'dup-2'])).toBe(true)
    expect(isGroupSelected({ kind: 'duplicate', label: '', items: [] }, [])).toBe(false)
  })

  it('toggleGroupSelection 未全选则补齐，全选则移除本组', () => {
    const [g] = groupSuggestions([dup, item({ id: 'dup-2', kind: 'duplicate', bytes: 1 })])
    expect(toggleGroupSelection(g, []).sort()).toEqual(['dup-1', 'dup-2'])
    expect(toggleGroupSelection(g, ['dup-1', 'dup-2'])).toEqual([])
    // 保留其它组的勾选
    expect(toggleGroupSelection(g, ['large-1', 'dup-1', 'dup-2'])).toEqual(['large-1'])
  })
})

describe('libIdFromVpath', () => {
  it('取首段作为库 id', () => {
    expect(libIdFromVpath('/lib1/a/b.mkv')).toBe('lib1')
    expect(libIdFromVpath('/lib2')).toBe('lib2')
  })
  it('非法输入返回空串', () => {
    expect(libIdFromVpath('')).toBe('')
    expect(libIdFromVpath('no-slash')).toBe('')
  })
})
