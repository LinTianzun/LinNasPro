// 数字滚动缓动(LnCountUp.vue 用):ease-out cubic 插值,按进度 t∈[0,1] 取整。
// 抽出为纯函数便于单测;reduced-motion / 动画时序在组件内处理。

/** ease-out cubic:起步快、末段缓。t 钳制到 [0,1] 由调用方负责。 */
export function easeOutCubic(t: number): number {
  return 1 - Math.pow(1 - t, 3)
}

/** 从 from 缓动到 to 在进度 t 处的显示值(四舍五入取整)。 */
export function interpolateCount(from: number, to: number, t: number): number {
  return Math.round(from + (to - from) * easeOutCubic(t))
}
