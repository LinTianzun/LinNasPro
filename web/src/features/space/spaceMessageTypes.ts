// 对话空间消息行的共享类型（避免 SpaceView ↔ SpaceMessageRow 循环 import）。
export interface ReactionEntry {
  emoji: string
  count: number
  mine: boolean
}
