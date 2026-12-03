import { describe, expect, it } from 'vitest'
import {
  SERIES_ITEMS_MAX,
  SERIES_NAME_MAX,
  addPaths,
  dropSeries,
  findSeries,
  newSeriesId,
  parseSeries,
  planSeriesMigration,
  removePath,
  seriesNameOk,
  serializeSeries,
  upsertSeries,
  type SeriesMigrationTarget,
  type VaultSeries,
} from './vaultSeries'

const s = (id: string, name: string, paths: string[] = [], at = 1): VaultSeries => ({ id, name, paths, at })

describe('vaultSeries', () => {
  it('newSeriesId 同一毫秒也不重复', () => {
    const a = newSeriesId(1000)
    const b = newSeriesId(1000)
    expect(a).not.toBe(b)
    expect(a.startsWith('vs')).toBe(true)
  })

  it('parseSeries 丢弃坏 JSON / 非数组 / 缺字段 / 重复 id', () => {
    expect(parseSeries(null)).toEqual([])
    expect(parseSeries('not json')).toEqual([])
    expect(parseSeries('{"a":1}')).toEqual([])
    expect(
      parseSeries(
        JSON.stringify([{ id: 'a', name: '甲', paths: ['x', 'x', 3], at: 5 }, { id: 'a', name: '重复' }, { name: '没id' }, { id: 'b', name: '乙' }]),
      ),
    ).toEqual([s('a', '甲', ['x'], 5), s('b', '乙', [], 0)])
  })

  it('parseSeries 截断超长名称', () => {
    const long = 'x'.repeat(SERIES_NAME_MAX + 10)
    const list = parseSeries(JSON.stringify([{ id: 'a', name: long, paths: [] }]))
    expect(list[0].name).toHaveLength(SERIES_NAME_MAX)
  })

  it('upsertSeries 新建或按 id 覆盖,序列化可往返', () => {
    let list = upsertSeries([], s('a', ' 甲 '))
    expect(list).toHaveLength(1)
    expect(list[0].name).toBe('甲')
    list = upsertSeries(list, s('a', '甲改', ['p']))
    expect(list).toHaveLength(1)
    expect(findSeries(list, 'a')?.name).toBe('甲改')
    expect(parseSeries(serializeSeries(list))).toEqual(list)
  })

  it('addPaths 去重保序,未知系列不动', () => {
    const base = [s('a', '甲', ['p1'])]
    expect(addPaths(base, 'zzz', ['p2'])).toBe(base)
    const out = addPaths(base, 'a', ['p2', 'p1', 'p3'])
    expect(findSeries(out, 'a')?.paths).toEqual(['p1', 'p2', 'p3'])
    expect(findSeries(out, 'a')?.at).toBeGreaterThan(1)
    expect(addPaths(out, 'a', ['p1'])).toBe(out)
  })

  it('addPaths 最多保留 SERIES_ITEMS_MAX 条', () => {
    const many = Array.from({ length: SERIES_ITEMS_MAX + 5 }, (_, i) => `p${i}`)
    const out = addPaths([s('a', '甲')], 'a', many)
    expect(findSeries(out, 'a')?.paths).toHaveLength(SERIES_ITEMS_MAX)
  })

  it('removePath 只删命中项', () => {
    const base = [s('a', '甲', ['p1', 'p2'])]
    expect(findSeries(removePath(base, 'a', 'p1'), 'a')?.paths).toEqual(['p2'])
    expect(removePath(base, 'a', 'nope')).toBe(base)
    expect(removePath(base, 'nope', 'p1')).toBe(base)
  })

  it('dropSeries 删除指定系列', () => {
    const base = [s('a', '甲'), s('b', '乙')]
    expect(dropSeries(base, 'a').map((x) => x.id)).toEqual(['b'])
    expect(dropSeries(base, 'nope')).toHaveLength(2)
  })

  it('seriesNameOk 校验空 / 超长 / 重名(可排除自身)', () => {
    const list = [s('a', '甲'), s('b', '乙')]
    expect(seriesNameOk(list, '')).toBe(false)
    expect(seriesNameOk(list, '   ')).toBe(false)
    expect(seriesNameOk(list, 'x'.repeat(SERIES_NAME_MAX + 1))).toBe(false)
    expect(seriesNameOk(list, '丙')).toBe(true)
    expect(seriesNameOk(list, '甲')).toBe(false)
    expect(seriesNameOk(list, '甲', 'a')).toBe(true)
  })
})


describe('planSeriesMigration', () => {
  const remote: SeriesMigrationTarget[] = [{ id: 'r1', name: '甲', paths: ['p1'] }]

  it('服务端为空时全部新建', () => {
    expect(planSeriesMigration([s('l1', '甲', ['p1']), s('l2', '乙', ['p2'])], [])).toEqual([
      { kind: 'create', name: '甲', paths: ['p1'] },
      { kind: 'create', name: '乙', paths: ['p2'] },
    ])
  })

  it('服务端已有系列且本地路径已被覆盖时跳过,不重建', () => {
    expect(planSeriesMigration([s('l1', '甲', ['p1'])], remote)).toEqual([
      { kind: 'skip', name: '甲', paths: [] },
    ])
  })

  it('服务端已有系列但本地有独有路径时只补缺失,不清本地数据', () => {
    expect(planSeriesMigration([s('l1', '甲', ['p1', 'p2', 'p2'])], remote)).toEqual([
      { kind: 'add', name: '甲', id: 'r1', paths: ['p2'] },
    ])
  })

  it('同名合并与新建可以混在一次迁移里', () => {
    expect(planSeriesMigration([s('l1', '甲', ['p2']), s('l2', '乙', ['p3'])], remote)).toEqual([
      { kind: 'add', name: '甲', id: 'r1', paths: ['p2'] },
      { kind: 'create', name: '乙', paths: ['p3'] },
    ])
  })

  it('补齐时遵守 SERIES_ITEMS_MAX 上限', () => {
    const many = Array.from({ length: SERIES_ITEMS_MAX + 5 }, (_, i) => `p${i}`)
    const step = planSeriesMigration([s('l1', '甲', many)], remote)[0]
    expect(step.kind).toBe('add')
    expect(step.paths).toHaveLength(SERIES_ITEMS_MAX - 1)
  })

  it('本地空名称被忽略', () => {
    expect(planSeriesMigration([s('l1', '   ', ['p'])], [])).toEqual([])
  })
})
