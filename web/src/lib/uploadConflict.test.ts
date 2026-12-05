import { describe, expect, it } from 'vitest'
import { conflictNames, resolveUploadConflicts, splitExt, uniqueName, type ConflictMode } from './uploadConflict'

/** File 在 node 环境下可用(vitest 用 happy-dom),这里只需要 name。 */
const f = (name: string) => ({ file: new File(['x'], name), name })

describe('splitExt', () => {
  it('普通文件与多段扩展名', () => {
    expect(splitExt('a.txt')).toEqual({ base: 'a', ext: '.txt' })
    expect(splitExt('a.tar.gz')).toEqual({ base: 'a.tar', ext: '.gz' })
    expect(splitExt('无扩展名')).toEqual({ base: '无扩展名', ext: '' })
  })

  it('隐藏文件整体保留', () => {
    expect(splitExt('.env')).toEqual({ base: '.env', ext: '' })
  })
})

describe('uniqueName', () => {
  it('不冲突时原样返回', () => {
    expect(uniqueName('a.txt', new Set(['b.txt']))).toBe('a.txt')
  })

  it('与服务端同一套 base (n)ext', () => {
    expect(uniqueName('a.txt', new Set(['a.txt']))).toBe('a (1).txt')
    expect(uniqueName('a.txt', new Set(['a.txt', 'a (1).txt', 'a (2).txt']))).toBe('a (3).txt')
  })
})

describe('conflictNames', () => {
  it('已有文件与批内重名都算冲突', () => {
    expect(conflictNames(['a.txt', 'b.txt', 'b.txt'], ['a.txt'])).toEqual(['a.txt', 'b.txt'])
  })
})

describe('resolveUploadConflicts', () => {
  const existing = ['个人文档.txt']

  it('没冲突时全量保留', () => {
    const plan = resolveUploadConflicts([f('新文件.txt')], existing, 'rename')
    expect(plan.kept.map((k) => k.name)).toEqual(['新文件.txt'])
    expect(plan.conflicts).toEqual([])
  })

  it('rename:冲突改名且批内第二个同名继续往后编号', () => {
    const plan = resolveUploadConflicts([f('个人文档.txt'), f('个人文档.txt')], existing, 'rename')
    expect(plan.kept.map((k) => k.name)).toEqual(['个人文档 (1).txt', '个人文档 (2).txt'])
    expect(plan.renamed).toEqual([
      { from: '个人文档.txt', to: '个人文档 (1).txt' },
      { from: '个人文档.txt', to: '个人文档 (2).txt' },
    ])
  })

  it('skip:冲突的不上传', () => {
    const plan = resolveUploadConflicts([f('个人文档.txt'), f('新的.txt')], existing, 'skip')
    expect(plan.kept.map((k) => k.name)).toEqual(['新的.txt'])
    expect(plan.skipped).toEqual(['个人文档.txt'])
  })

  it('overwrite:保留原名覆盖', () => {
    const plan = resolveUploadConflicts([f('个人文档.txt')], existing, 'overwrite')
    expect(plan.kept.map((k) => k.name)).toEqual(['个人文档.txt'])
    expect(plan.renamed).toEqual([])
  })

  it('三种模式都基于同一份 taken,不会互相污染', () => {
    const modes: ConflictMode[] = ['rename', 'skip', 'overwrite']
    for (const m of modes) {
      expect(resolveUploadConflicts([f('个人文档.txt')], existing, m).conflicts).toEqual(['个人文档.txt'])
    }
  })
})
