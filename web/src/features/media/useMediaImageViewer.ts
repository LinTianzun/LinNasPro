// 媒体库的页内图片查看器:状态(列表/索引/缩放/旋转/幻灯片/EXIF)、查看增强
// (useImageStage:滚轮/双指缩放、拖拽平移、双击放大、相邻预取、加载淡入)、
// 胶片条跟随、幻灯片、失败重试、下载与复制路径。
// 打开入口 openImage() 由父组件的 startTypePlayer / openIn 调用。
import { computed, ref } from 'vue'
import { info as fileInfo, rawUrl } from '@/api/modules/files'
import { useImageStage } from './useImageStage'
import { toast } from '@/stores/toast'
import { useTaskStore } from '@/stores/tasks'
import type { InfoResult } from '@/api/modules/files'

export function useMediaImageViewer() {
  /** 页内图片查看器状态(点图片在当前页查看,不弹全屏 viewer)。 */
  const imgOpen = ref(false)
  const imgList = ref<{ path: string; name: string; size: number; modTime: number }[]>([])
  /** true = 当前列表按调用方给的顺序展示(深链分组列表),不按名称自然序重排。 */
  const imgOrdered = ref(false)
  const imgIndex = ref(0)
  const imgStage = ref<HTMLElement | null>(null)
  const thumbStrip = ref<HTMLElement | null>(null)
  /** 图片查看器:缩放/旋转/幻灯片/EXIF 信息。 */
  const imgZoom = ref(1)
  const imgRotate = ref(0)
  const imgSlide = ref(false)
  const imgInfo = ref<InfoResult | null>(null)
  const imgInfoBusy = ref(false)
  let imgSlideTimer: number | undefined
  /** 图片加载失败兜底:按 path 记录,重试时清掉并用新查询串重新取原图。 */
  const imgFailed = ref<Set<string>>(new Set())
  const imgRetry = ref(0)

  const currentImg = computed(() => imgList.value[imgIndex.value] ?? null)
  /** 原图地址:重试时追加查询参数绕开浏览器缓存;失败态由 imgFailed 接管。 */
  const imgSrc = computed(() => {
    const cur = currentImg.value
    if (!cur) return ''
    const base = rawUrl(cur.path)
    return imgRetry.value ? `${base}&retry=${imgRetry.value}` : base
  })
  const imgHasFailed = computed(() => !!currentImg.value && imgFailed.value.has(currentImg.value.path))

  /** 图片查看增强:滚轮/双指缩放(指针锚点)、拖拽平移、双击放大、相邻预取、加载淡入。 */
  const imageStage = useImageStage({
    stageEl: imgStage,
    scale: imgZoom,
    rotation: imgRotate,
    enabled: () => imgOpen.value,
    canPrev: () => imgIndex.value > 0,
    canNext: () => imgIndex.value < imgList.value.length - 1,
    onStep: (d) => imgStep(d),
    onManual: () => stopImgSlide(),
    srcAt: (i) => {
      const row = imgList.value[i]
      return row ? rawUrl(row.path) : ''
    },
  })

  function imgFull() {
    const cur = imgList.value[imgIndex.value]
    if (cur) window.open(rawUrl(cur.path), '_blank')
  }
  // 工具栏/快捷键的缩放旋转委托给 imageStage:中心锚点缩放 + 统一 Transform(含平移)。
  function imgZoomBy(d: number): void {
    imageStage.zoomBy(d)
  }
  function imgRotateBy(d: number): void {
    imageStage.rotateByStep(d)
  }
  function imgReset(): void {
    imageStage.reset()
  }
  function imgStep(d: number): void {
    const n = imgIndex.value + d
    if (n >= 0 && n < imgList.value.length) imgIndex.value = n
  }
  /** 胶片条跟随当前图片:把激活小图滚到可视区中央,避免切到第 N 张时条还停在最左侧。 */
  function scrollActiveThumb(): void {
    const host = thumbStrip.value
    if (!host) return
    const item = host.children[imgIndex.value] as HTMLElement | undefined
    if (!item) return
    const left = item.offsetLeft - (host.clientWidth - item.offsetWidth) / 2
    const target = Math.max(0, Math.min(left, host.scrollWidth - host.clientWidth))
    if (Math.abs(target - host.scrollLeft) > 2) host.scrollTo({ left: target, behavior: 'smooth' })
  }
  function stopImgSlide(): void {
    imgSlide.value = false
    if (imgSlideTimer) {
      window.clearInterval(imgSlideTimer)
      imgSlideTimer = undefined
    }
  }
  function imgToggleSlide(): void {
    if (imgSlide.value) {
      stopImgSlide()
      return
    }
    imgSlide.value = true
    imgSlideTimer = window.setInterval(() => {
      if (imgIndex.value < imgList.value.length - 1) imgIndex.value++
      else imgIndex.value = 0
    }, 3000)
  }
  async function loadImgInfo(): Promise<void> {
    const cur = imgList.value[imgIndex.value]
    imgInfo.value = null
    if (!cur) return
    imgInfoBusy.value = true
    try {
      imgInfo.value = await fileInfo(cur.path)
      // 查看区大小固定,不随图片横竖/尺寸变化(用户明确要求)。图片只按统一舞台等比缩放。
    } catch {
      imgInfo.value = null
    } finally {
      imgInfoBusy.value = false
    }
  }
  /** 图片加载失败:标记 path 并允许按新查询串重试,不整页白屏。 */
  function onImgError(): void {
    const cur = imgList.value[imgIndex.value]
    if (cur) imgFailed.value = new Set([...imgFailed.value, cur.path])
  }
  function imgRetryLoad(): void {
    imgRetry.value++
    imgFailed.value = new Set()
  }

  const tasks = useTaskStore()
  function imgDownload(): void {
    const cur = imgList.value[imgIndex.value]
    if (!cur) return
    toast(`已开始下载:${cur.name}`, 'info')
    void tasks.downloadRaw(cur.path, cur.name, rawUrl(cur.path))
  }
  async function copyImgPath(): Promise<void> {
    const cur = imgList.value[imgIndex.value]
    if (!cur) return
    try {
      await navigator.clipboard.writeText(cur.path)
      toast('路径已复制', 'ok')
    } catch {
      toast('复制失败,请手动复制', 'err')
    }
  }

  /** 打开图片查看界面(openIn 的图片分支;调用方已负责关掉其它两类播放态)。 */
  function openImage(list: { path: string; name: string; size: number; modTime: number }[], i: number, opts?: { preserveOrder?: boolean }) {
    if (i < 0) return
    imgOrdered.value = !!opts?.preserveOrder
    imgList.value = list
    imgIndex.value = i
    imgOpen.value = true
  }

  /** 播放列表点击:找不到就忽略,不把索引写成 -1(会串到别的列表项)。 */
  function pickImgRow(path: string): void {
    const i = imgList.value.findIndex((x) => x.path === path)
    if (i >= 0) imgIndex.value = i
  }

  return {
    imgOpen, imgList, imgIndex, imgStage, thumbStrip, imgOrdered,
    imgZoom, imgRotate, imgSlide, imgInfo, imgInfoBusy, imgFailed, imgRetry,
    currentImg, imgSrc, imgHasFailed,
    imageStage,
    imgFull, imgZoomBy, imgRotateBy, imgReset, imgStep, scrollActiveThumb,
    stopImgSlide, imgToggleSlide, loadImgInfo, onImgError, imgRetryLoad,
    imgDownload, copyImgPath,
    openImage, pickImgRow,
  }
}
