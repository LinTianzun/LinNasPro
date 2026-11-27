<script setup lang="ts">
// 加载指示器。
withDefaults(defineProps<{ size?: number }>(), { size: 22 })
</script>

<template>
  <span class="ln-spinner" :style="{ width: `${size}px`, height: `${size}px` }" aria-label="加载中" />
</template>

<style scoped>
.ln-spinner {
  display: inline-block;
  border-radius: 50%;
  border: 2.5px solid var(--l-outline);
  border-top-color: var(--l-primary);
  animation: ln-rot 0.8s linear infinite;
}
@keyframes ln-rot {
  to { transform: rotate(360deg); }
}
</style>
