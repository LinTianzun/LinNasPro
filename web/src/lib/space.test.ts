import { describe, expect, it } from 'vitest'
import type { SpaceAttachment, SpaceMessage } from '@/api/modules/space'
import { isImageAttachment, isMine, maxSeq, mergeMessages, newClientId, sourceLabel, unreadBadge } from './space'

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

describe('unreadBadge', () => {
  it('限制两位以上角标并隐藏空值', () => {
    expect(unreadBadge(0)).toBe('')
    expect(unreadBadge(8)).toBe('8')
    expect(unreadBadge(99)).toBe('99')
    expect(unreadBadge(100)).toBe('99+')
    expect(unreadBadge(Number.NaN)).toBe('')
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

describe('isMine', () => {
  it('按发送端设备 ID 判断左右分栏', () => {
    const mine = { ...msg(1), deviceId: 'did-a' }
    const other = { ...msg(2), deviceId: 'did-b' }
    expect(isMine(mine, 'did-a')).toBe(true)
    expect(isMine(other, 'did-a')).toBe(false)
  })

  it('没有设备标识的旧消息按对端处理', () => {
    expect(isMine(msg(1), 'did-a')).toBe(false)
  })
})

describe('sourceLabel', () => {
  it('平台与设备名组合展示', () => {
    expect(sourceLabel({ ...msg(1), platform: 'Android', deviceName: 'Pixel 7' })).toBe('Android · Pixel 7')
    expect(sourceLabel({ ...msg(1), platform: 'PC' })).toBe('PC')
    expect(sourceLabel(msg(1))).toBe('其他')
  })
})
