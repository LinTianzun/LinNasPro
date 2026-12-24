// agg.ts 单元测试(Vitest):纯函数,不依赖 DOM / 接口。
import { describe, expect, it } from 'vitest'
import { aggActionList, dirOfRow, parentPath, pathInLib, type AggRow } from './agg'

function row(p: Partial<AggRow> = {}): AggRow {
  return { key: 'k', name: 'n', isDir: false, ...p }
}

describe('parentPath', () => {
  it('取父目录,根目录保持 /', () => {
    expect(parentPath('/a/b/c.txt')).toBe('/a/b')
    expect(parentPath('/a')).toBe('/')
    expect(parentPath('/')).toBe('/')
  })
  it('容忍反斜杠、重复分隔符与结尾斜杠', () => {
    expect(parentPath('\\a\\b\\c')).toBe('/a/b')
    expect(parentPath('//a//b//')).toBe('/a')
    expect(parentPath('a/b')).toBe('/a')
  })
})

describe('dirOfRow', () => {
  it('目录行取自身,文件行取父目录', () => {
    expect(dirOfRow(row({ isDir: true, path: '/家庭照片' }))).toBe('/家庭照片')
    expect(dirOfRow(row({ isDir: false, path: '/家庭照片/a.jpg' }))).toBe('/家庭照片')
  })
  it('缺 path 时落在根目录', () => {
    expect(dirOfRow(row())).toBe('/')
  })
})

describe('pathInLib', () => {
  it('剥掉 /libN 前缀', () => {
    expect(pathInLib('/lib1/家庭影音/a.mp4', 'lib1')).toBe('/家庭影音/a.mp4')
    expect(pathInLib('/lib1', 'lib1')).toBe('/')
  })
  it('不是本库路径时原样保留', () => {
    expect(pathInLib('/lib2/a', 'lib1')).toBe('/lib2/a')
    expect(pathInLib('家庭影音/b.mp4', 'lib1')).toBe('/家庭影音/b.mp4')
  })
})

describe('aggActionList', () => {
  it('收藏:有 lib 才给「定位」,总是可取消收藏', () => {
    expect(aggActionList('favorites', row({ lib: 'lib1' })).map((a) => a.key)).toEqual(['locate', 'unfav'])
    expect(aggActionList('favorites', row()).map((a) => a.key)).toEqual(['unfav'])
  })
  it('回收站:恢复 / 定位 / 彻底删除,彻底删除标红', () => {
    const acts = aggActionList('trash', row({ lib: 'lib1' }))
    expect(acts.map((a) => a.key)).toEqual(['restore', 'locate', 'purge'])
    expect(acts.find((a) => a.key === 'purge')?.danger).toBe(true)
  })
  it('合集:打开 / 管理 / 重命名 齐全,撤销标红并归入危险分组', () => {
    const acts = aggActionList('collections', row())
    expect(acts.map((a) => a.key)).toEqual(['open', 'manage', 'rename', 'cover', 'stats', 'copy', 'revoke'])
    expect(acts.find((a) => a.key === 'revoke')?.danger).toBe(true)
    expect(acts.find((a) => a.key === 'revoke')?.group).toBe('危险')
  })
  it('分享:有 url 时首项为打开分享页并复制链接,否则复制名称;含二维码与危险分组', () => {
    const withUrl = aggActionList('shares', row({ url: '/s/abc' }))
    expect(withUrl.map((a) => a.key)).toEqual(['open', 'copy', 'qr', 'edit', 'editlink', 'brand', 'stats', 'revoke'])
    expect(withUrl[0].label).toBe('打开分享页')
    expect(withUrl[1].label).toBe('复制链接')
    expect(withUrl.find((a) => a.key === 'revoke')?.danger).toBe(true)
    expect(withUrl.find((a) => a.key === 'revoke')?.group).toBe('危险')
    const noUrl = aggActionList('shares', row())
    expect(noUrl.map((a) => a.key)).toEqual(['copy', 'qr', 'edit', 'editlink', 'brand', 'stats', 'revoke'])
    expect(noUrl[0].label).toBe('复制名称')
  })
})
