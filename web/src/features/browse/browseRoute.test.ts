import { describe, expect, it } from 'vitest'
import { dirQueryOf, libRoot, normalizeDirPath, sameQuery } from './browseRoute'

describe('文件浏览目录深链', () => {
  it('库根与三种路径写法都归一到当前库内', () => {
    expect(libRoot('lib1')).toBe('/lib1')
    expect(normalizeDirPath('lib1', '')).toBe('/lib1')
    expect(normalizeDirPath('lib1', 'lib1')).toBe('/lib1')
    expect(normalizeDirPath('lib1', '/lib1')).toBe('/lib1')
    expect(normalizeDirPath('lib1', '家庭照片')).toBe('/lib1/家庭照片')
    expect(normalizeDirPath('lib1', '/lib1/家庭照片/拜年')).toBe('/lib1/家庭照片/拜年')
    // 指向别的库时不把跨库路径写进深链
    expect(normalizeDirPath('lib1', '/lib2/照片')).toBe('/lib1/lib2/照片')
  })

  it('只接管 lib/path/scope/id,其它 query 原样保留', () => {
    const q = dirQueryOf({ scope: 'favorites', id: 'x', play: '/lib1/a.mp4', tab: 's' }, 'lib1', '/lib1/子目录')
    expect(q).toEqual({ play: '/lib1/a.mp4', tab: 's', lib: 'lib1', path: '/lib1/子目录' })
    expect(q.scope).toBeUndefined()
    expect(q.id).toBeUndefined()
  })

  it('库根不写 path,深链更短', () => {
    expect(dirQueryOf({}, 'lib1', '/lib1')).toEqual({ lib: 'lib1' })
  })

  it('sameQuery 忽略键顺序与空值写法', () => {
    expect(sameQuery({ lib: 'lib1', path: '/lib1/a' }, { path: '/lib1/a', lib: 'lib1' })).toBe(true)
    expect(sameQuery({ lib: 'lib1' }, { lib: 'lib1', path: '' })).toBe(true)
    expect(sameQuery({ lib: 'lib1' }, { lib: 'lib1', path: '/lib1/a' })).toBe(false)
  })
})
