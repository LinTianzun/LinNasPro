<script setup lang="ts">
// 轻提示容器:固定底部居中,自动消失。
import { useToastStore } from '@/stores/toast'
import LnIcon from './LnIcon.vue'

const toastStore = useToastStore()
</script>

<template>
  <Teleport to="body">
    <div class="ln-toasts" aria-live="polite">
      <TransitionGroup name="ln-toast">
        <div
          v-for="t in toastStore.items"
          :key="t.id"
          class="ln-toast"
          :class="`ln-toast--${t.kind}`"
          role="status"
        >
          <LnIcon :name="t.kind === 'ok' ? 'check' : t.kind === 'err' ? 'info' : 'info'" :size="16" />
          <span>{{ t.text }}</span>
        </div>
      </TransitionGroup>
    </div>
  </Teleport>
</template>

<style scoped>
.ln-toasts {
  position: fixed;
  bottom: var(--sp-6);
  left: 50%;
  transform: translateX(-50%);
  z-index: 1200;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-2);
  pointer-events: none;
}
.ln-toast {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-4);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  font-size: var(--fs-sm);
  color: var(--l-text);
  box-shadow: none;
}
.ln-toast--ok svg { color: var(--l-success); }
.ln-toast--err { border-color: var(--l-danger); color: var(--l-danger); }
.ln-toast--info svg { color: var(--l-primary); }

.ln-toast-enter-active, .ln-toast-leave-active { transition: all var(--dur) var(--ease); }
.ln-toast-enter-from { opacity: 0; transform: translateY(8px); }
.ln-toast-leave-to { opacity: 0; transform: translateY(-6px); }
</style>
