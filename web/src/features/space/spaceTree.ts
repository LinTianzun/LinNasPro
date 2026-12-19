// 引用树 / 合并记录的纯数据构建（一期纯前端，不动后端）。
// 输入是消息数组，每条消息用 replyTo 指向父消息 seq；输出可直接喂给查看器渲染。
import type { SpaceMessage } from '@/api/modules/space'

export interface TreeNode {
  seq: number
  msg: SpaceMessage
  children: TreeNode[]
  depth: number
}

export interface QuoteTree {
  /** 从根到当前消息的祖先链（不含当前消息）。 */
  ancestors: TreeNode[]
  /** 当前节点（含子树）。 */
  current: TreeNode | null
  /** 全量消息构建的森林（用于「引用树」总览）。 */
  forest: TreeNode[]
}

/** 文本摘要：与 UI 里的 messageSnippet 同口径，去掉换行、截断。 */
export function snippet(text: string, max = 60): string {
  const flat = (text || '').replace(/\s+/g, ' ').trim()
  return flat.length > max ? `${flat.slice(0, max)}…` : flat
}

/**
 * 构建引用关系。孤儿的 replyTo（父消息不在集合里）视为根；
 * 环（A→B→A）通过 visited 断开，避免无限递归。
 */
export function buildQuoteTree(messages: SpaceMessage[], focusSeq?: number): QuoteTree {
  const bySeq = new Map<number, SpaceMessage>()
  for (const m of messages) if (m.seq > 0) bySeq.set(m.seq, m)

  const childrenOf = new Map<number, number[]>()
  const roots: number[] = []
  for (const m of messages) {
    const parent = m.replyTo && m.replyTo > 0 && bySeq.has(m.replyTo) && m.replyTo !== m.seq ? m.replyTo : 0
    if (parent) {
      const arr = childrenOf.get(parent) ?? []
      arr.push(m.seq)
      childrenOf.set(parent, arr)
    } else {
      roots.push(m.seq)
    }
  }

  function node(seq: number, depth: number, seen: Set<number>): TreeNode {
    const msg = bySeq.get(seq)!
    const next = new Set(seen)
    next.add(seq)
    const kids = (childrenOf.get(seq) ?? [])
      .filter((k) => !next.has(k))
      .sort((a, b) => (bySeq.get(a)?.created ?? 0) - (bySeq.get(b)?.created ?? 0))
      .map((k) => node(k, depth + 1, next))
    return { seq, msg, children: kids, depth }
  }

  // 全部消息首尾相接成环时没有自然根：取最早的一条作根，并从原父的 children 摘除，
  // 保证消息不丢失也不重复出现。
  if (roots.length === 0 && messages.length > 0) {
    const earliest = messages.slice().sort((a, b) => a.created - b.created)[0].seq
    roots.push(earliest)
    const parentSeq = bySeq.get(earliest)?.replyTo
    if (parentSeq && childrenOf.has(parentSeq)) {
      childrenOf.set(parentSeq, (childrenOf.get(parentSeq) ?? []).filter((s) => s !== earliest))
    }
  }

  const forest = roots
    .sort((a, b) => (bySeq.get(a)?.created ?? 0) - (bySeq.get(b)?.created ?? 0))
    .map((r) => node(r, 0, new Set()))

  const all = new Map<number, TreeNode>()
  const walk = (n: TreeNode) => {
    all.set(n.seq, n)
    n.children.forEach(walk)
  }
  forest.forEach(walk)

  if (!focusSeq || !all.has(focusSeq)) return { ancestors: [], current: null, forest }

  const ancestors: TreeNode[] = []
  const visited = new Set<number>([focusSeq])
  let cur = bySeq.get(focusSeq)
  while (cur?.replyTo && !visited.has(cur.replyTo)) {
    const parent = all.get(cur.replyTo)
    if (!parent) break
    ancestors.unshift(parent)
    visited.add(cur.replyTo)
    cur = parent.msg
  }
  return { ancestors, current: all.get(focusSeq) ?? null, forest }
}

/** 统计树下节点数（含自身）。 */
export function countNodes(node: TreeNode | null): number {
  if (!node) return 0
  return 1 + node.children.reduce((n, c) => n + countNodes(c), 0)
}

/** 扁平化合并记录：按创建时间排序的线性消息列表。 */
export function linearRecords(messages: SpaceMessage[]): SpaceMessage[] {
  return messages.slice().sort((a, b) => a.created - b.created)
}
