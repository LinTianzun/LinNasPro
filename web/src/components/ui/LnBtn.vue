<script setup lang="ts">
// 按钮:primary(主题色填充)/ tonal(次级表面+描边)/ danger / ghost(纯图标或文字)。
// 对应 Android DESIGN.md 的 BtnPrimary / BtnTonal。
import LnIcon from './LnIcon.vue'

withDefaults(
  defineProps<{
    variant?: 'primary' | 'tonal' | 'danger' | 'ghost'
    size?: 'md' | 'sm'
    icon?: string
    loading?: boolean
    disabled?: boolean
    block?: boolean
  }>(),
  { variant: 'tonal', size: 'md', icon: '', loading: false, disabled: false, block: false },
)

const emit = defineEmits<{ click: [e: MouseEvent] }>()
</script>

<template>
  <button
    class="ln-btn"
    :class="[`ln-btn--${variant}`, `ln-btn--${size}`, { 'ln-btn--block': block }]"
    :disabled="disabled || loading"
    @click="emit('click', $event)"
  >
    <span v-if="loading" class="ln-btn__spinner" aria-hidden="true" />
    <LnIcon v-else-if="icon" :name="icon" :size="size === 'sm' ? 15 : 17" />
    <span v-if="$slots.default" class="ln-btn__text"><slot /></span>
  </button>
</template>

<style scoped>
.ln-btn {
  --btn-sheen: color-mix(in srgb, var(--l-primary) 16%, transparent);
  position: relative;
  overflow: hidden;
  isolation: isolate;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: var(--sp-2);
  min-height: var(--btn-h);
  padding: 0 var(--sp-4);
  border-radius: var(--radius-md);
  border: var(--stroke) solid transparent;
  font-size: var(--fs-md);
  font-weight: var(--fw-medium);
  transition: filter var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease),
    border-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease),
    box-shadow var(--dur-fast) var(--ease);
  user-select: none;
}
.ln-btn:not(:disabled):hover {
  filter: brightness(1.08);
  transform: translateY(-1px);
  box-shadow: var(--sh-2);
}
.ln-btn:not(:disabled):active {
  filter: brightness(0.94);
  transform: translateY(1px);
  box-shadow: none;
}

/* 悬停扫光:一条斜向高光从左掠到右(纯 transform,不触发布局) */
.ln-btn::after {
  content: '';
  position: absolute;
  inset: -1px;
  z-index: -1;
  pointer-events: none;
  background: linear-gradient(
    100deg,
    transparent 22%,
    var(--btn-sheen) 48%,
    transparent 74%
  );
  transform: translateX(-130%);
  transition: transform var(--dur-slow) var(--ease-out-expo);
}
.ln-btn:not(:disabled):hover::after { transform: translateX(130%); }

.ln-btn--sm {
  min-height: var(--btn-h-sm);
  padding: 0 var(--sp-3);
  font-size: var(--fs-sm);
}

.ln-btn--primary {
  background: var(--l-primary);
  background: var(--l-primary);  background: linear-gradient(180deg, color-mix(in srgb, var(--l-primary) 88%, white), var(--l-primary));
  color: var(--l-on-primary);
  box-shadow: var(--sh-hl-strong);
}
.ln-btn--tonal {
  background: var(--l-surface-high);
  border-color: var(--l-outline);
  color: var(--l-text);
}
.ln-btn--danger {
  background: transparent;
  border-color: var(--l-danger);
  color: var(--l-danger);
}
.ln-btn--danger:not(:disabled):hover { background: var(--l-danger); color: var(--l-surface); }
.ln-btn--ghost {
  background: transparent;
  color: var(--l-text);
}
.ln-btn--ghost:not(:disabled):hover { background: var(--l-surface-high); }

.ln-btn--block { width: 100%; }

/* 按钮文本不折行:窄弹窗 / 卡片操作行里按钮被挤压时,标签绝不换成两行。 */
.ln-btn__text { min-width: 0; white-space: nowrap; }
.ln-btn--sm .ln-btn__text { font-size: var(--fs-sm); }

.ln-btn__spinner {
  width: 15px;
  height: 15px;
  border-radius: 50%;
  border: 2px solid currentColor;
  border-right-color: transparent;
  animation: ln-spin 0.7s linear infinite;
}
@keyframes ln-spin {
  to { transform: rotate(360deg); }
}
</style>
