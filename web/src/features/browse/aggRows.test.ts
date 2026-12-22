import { describe, expect, it } from 'vitest'
import {
  AGG_EMPTY,
  aggEmptyCopy,
  aggRowKind,
  collapseMissing,
  filterAggRows,
  filterCollectionRows,
  sortAggRows,
  sortTrashRows,
  type AggRowLike,
} from './aggRows'

const row = (name: string, isDir: boolean, size?: number, time?: number): AggRowLike => ({
  name,
  isDir,
  size,
  time,
})

describe('sortAggRows', () => {
  const rows = [row('b.txt', false, 20, 200), row('目录', true), row('a.txt', false, 10, 100)]

  it('文件夹永远排在文件前面', () => {
    expect(sortAggRows(rows, 'name', 'asc').map((r) => r.name)).toEqual(['目录', 'a.txt', 'b.txt'])
    expect(sortAggRows(rows, 'size', 'asc')[0].name).toBe('目录')
  })

  it('按名称时中文与英文都不炸,方向可反转', () => {
    const asc = sortAggRows(rows, 'name', 'asc').map((r) => r.name)
    const desc = sortAggRows(rows, 'name', 'desc').map((r) => r.name)
    expect(asc.slice(1)).toEqual(['a.txt', 'b.txt'])
    expect(desc.slice(1)).toEqual(['b.txt', 'a.txt'])
  })

  it('按大小/时间排序把缺省值当 0', () => {
    const bySize = sortAggRows([...rows, row('空文件.txt', false)], 'size', 'asc')
    expect(bySize.map((r) => r.name)).toEqual(['目录', '空文件.txt', 'a.txt', 'b.txt'])
    const byTime = sortAggRows(rows, 'time', 'desc')
    expect(byTime.map((r) => r.name)).toEqual(['目录', 'b.txt', 'a.txt'])
  })

  it('不改动入参数组', () => {
    const input = rows.slice()
    sortAggRows(input, 'size', 'desc')
    expect(input.map((r) => r.name)).toEqual(rows.map((r) => r.name))
  })
})

describe('sortTrashRows', () => {
  const rows = [row('b.txt', false, 20, 200), row('目录', true), row('a.txt', false, 10, 100)]

  it('按删除时间/大小/名称排序时不强制文件夹置顶', () => {
    expect(sortTrashRows(rows, 'time', 'desc').map((r) => r.name)).toEqual(['b.txt', 'a.txt', '目录'])
    expect(sortTrashRows(rows, 'size', 'desc').map((r) => r.name)).toEqual(['b.txt', 'a.txt', '目录'])
    const byName = sortTrashRows(rows, 'name', 'asc').map((r) => r.name)
    expect(byName.indexOf('a.txt')).toBeLessThan(byName.indexOf('b.txt'))
    expect(sortTrashRows(rows, 'name', 'desc').map((r) => r.name)).toEqual(byName.slice().reverse())
  })

  it('不改动入参数组', () => {
    const input = rows.slice()
    sortTrashRows(input, 'time', 'asc')
    expect(input.map((r) => r.name)).toEqual(rows.map((r) => r.name))
  })
})

describe('filterAggRows', () => {
  const rows: AggRowLike[] = [
    { name: '假日.mp4', isDir: false, kind: 'video', size: 10 },
    { name: '笔记.md', isDir: false, kind: 'doc', size: 2 },
    { name: '照片集', isDir: true, path: '/lib1/照片集' },
  ]

  it('目录优先判为 folder，服务端 kind 优先于扩展名', () => {
    expect(aggRowKind(rows[0])).toBe('video')
    expect(aggRowKind(rows[2])).toBe('folder')
    expect(aggRowKind({ name: 'x.bin', isDir: false, kind: 'surprise' })).toBe('other')
  })

  it('按类型筛选', () => {
    expect(filterAggRows(rows, 'video', '').map((r) => r.name)).toEqual(['假日.mp4'])
    expect(filterAggRows(rows, 'folder', '').map((r) => r.name)).toEqual(['照片集'])
  })

  it('关键词同时匹配名称与路径，且不改入参', () => {
    expect(filterAggRows(rows, 'all', 'lib1').map((r) => r.name)).toEqual(['照片集'])
    expect(filterAggRows(rows, 'all', '假日').map((r) => r.name)).toEqual(['假日.mp4'])
    expect(rows).toHaveLength(3)
  })

  it('合集行的关键词也能命中条目路径', () => {
    const collection = { name: '家庭照片', isDir: true, lines: ['/lib1/secret-report.pdf'] }
    expect(filterAggRows([collection], 'all', 'secret').map((r) => r.name)).toEqual(['家庭照片'])
  })
})

