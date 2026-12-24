<script setup lang="ts">
// 空状态:同心圆占位(对应 Android bg_empty)+ 标题 + 说明。
// compact 用于卡片内/侧栏这种小空间:缩小插画与内边距,避免把容器撑高。
import LnIcon from './LnIcon.vue'

withDefaults(
  defineProps<{ icon?: string; title: string; hint?: string; compact?: boolean }>(),
  { icon: '', hint: '', compact: false },
)
</script>

<template>
  <div class="ln-empty" :class="{ 'ln-empty--compact': compact }">
    <div class="ln-empty__art">
      <span class="ln-empty__ring" />
      <span class="ln-empty__ring ln-empty__ring--inner" />
      <LnIcon v-if="icon" :name="icon" :size="26" class="ln-empty__ic" />
    </div>
    <p class="ln-empty__title">{{ title }}</p>
    <p v-if="hint" class="ln-empty__hint">{{ hint }}</p>
    <div v-if="$slots.default" class="ln-empty__actions"><slot /></div>
  </div>
</template>

<style scoped>
.ln-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--sp-2);
  padding: var(--sp-8) var(--sp-4);
  text-align: center;
}
.ln-empty__art {
  position: relative;
  width: 96px;
  height: 96px;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: var(--sp-2);
  border-radius: 50%;
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface-high));
}
.ln-empty__ring {
  position: absolute;
  inset: 0;
  border: 2px dashed var(--l-outline);
  border-radius: 50%;
}
.ln-empty__ring--inner {
  inset: 20px;
  border-style: solid;
  border-color: var(--l-outline);
}
.ln-empty__ic {
  position: relative;
  color: var(--l-primary);
}
.ln-empty__title {
  font-size: var(--fs-lg);
  font-weight: var(--fw-semibold);
  color: var(--l-text);
}
.ln-empty__hint {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  max-width: 420px;
  line-height: 1.6;
}
.ln-empty__actions { margin-top: var(--sp-3); display: flex; gap: var(--sp-2); }
/* 紧凑版:卡片/侧栏里用,插画 56px、上下留白减半 */
.ln-empty--compact { gap: 6px; padding: var(--sp-4) var(--sp-3); }
.ln-empty--compact .ln-empty__art { width: 56px; height: 56px; }
.ln-empty--compact .ln-empty__ring--inner { inset: 11px; }
.ln-empty--compact .ln-empty__ic { --ic-size: 18px; }
.ln-empty--compact .ln-empty__title { font-size: var(--fs-sm); }
</style>
