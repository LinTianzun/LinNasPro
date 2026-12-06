// R20 进度条悬停预览的纯函数:把指针横坐标换算成 seek 时间与定位比例。
// 抽成纯函数便于 Vitest 覆盖边界(0 / duration / 越界),组件只负责防抖与请求生命周期。

/** 进度条轨道的水平矩形(只需 left 与 width)。 */
export interface SeekTrackRect {
  left: number
  width: number
}

/** 把任意数值夹到 [0,1];NaN/Inf 一律视为 0。 */
export function seekClamp01(v: number): number {
  if (!Number.isFinite(v)) return 0
  return v < 0 ? 0 : v > 1 ? 1 : v
}

/**
 * 指针在轨道内的位置比例(0..1)。轨道宽度为 0 或非法时返回 0,
 * 避免除零产生 Infinity 让 tooltip 飞出屏幕。
 */
export function seekPreviewRatio(clientX: number, rect: SeekTrackRect): number {
  if (!Number.isFinite(clientX) || !Number.isFinite(rect.left) || !(rect.width > 0)) return 0
  return seekClamp01((clientX - rect.left) / rect.width)
}

/**
 * 按指针位置映射出悬停预览时间点(秒):最左 0、最右 duration,越界夹取。
 * duration 非法(0 / NaN / 负数)或轨道无效时返回 0 秒。
 */
export function seekPreviewTime(clientX: number, rect: SeekTrackRect, duration: number): number {
  if (!Number.isFinite(duration) || duration <= 0) return 0
  return seekPreviewRatio(clientX, rect) * duration
}