describe('collapseMissing', () => {
  it('把失效行折叠到独立集合，主列表只留有效行', () => {
    const rows: AggRowLike[] = [
      { name: 'ok.txt', isDir: false },
      { name: 'gone.txt', isDir: false, missing: true, size: 1 },
    ]
    const { shown, missing } = collapseMissing(rows)
    expect(shown.map((r) => r.name)).toEqual(['ok.txt'])
    expect(missing.map((r) => r.name)).toEqual(['gone.txt'])
    expect(rows).toHaveLength(2)
  })
})

describe('aggEmptyCopy', () => {
  it('四个范围各有自己的标题', () => {
    for (const scope of Object.keys(AGG_EMPTY) as Array<keyof typeof AGG_EMPTY>) {
      expect(aggEmptyCopy(scope).title).toBe(AGG_EMPTY[scope].title)
    }
    expect(new Set(Object.values(AGG_EMPTY).map((v) => v.title)).size).toBe(4)
  })

  it('scope 为空或未知时给兜底文案', () => {
    expect(aggEmptyCopy(null).title).toBe('这个范围还没有内容')
    expect(aggEmptyCopy('nope').hint).toContain('换个范围')
  })
})

describe('filterCollectionRows(合集按内含条目类型筛选)', () => {
  const coll = (id: string, entries: { vpath: string; isDir: boolean; name?: string; missing?: boolean }[]) => ({
    key: id,
    name: id,
    isDir: true,
    lines: entries.map((e) => e.vpath),
    collEntries: entries,
  })
  const rows = [
    coll('空合集', []),
    coll('旅行照片', [{ vpath: '/lib1/a.mp4', isDir: false, name: 'a.mp4' }]),
    coll('周末片单', [
      { vpath: '/lib1/b.gif', isDir: false, name: 'b.gif' },
      { vpath: '/lib1/anime', isDir: true, name: 'anime' },
      { vpath: '/lib1/gone.mp4', isDir: false, name: 'gone.mp4', missing: true },
    ]),
  ]

  it('类型键按「合集里含有该类条目」解释:文件夹→含文件夹,视频→含视频,图片→含图片', () => {
    expect(filterCollectionRows(rows, 'video', '').map((r) => r.key)).toEqual(['旅行照片'])
    expect(filterCollectionRows(rows, 'image', '').map((r) => r.key)).toEqual(['周末片单'])
    expect(filterCollectionRows(rows, 'folder', '').map((r) => r.key)).toEqual(['周末片单'])
    expect(filterCollectionRows(rows, 'audio', '').map((r) => r.key)).toEqual([])
  })

  it('失效条目不参与类型命中,关键词仍可命合集名与条目路径', () => {
    // 失效 mp4 不应让「周末片单」出现在视频筛选里;但关键词 /lib1/gone 能搜到它。
    expect(filterCollectionRows(rows, 'video', '').map((r) => r.key)).not.toContain('周末片单')
    expect(filterCollectionRows(rows, 'all', 'gone').map((r) => r.key)).toEqual(['周末片单'])
    expect(filterCollectionRows(rows, 'all', '旅行').map((r) => r.key)).toEqual(['旅行照片'])
  })
})
