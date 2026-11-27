<script setup lang="ts">
// 迷你播放器:播放器最小化后左下角悬浮条,控制播放/暂停与展开/关闭。
import { ref } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { usePlayerStore } from '@/stores/player'

const player = usePlayerStore()
const playing = ref(false)
// 与 PlayerModal 的媒体状态联动:直接控制 store 中的 mediaEl 不现实,
// 这里通过自定义事件桥:PlayerModal 监听 store 上的命令令牌。
// 简化实现:MiniPlayer 不直接持有媒体元素,而是触发 store 计数器,PlayerModal 监听。
import { watch } from 'vue'

function toggle() {
  player.toggleTick++
}
function closeAll() {
  player.close()
}

watch(
  () => player.playingTick,
  (v) => {
    playing.value = v % 2 === 1
  },
)
</script>

<template>
  <Teleport to="body">
    <Transition name="mini">
      <div v-if="player.open && player.minimized" class="mini">
        <button class="mini__disc" type="button" title="展开播放器" @click="player.expand()">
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
