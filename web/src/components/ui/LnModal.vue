<script setup lang="ts">
// 模态对话框:Teleport + 遮罩 + ESC 关闭 + Enter 触发主按钮;radius-xl 大圆角(DESIGN.md 弹层规范)。
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnIcon from './LnIcon.vue'

const props = defineProps<{
  modelValue: boolean
  title?: string
  width?: string
}>()

const emit = defineEmits<{ 'update:modelValue': [v: boolean] }>()

const panelRef = ref<HTMLElement | null>(null)

function close() {
  emit('update:modelValue', false)
}

function onKey(e: KeyboardEvent) {
  if (!props.modelValue) return
  if (e.key === 'Escape') {
    close()
    return
  }
  // Enter = 确认:点一下底栏主按钮;按钮/多行文本自身聚焦时不代劳
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    const target = e.target as HTMLElement | null
    if (target?.tagName === 'BUTTON' || target?.tagName === 'TEXTAREA') return
    const btn = panelRef.value?.querySelector<HTMLButtonElement>(
      '.ln-modal__foot .ln-btn--primary:not(:disabled), .ln-modal__foot .ln-btn--danger:not(:disabled)',
    )
    if (btn) {
      e.preventDefault()
      btn.click()
    }
  }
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
    <Transition name="ln-modal">
      <div v-if="modelValue" class="ln-modal__mask" @click.self="close">
        <div ref="panelRef" class="ln-modal__panel" :style="{ maxWidth: width ?? '480px' }" role="dialog" aria-modal="true">
          <header v-if="title || $slots.header" class="ln-modal__head">
            <slot name="header">
              <h2 class="ln-modal__title">{{ title }}</h2>
            </slot>
            <button class="ln-modal__close" type="button" title="关闭" @click="close">
              <LnIcon name="x" :size="18" />
            </button>
          </header>
          <div class="ln-modal__body">
            <slot />
          </div>
          <footer v-if="$slots.footer" class="ln-modal__foot">
            <slot name="footer" />
          </footer>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.ln-modal__mask {
  position: fixed;
  inset: 0;
  z-index: 1000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--sp-4);
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-ink) 72%, transparent);
  backdrop-filter: blur(2px);
}
.ln-modal__panel {
  width: 100%;
  max-height: min(86vh, 720px);
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-xl);
  overflow: hidden;
}
.ln-modal__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--sp-4) var(--sp-4) var(--sp-2);
}
.ln-modal__title { font-size: var(--fs-lg); }
.ln-modal__close {
  width: 32px;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.ln-modal__close:hover { color: var(--l-text); background: var(--l-surface-high); }
.ln-modal__body {
  padding: var(--sp-2) var(--sp-4) var(--sp-4);
  overflow-y: auto;
}
.ln-modal__foot {
  display: flex;
  justify-content: flex-end;
  gap: var(--sp-2);
  padding: var(--sp-3) var(--sp-4) var(--sp-4);
  border-top: var(--stroke) solid var(--l-outline);
}

.ln-modal-enter-active, .ln-modal-leave-active { transition: opacity var(--dur) var(--ease); }
.ln-modal-enter-active .ln-modal__panel, .ln-modal-leave-active .ln-modal__panel {
  transition: transform var(--dur) var(--ease);
}
.ln-modal-enter-from, .ln-modal-leave-to { opacity: 0; }
.ln-modal-enter-from .ln-modal__panel, .ln-modal-leave-to .ln-modal__panel { transform: translateY(12px) scale(0.98); }
</style>
