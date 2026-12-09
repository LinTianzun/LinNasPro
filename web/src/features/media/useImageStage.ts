// 页内图片查看增强:滚轮/双指缩放(指针锚点)、拖拽平移、双击放大、相邻预取、加载淡入。
// 与全屏版 ImageViewer 同源语义;变换数学复用 lib/imageGestures 纯函数。
// scale / rotation 由外部持有(工具栏百分比、快捷键、imgFit 依赖),tx/ty 由本 composable 管理;
// 舞台尺寸固定不随图片变化这条硬约束属于 CSS,与此变换无关,保持不动。
import { computed, ref, type Ref } from 'vue'
import {
  clampScale,
  fitTransform,
  panBy,
  pinchTransform,
  rotateBy,
  swipeDirection,
  touchDistance,
  touchMidpoint,
  zoomAt,
  type Transform,
} from '@/lib/imageGestures'

/** 浏览器 Network Information API 的最小可用字段(仅用于预取降级)。 */
export interface NetInfo {
  saveData?: boolean
  effectiveType?: string
}

/**
 * 预取半径:0 = 不预取,1 = 前后各 1 张,2 = 前后各 2 张。
 * 省流量 / 2g 不预取,3g 只预取 1 张,其余保持 2 张。
 */
export function preloadRadius(conn?: NetInfo): number {
  if (conn?.saveData) return 0
  const type = conn?.effectiveType ?? ''
  if (type === 'slow-2g' || type === '2g') return 0
  if (type === '3g') return 1
  return 2
}

export interface ImageStageOptions {
  stageEl: Ref<HTMLElement | null>
  /** 缩放比例(外部持有,本 composable 可写) */
  scale: Ref<number>
  /** 旋转角度(外部持有,本 composable 可写) */
  rotation: Ref<number>
  /** 查看器是否打开 */
  enabled: () => boolean
  canPrev: () => boolean
  canNext: () => boolean
  /** 上/下一张(单指滑动触发) */
  onStep: (d: -1 | 1) => void
  /** 手动操作(立即停止幻灯片) */
  onManual: () => void
  /** 取指定下标的原图地址(用于相邻预取);返回空表示不预取 */
  srcAt: (i: number) => string
}

