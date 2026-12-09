// 封面拼贴的请求治理:并发闸门 + 首屏预算。
// 背景:聚合_view 里有几十上百个目录卡,每张卡进入视口都会发一次 /api/ls 挑拼贴子项。
// 同一屏的卡可能一起触发 IO,瞬间几十个 ls 打满机械盘的随机 IO。这里把并发压到 4,
// 并限定一个页面生命周期内最多 12 张卡做拼贴——其余回退文件夹图标,不请求。

/** 同时进行的拼贴 ls 请求上限。 */
export const COLLAGE_CONCURRENCY = 4
/** 单次进入页面允许发起拼贴 ls 的卡片总数(首屏够用,再多只是噪音)。 */
export const COLLAGE_BUDGET = 12

export interface Limiter {
  run<T>(task: () => Promise<T>): Promise<T>
  /** 当前在飞的任务数,便于测试与观测。 */
  active(): number
}

/**
 * 有界并发调度:超过上限的任务排队,前一个结束才放行下一个。
 * 与 p-limit 的区别是不引依赖,且失败也一定释放槽位。
 */
export function createLimiter(max: number): Limiter {
  if (max < 1) throw new Error('并发上限至少为 1')
  let running = 0
  const waiters: Array<() => void> = []
  const release = (): void => {
    running--
    waiters.shift()?.()
  }
  return {
    active: () => running,
    async run<T>(task: () => Promise<T>): Promise<T> {
      if (running >= max) await new Promise<void>((resolve) => waiters.push(resolve))
      running++
      try {
        return await task()
      } finally {
        release()
      }
    },
  }
}

/**
 * 突发预算:limit 用尽后暂停放行,reset 后重新计数。
 * 用于「首屏最多 12 张做拼贴,但滚到下面的卡仍可加载」——
 * 纯一次性预算会让第 13 张以后永远只有图标。
 */
export function createBudget(limit: number): { trySpend: () => boolean; used: () => number; reset: () => void } {
  let spent = 0
  return {
    used: () => spent,
    reset: () => { spent = 0 },
    trySpend: () => {
      if (spent >= limit) return false
      spent++
      return true
    },
  }
}
