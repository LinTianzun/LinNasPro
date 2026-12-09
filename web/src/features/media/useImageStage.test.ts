// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import { useImageStage, preloadRadius } from './useImageStage'

function makeStage(rect = { left: 0, top: 0, width: 800, height: 600 }) {
  const el = {
    getBoundingClientRect: () => rect,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
  } as unknown as HTMLElement
  return ref<HTMLElement | null>(el)
}

function setup(srcList: string[] = ['/p0.jpg', '/p1.jpg', '/p2.jpg']) {
  const stageEl = makeStage()
  const scale = ref(1)
  const rotation = ref(0)
  const step = vi.fn()
  const manual = vi.fn()
  let index = 1
  const st = useImageStage({
    stageEl,
    scale,
    rotation,
    enabled: () => true,
    canPrev: () => index > 0,
    canNext: () => index < srcList.length - 1,
    onStep: (d) => { step(d); index += d },
    onManual: manual,
    srcAt: (i) => srcList[i] ?? '',
  })
  return { st, scale, rotation, step, manual }
}

describe('useImageStage', () => {
  beforeEach(() => vi.restoreAllMocks())

  it('初始 transform 为 identity,工具栏缩放以中心为锚点(tx/ty 保持 0)', () => {
    const { st, scale } = setup()
    expect(st.transformStyle.value).toBe('translate(0px, 0px) rotate(0deg) scale(1)')
    st.zoomBy(0.5)
    expect(scale.value).toBeCloseTo(1.5)
    expect(st.tx.value).toBe(0)
    expect(st.ty.value).toBe(0)
  })

  it('滚轮放大以指针为锚点:指针下的图像点保持不动', () => {
    const { st, scale } = setup()
    // 舞台中心 (400,300);指针在 (500,300) → 相对中心 (100,0)
    const e = { clientX: 500, clientY: 300, deltaY: -100, preventDefault: vi.fn() } as unknown as WheelEvent
    st.onWheel(e)
    expect(e.preventDefault).toHaveBeenCalled()
    expect(scale.value).toBeCloseTo(1.15)
    // zoomAt: tx' = p - (p - tx) * ratio,ratio = nextScale/scale = 1.15 → 100 - 115 = -15
    // 放大时指针右侧的图像点要保持在原屏幕位置,图像整体左移,tx 变负。
    expect(st.tx.value).toBeCloseTo(100 - 100 * 1.15, 2)
    expect(st.ty.value).toBeCloseTo(0)
  })

  it('滚轮缩小有下限,不会切到 0 或负数', () => {
    const { st, scale } = setup()
    for (let i = 0; i < 40; i++) {
      st.onWheel({ clientX: 400, clientY: 300, deltaY: 100, preventDefault: vi.fn() } as unknown as WheelEvent)
    }
    expect(scale.value).toBeGreaterThanOrEqual(0.2)
  })

  it('双击:未放大放大到 2.5×,已放大则复位', () => {
    const { st, scale } = setup()
    st.onDblClickGuarded({ clientX: 400, clientY: 300 } as unknown as MouseEvent)
    expect(scale.value).toBeCloseTo(2.5)
    st.onDblClickGuarded({ clientX: 400, clientY: 300 } as unknown as MouseEvent)
    expect(scale.value).toBe(1)
    expect(st.tx.value).toBe(0)
  })

  it('拖拽仅在按下后平移,松开后无效', () => {
    const { st } = setup()
    st.onDownGuarded({ clientX: 100, clientY: 100 } as unknown as MouseEvent)
    st.onMove({ clientX: 130, clientY: 120 } as unknown as MouseEvent)
    expect(st.tx.value).toBe(30)
    expect(st.ty.value).toBe(20)
    st.onUp()
    st.onMove({ clientX: 200, clientY: 200 } as unknown as MouseEvent)
    expect(st.tx.value).toBe(30) // 松开后不再平移
  })

  it('旋转累加并规范化,reset 一并清掉平移', () => {
    const { st, rotation } = setup()
    st.rotateByStep(90)
    st.rotateByStep(90)
    expect(rotation.value).toBe(180)
    st.onDownGuarded({ clientX: 0, clientY: 0 } as unknown as MouseEvent)
    st.onMove({ clientX: 10, clientY: 0 } as unknown as MouseEvent)
    st.reset()
    expect(rotation.value).toBe(0)
    expect(st.tx.value).toBe(0)
  })

  it('相邻预取去重:同一 URL 不重复 new Image', () => {
    const { st } = setup()
    const spy = vi.spyOn(globalThis, 'Image').mockImplementation(() => ({ decoding: '', src: '' } as unknown as HTMLImageElement))
    st.preloadNeighbors(1) // p0, p2
    st.preloadNeighbors(1) // 重复
    expect(spy).toHaveBeenCalledTimes(2)
  })

  it('预取半径按网络降级:省流量/2g 不预取,3g 一张,4g 两张', () => {
    expect(preloadRadius(undefined)).toBe(2)
    expect(preloadRadius({ saveData: true, effectiveType: '4g' })).toBe(0)
    expect(preloadRadius({ effectiveType: 'slow-2g' })).toBe(0)
    expect(preloadRadius({ effectiveType: '2g' })).toBe(0)
    expect(preloadRadius({ effectiveType: '3g' })).toBe(1)
    expect(preloadRadius({ effectiveType: '4g' })).toBe(2)
  })

  it('关闭时 wheel / 双击不产生变换', () => {
    const stageEl = makeStage()
    const scale = ref(1)
    const st = useImageStage({
      stageEl, scale, rotation: ref(0), enabled: () => false,
      canPrev: () => true, canNext: () => true, onStep: vi.fn(), onManual: vi.fn(), srcAt: () => '',
    })
    st.onWheel({ clientX: 500, clientY: 300, deltaY: -100, preventDefault: vi.fn() } as unknown as WheelEvent)
    st.onDblClickGuarded({ clientX: 400, clientY: 300 } as unknown as MouseEvent)
    expect(scale.value).toBe(1)
  })
})
