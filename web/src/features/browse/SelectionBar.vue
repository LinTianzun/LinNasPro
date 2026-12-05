<script setup lang="ts">
// 底部多选操作栏:移动 / 复制 / Zip 下载 / 删除 / 清空。
import { onBeforeUnmount, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'

const props = withDefaults(
  defineProps<{
    count: number
    total: number
    canWrite: boolean
    /** 距视口底部的最小距离:默认让开列表底部的统计行,避免压住「文件夹 X · 文件 Y」。 */
    offsetBottom?: number
  }>(),
  { offsetBottom: 16 },
)
const emit = defineEmits<{
  move: []
  copy: []
  collect: []
  fav: []
  zip: []
  remove: []
  clear: []
}>()

// ---- 拖拽定位(记住位置):默认底部居中,拖过之后按 saved 坐标贴边 ----
const LS_KEY = 'linnas_selbar_pos'
const bar = ref<HTMLElement | null>(null)
const pos = ref<{ x: number; y: number } | null>(null)
let drag: { id: number; dx: number; dy: number; moved: boolean } | null = null

function clampTo(v: { x: number; y: number }) {
  const el = bar.value
  const w = el?.offsetWidth ?? 320
  const h = el?.offsetHeight ?? 48
  return {
    x: Math.max(8, Math.min(window.innerWidth - w - 8, v.x)),
    y: Math.max(8, Math.min(window.innerHeight - h - 8, v.y)),
  }
}

function onDown(e: PointerEvent) {
  const el = bar.value
  if (!el) return
  const r = el.getBoundingClientRect()
  drag = { id: e.pointerId, dx: e.clientX - r.left, dy: e.clientY - r.top, moved: false }
  el.setPointerCapture(e.pointerId)
}

function onMove(e: PointerEvent) {
  if (!drag || drag.id !== e.pointerId) return
  drag.moved = true
  pos.value = clampTo({ x: e.clientX - drag.dx, y: e.clientY - drag.dy })
}

function onUp(e: PointerEvent) {
  if (!drag || drag.id !== e.pointerId) return
  const moved = drag.moved
  drag = null
  if (!moved) return
  if (pos.value) localStorage.setItem(LS_KEY, JSON.stringify(pos.value))
}

onMounted(() => {
  try {
    const raw = localStorage.getItem(LS_KEY)
    if (raw) pos.value = clampTo(JSON.parse(raw) as { x: number; y: number })
  } catch {
    pos.value = null
  }
  window.addEventListener('resize', onResize)
})
onBeforeUnmount(() => window.removeEventListener('resize', onResize))
function onResize() {
  if (pos.value) pos.value = clampTo(pos.value)
}
</script>

<template>
  <div
    ref="bar"
    class="selbar"
    data-testid="selbar"
    :class="{ 'selbar--pinned': pos }"
    :style="
      pos
        ? { left: `${pos.x}px`, top: `${pos.y}px`, bottom: 'auto', transform: 'none' }
        : { bottom: `${props.offsetBottom}px`, '--selbar-gap': `${props.offsetBottom}px` }
    "
  >
    <span
      class="selbar__grip"
      title="拖动可移动位置"
      data-testid="selbar-grip"
      @pointerdown="onDown"
      @pointermove="onMove"
      @pointerup="onUp"
      @pointercancel="onUp"
    >⋮⋮</span>
    <span class="selbar__count">已选 {{ count }}/{{ total }}</span>
    <div class="selbar__actions">
      <LnBtn variant="tonal" size="sm" icon="move" :disabled="!canWrite" @click="emit('move')">移动</LnBtn>
      <LnBtn variant="tonal" size="sm" icon="copy" :disabled="!canWrite" @click="emit('copy')">复制</LnBtn>
      <LnBtn variant="tonal" size="sm" icon="film" @click="emit('collect')">加入合集</LnBtn>
      <LnBtn variant="tonal" size="sm" icon="star" data-testid="selbar-fav" @click="emit('fav')">加入收藏夹</LnBtn>
      <LnBtn variant="tonal" size="sm" icon="download" @click="emit('zip')">打包下载</LnBtn>
      <LnBtn variant="danger" size="sm" icon="trash" :disabled="!canWrite" @click="emit('remove')">删除</LnBtn>
      <LnBtn variant="ghost" size="sm" icon="x" @click="emit('clear')">取消</LnBtn>
    </div>
  </div>
</template>

<style scoped>
.selbar {
  position: fixed;
  left: 50%;
  bottom: var(--selbar-gap, var(--sp-4));
  transform: translateX(-50%);
  z-index: 500;
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-4);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  box-shadow: 0 6px 24px rgb(15 23 42 / 0.35);
  box-shadow: 0 6px 24px color-mix(in srgb, var(--l-ink) 35%, transparent);
  max-width: min(92vw, 720px);
  user-select: none;
  touch-action: none;
}
.selbar--pinned { cursor: grab; }
.selbar__grip {
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  letter-spacing: -1px;
  cursor: grab;
}
.selbar__count {
  font-size: var(--fs-sm);
  color: var(--l-primary);
  font-weight: 600;
  flex: none;
}
.selbar__actions {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
</style>
