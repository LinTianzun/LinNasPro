// 表情回应 / 收藏 / 置顶 / 只看收藏。
// 交互态持久化在服务端 space.db,由消息真实字段派生;本文件的 hooks 仅保留
// 纯内存的 toggle 逻辑供单测与离线回退,主流程用下方 *FromMessage 派生函数。
import { computed, ref } from 'vue'
import type { SpaceMessage, SpaceReaction } from '@/api/modules/space'
import type { ReactionEntry } from './spaceMessageTypes'

export const QUICK_EMOJIS = ['👍', '❤️', '🔥', '😂'] as const

/** 从消息真实字段派生表情条目:count=回应设备数,mine=本机是否回应过。 */
export function reactionsFromMessage(msg: SpaceMessage, myDeviceId: string): ReactionEntry[] {
  const rows: SpaceReaction[] = msg.reactions ?? []
  const out: ReactionEntry[] = []
  for (const row of rows) {
    if (!row.emoji || !row.devices?.length) continue
    const mine = !!myDeviceId && row.devices.includes(myDeviceId)
    out.push({ emoji: row.emoji, count: row.devices.length, mine })
  }
  return out
}

/** 从消息真实字段判断是否被本机收藏。 */
export function starredFromMessage(msg: SpaceMessage): boolean {
  return !!msg.starred
}

/** 从消息真实字段判断该消息是否是会话置顶项。 */
export function pinnedFromMessage(msg: SpaceMessage): boolean {
  return !!msg.pinned
}

export interface ReactionState {
  /** seq -> emoji -> 是否已点（我点的） */
  mine: Record<number, Record<string, boolean>>
  /** seq -> emoji -> 计数（含自己，纯前端从 0/1 起算） */
  counts: Record<number, Record<string, number>>
}

export function useSpaceReactions() {
  const reactions = ref<ReactionState>({ mine: {}, counts: {} })
  const starred = ref<Set<number>>(new Set())
  const pinnedSeq = ref<number>(0)
  const starOnly = ref(false)

  function toggleReaction(seq: number, emoji: string): void {
    const state = reactions.value
    const rowMine = state.mine[seq] ?? {}
    const rowCounts = state.counts[seq] ?? {}
    const had = !!rowMine[emoji]
    rowMine[emoji] = !had
    const next = (rowCounts[emoji] ?? (had ? 1 : 0)) + (had ? -1 : 1)
    if (next <= 0) delete rowCounts[emoji]
    else rowCounts[emoji] = next
    state.mine[seq] = rowMine
    state.counts[seq] = rowCounts
  }

  function reactionEntries(seq: number): Array<{ emoji: string; count: number; mine: boolean }> {
    const row = reactions.value.counts[seq] ?? {}
    return Object.keys(row)
      .filter((e) => row[e] > 0)
      .map((emoji) => ({ emoji, count: row[emoji], mine: !!reactions.value.mine[seq]?.[emoji] }))
  }

  function toggleStar(seq: number): boolean {
    const next = new Set(starred.value)
    const on = !next.has(seq)
    if (on) next.add(seq)
    else next.delete(seq)
    starred.value = next
    return on
  }

  function isStarred(seq: number): boolean {
    return starred.value.has(seq)
  }

  function pin(seq: number): void {
    pinnedSeq.value = seq
  }

  function unpin(): void {
    pinnedSeq.value = 0
  }

  function toggleStarOnly(): boolean {
    starOnly.value = !starOnly.value
    return starOnly.value
  }

  /** 清理与会话绑定的一次性状态；切会话时调用，避免串会话。 */
  function reset(): void {
    reactions.value = { mine: {}, counts: {} }
    starred.value = new Set()
    pinnedSeq.value = 0
    starOnly.value = false
  }

  const pinnedCount = computed(() => (pinnedSeq.value > 0 ? 1 : 0))

  return {
    reactions,
    starred,
    pinnedSeq,
    starOnly,
    pinnedCount,
    toggleReaction,
    reactionEntries,
    toggleStar,
    isStarred,
    pin,
    unpin,
    toggleStarOnly,
    reset,
  }
}
