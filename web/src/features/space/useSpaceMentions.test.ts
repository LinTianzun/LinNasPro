import { describe, expect, it } from 'vitest'
import { ref } from 'vue'
import type { SpaceConversation, SpacePeerAccount } from '@/api/modules/space'
import { useSpaceMentions } from './useSpaceMentions'

function makeConv(members: Array<{ key: string; name: string; isMe: boolean }>) {
  return {
    id: 'c1', kind: 'group', title: '项目群', members,
    last: null, unread: 0, updated: 0,
  } as unknown as SpaceConversation
}

describe('@提及联想', () => {
  it('草稿末尾输入 @ 时展开会话成员候选', () => {
    const draft = ref('请 @')
    const conv = ref(makeConv([
      { key: 'id:me', name: '张三', isMe: true },
      { key: 'id:bob', name: '李四', isMe: false },
    ]))
    const accounts = ref<SpacePeerAccount[]>([])
    const m = useSpaceMentions({ draft, conv, accounts })
    expect(m.open.value).toBe(true)
    expect(m.candidates.value.map((c) => c.name)).toContain('所有人')
    expect(m.candidates.value.map((c) => c.name)).toContain('李四')
    expect(m.candidates.value.map((c) => c.name)).not.toContain('张三')
  })

  it('关键词过滤后 Enter 选中最匹配的成员', () => {
    const draft = ref('@李')
    const conv = ref(makeConv([{ key: 'id:bob', name: '李四', isMe: false }]))
    const accounts = ref<SpacePeerAccount[]>([])
    const m = useSpaceMentions({ draft, conv, accounts })
    expect(m.candidates.value[0].name).toBe('李四')
    expect(m.accept()).toBe(true)
    expect(draft.value).toBe('@李四 ')
    expect(m.open.value).toBe(false)
  })

  it('非末尾 @ 不展开，避免普通邮箱/正文误触发', () => {
    const draft = ref('发到 a@b.com 看下')
    const conv = ref(makeConv([{ key: 'id:bob', name: '李四', isMe: false }]))
    const accounts = ref<SpacePeerAccount[]>([])
    const m = useSpaceMentions({ draft, conv, accounts })
    expect(m.open.value).toBe(false)
  })
})
