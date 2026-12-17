// 视频播放器浮层状态机(R18):同一时刻只允许一个浮层打开。
// 把「互斥」这件事做成纯函数,便于 Vitest 覆盖,也避免 PlayerModal 里散落 if 判断。

export type PlayerMenu = 'rate' | 'ep' | 'sub' | 'more' | 'help' | 'quality' | 'filter' | null

/** 点击同一个入口关闭,点击另一个入口切换到它(自动关掉原来的)。 */
export function toggleMenu(current: PlayerMenu, next: Exclude<PlayerMenu, null>): PlayerMenu {
  return current === next ? null : next
}

/** 任意关闭入口(点空白 / Esc / 执行完菜单动作)。 */
export function closeMenu(): PlayerMenu {
  return null
}
