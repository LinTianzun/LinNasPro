<!--
  骨架屏:加载中的占位。
  之前只有「存储空间」7 个页签有骨架,收藏/合集/分享/回收站加载时是一行 13px 灰字,
  跟空态长得一模一样。这里抽成一个组件,列表用 rows、卡片墙用 grid。
-->
<template>
  <div
    class="ln-skel"
    :class="{ 'ln-skel--grid': variant === 'grid' }"
    aria-busy="true"
    aria-live="polite"
    data-testid="skeleton"
  >
    <span v-for="i in rows" :key="i" class="ln-skel__row" />
  </div>
</template>

<script setup lang="ts">
withDefaults(defineProps<{ rows?: number; variant?: 'rows' | 'grid' }>(), {
  rows: 4,
  variant: 'rows',
})
</script>

<style scoped>
@keyframes ln-skel-band {
  from { transform: translateX(-110%); }
  to { transform: translateX(110%); }
}
.ln-skel { display: flex; flex-direction: column; gap: 10px; padding: var(--sp-3) 2px; }
.ln-skel--grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(160px, 1fr)); gap: var(--sp-3); }
.ln-skel__row {
  position: relative;
  overflow: hidden;
  height: 48px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
}
/* 斜向光带用 transform 平移,不重算 background-position,低端 GPU 也稳 */
.ln-skel__row::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(
    100deg,
    transparent 30%,
    color-mix(in srgb, var(--l-surface) 80%, transparent) 50%,
    transparent 70%
  );
  animation: ln-skel-band 1.35s var(--ease) infinite;
}
.ln-skel--grid .ln-skel__row { height: 150px; }
@media (prefers-reduced-motion: reduce) {
  .ln-skel__row::after { animation: none; opacity: 0; }
}
</style>
