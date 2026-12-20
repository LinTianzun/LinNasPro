// 视频播放器浮层状态机(R18):同一时刻只允许一个浮层打开。
// 把「互斥」这件事做成纯函数,便于 Vitest 覆盖,也避免 PlayerModal 里散落 if 判断。

// `exttools` 是「更多」面板里的外置工具子菜单(E04):它和 quality / filter 一样
// 是二级页,必须走同一处互斥状态机,不能靠面板内部自己开合。
export type PlayerMenu =
  | 'rate'
  | 'ep'
  | 'sub'
  | 'more'
  | 'help'
  | 'quality'
  | 'filter'
  | 'exttools'
  | null

/** 点击同一个入口关闭,点击另一个入口切换到它(自动关掉原来的)。 */
export function toggleMenu(current: PlayerMenu, next: Exclude<PlayerMenu, null>): PlayerMenu {
  return current === next ? null : next
}

/** 任意关闭入口(点空白 / Esc / 执行完菜单动作)。 */
export function closeMenu(): PlayerMenu {
  return null
}

/**
 * 打开外置工具入口时是否可点(E04):必须真的在播某个文件,否则服务端拿不到 vpath,
 * 激活一定会被拒。不可点时菜单项保持可见但置灰——解释原因比直接藏起来更容易理解。
 */
export function canOpenExternalTools(state: { vpath?: string; playing?: boolean }): boolean {
  return !!state.vpath && state.playing !== false
}

/**
 * 不可点时的说明:按原因分流,别一律写「不可用」。
 * 有文件但没在播(暂停也算在播)与完全没文件是两回事,提示不同。
 */
export function externalToolsDisabledHint(state: { vpath?: string; playing?: boolean }): string {
  if (canOpenExternalTools(state)) return ''
  if (!state.vpath) return '先在文件列表里播放一个视频,才能交给外置工具'
  return '视频还没开始播放,稍等片刻再打开'
}
