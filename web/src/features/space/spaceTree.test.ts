import { describe, expect, it } from 'vitest'
import type { SpaceMessage } from '@/api/modules/space'
import { buildQuoteTree, countNodes, linearRecords, snippet } from './spaceTree'

function msg(seq: number, replyTo?: number, created = seq, text = `m${seq}`): SpaceMessage {
  return {
    seq,
    kind: 'text',
    text,
    sender: 'u',
    deviceName: 'PC',
    created,
    replyTo,
  }
}

describe('spaceTree', () => {
  it('snippet 去换行并截断', () => {
    expect(snippet('a\n b  c')).toBe('a b c')
    expect(snippet('x'.repeat(70), 10)).toBe(`${'x'.repeat(10)}…`)
  })

  it('按 replyTo 建父子关系并排序', () => {
    const t = buildQuoteTree([msg(3, 1, 3), msg(1, undefined, 1), msg(2, 1, 2)])
    expect(t.forest).toHaveLength(1)
    expect(t.forest[0].seq).toBe(1)
    expect(t.forest[0].children.map((c) => c.seq)).toEqual([2, 3])
  })

  it('focus 能取到祖先链与当前子树', () => {
    const t = buildQuoteTree([msg(1, undefined, 1), msg(2, 1, 2), msg(3, 2, 3), msg(4, 3, 4)], 3)
    expect(t.ancestors.map((n) => n.seq)).toEqual([1, 2])
    expect(t.current?.seq).toBe(3)
    expect(countNodes(t.current)).toBe(2)
  })

  it('孤儿 replyTo 视为根，不丢失消息', () => {
    const t = buildQuoteTree([msg(5, 99, 5), msg(6, 5, 6)])
    expect(t.forest).toHaveLength(1)
    expect(t.forest[0].seq).toBe(5)
    expect(t.forest[0].children[0].seq).toBe(6)
  })

  it('环形引用不会无限递归', () => {
    const t = buildQuoteTree([msg(1, 2, 1), msg(2, 1, 2)])
    expect(t.forest.length).toBeGreaterThan(0)
    expect(countNodes(t.forest[0])).toBeLessThanOrEqual(2)
  })

  it('linearRecords 按时间排序', () => {
    expect(linearRecords([msg(2, undefined, 20), msg(1, undefined, 10)]).map((m) => m.seq)).toEqual([1, 2])
  })
})
