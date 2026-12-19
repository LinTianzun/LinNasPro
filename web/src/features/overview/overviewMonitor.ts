// 总览「系统监控」的时序采样与 SVG 折线路径(纯函数,便于单测)。
// 只做数值搬运与坐标映射,不在这里造数据:每个采样点都来自 /api/overview 的真实字段。

/** 保留最近 24 次采样(5 秒一次 ≈ 最近 2 分钟)。 */
export const MON_HIST = 24

/** 追加一个采样点;非法值按 0 处理,超出窗口丢弃最旧的一条。 */
export function pushSample(arr: number[], v: number, max = MON_HIST): void {
  arr.push(Number.isFinite(v) ? Math.max(0, v) : 0)
  while (arr.length > max) arr.shift()
}

const SPARK_W = 100
const SPARK_H = 40

function sparkPath(arr: number[], max: number, close: boolean): string {
  if (arr.length < 2) return ''
  const top = Math.max(1, max)
  const step = SPARK_W / (arr.length - 1)
  let d = arr
    .map((v, i) => {
      const clamped = Math.max(0, Math.min(v, top))
      const y = SPARK_H - (clamped / top) * SPARK_H
      return `${i === 0 ? 'M' : 'L'}${(i * step).toFixed(1)},${y.toFixed(1)}`
    })
    .join(' ')
  if (close) d += ` L${SPARK_W},${SPARK_H} L0,${SPARK_H} Z`
  return d
}

/** 折线 path(viewBox 100×40,上方=高值)。少于 2 个点返回空串,由模板显示「采样中」。 */
export function sparkLine(arr: number[], max = 100): string {
  return sparkPath(arr, max, false)
}

/** 面积 path(折线 + 下底线闭合)。 */
export function sparkArea(arr: number[], max = 100): string {
  return sparkPath(arr, max, true)
}

/** 网络折线共用的纵轴上限:至少 1 KB/s,跟随窗口内峰值,避免小流量被压成直线。 */
export function netScale(up: number[], down: number[], min = 1024): number {
  return Math.max(min, ...up, ...down)
}
