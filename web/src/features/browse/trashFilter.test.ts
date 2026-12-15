import { describe, expect, it } from 'vitest'
import { filterTrashRows, filterTrashRowsSince, TRASH_TIME_OPTIONS, trashLibs, trashTimeSince } from './trashFilter'

const NOW = 1_800_000_000_000
const rows = [
  { name: 'a', lib: 'lib1', time: Math.floor(NOW / 1000) - 3600 },
  { name: 'b', lib: 'lib2', time: Math.floor(NOW / 1000) - 3 * 86400 },
  { name: 'c', lib: 'lib1', time: Math.floor(NOW / 1000) - 15 * 86400 },
  { name: 'd', lib: 'lib2', time: Math.floor(NOW / 1000) - 60 * 86400 },
]

describe('回收站筛选', () => {
  it('按库筛选', () => {
    expect(filterTrashRows(rows, 'lib1', 'all', NOW).map((r) => r.name)).toEqual(['a', 'c'])
  })

  it('按时间窗筛选,今天按本地零点', () => {
    expect(filterTrashRows(rows, '', '7d', NOW).map((r) => r.name)).toEqual(['a', 'b'])
    expect(filterTrashRows(rows, '', '30d', NOW).map((r) => r.name)).toEqual(['a', 'b', 'c'])
    expect(filterTrashRows(rows, '', 'all', NOW)).toHaveLength(4)
  })

  it('库与时间可叠加', () => {
    expect(filterTrashRows(rows, 'lib2', '30d', NOW).map((r) => r.name)).toEqual(['b'])
  })

  it('没有 lib 的行在按库筛选时被排除', () => {
    expect(filterTrashRows([{ name: 'x', time: Math.floor(NOW / 1000) }], 'lib1', 'all', NOW)).toEqual([])
  })

  it('筛选选项顺序固定', () => {
    expect(TRASH_TIME_OPTIONS.map((o) => o.key)).toEqual(['all', 'today', '7d', '30d'])
    expect(trashTimeSince('all', NOW)).toBe(0)
  })

  it('只列出有内容的库,去重排序', () => {
    expect(trashLibs(rows)).toEqual(['lib1', 'lib2'])
  })

  it('filterTrashRowsSince 用调用方冻结的 from,不自己取 now', () => {
    const since = trashTimeSince('7d', NOW)
    expect(filterTrashRowsSince(rows, '', since).map((r) => r.name)).toEqual(['a', 'b'])
    expect(filterTrashRowsSince(rows, 'lib1', since).map((r) => r.name)).toEqual(['a'])
    // since=0 表示不过滤;与 filterTrashRows('all') 等价
    expect(filterTrashRowsSince(rows, '', 0)).toHaveLength(4)
    expect(filterTrashRows(rows, '', '7d', NOW)).toEqual(filterTrashRowsSince(rows, '', since))
  })
})
