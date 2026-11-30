import { describe, expect, it } from 'vitest'
import { pickKeepPath, selectablePaths } from './dupSelection'

describe('pickKeepPath', () => {
  it('优先保留路径更长的文件', () => {
    const files = [{ path: '/lib1/t/backup/1.jpg' }, { path: '/lib1/t/backup/other/1.jpg' }]
    expect(pickKeepPath(files)).toBe('/lib1/t/backup/other/1.jpg')
  })

  it('长度相同时保留层级更深的路径', () => {
    const files = [{ path: '/lib1/ab/cdef.jpg' }, { path: '/lib1/a/bcd/ef.jpg' }]
    expect(pickKeepPath(files)).toBe('/lib1/a/bcd/ef.jpg')
  })

  it('忽略空路径,全部为空时返回空串', () => {
    expect(pickKeepPath([{ path: '' }, { path: '/lib1/a/1.jpg' }])).toBe('/lib1/a/1.jpg')
    expect(pickKeepPath([{ path: '' }])).toBe('')
    expect(pickKeepPath([])).toBe('')
  })
})

describe('selectablePaths', () => {
  it('排除保留项并去重', () => {
    const files = [
      { path: '/lib1/a/1.jpg' },
      { path: '/lib1/a/other/1.jpg' },
      { path: '/lib1/a/1.jpg' },
      { path: '' },
    ]
    expect(selectablePaths(files, '/lib1/a/other/1.jpg')).toEqual(['/lib1/a/1.jpg'])
  })

  it('保留项不在列表中时返回全部非空路径', () => {
    const files = [{ path: '/lib1/a/1.jpg' }, { path: '/lib1/a/2.jpg' }]
    expect(selectablePaths(files, '')).toEqual(['/lib1/a/1.jpg', '/lib1/a/2.jpg'])
  })
})
