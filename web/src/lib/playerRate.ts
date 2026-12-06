// 播放倍速预设与步进(纯函数,R21)。
// 唯一数据源:菜单渲染与 `[` / `]` 快捷键共用这里,避免两套体系产出菜单外的值。
// 方案 §2.4 V5:旧实现用裸算术 ±0.25 会产出 0.5 / 1.75 / 2.25 / 2.75。

/** 倍速菜单预设,按从慢到快排列。边界为 0.75 ~ 3,与播放器菜单完全一致。 */
export const SPEEDS = [0.75, 1, 1.25, 1.5, 2, 3] as const

/** 步进方向:-1 更慢,+1 更快。 */
export type RateDir = -1 | 1

/** 当前倍速的下界(预设首项)。 */
export const MIN_RATE: number = SPEEDS[0]
/** 当前倍速的上界(预设末项)。 */
export const MAX_RATE: number = SPEEDS[SPEEDS.length - 1]

/** 夹取到合法倍速区间;非法数值(NaN / Infinity)回退为 1×。 */
export function clampRate(value: number): number {
  if (!Number.isFinite(value)) return 1
  if (value <= MIN_RATE) return MIN_RATE
  if (value >= MAX_RATE) return MAX_RATE
  return value
}

/**
 * 在预设内步进一格。
 * - 当前值恰好命中预设:前/后移动一项,到边界保持不变。
 * - 当前值不在预设(历史进度 / 外部写入):向 dir 方向找最近的预设;找不到则夹取边界。
 */
export function stepRate(current: number, dir: RateDir): number {
  const value = clampRate(current)
  const exact = SPEEDS.findIndex((s) => s === value)
  if (exact >= 0) {
    const next = exact + dir
    if (next < 0 || next >= SPEEDS.length) return value
    return SPEEDS[next]
  }
  if (dir > 0) return SPEEDS.find((s) => s > value) ?? MAX_RATE
  for (let i = SPEEDS.length - 1; i >= 0; i--) {
    if (SPEEDS[i] < value) return SPEEDS[i]
  }
  return MIN_RATE
}

/** 判断一个值是否正好是菜单里的预设(用于菜单高亮与测试)。 */
export function isPresetRate(value: number): boolean {
  return SPEEDS.some((s) => s === value)
}
