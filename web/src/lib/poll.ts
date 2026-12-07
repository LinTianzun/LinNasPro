/**
 * 轮询退避（ PollBackoff ）：
 * - 页面隐藏（visibilityState === 'hidden'）时拉长间隔——后台标签页不必高频问状态；
 * - 连续失败指数退避（fast × 2^n，封顶 max）——服务端抖动 / 网络半断时不再每半秒空打；
 * - 一旦成功立即复位，恢复快节奏（进度条 / 任务中心实时性不牺牲）。
 *
 * 用法：每次循环末尾 `delay = backoff.next(hidden, ok)`，ok = 本次轮询是否成功拿到数据。
 */

export class PollBackoff {
  private failStreak = 0

  constructor(
    private readonly fast = 500,
    private readonly hidden = 3000,
    private readonly max = 30000,
  ) {}

  /** 本次轮询成功与否 → 返回下次等待毫秒数（至少 fast / hidden 一档）。 */
  next(hidden: boolean, ok: boolean): number {
    if (ok) {
      this.failStreak = 0
      return hidden ? this.hidden : this.fast
    }
    this.failStreak++
    const base = hidden ? this.hidden : this.fast
    return Math.min(this.max, base * 2 ** Math.min(this.failStreak, 6))
  }
}
