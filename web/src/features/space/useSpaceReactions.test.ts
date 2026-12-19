import { describe, expect, it } from 'vitest'
import { useSpaceReactions } from './useSpaceReactions'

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
