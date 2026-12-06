// 图片查看器的手势/变换纯逻辑(R13/R16):缩放锚点、平移、旋转、适应窗口、滑动切图判定。
// 全部是无副作用函数,便于 Vitest 覆盖「双指缩放锚点」这类容易算错的部分。
// 坐标约定:point 为触点/指针相对舞台中心的屏幕坐标(transform-origin 为元素中心)。

export interface Transform {
  scale: number
  tx: number
  ty: number
  rotation: number
}

export const MIN_SCALE = 0.2
export const MAX_SCALE = 6
export const ROTATE_STEP = 90

/** 夹取缩放区间;非法值回退 1×。 */
export function clampScale(value: number): number {
  if (!Number.isFinite(value)) return 1
  if (value <= MIN_SCALE) return MIN_SCALE
  if (value >= MAX_SCALE) return MAX_SCALE
  return value
}

/** 恢复默认视图(「适应窗口」按钮语义)。 */
export function fitTransform(): Transform {
  return { scale: 1, tx: 0, ty: 0, rotation: 0 }
}

/**
 * 以 point 为锚点缩放:变换后 point 下的图像像素保持不动。
 * 屏幕映射为 `center + translate + R*S*local`,故 translate' = p - (p - translate) * ratio。
 * 由于 R 只旋转方向、不改变长度,该式在任意旋转角下都成立。
 */
export function zoomAt(t: Transform, factor: number, point: { x: number; y: number }): Transform {
  const nextScale = clampScale(t.scale * factor)
  const ratio = nextScale / t.scale
  return {
    scale: nextScale,
    tx: point.x - (point.x - t.tx) * ratio,
    ty: point.y - (point.y - t.ty) * ratio,
    rotation: t.rotation,
  }
}

/** 平移(屏幕坐标增量)。 */
export function panBy(t: Transform, dx: number, dy: number): Transform {
  return { scale: t.scale, tx: t.tx + dx, ty: t.ty + dy, rotation: t.rotation }
}

/** 旋转累加,规范化到 [0,360)。 */
export function rotateBy(t: Transform, step = ROTATE_STEP): Transform {
  const next = (t.rotation + step) % 360
  return { scale: t.scale, tx: t.tx, ty: t.ty, rotation: next < 0 ? next + 360 : next }
}

/** 两指距离(以舞台中心为原点的相对坐标)。 */
export function touchDistance(a: { x: number; y: number }, b: { x: number; y: number }): number {
  return Math.hypot(a.x - b.x, a.y - b.y)
}

/** 两指中点(以舞台中心为原点的相对坐标)。 */
export function touchMidpoint(a: { x: number; y: number }, b: { x: number; y: number }): { x: number; y: number } {
  return { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 }
}

/**
 * 双指手势 = 以起始中点为锚缩放 + 跟随中点位移平移。
 * startTransform 必须是 touchstart 时的快照(不能用每帧结果,否则缩放会指数漂移)。
 */
export function pinchTransform(
  startTransform: Transform,
  startDistance: number,
  nextDistance: number,
  startMid: { x: number; y: number },
  nextMid: { x: number; y: number },
): Transform {
  if (startDistance <= 0) return startTransform
  const zoomed = zoomAt(startTransform, nextDistance / startDistance, startMid)
  return panBy(zoomed, nextMid.x - startMid.x, nextMid.y - startMid.y)
}

/**
 * 左右滑动切图判定:横向位移足够大且明显大于纵向位移才触发,避免与拖拽平移/误触冲突。
 * 只在未放大(scale<=1)时由调用方启用滑动模式;放大后单指一律平移。
 */
export function swipeDirection(
  dx: number,
  dy: number,
  threshold = 60,
  dominance = 1.2,
): 'prev' | 'next' | null {
  if (Math.abs(dx) < threshold || Math.abs(dx) < Math.abs(dy) * dominance) return null
  return dx < 0 ? 'next' : 'prev'
}
