<script setup lang="ts">
// 迷你播放器:视频最小化 / 音频跨页播放时左下角悬浮条。
// 音频态直接读 audioEngine(与音乐页内嵌卡同源);/music 路由下隐藏(内嵌卡接管)。
import { computed } from 'vue'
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
  () => player.open && (player.minimized || isAudio.value) && !(route.path === '/music'),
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
</script>

<template>
  <Teleport to="body">
    <Transition name="mini">
      <div v-if="visible" class="mini">
        <button class="mini__disc" type="button" title="展开播放器" @click="expand">
          <LnIcon :name="player.mode === 'video' ? 'video' : 'music'" :size="16" />
        </button>
        <span class="mini__name" :title="player.current?.name">{{ player.current?.name }}</span>
        <button class="mini__btn" type="button" :title="playing ? '暂停' : '播放'" @click="toggle">
          <LnIcon :name="playing ? 'pause' : 'play'" :size="16" />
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
  left: var(--sp-4);
  bottom: var(--sp-4);
  z-index: 700;
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  box-shadow: 0 6px 24px color-mix(in srgb, var(--l-ink) 35%, transparent);
  max-width: min(360px, 80vw);
}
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
  width: 30px;
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  color: var(--l-text-dim);
  flex: none;
}
.mini__btn:hover { color: var(--l-text); background: var(--l-surface-high); }

.mini-enter-active, .mini-leave-active { transition: all var(--dur) var(--ease); }
.mini-enter-from, .mini-leave-to { opacity: 0; transform: translateY(10px); }
</style>
