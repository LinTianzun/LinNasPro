import { describe, expect, it } from 'vitest'
import { SPACE_EMPTY_COPY, isSpaceEmpty, spaceEmptyState } from './spaceEmptyState'

describe('spaceEmptyState (无会话引导判定)', () => {
  it('加载完成且无会话 → 空态', () => {
    expect(isSpaceEmpty(false, 0)).toBe(true)
    expect(spaceEmptyState(false, 0)).toMatchObject({ noConversations: true, title: '还没有会话' })
  })

  it('仍在加载时不显示「还没有会话」,避免孤立 spinner 冒充空态', () => {
    expect(isSpaceEmpty(true, 0)).toBe(false)
    expect(spaceEmptyState(true, 0)).toBeNull()
  })

  it('有会话时永远不是空态', () => {
    expect(isSpaceEmpty(false, 3)).toBe(false)
    expect(spaceEmptyState(false, 3)).toBeNull()
  })

  it('空态文案与 SpaceView 渲染契约一致', () => {
    expect(SPACE_EMPTY_COPY).toEqual({
      icon: 'chat',
      title: '还没有会话',
      hint: '点左侧「新建」发起单聊或群聊。',
    })
  })
})
