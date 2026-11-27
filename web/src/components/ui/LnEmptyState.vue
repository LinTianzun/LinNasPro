<script setup lang="ts">
// 空状态:同心圆占位(对应 Android bg_empty)+ 标题 + 说明。
import LnIcon from './LnIcon.vue'

withDefaults(
  defineProps<{ icon?: string; title: string; hint?: string }>(),
  { icon: '', hint: '' },
)
</script>

<template>
  <div class="ln-empty">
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
  width: 88px;
  height: 88px;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: var(--sp-2);
}
.ln-empty__ring {
  position: absolute;
  inset: 0;
  border: 2px dashed var(--l-outline);
  border-radius: 50%;
}
.ln-empty__ring--inner {
  inset: 18px;
  border-style: solid;
  border-color: var(--l-surface-high);
}
.ln-empty__ic {
  position: relative;
  color: var(--l-text-dim);
}
.ln-empty__title {
  font-size: var(--fs-md);
  color: var(--l-text);
}
.ln-empty__hint {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  max-width: 420px;
}
.ln-empty__actions { margin-top: var(--sp-2); }
</style>
