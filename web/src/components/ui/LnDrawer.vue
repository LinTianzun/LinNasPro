<script setup lang="ts">
// 抽屉:左侧(移动端导航)或右侧(操作面板)滑入,遮罩点击 / ESC 收起。
import { onBeforeUnmount, onMounted, watch } from 'vue'

const props = withDefaults(
  defineProps<{
    modelValue: boolean
    side?: 'left' | 'right'
    title?: string
  }>(),
  { side: 'left', title: '' },
)

const emit = defineEmits<{ 'update:modelValue': [v: boolean] }>()

function close() {
  emit('update:modelValue', false)
}
function onKey(e: KeyboardEvent) {
  if (e.key === 'Escape' && props.modelValue) close()
}
onMounted(() => window.addEventListener('keydown', onKey))
onBeforeUnmount(() => window.removeEventListener('keydown', onKey))

watch(
  () => props.modelValue,
  (open) => {
    document.body.style.overflow = open ? 'hidden' : ''
  },
)
</script>

<template>
  <Teleport to="body">
    <Transition :name="`ln-drawer-${side}`">
      <div v-if="modelValue" class="ln-drawer__mask" @click.self="close">
        <div
          class="ln-drawer__panel"
          :class="`ln-drawer__panel--${side}`"
          role="dialog"
          aria-modal="true"
          :aria-label="title || '面板'"
        >
          <header v-if="title" class="ln-drawer__head">
            <h2 class="ln-drawer__title">{{ title }}</h2>
            <button class="ln-drawer__close" type="button" title="收起" @click="close">✕</button>
          </header>
          <div class="ln-drawer__body">
            <slot />
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.ln-drawer__mask {
  position: fixed;
  inset: 0;
  z-index: 900;
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: var(--l-ink);  background: color-mix(in srgb, var(--l-ink) 60%, transparent);
}
.ln-drawer__panel {
  position: absolute;
  top: 0;
  bottom: 0;
  width: min(300px, 84vw);
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
}
.ln-drawer__panel--left {
  left: 0;
  border-radius: 0 var(--radius-xl) var(--radius-xl) 0;
}
.ln-drawer__panel--right {
  right: 0;
  border-radius: var(--radius-xl) 0 0 var(--radius-xl);
}
.ln-drawer__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--sp-4);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.ln-drawer__title { font-size: var(--fs-lg); }
.ln-drawer__close {
  color: var(--l-text-dim);
  padding: var(--sp-1) var(--sp-2);
  border-radius: var(--radius-sm);
}
.ln-drawer__close:hover { color: var(--l-text); background: var(--l-surface-high); }
.ln-drawer__body {
  flex: 1;
  overflow-y: auto;
  padding: var(--sp-3);
}

.ln-drawer-left-enter-active, .ln-drawer-left-leave-active,
.ln-drawer-right-enter-active, .ln-drawer-right-leave-active {
  transition: opacity var(--dur) var(--ease);
}
.ln-drawer-left-enter-active .ln-drawer__panel, .ln-drawer-left-leave-active .ln-drawer__panel {
  transition: transform var(--dur) var(--ease);
}
.ln-drawer-right-enter-active .ln-drawer__panel, .ln-drawer-right-leave-active .ln-drawer__panel {
  transition: transform var(--dur) var(--ease);
}
.ln-drawer-left-enter-from, .ln-drawer-left-leave-to { opacity: 0; }
.ln-drawer-left-enter-from .ln-drawer__panel, .ln-drawer-left-leave-to .ln-drawer__panel { transform: translateX(-100%); }
.ln-drawer-right-enter-from, .ln-drawer-right-leave-to { opacity: 0; }
.ln-drawer-right-enter-from .ln-drawer__panel, .ln-drawer-right-leave-to .ln-drawer__panel { transform: translateX(100%); }
</style>
