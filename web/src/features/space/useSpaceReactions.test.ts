import { describe, expect, it } from 'vitest'
import { reactionsFromMessage, starredFromMessage, pinnedFromMessage, useSpaceReactions } from './useSpaceReactions'
import type { SpaceMessage } from '@/api/modules/space'

function msg(over: Partial<SpaceMessage> = {}): SpaceMessage {
  return {
    seq: 1, kind: 'text', text: 'hi', sender: 'a', created: 1, ...over,
  }
}

describe('useSpaceReactions', () => {
  it('表情回应切换与计数正确', () => {
    const r = useSpaceReactions()
    r.toggleReaction(1, '👍')
    expect(r.reactionEntries(1)).toEqual([{ emoji: '👍', count: 1, mine: true }])
    r.toggleReaction(1, '👍')
    expect(r.reactionEntries(1)).toEqual([])
  })

  it('不同消息/表情互不干扰', () => {
    const r = useSpaceReactions()
    r.toggleReaction(1, '👍')
    r.toggleReaction(1, '❤️')
    r.toggleReaction(2, '👍')
    expect(r.reactionEntries(1).map((e) => e.emoji)).toEqual(['👍', '❤️'])
    expect(r.reactionEntries(2)).toHaveLength(1)
  })

  it('收藏切换与只看收藏', () => {
    const r = useSpaceReactions()
    expect(r.toggleStar(3)).toBe(true)
    expect(r.isStarred(3)).toBe(true)
    expect(r.toggleStar(3)).toBe(false)
    expect(r.toggleStarOnly()).toBe(true)
  })

  it('置顶与重置', () => {
    const r = useSpaceReactions()
    r.pin(5)
    expect(r.pinnedSeq.value).toBe(5)
    expect(r.pinnedCount.value).toBe(1)
    r.reset()
    expect(r.pinnedSeq.value).toBe(0)
    expect(r.pinnedCount.value).toBe(0)
  })
})

describe('交互态从服务端消息字段派生', () => {
  it('表情条目 count 为设备数,mine 由本机设备判定', () => {
    const m = msg({ reactions: [
      { emoji: '👍', devices: ['dev-a', 'dev-b'] },
      { emoji: '🔥', devices: ['dev-x'] },
    ] })
    expect(reactionsFromMessage(m, 'dev-a')).toEqual([
      { emoji: '👍', count: 2, mine: true },
      { emoji: '🔥', count: 1, mine: false },
    ])
  })

  it('无表情字段返回空数组', () => {
    expect(reactionsFromMessage(msg(), 'dev-a')).toEqual([])
  })

  it('收藏与置顶直接读消息字段', () => {
    const m = msg({ starred: true, pinned: false })
    expect(starredFromMessage(m)).toBe(true)
    expect(pinnedFromMessage(m)).toBe(false)
    expect(starredFromMessage(msg())).toBe(false)
  })
})
