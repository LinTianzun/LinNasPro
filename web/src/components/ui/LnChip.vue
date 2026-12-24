<script setup lang="ts">
// 胶囊小标签/筛选 chip;active 时主题色描边高亮。
withDefaults(
  defineProps<{ active?: boolean; icon?: string; clickable?: boolean }>(),
  { active: false, icon: '', clickable: false },
)
const emit = defineEmits<{ click: [e: MouseEvent] }>()
</script>

<template>
  <button
    class="ln-chip"
    :class="{ 'ln-chip--active': active, 'ln-chip--clickable': clickable }"
    :type="clickable ? 'button' : 'button'"
    @click="clickable && emit('click', $event)"
  >
    <slot name="icon" />
    <span v-if="icon" class="ln-chip__ic-slot"><slot name="icon-fallback" /></span>
    <slot />
  </button>
</template>

<style scoped>
.ln-chip {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-1);
  padding: 4px var(--sp-3);
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  transition: all var(--dur-fast) var(--ease);
}
.ln-chip--clickable:hover { color: var(--l-text); }
.ln-chip--active {
  border-color: var(--l-primary);
  color: var(--l-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface-high));
}
</style>
