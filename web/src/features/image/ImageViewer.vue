<script setup lang="ts">
// 图片浏览器:全屏查看、鼠标/触摸缩放平移、左右切图、胶片条、幻灯片、旋转/适应窗口、EXIF 摘要。
// 手势与变换的数学抽到 lib/imageGestures.ts(纯函数 + Vitest),这里只负责事件编排与 DOM。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { useImageViewerStore, type PlayItem } from '@/stores/player'
import { useTaskStore } from '@/stores/tasks'
import { rawDownloadUrl, rawUrl, thumbUrl, info, type InfoResult } from '@/api/modules/files'
import { fileKind, fmtSize, fmtTime } from '@/lib/format'
import {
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

const viewer = useImageViewerStore()
const tasks = useTaskStore()

const t = ref<Transform>(fitTransform())
const failed = ref(false)
/** 当前图是否已 load:驱动占位 spinner 与淡入过渡 */
const loaded = ref(false)
/** 已预取的图片直链,避免相邻图重复请求 */
const preloadedSrcs = new Set<string>()

const stageEl = ref<HTMLElement | null>(null)
const stripEl = ref<HTMLElement | null>(null)
/** 胶片条缩略图失败后永久回退图标,避免同一张图反复 404。 */
const failedThumbs = ref<Set<string>>(new Set())
/** 当前图的 /api/info 摘要(尺寸 / 大小 / 拍摄时间),失败静默降级。 */
const meta = ref<InfoResult | null>(null)
const slideOn = ref(false)
let slideTimer: number | null = null
/** 触摸结束后浏览器会合成 mouse 事件,短时间内忽略 mousedown,避免手势后画面被反向平移。 */
let suppressMouseUntil = 0

const src = computed(() => {
  const cur = viewer.current
  if (!cur) return ''
  return cur.src ?? rawUrl(cur.path)
})
const count = computed(() => viewer.list.length)
const infoText = computed(() => {
  const m = meta.value
  if (!m) return ''
  const parts: string[] = []
  if (m.width && m.height) parts.push(`${m.width}×${m.height}`)
  if (m.size) parts.push(fmtSize(m.size))
  if (m.shotTime) parts.push(fmtTime(m.shotTime))
  return parts.join(' · ')
})
const thumbTransform = computed(
  () => `translate(${t.value.tx}px, ${t.value.ty}px) rotate(${t.value.rotation}deg) scale(${t.value.scale})`,
)

function itemSrc(it: PlayItem | undefined): string {
  if (!it) return ''
  return it.src ?? rawUrl(it.path)
}

/** 胶片条缩略图:自定义 thumb > 直链 > thumbUrl(160);非图片不发请求。 */
function thumbSrc(it: PlayItem): string {
  if (it.thumb) return it.thumb
  if (it.src) return it.src
  if (fileKind(it.name) !== 'image') return ''
  return thumbUrl(it.path, 160)
}
function onThumbError(path: string): void {
  const next = new Set(failedThumbs.value)
  next.add(path)
  failedThumbs.value = next
}

/** 预取相邻图片:切换前就进浏览器缓存,点「下一个」不出现空白、尺寸也不跳变 */
function preload(i: number) {
  const url = itemSrc(viewer.list[i])
  if (!url || preloadedSrcs.has(url)) return
  preloadedSrcs.add(url)
  const img = new Image()
  img.decoding = 'async'
  img.src = url
}

function onImgLoad() {
  loaded.value = true
  // 当前图 load 后再预取 prev/next,与 watch 双保险
  preload(viewer.index - 1)
  preload(viewer.index + 1)
}

watch(src, () => {
  loaded.value = false
  preload(viewer.index - 1)
  preload(viewer.index + 1)
}, { immediate: true })

watch(
  () => viewer.current?.path ?? '',
  async (path) => {
    meta.value = null
    if (!path) return
    try {
      meta.value = await info(path)
    } catch {
      meta.value = null // 直链/保险箱条目没有 /api/info,静默降级
    }
  },
  { immediate: true },
)

function reset() {
  t.value = fitTransform()
  failed.value = false
}
/** R16「适应窗口」= 恢复默认变换(scale=1 / tx=ty=0 / rotation=0)。 */
function fitWindow(): void {
  reset()
}
function rotate(): void {
  t.value = rotateBy(t.value)
}

watch(
  () => [viewer.open, viewer.index] as const,
  ([open]) => {
    if (open) reset()
  },
)

// ---------- R13 鼠标与触摸手势 ----------
function centerPoint(clientX: number, clientY: number): { x: number; y: number } {
  const rect = stageEl.value?.getBoundingClientRect()
  const cx = rect ? rect.left + rect.width / 2 : window.innerWidth / 2
  const cy = rect ? rect.top + rect.height / 2 : window.innerHeight / 2
  return { x: clientX - cx, y: clientY - cy }
}

function onWheel(e: WheelEvent) {
  if (!viewer.open) return
  e.preventDefault()
  const factor = e.deltaY < 0 ? 1.15 : 1 / 1.15
  // 以指针为中心:补偿 tx/ty,让鼠标下的图像点保持不动(旋转后同样成立)。
  t.value = zoomAt(t.value, factor, centerPoint(e.clientX, e.clientY))
}
function onDblClick(e: MouseEvent) {
  if (Date.now() < suppressMouseUntil) return
  if (t.value.scale > 1) {
    reset()
    return
  }
  t.value = zoomAt(t.value, 2.5 / t.value.scale, centerPoint(e.clientX, e.clientY))
}
let dragging = false
let lx = 0
let ly = 0
function onDown(e: MouseEvent) {
  if (Date.now() < suppressMouseUntil) return
  dragging = true
  lx = e.clientX
  ly = e.clientY
}
function onMove(e: MouseEvent) {
  if (!dragging || !viewer.open) return
  t.value = panBy(t.value, e.clientX - lx, e.clientY - ly)
  lx = e.clientX
  ly = e.clientY
}
function onUp() {
  dragging = false
}

type GestureMode = 'pinch' | 'pan' | 'swipe'
interface Gesture {
  mode: GestureMode
  startX: number
  startY: number
  lastX: number
  lastY: number
  /** 双指手势必须基于 touchstart 的快照,否则每帧累乘会指数漂移。 */
  startTransform: Transform
  startDistance: number
  startMid: { x: number; y: number }
  done: boolean
}
let gesture: Gesture | null = null
let touchEl: HTMLElement | null = null
let touchBound = false

function touchPoints(e: TouchEvent): { x: number; y: number }[] {
  return Array.from(e.touches).map((p) => centerPoint(p.clientX, p.clientY))
}
function beginGesture(e: TouchEvent): void {
  const pts = touchPoints(e)
  if (!pts.length) return
  suppressMouseUntil = Date.now() + 500
  dragging = false
  stopSlideshow() // 手动操作立即停止幻灯片
  const first = pts[0]
  if (pts.length >= 2) {
    gesture = {
      mode: 'pinch',
      startX: first.x,
      startY: first.y,
      lastX: first.x,
      lastY: first.y,
      startTransform: { ...t.value },
      startDistance: touchDistance(pts[0], pts[1]),
      startMid: touchMidpoint(pts[0], pts[1]),
      done: false,
    }
    return
  }
  // 未放大时单指=左右滑动切图;放大后单指=平移。规则互斥,避免与平移冲突。
  gesture = {
    mode: t.value.scale <= 1 && viewer.list.length > 1 ? 'swipe' : 'pan',
    startX: first.x,
    startY: first.y,
    lastX: first.x,
    lastY: first.y,
    startTransform: { ...t.value },
    startDistance: 0,
    startMid: { x: 0, y: 0 },
    done: false,
  }
}
function onTouchStart(e: TouchEvent): void {
  if (!viewer.open) return
  beginGesture(e)
}
function onTouchMove(e: TouchEvent): void {
  if (!viewer.open) return
  // {passive:false} 绑定,这里必须 preventDefault 抑制页面滚动与 mouse 合成事件。
  e.preventDefault()
  const pts = touchPoints(e)
  if (!gesture) {
    beginGesture(e)
    return
  }
  if (gesture.mode === 'pinch') {
    if (pts.length < 2) return
    t.value = pinchTransform(
      gesture.startTransform,
      gesture.startDistance,
      touchDistance(pts[0], pts[1]),
      gesture.startMid,
      touchMidpoint(pts[0], pts[1]),
    )
    return
  }
  if (pts.length !== 1) return
  const p = pts[0]
  if (gesture.mode === 'pan') {
    t.value = panBy(t.value, p.x - gesture.lastX, p.y - gesture.lastY)
    gesture.lastX = p.x
    gesture.lastY = p.y
    return
  }
  if (gesture.done) return
  const dir = swipeDirection(p.x - gesture.startX, p.y - gesture.startY)
  if (!dir) return
  gesture.done = true
  if (dir === 'next' && viewer.hasNext) viewer.next()
  else if (dir === 'prev' && viewer.hasPrev) viewer.prev()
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

// 仅在 viewer.open 时挂载/解绑触摸监听(stage 本身也是 v-if,监听器随弹窗生命周期走)。
watch(
  () => viewer.open,
  async (open) => {
    if (!open) {
      unbindTouch()
      stopSlideshow()
      gesture = null
      return
    }
    await nextTick()
    bindTouch()
    void scrollActiveThumb()
  },
  { immediate: true },
)

// ---------- R14 胶片条 / R15 幻灯片 ----------
async function scrollActiveThumb(): Promise<void> {
  await nextTick()
  stripEl.value?.querySelector<HTMLElement>(`[data-thumb-index="${viewer.index}"]`)
    ?.scrollIntoView({ block: 'nearest', inline: 'center' })
}
watch(() => viewer.index, () => void scrollActiveThumb())

function manualNav(fn: () => boolean): void {
  stopSlideshow()
  fn()
}
function goTo(i: number): void {
  manualNav(() => {
    viewer.index = i
    return true
  })
}
function stopSlideshow(): void {
  slideOn.value = false
  if (slideTimer !== null) {
    window.clearInterval(slideTimer)
    slideTimer = null
  }
}
function toggleSlideshow(): void {
  if (slideOn.value) {
    stopSlideshow()
    return
  }
  if (viewer.list.length < 2) return
  slideOn.value = true
  slideTimer = window.setInterval(() => {
    if (!viewer.hasNext) {
      stopSlideshow()
      return
    }
    viewer.next()
  }, 3000)
}

function onKey(e: KeyboardEvent) {
  if (!viewer.open) return
  switch (e.key) {
    case 'Escape':
      stopSlideshow()
      viewer.close()
      break
    case 'ArrowLeft':
      manualNav(() => viewer.prev())
      break
    case 'ArrowRight':
      manualNav(() => viewer.next())
      break
  }
}
onMounted(() => {
  window.addEventListener('keydown', onKey)
  window.addEventListener('mousemove', onMove)
  window.addEventListener('mouseup', onUp)
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey)
  window.removeEventListener('mousemove', onMove)
  window.removeEventListener('mouseup', onUp)
  unbindTouch()
  stopSlideshow()
})

function download() {
  const cur = viewer.current
  if (!cur) return
  const url = cur.download ?? rawDownloadUrl(cur.path)
  const name = cur.path.split('/').pop() || '图片'
  void tasks.downloadRaw(cur.path, name, url)
}
</script>

<template>
  <Teleport to="body">
    <Transition name="iv">
      <div v-if="viewer.open" class="iv" @wheel="onWheel">
        <!-- R17 顶栏分区:左标题 + 计数,右操作组 -->
        <header class="iv__top">
          <div class="iv__top-l">
            <LnIcon name="image" :size="15" />
            <span class="iv__title" :title="viewer.current?.name">{{ viewer.current?.name }}</span>
            <span class="iv__top-count">{{ viewer.index + 1 }} / {{ count }}</span>
          </div>
          <div class="iv__top-r">
            <button class="iv__btn" type="button" title="上一个 (←)" :disabled="!viewer.hasPrev" @click="manualNav(() => viewer.prev())">
              <LnIcon name="prev" :size="17" />
            </button>
            <button class="iv__btn" type="button" title="下一个 (→)" :disabled="!viewer.hasNext" @click="manualNav(() => viewer.next())">
              <LnIcon name="next" :size="17" />
            </button>
            <button class="iv__btn" type="button" title="旋转 90°" data-testid="image-rotate" @click="rotate">
              <LnIcon name="rotate" :size="17" />
            </button>
            <button class="iv__btn" type="button" title="适应窗口" data-testid="image-fit" @click="fitWindow">
              <LnIcon name="fit" :size="17" />
            </button>
            <button class="iv__btn" type="button" title="下载" @click="download">
              <LnIcon name="download" :size="17" />
            </button>
            <button class="iv__btn" type="button" title="关闭 (Esc)" @click="viewer.close()">
              <LnIcon name="x" :size="18" />
            </button>
          </div>
        </header>

        <div ref="stageEl" class="iv__stage" @dblclick="onDblClick" @mousedown="onDown">
          <LnSpinner v-if="src && !loaded && !failed" class="iv__loading" :size="26" />
          <img
            v-if="src && !failed"
            :src="src"
            alt=""
            decoding="async"
            fetchpriority="high"
            draggable="false"
            :class="{ 'iv__img--loaded': loaded }"
            :style="{ transform: thumbTransform }"
            @load="onImgLoad"
            @error="failed = true"
          >
          <div v-else class="iv__failed">
            <LnIcon name="image" :size="44" />
            <p>图片加载失败</p>
          </div>
        </div>

        <!-- R14 胶片条:仅图片取 thumbUrl(160);失败回退图标;当前项自动滚入可见区 -->
        <div v-if="viewer.list.length > 1" ref="stripEl" class="iv__strip" data-testid="image-filmstrip">
          <button
            v-for="(it, i) in viewer.list"
            :key="`${it.path}:${i}`"
            class="iv__thumb"
            :class="{ 'iv__thumb--on': i === viewer.index }"
            :data-thumb-index="i"
            type="button"
            :title="it.name"
            @click="goTo(i)"
          >
            <img
              v-if="thumbSrc(it) && !failedThumbs.has(it.path)"
              :src="thumbSrc(it)"
              :alt="it.name"
              loading="lazy"
              decoding="async"
              @error="onThumbError(it.path)"
            >
            <LnIcon v-else name="image" :size="18" />
          </button>
        </div>

        <!-- R17 底部三段:文件信息 | 操作提示 | 计数 + 幻灯片;窄屏只隐藏提示 -->
        <footer class="iv__foot">
          <span class="iv__info">{{ infoText }}</span>
          <span class="iv__hint">滚轮/双指缩放 · 双击放大 · 拖拽平移 · 左右滑动切图 · ←/→</span>
          <span class="iv__foot-r">
            <span class="iv__count">{{ viewer.index + 1 }} / {{ count }}</span>
            <button
              class="iv__btn iv__btn--slide"
              :class="{ 'iv__btn--on': slideOn }"
              type="button"
              :title="slideOn ? '暂停幻灯片' : '播放幻灯片(每 3 秒)'"
              data-testid="image-slideshow"
              :disabled="viewer.list.length < 2"
              @click="toggleSlideshow"
            >
              <LnIcon :name="slideOn ? 'pause' : 'play'" :size="14" />
              <span>幻灯片</span>
            </button>
          </span>
        </footer>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.iv {
  position: fixed;
  inset: 0;
  z-index: 1250;
  display: flex;
  flex-direction: column;
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: var(--l-ink);  background: color-mix(in srgb, var(--l-ink) 94%, black);
}
.iv__top {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  z-index: 10;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  padding: var(--sp-3) var(--sp-4);
  background: linear-gradient(rgba(0, 0, 0, 0.55), transparent);
  color: #eee;
}
.iv__top-l, .iv__top-r { display: inline-flex; align-items: center; gap: var(--sp-2); min-width: 0; }
.iv__top-r { flex: none; }
.iv__title { min-width: 0; max-width: 42vw; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-md); }
.iv__top-count { flex: none; font-size: var(--fs-xs); color: #aaa; font-variant-numeric: tabular-nums; }
.iv__loading { position: absolute; color: #9aa4b2; pointer-events: none; }
.iv__stage {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 0;
  overflow: hidden;
  cursor: grab;
  touch-action: none; /* 手势由 {passive:false} 的 touch 监听接管 */
}
.iv__stage:active { cursor: grabbing; }
.iv__stage img {
  max-width: 92%;
  max-height: 82%;
  object-fit: contain;
  user-select: none;
  /* load 前透明,@load 加 .iv__img--loaded 后淡入,避免大图瞬间弹出 */
  opacity: 0;
  transition: opacity var(--dur) var(--ease);
}
.iv__stage img.iv__img--loaded { opacity: 1; }
.iv__failed {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-2);
  color: var(--l-text-dim);
}
.iv__btn {
  width: 36px;
  height: 36px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: #ddd;
}
.iv__btn:hover { background: rgba(255, 255, 255, 0.14); color: #fff; }
.iv__btn:disabled { opacity: 0.35; }
.iv__btn--slide { width: auto; padding: 0 var(--sp-2); gap: 5px; font-size: var(--fs-xs); }
.iv__btn--slide span { white-space: nowrap; }
.iv__btn--on { color: #9ecbff; background: rgba(255, 255, 255, 0.12); }

.iv__strip {
  position: relative;
  z-index: 9;
  display: flex;
  gap: 6px;
  padding: 6px var(--sp-4);
  overflow-x: auto;
  overflow-y: hidden;
  background: rgba(0, 0, 0, 0.38);
  scrollbar-width: thin;
}
.iv__thumb {
  width: 62px;
  height: 44px;
  flex: none;
  display: grid;
  place-items: center;
  overflow: hidden;
  border: var(--stroke) solid transparent;
  border-radius: var(--radius-sm);
  background: rgba(255, 255, 255, 0.08);
  color: #9aa4b2;
  cursor: pointer;
}
.iv__thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
/* 选中态:outline/border,零 box-shadow(六主题一致)。 */
.iv__thumb--on { border-color: var(--l-primary); outline: 1px solid var(--l-primary); outline-offset: -1px; }
.iv__thumb:hover { border-color: var(--l-primary); }

.iv__foot {
  position: relative;
  z-index: 10;
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-4) var(--sp-3);
  background: linear-gradient(transparent, rgba(0, 0, 0, 0.55));
  color: #eee;
}
.iv__info { flex: 1 1 auto; min-width: 0; font-size: var(--fs-xs); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.iv__hint { flex: none; font-size: var(--fs-xs); color: #9aa4b2; white-space: nowrap; }
.iv__foot-r { display: inline-flex; align-items: center; gap: var(--sp-2); flex: none; }
.iv__count { font-size: var(--fs-xs); color: #aaa; font-variant-numeric: tabular-nums; }
@media (max-width: 720px) {
  /* 窄屏只隐藏操作提示,文件信息与计数保留。 */
  .iv__hint { display: none; }
  .iv__top { padding: var(--sp-2); }
  .iv__top-r .iv__btn { width: 32px; height: 32px; }
  .iv__strip { padding: 6px var(--sp-2); }
  .iv__foot { padding: var(--sp-2); }
}

.iv-enter-active, .iv-leave-active { transition: opacity var(--dur) var(--ease); }
.iv-enter-from, .iv-leave-to { opacity: 0; }
</style>