export function useImageStage(opts: ImageStageOptions) {
  const { stageEl, scale, rotation, enabled, canPrev, canNext, onStep, onManual, srcAt } = opts

  const tx = ref(0)
  const ty = ref(0)
  const loaded = ref(false)

  /** 以舞台中心为原点的相对坐标(transform-origin 为图片中心)。 */
  function centerPoint(clientX: number, clientY: number): { x: number; y: number } {
    const rect = stageEl.value?.getBoundingClientRect()
    const cx = rect ? rect.left + rect.width / 2 : window.innerWidth / 2
    const cy = rect ? rect.top + rect.height / 2 : window.innerHeight / 2
    return { x: clientX - cx, y: clientY - cy }
  }

  function current(): Transform {
    return { scale: scale.value, tx: tx.value, ty: ty.value, rotation: rotation.value }
  }
  function apply(t: Transform): void {
    scale.value = t.scale
    tx.value = t.tx
    ty.value = t.ty
    rotation.value = t.rotation
  }

  /** 模板直接绑定的 transform 字符串(顺序与全屏版一致:translate → rotate → scale)。 */
  const transformStyle = computed(
    () => `translate(${tx.value}px, ${ty.value}px) rotate(${rotation.value}deg) scale(${scale.value})`,
  )

  /** 工具栏缩放:以舞台中心为锚点。 */
  function zoomBy(d: number): void {
    apply(zoomAt(current(), (clampScale(scale.value + d)) / scale.value, { x: 0, y: 0 }))
  }
  function rotateByStep(d: number): void {
    apply(rotateBy(current(), d))
  }
  function reset(): void {
    apply(fitTransform())
  }

  /** 滚轮缩放:以指针为锚点,鼠标下的图像点保持不动。 */
  function onWheel(e: WheelEvent): void {
    if (!enabled()) return
    e.preventDefault()
    onManual()
    const factor = e.deltaY < 0 ? 1.15 : 1 / 1.15
    apply(zoomAt(current(), factor, centerPoint(e.clientX, e.clientY)))
  }

  /** 双击:已放大则复位,否则以指针为中心放大到 2.5×。 */
  function onDblClick(e: MouseEvent): void {
    if (!enabled()) return
    onManual()
    if (scale.value > 1) {
      reset()
      return
    }
    apply(zoomAt(current(), 2.5 / scale.value, centerPoint(e.clientX, e.clientY)))
  }

  // ---------- 鼠标拖拽平移 ----------
  let dragging = false
  let lastX = 0
  let lastY = 0
  function onDown(e: MouseEvent): void {
    if (!enabled()) return
    dragging = true
    lastX = e.clientX
    lastY = e.clientY
  }
  function onMove(e: MouseEvent): void {
    if (!dragging || !enabled()) return
    apply(panBy(current(), e.clientX - lastX, e.clientY - lastY))
    lastX = e.clientX
    lastY = e.clientY
  }
  function onUp(): void {
    dragging = false
  }

  // ---------- 触摸手势 ----------
  type Mode = 'pinch' | 'pan' | 'swipe'
  interface Gesture {
    mode: Mode
    startX: number
    startY: number
    lastX: number
    lastY: number
    startTransform: Transform
    startDistance: number
    startMid: { x: number; y: number }
    done: boolean
  }
  let gesture: Gesture | null = null
  let touchEl: HTMLElement | null = null
  let touchBound = false
  /** 触摸结束后浏览器会合成 mouse 事件,短时间内忽略 mousedown 避免反向平移。 */
  let suppressMouseUntil = 0

  function points(e: TouchEvent): { x: number; y: number }[] {
    return Array.from(e.touches).map((p) => centerPoint(p.clientX, p.clientY))
  }
  function begin(e: TouchEvent): void {
    const pts = points(e)
    if (!pts.length) return
    suppressMouseUntil = Date.now() + 500
    dragging = false
    onManual()
    const first = pts[0]
    if (pts.length >= 2) {
      gesture = {
        mode: 'pinch', startX: first.x, startY: first.y, lastX: first.x, lastY: first.y,
        startTransform: current(), startDistance: touchDistance(pts[0], pts[1]),
        startMid: touchMidpoint(pts[0], pts[1]), done: false,
      }
      return
    }
    // 未放大时单指=滑动切图;放大后单指=平移。规则互斥。
    gesture = {
      mode: scale.value <= 1 ? 'swipe' : 'pan',
      startX: first.x, startY: first.y, lastX: first.x, lastY: first.y,
      startTransform: current(), startDistance: 0, startMid: { x: 0, y: 0 }, done: false,
    }
  }
  function onTouchStart(e: TouchEvent): void {
    if (!enabled()) return
    begin(e)
  }
  function onTouchMove(e: TouchEvent): void {
    if (!enabled()) return
    e.preventDefault() // {passive:false} 绑定:抑制页面滚动与 mouse 合成事件。
    const pts = points(e)
    if (!gesture) {
      begin(e)
      return
    }
    if (gesture.mode === 'pinch') {
      if (pts.length < 2) return
      apply(pinchTransform(
        gesture.startTransform, gesture.startDistance, touchDistance(pts[0], pts[1]),
        gesture.startMid, touchMidpoint(pts[0], pts[1]),
      ))
      return
    }
    if (pts.length !== 1) return
    const p = pts[0]
    if (gesture.mode === 'pan') {
      apply(panBy(current(), p.x - gesture.lastX, p.y - gesture.lastY))
      gesture.lastX = p.x
      gesture.lastY = p.y
      return
    }
    if (gesture.done) return
    const dir = swipeDirection(p.x - gesture.startX, p.y - gesture.startY)
    if (!dir) return
    gesture.done = true
    if (dir === 'next' && canNext()) onStep(1)
    else if (dir === 'prev' && canPrev()) onStep(-1)
  }
  function onTouchEnd(): void {
    gesture = null
  }
  function bindTouch(): void {
    if (touchBound || !stageEl.value) return
    touchEl = stageEl.value
    touchEl.addEventListener('touchstart', onTouchStart, { passive: false })
    touchEl.addEventListener('touchmove', onTouchMove, { passive: false })
    touchEl.addEventListener('touchend', onTouchEnd, { passive: false })
    touchEl.addEventListener('touchcancel', onTouchEnd, { passive: false })
    touchBound = true
  }
  function unbindTouch(): void {
    if (!touchBound || !touchEl) return
    touchEl.removeEventListener('touchstart', onTouchStart)
    touchEl.removeEventListener('touchmove', onTouchMove)
    touchEl.removeEventListener('touchend', onTouchEnd)
    touchEl.removeEventListener('touchcancel', onTouchEnd)
    touchEl = null
    touchBound = false
  }

  // ---------- 鼠标按下抑制(避免触摸合成事件反向平移) ----------
  function onDownGuarded(e: MouseEvent): void {
    if (Date.now() < suppressMouseUntil) return
    onDown(e)
  }
  function onDblClickGuarded(e: MouseEvent): void {
    if (Date.now() < suppressMouseUntil) return
    onDblClick(e)
  }

  // ---------- 相邻预取 + 加载淡入 ----------
  const preloaded = new Set<string>()
  function preload(i: number): void {
    const url = srcAt(i)
    if (!url || preloaded.has(url)) return
    preloaded.add(url)
    const img = new Image()
    img.decoding = 'async'
    img.src = url
  }
  function preloadNeighbors(i: number): void {
    // 弱网 / 省流量时少预取甚至不预取:2g 或 saveData 跳过,3g 只预取 1 张,其余 2 张。
    const radius = preloadRadius((navigator as Navigator & { connection?: NetInfo }).connection)
    for (let d = 1; d <= radius; d++) {
      preload(i - d)
      preload(i + d)
    }
  }
  function onLoad(): void {
    loaded.value = true
  }
  function markLoading(): void {
    loaded.value = false
  }

  return {
    tx,
    ty,
    loaded,
    transformStyle,
    zoomBy,
    rotateByStep,
    reset,
    onWheel,
    onDblClickGuarded,
    onDownGuarded,
    onMove,
    onUp,
    bindTouch,
    unbindTouch,
    preloadNeighbors,
    onLoad,
    markLoading,
  }
}
