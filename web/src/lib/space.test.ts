import { describe, expect, it } from 'vitest'
import type { SpaceAttachment, SpaceMessage } from '@/api/modules/space'
import { isImageAttachment, maxSeq, mergeMessages, newClientId } from './space'

function msg(seq: number, text = ''): SpaceMessage {
  return { seq, kind: 'text', text, sender: '', created: seq }
}

describe('mergeMessages', () => {
  it('按 seq 去重并升序排列', () => {
    const merged = mergeMessages([msg(2), msg(1)], [msg(3), msg(2, '新')])
    expect(merged.map((m) => m.seq)).toEqual([1, 2, 3])
    expect(merged[1].text).toBe('新')
  })

  it('空增量直接返回原数组引用', () => {
    const prev = [msg(1)]
    expect(mergeMessages(prev, [])).toBe(prev)
  })

  it('支持向前补历史', () => {
    const merged = mergeMessages([msg(10), msg(11)], [msg(8), msg(9)])
    expect(merged.map((m) => m.seq)).toEqual([8, 9, 10, 11])
  })
})

describe('maxSeq', () => {
  it('返回最大序号,空列表为 0', () => {
    expect(maxSeq([])).toBe(0)
    expect(maxSeq([msg(3), msg(9), msg(5)])).toBe(9)
  })
})

describe('isImageAttachment', () => {
  it('按 MIME 判断图片', () => {
    expect(isImageAttachment({ mime: 'image/png' } as SpaceAttachment)).toBe(true)
    expect(isImageAttachment({ mime: 'application/pdf' } as SpaceAttachment)).toBe(false)
  })
})

describe('newClientId', () => {
  it('连续两次生成不同值', () => {
    expect(newClientId()).not.toBe(newClientId())
  })
})
