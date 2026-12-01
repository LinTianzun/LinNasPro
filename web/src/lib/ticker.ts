// 可启停的定时器 —— 组件里裸调 setInterval 会带来两个问题:
// ① 组件卸载后定时器仍在跑(每进一次页面再挂一个,长时间使用会累积多个并行定时器);
// ② 需要「按条件才跑」时只能让回调空转。
// 这里把「启停 + 幂等」封成小对象,由调用方在 watch / onUnmounted 里管生命周期。

export const TICKER_DEFAULT_MS = 1000

export interface Ticker {
  /** 开始周期回调;已启动时不会叠加第二个定时器。 */
  start(): void
  /** 停止周期回调;未启动时无副作用,可重复调用。 */
  stop(): void
  /** 当前是否在跑(便于测试与调试)。 */
  readonly running: boolean
}

/**
 * 创建周期回调。`everyMs` 默认 1000ms。
 * 注意:这里不自动清理,调用方必须在组件卸载时调用 `stop()`
 * (或使用 `useTickerLifecycle` 之类的封装)。
 */
export function createTicker(onTick: () => void, everyMs = TICKER_DEFAULT_MS): Ticker {
  let handle: ReturnType<typeof setInterval> | null = null
  return {
    start(): void {
      if (handle !== null) return
      handle = setInterval(onTick, everyMs)
    },
    stop(): void {
      if (handle === null) return
      clearInterval(handle)
      handle = null
    },
    get running(): boolean {
      return handle !== null
    },
  }
}