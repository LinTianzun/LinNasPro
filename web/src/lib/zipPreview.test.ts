import { describe, expect, it } from 'vitest'
import { isArchiveName, isZipSelected, toggleZipSelection, zipFolderName, zipJoin, zipParent } from './zipPreview'

describe('isArchiveName', () => {
  it('识别支持的归档扩展名', () => {
    expect(isArchiveName('a.zip')).toBe(true)
    expect(isArchiveName('A.TAR')).toBe(true)
    expect(isArchiveName('a.tar.gz')).toBe(true)
    expect(isArchiveName('a.tgz')).toBe(true)
    expect(isArchiveName('a.gz')).toBe(true)
    expect(isArchiveName('a.rar')).toBe(false)
    expect(isArchiveName('a.txt')).toBe(false)
  })
})

describe('zipFolderName', () => {
  it('去掉 .zip 后缀并替换非法字符', () => {
    expect(zipFolderName('相册.zip')).toBe('相册')
    expect(zipFolderName('a:b*c?.ZIP')).toBe('a_b_c_')
  })
  it('去掉 tar / tar.gz / tgz / gz 后缀', () => {
    expect(zipFolderName('备份.tar')).toBe('备份')
    expect(zipFolderName('备份.tar.gz')).toBe('备份')
    expect(zipFolderName('备份.tgz')).toBe('备份')
    expect(zipFolderName('日志.txt.gz')).toBe('日志.txt')
  })
  it('空名与纯符号回退到默认名', () => {
    expect(zipFolderName('.zip')).toBe('解压结果')
    expect(zipFolderName('...zip')).toBe('解压结果')
  })
})

describe('zipJoin / zipParent', () => {
  it('拼接目录与条目名', () => {
    expect(zipJoin('', 'a.txt')).toBe('a.txt')
    expect(zipJoin('sub', 'b.txt')).toBe('sub/b.txt')
    expect(zipJoin('/sub/', '/b.txt')).toBe('sub/b.txt')
  })
  it('计算上级目录', () => {
    expect(zipParent('')).toBe('')
    expect(zipParent('sub')).toBe('')
    expect(zipParent('sub/deep')).toBe('sub')
  })
})

describe('isZipSelected / toggleZipSelection', () => {
  it('目录选择覆盖其下条目', () => {
    const sel = new Set(['sub/'])
    expect(isZipSelected('sub/', sel)).toBe(true)
    expect(isZipSelected('sub/a.txt', sel)).toBe(true)
    expect(isZipSelected('subway/a.txt', sel)).toBe(false)
  })

  it('选中目录时清理其下已单独勾选的子项', () => {
    const next = toggleZipSelection(new Set(['sub/a.txt']), 'sub/')
    expect([...next]).toEqual(['sub/'])
  })

  it('再次点击取消选择', () => {
    const next = toggleZipSelection(new Set(['sub/']), 'sub/')
    expect(next.size).toBe(0)
  })
})
