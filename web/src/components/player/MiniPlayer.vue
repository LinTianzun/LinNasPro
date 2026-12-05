<script setup lang="ts">
// 迷你播放器:视频最小化 / 音频跨页播放时左下角悬浮条。
// 音频态直接读 audioEngine(与音乐页内嵌卡同源);/music 路由下隐藏(内嵌卡接管)。
import { computed, onBeforeUnmount, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnIcon from '@/components/ui/LnIcon.vue'
import { usePlayerStore } from '@/stores/player'
import * as engine from '@/lib/audioEngine'

const player = usePlayerStore()
const route = useRoute()
const router = useRouter()

const isAudio = computed(() => player.mode === 'audio')
const playing = computed(() => (isAudio.value ? engine.playing.value : player.playingTick % 2 === 1))
const visible = computed(
  () =>
    player.open &&
    (player.minimized || isAudio.value) &&
    // 音乐页 / 媒体库音乐视图自带内嵌播放条,不再叠加悬浮迷你条。
    !(route.path === '/music' || route.path === '/media'),
)

// ---------- 拖动位置(默认右下角,拖动后记住坐标) ----------
const LS_POS = 'linnas_mini_pos'
const el = ref<HTMLElement | null>(null)
const pos = ref<{ x: number; y: number } | null>(loadPos())
const dragging = ref(false)
let dragOffset = { x: 0, y: 0 }

function loadPos(): { x: number; y: number } | null {
  try {
    const raw = localStorage.getItem(LS_POS)
    if (!raw) return null
    const p = JSON.parse(raw) as { x: number; y: number }
    if (typeof p.x === 'number' && typeof p.y === 'number') return p
  } catch {
    /* 忽略损坏数据 */
  }
  return null
}
function clampToViewport(x: number, y: number) {
  const rect = el.value?.getBoundingClientRect()
  const w = rect?.width ?? 300
  const h = rect?.height ?? 54
  return {
    x: Math.max(8, Math.min(window.innerWidth - w - 8, x)),
    y: Math.max(8, Math.min(window.innerHeight - h - 8, y)),
  }
}
function onPointerDown(e: PointerEvent) {
  if ((e.target as HTMLElement).closest('button')) return
  const rect = el.value?.getBoundingClientRect()
  if (!rect) return
  dragOffset = { x: e.clientX - rect.left, y: e.clientY - rect.top }
  dragging.value = true
  el.value?.setPointerCapture(e.pointerId)
  window.addEventListener('pointermove', onPointerMove)
  window.addEventListener('pointerup', onPointerUp, { once: true })
}
function onPointerMove(e: PointerEvent) {
  if (!dragging.value) return
  pos.value = clampToViewport(e.clientX - dragOffset.x, e.clientY - dragOffset.y)
}
function onPointerUp() {
  dragging.value = false
  window.removeEventListener('pointermove', onPointerMove)
  if (pos.value) {
    try {
      localStorage.setItem(LS_POS, JSON.stringify(pos.value))
    } catch {
      /* 忽略存储失败 */
    }
  }
}
onBeforeUnmount(() => window.removeEventListener('pointermove', onPointerMove))

const posStyle = computed(() =>
  pos.value ? { left: `${pos.value.x}px`, top: `${pos.value.y}px`, right: 'auto', bottom: 'auto' } : {},
)

function toggle() {
  if (isAudio.value) engine.toggle()
  else player.toggleTick++
}
function closeAll() {
  if (isAudio.value) engine.pause()
  player.close()
}
function expand() {
  if (isAudio.value) void router.push('/music')
  else player.expand()
}
function prevTrack() {
  if (!player.prev() && isAudio.value) engine.seek(0)
}
function nextTrack() {
  const r = player.advance()
  if (r === 'replay') {
    engine.seek(0)
    void engine.play()
  } else if (r === 'stop') {
    if (isAudio.value) engine.pause()
    player.close()
  }
}
</script>

<template>
  <Teleport to="body">
    <Transition name="mini">
      <div
        v-if="visible"
        ref="el"
        class="mini"
        :class="{ 'mini--dragging': dragging }"
        :style="posStyle"
        @pointerdown="onPointerDown"
      >
        <button class="mini__disc" type="button" title="展开播放器" @click="expand">
          <LnIcon :name="player.mode === 'video' ? 'video' : 'music'" :size="16" />
        </button>
        <span class="mini__name" :title="player.current?.name">{{ player.current?.name }}</span>
        <button class="mini__btn" type="button" title="上一首" :disabled="!player.hasPrev" @click="prevTrack">
          <LnIcon name="prev" :size="15" />
        </button>
        <button class="mini__btn" type="button" :title="playing ? '暂停' : '播放'" @click="toggle">
          <LnIcon :name="playing ? 'pause' : 'play'" :size="16" />
        </button>
        <button class="mini__btn" type="button" title="下一首" :disabled="!player.hasNext" @click="nextTrack">
          <LnIcon name="next" :size="15" />
        </button>
        <button class="mini__btn" type="button" title="关闭" @click="closeAll">
          <LnIcon name="x" :size="15" />
        </button>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.mini {
  position: fixed;
  right: var(--sp-4);
  bottom: var(--sp-4);
  z-index: 700;
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  box-shadow: 0 6px 24px rgb(15 23 42 / 0.35);
  box-shadow: 0 6px 24px color-mix(in srgb, var(--l-ink) 35%, transparent);
  max-width: min(400px, 86vw);
  cursor: grab;
  touch-action: none;
  user-select: none;
}
.mini--dragging { cursor: grabbing; opacity: 0.92; }
.mini__disc {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--l-primary);
  color: var(--l-on-primary);
  flex: none;
}
.mini__disc--spin { animation: mini-spin 8s linear infinite; }
@keyframes mini-spin { to { transform: rotate(360deg); } }
.mini__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-sm);
}
.mini__btn {
  width: var(--touch-target);
  height: var(--touch-target);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  color: var(--l-text-dim);
  flex: none;
  transition: color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.mini__btn:hover { color: var(--l-text); background: var(--l-surface-high); }

.mini-enter-active, .mini-leave-active { transition: all var(--dur) var(--ease); }
.mini-enter-from, .mini-leave-to { opacity: 0; transform: translateY(10px); }
</style>
