import { describe, expect, it } from 'vitest'
import {
  addRule,
  canonicalRules,
  normalizeRulePath,
  removeRule,
  sameRules,
  validateRule,
} from './libRules'

describe('normalizeRulePath', () => {
  it('统一斜杠并去掉首尾斜杠', () => {
    expect(normalizeRulePath('  U盘备份\\临时/  ')).toBe('U盘备份/临时')
    expect(normalizeRulePath('/照片//私密/')).toBe('照片/私密')
    expect(normalizeRulePath('')).toBe('')
    expect(normalizeRulePath(undefined as unknown as string)).toBe('')
  })
})

describe('validateRule', () => {
  it('接受正常的相对路径', () => {
    expect(validateRule('临时/下载', 'exclude', []).error).toBe('')
  })
  it('拒绝盘符与 UNC', () => {
    expect(validateRule('D:\\NAS', 'exclude', []).error).toContain('盘符')
    expect(validateRule('//server/share', 'exclude', []).error).toContain('盘符')
  })
  it('拒绝 ..', () => {
    expect(validateRule('a/../b', 'mediaHide', []).error).toContain('..')
  })
  it('拒绝重复项(大小写不敏感)', () => {
    expect(validateRule('Photos', 'mediaHide', ['photos']).error).toContain('媒体隐藏列表')
    expect(validateRule('U盘备份', 'exclude', ['U盘备份']).error).toContain('排除列表')
  })
  it('空输入不算错误', () => {
    expect(validateRule('   ', 'exclude', [])).toEqual({ error: '', value: '' })
  })
})

describe('canonicalRules', () => {
  it('祖先目录覆盖后代,并去重', () => {
    expect(canonicalRules(['照片/私密', '照片', '照片/2024', '音乐'])).toEqual(['照片', '音乐'])
    expect(canonicalRules(['a', 'A', '/a/'])).toEqual(['a'])
  })
  it('丢弃越界与空值', () => {
    expect(canonicalRules(['', '..', '../x', 'a/../b', 'D:/x', 'ok'])).toEqual(['ok'])
  })
})

describe('addRule / removeRule / sameRules', () => {
  it('添加时自动规整并返回新增项', () => {
    const r = addRule(['照片'], '照片/私密', 'mediaHide')
    expect(r.error).toBe('')
    expect(r.list).toEqual(['照片'])
    expect(r.added).toBe('照片/私密')
  })
  it('添加失败时列表不变', () => {
    const r = addRule(['照片'], '照片', 'exclude')
    expect(r.error).not.toBe('')
    expect(r.list).toEqual(['照片'])
    expect(r.added).toBe('')
  })
  it('删除大小写不敏感', () => {
    expect(removeRule(['Photos', '音乐'], 'photos')).toEqual(['音乐'])
  })
  it('sameRules 忽略顺序与大小写', () => {
    expect(sameRules(['a', 'b'], ['B', '/A/'])).toBe(true)
    expect(sameRules(['a'], ['a', 'b'])).toBe(false)
  })
})
