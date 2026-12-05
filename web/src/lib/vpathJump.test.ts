import { describe, expect, it } from 'vitest'
import { jumpVPath, parseJumpPath } from './vpathJump'

describe('parseJumpPath', () => {
  it('带库的全路径', () => {
    expect(parseJumpPath('/lib1/家庭影音/2024')).toEqual({ libId: 'lib1', path: '/家庭影音/2024' })
  })

  it('省略前导斜杠也能认', () => {
    expect(parseJumpPath('lib12/a')).toEqual({ libId: 'lib12', path: '/a' })
  })

  it('只有库时到库根', () => {
    expect(parseJumpPath('lib1')).toEqual({ libId: 'lib1', path: '/' })
    expect(parseJumpPath('/lib1/')).toEqual({ libId: 'lib1', path: '/' })
  })

  it('没写库时套用当前库', () => {
    expect(parseJumpPath('/家庭影音', 'lib3')).toEqual({ libId: 'lib3', path: '/家庭影音' })
    expect(parseJumpPath('家庭影音', 'lib3')).toEqual({ libId: 'lib3', path: '/家庭影音' })
  })

  it('反斜杠与重复分隔符归一', () => {
    expect(parseJumpPath('\\lib2\\\\照片\\')).toEqual({ libId: 'lib2', path: '/照片' })
  })

  it('空输入 / 非法库 / 越界 都返回 null', () => {
    expect(parseJumpPath('', 'lib1')).toBeNull()
    expect(parseJumpPath('   ')).toBeNull()
    expect(parseJumpPath('/家庭影音')).toBeNull()
    expect(parseJumpPath('/lib1/../lib2')).toBeNull()
    expect(parseJumpPath('/libX/a')).toBeNull()
  })
})

describe('jumpVPath', () => {
  it('拼出完整虚拟路径', () => {
    expect(jumpVPath({ libId: 'lib1', path: '/' })).toBe('/lib1')
    expect(jumpVPath({ libId: 'lib1', path: '/a/b' })).toBe('/lib1/a/b')
  })
})
