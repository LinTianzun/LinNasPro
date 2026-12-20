// 对话空间输入框的 @ 提及联想。
// 只在草稿末尾出现 `@xxx` 时展开候选；Enter/Tab 选中后把 `@名字 ` 插回草稿。
// 候选来自当前会话成员与 /api/space/peers 的账号名，无需服务端改表即可保留正文语义。
import { computed, ref, type Ref } from 'vue'
import type { SpaceConversation, SpacePeerAccount } from '@/api/modules/space'

export interface MentionCandidate {
  key: string
  name: string
  sub: string
}

function accountKeyOf(memberKey: string): string {
  const k = (memberKey || '').trim()
  if (!k.startsWith('dev:')) return k
  const rest = k.slice(4)
  const i = rest.lastIndexOf(':')
  return i >= 0 ? rest.slice(0, i) : rest
}

export function useSpaceMentions(deps: {
  draft: Ref<string>
  conv: Ref<SpaceConversation | null>
  accounts: Ref<SpacePeerAccount[]>
}) {
  const index = ref(0)
  /** 草稿末尾正在输入的 @token；null 表示没有在输入提及。 */
  const query = computed(() => {
    const m = deps.draft.value.match(/(^|\s)@([^\s@]*)$/)
    return m ? m[2] : null
  })

  const allCandidates = computed<MentionCandidate[]>(() => {
    const names = new Map<string, string>()
    for (const a of deps.accounts.value) names.set(a.key, a.name || a.key)
    const out: MentionCandidate[] = [{ key: 'all', name: '所有人', sub: '会话内全部成员' }]
    const seen = new Set<string>(['all'])
    for (const m of deps.conv.value?.members ?? []) {
      if (m.isMe) continue
      const key = accountKeyOf(m.key)
      const name = m.name || names.get(key) || m.key
      if (seen.has(name)) continue
      seen.add(name)
      out.push({ key: m.key, name, sub: '会话成员' })
    }
    for (const a of deps.accounts.value) {
      if (a.self) continue
      const name = a.name || a.key
      if (seen.has(name)) continue
      seen.add(name)
      out.push({ key: a.key, name, sub: `${a.devices?.length ?? 0} 台设备` })
    }
    return out
  })

  const candidates = computed(() => {
    const q = query.value
    if (q === null) return []
    const kw = q.trim().toLowerCase()
    if (!kw) return allCandidates.value.slice(0, 8)
    return allCandidates.value.filter((c) => c.name.toLowerCase().includes(kw)).slice(0, 8)
  })
  const open = computed(() => query.value !== null && candidates.value.length > 0)

  function move(delta: number): void {
    if (!candidates.value.length) return
    const n = candidates.value.length
    index.value = (index.value + delta + n) % n
  }

  /** 选中候选；没有匹配候选时把裸 token 原样保留，交给用户继续输入。 */
  function accept(): boolean {
    if (!open.value) return false
    const c = candidates.value[index.value] ?? candidates.value[0]
    deps.draft.value = deps.draft.value.replace(/@[^\s@]*$/, `@${c.name} `)
    index.value = 0
    return true
  }

  return { open, candidates, index, query, move, accept }
}
