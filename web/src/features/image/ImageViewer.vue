<script setup lang="ts">
// 图片浏览器:全屏查看、左右切换、滚轮/双击缩放、拖拽平移、下载。
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { useImageViewerStore } from '@/stores/player'
import { useTaskStore } from '@/stores/tasks'
import { rawDownloadUrl, rawUrl } from '@/api/modules/files'

const viewer = useImageViewerStore()
const tasks = useTaskStore()

const scale = ref(1)
const tx = ref(0)
const ty = ref(0)
const failed = ref(false)

const src = computed(() => {
  const cur = viewer.current
  if (!cur) return ''
  return cur.src ?? rawUrl(cur.path)
})
const count = computed(() => viewer.list.length)

function reset() {
  scale.value = 1
  tx.value = 0
  ty.value = 0
  failed.value = false
}

watch(
  () => [viewer.open, viewer.index] as const,
  ([open]) => {
    if (open) reset()
  },
)

function onWheel(e: WheelEvent) {
  if (!viewer.open) return
  e.preventDefault()
  const factor = e.deltaY < 0 ? 1.15 : 1 / 1.15
  scale.value = Math.max(0.2, Math.min(6, scale.value * factor))
}
function onDblClick() {
  if (scale.value > 1) reset()
  else scale.value = 2.5
}
// 拖拽平移
let dragging = false
let lx = 0
let ly = 0
function onDown(e: MouseEvent) {
  dragging = true
  lx = e.clientX
  ly = e.clientY
}
function onMove(e: MouseEvent) {
  if (!dragging) return
  tx.value += e.clientX - lx
  ty.value += e.clientY - ly
  lx = e.clientX
  ly = e.clientY
}
function onUp() {
  dragging = false
}

function onKey(e: KeyboardEvent) {
  if (!viewer.open) return
  switch (e.key) {
    case 'Escape':
      viewer.close()
      break
    case 'ArrowLeft':
      viewer.prev()
      break
    case 'ArrowRight':
      viewer.next()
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
        <header class="iv__top">
          <span class="iv__name" :title="viewer.current?.name">{{ viewer.current?.name }}</span>
          <span class="iv__count">{{ viewer.index + 1 }}/{{ count }}</span>
          <button class="iv__btn" type="button" title="上一个 (←)" :disabled="!viewer.hasPrev" @click="viewer.prev()">
            <LnIcon name="prev" :size="17" />
          </button>
          <button class="iv__btn" type="button" title="下一个 (→)" :disabled="!viewer.hasNext" @click="viewer.next()">
            <LnIcon name="next" :size="17" />
          </button>
          <button class="iv__btn" type="button" title="下载" @click="download">
            <LnIcon name="download" :size="17" />
          </button>
          <button class="iv__btn" type="button" title="关闭 (Esc)" @click="viewer.close()">
            <LnIcon name="x" :size="18" />
          </button>
        </header>

        <div class="iv__stage" @dblclick="onDblClick" @mousedown="onDown">
          <img
            v-if="src && !failed"
            :src="src"
            alt=""
            decoding="async"
            fetchpriority="high"
            draggable="false"
            :style="{ transform: `translate(${tx}px, ${ty}px) scale(${scale})` }"
            @error="failed = true"
          >
          <div v-else class="iv__failed">
            <LnIcon name="image" :size="44" />
            <p>图片加载失败</p>
          </div>
        </div>

        <footer class="iv__hint">滚轮缩放 · 双击放大/还原 · 拖拽平移 · ←/→ 切换</footer>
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
  background: color-mix(in srgb, var(--l-ink) 94%, black);
}
.iv__top {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  z-index: 10;
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-3) var(--sp-4);
  background: linear-gradient(rgba(0, 0, 0, 0.55), transparent);
  color: #eee;
}
.iv__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-md);
}
.iv__count { font-size: var(--fs-xs); color: #aaa; flex: none; }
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

.iv__stage {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  cursor: grab;
}
.iv__stage:active { cursor: grabbing; }
.iv__stage img {
  max-width: 92%;
  max-height: 88%;
  object-fit: contain;
  user-select: none;
  transition: transform 80ms linear;
}
.iv__failed {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-2);
  color: var(--l-text-dim);
}
.iv__hint {
  position: absolute;
  bottom: var(--sp-3);
  left: 0;
  right: 0;
  text-align: center;
  font-size: var(--fs-xs);
  color: #999;
}

.iv-enter-active, .iv-leave-active { transition: opacity var(--dur) var(--ease); }
.iv-enter-from, .iv-leave-to { opacity: 0; }
</style>
