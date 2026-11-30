<script setup lang="ts">
// 卡片容器:bg_card 对应物 —— surface 底 + radius-lg + 1px outline 描边,无阴影(扁平)。
withDefaults(defineProps<{ pad?: boolean }>(), { pad: true })
</script>

<template>
  <section class="ln-card" :class="{ 'ln-card--pad': pad }">
    <slot />
  </section>
</template>

<style scoped>
.ln-card {
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  box-shadow: var(--card-shadow);
}
.ln-card--pad { padding: var(--sp-4); }
</style>
