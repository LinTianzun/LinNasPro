<script setup lang="ts">
// 表单字段包装:标签 + 控件 + 可选说明文字。
defineProps<{ label: string; hint?: string }>()
</script>

<template>
  <label class="ln-field">
    <span class="ln-field__label">{{ label }}</span>
    <slot />
    <span v-if="hint" class="ln-field__hint">{{ hint }}</span>
  </label>
</template>

<style scoped>
.ln-field {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
}
.ln-field__label {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.ln-field__hint {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
</style>
