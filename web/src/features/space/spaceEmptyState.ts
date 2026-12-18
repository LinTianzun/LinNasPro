// 对话空间「无会话引导」的纯逻辑:空态判定 + 空态文案。
// SpaceView.vue 已在模板内联实现(756-763 行,不动该文件);这里把判定与文案
// 收敛成纯函数,便于补单测、避免「还没有会话」与「还在加载」两种状态混淆。
export interface SpaceEmptyState {
  /** 是否真的没有任何会话(空列表):应显示「建会话」引导态而非孤立 spinner。 */
  noConversations: boolean
  icon: string
  title: string
  hint: string
}

/** 空态判定:加载完成且会话列表为空才进入「还没有会话」。 */
export function isSpaceEmpty(loading: boolean, conversationCount: number): boolean {
  return !loading && conversationCount === 0
}

/** 无会话时的引导文案(纯数据,不含组件依赖)。 */
export const SPACE_EMPTY_COPY = {
  icon: 'chat',
  title: '还没有会话',
  hint: '点左侧「新建」发起单聊或群聊。',
} as const

/** 组合入口:给定加载态与会话数,返回空态对象或 null(有会话时返回 null)。 */
export function spaceEmptyState(loading: boolean, conversationCount: number): SpaceEmptyState | null {
  if (!isSpaceEmpty(loading, conversationCount)) return null
  return { noConversations: true, ...SPACE_EMPTY_COPY }
}
