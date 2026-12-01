import { describe, expect, it } from 'vitest'
import { buildStorageActions, type StorageActionInput } from './storageActions'

const GB = 1024 ** 3

function input(overrides: Partial<StorageActionInput> = {}): StorageActionInput {
  return {
    trashCount: 0,
    trashBytes: 0,
    dupScanned: true,
    dupGroups: 0,
    dupWastedBytes: 0,
    libs: [],
    unreadAlerts: 0,
    staleCount: 0,
    staleBytes: 0,
    ...overrides,
  }
}

describe('buildStorageActions', () => {
  it('全部正常时返回空数组', () => {
    expect(buildStorageActions(input())).toEqual([])
  })

  it('回收站有文件时生成清理项', () => {
    const actions = buildStorageActions(input({ trashCount: 3, trashBytes: 2 * GB }))
    expect(actions).toHaveLength(1)
    expect(actions[0].kind).toBe('trash')
    expect(actions[0].title).toContain('3 项')
    expect(actions[0].hint).toContain('2.0 GB')
  })

  it('未扫描重复文件时提示去扫描', () => {
    const actions = buildStorageActions(input({ dupScanned: false }))
    expect(actions[0].kind).toBe('duplicates')
    expect(actions[0].title).toBe('还没有扫描重复文件')
  })

  it('有重复候选时显示组数与可释放空间', () => {
    const actions = buildStorageActions(input({ dupGroups: 4, dupWastedBytes: 5 * GB }))
    expect(actions[0].title).toContain('4 组')
    expect(actions[0].hint).toContain('5.0 GB')
  })

  it('已扫描且无重复时不生成重复项', () => {
    expect(buildStorageActions(input({ dupScanned: true, dupGroups: 0 }))).toEqual([])
  })

  it('库使用率 ≥90% 时生成查看项并带 libId', () => {
    const actions = buildStorageActions(
      input({ libs: [{ id: 'lib2', name: '电影库', usedPct: 94, freeBytes: 10 * GB }] }),
    )
    expect(actions[0].kind).toBe('library')
    expect(actions[0].libId).toBe('lib2')
    expect(actions[0].title).toContain('94%')
  })

  it('使用率低于 90% 的库不生成项', () => {
    const actions = buildStorageActions(
      input({ libs: [{ id: 'lib1', name: '备份', usedPct: 80, freeBytes: 10 * GB }] }),
    )
    expect(actions).toEqual([])
  })

  it('未读告警生成查看项', () => {
    const actions = buildStorageActions(input({ unreadAlerts: 2 }))
    expect(actions[0].kind).toBe('alerts')
    expect(actions[0].title).toContain('2 条')
  })

  it('长期未访问文件生成归档建议', () => {
    const actions = buildStorageActions(input({ staleCount: 12, staleBytes: 3 * GB }))
    expect(actions[0].kind).toBe('stale')
    expect(actions[0].title).toContain('12 个')
    expect(actions[0].hint).toContain('3.0 GB')
  })

  it('多项同时存在时按告警、库、重复、回收站、长期未访问排序', () => {
    const actions = buildStorageActions(
      input({
        unreadAlerts: 1,
        libs: [{ id: 'lib1', name: 'A', usedPct: 91, freeBytes: 1 }],
        dupGroups: 1,
        dupWastedBytes: 1,
        trashCount: 1,
        trashBytes: 1,
        staleCount: 1,
        staleBytes: 1,
      }),
    )
    expect(actions.map((a) => a.kind)).toEqual(['alerts', 'library', 'duplicates', 'trash', 'stale'])
  })
})
