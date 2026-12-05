import { describe, expect, it } from 'vitest'
import { RECENT_MAX, formatAgo, parseRecent, pushRecent, recentLabel, type RecentDir } from './recentDirs'

const dir = (vpath: string, name = '', libName = '家庭影音'): Omit<RecentDir, 'at'> => ({
  vpath,
  libId: vpath.split('/')[1] ?? 'lib1',
  libName,
  name,
})

describe('pushRecent', () => {
  it('新的排最前,重复的只更新时间', () => {
    let list = pushRecent([], dir('/lib1', ''), 100)
    list = pushRecent(list, dir('/lib1/家庭影音', '家庭影音'), 200)
    expect(list.map((r) => r.vpath)).toEqual(['/lib1/家庭影音', '/lib1'])
    list = pushRecent(list, dir('/lib1', ''), 300)
    expect(list.map((r) => r.vpath)).toEqual(['/lib1', '/lib1/家庭影音'])
    expect(list[0].at).toBe(300)
  })

  it('超过上限截断', () => {
    let list: RecentDir[] = []
    for (let i = 0; i < RECENT_MAX + 3; i++) list = pushRecent(list, dir(`/lib1/d${i}`), i)
    expect(list).toHaveLength(RECENT_MAX)
    expect(list[0].vpath).toBe(`/lib1/d${RECENT_MAX + 2}`)
  })

  it('空 vpath 直接忽略', () => {
    expect(pushRecent([], dir('', ''), 1)).toEqual([])
  })
})

describe('parseRecent', () => {
  it('坏数据当空列表', () => {
    expect(parseRecent(null)).toEqual([])
    expect(parseRecent('not json')).toEqual([])
    expect(parseRecent('{}')).toEqual([])
  })

  it('过滤缺字段的条目并补默认值', () => {
    const raw = JSON.stringify([
      { vpath: '/lib1/a', libId: 'lib1', at: 1 },
      { vpath: '/lib1/b', at: 2 },
      { nope: true },
    ])
    expect(parseRecent(raw)).toEqual([
      { vpath: '/lib1/a', libId: 'lib1', libName: '', name: '', at: 1 },
    ])
  })
})

describe('recentLabel', () => {
  it('库内目录带库名,库根只显示库名', () => {
    expect(recentLabel({ ...dir('/lib1/a', 'a'), at: 1 })).toBe('家庭影音 / a')
    expect(recentLabel({ ...dir('/lib1', ''), at: 1 })).toBe('家庭影音')
  })
})

describe('formatAgo', () => {
  const now = new Date('2026-12-03T12:00:00+08:00').getTime()
  it('分档', () => {
    expect(formatAgo(now - 10_000, now)).toBe('刚刚')
    expect(formatAgo(now - 5 * 60_000, now)).toBe('5 分钟前')
    expect(formatAgo(now - 3 * 3600_000, now)).toBe('3 小时前')
    expect(formatAgo(now - 30 * 3600_000, now)).toBe('昨天')
    expect(formatAgo(new Date('2026-11-20T09:00:00+08:00').getTime(), now)).toBe('11-20')
  })
})
