<script setup lang="ts">
// 页面级错误块:一句话原因 + 重试按钮。与 LnEmptyState 区分:空态是"没有数据",这里是"没取到数据"。
import LnBtn from './LnBtn.vue'
import LnIcon from './LnIcon.vue'

withDefaults(
  defineProps<{
    title?: string
    hint?: string
    retryText?: string
    busy?: boolean
  }>(),
  { title: '加载失败', hint: '', retryText: '重试', busy: false },
)
defineEmits<{ retry: [] }>()
</script>

<template>
  <div class="errstate" role="alert">
    <span class="errstate__ic"><LnIcon name="alert" :size="22" /></span>
    <b class="errstate__title">{{ title }}</b>
    <p v-if="hint" class="errstate__hint">{{ hint }}</p>
    <LnBtn size="sm" :disabled="busy" @click="$emit('retry')">{{ busy ? '重试中…' : retryText }}</LnBtn>
  </div>
</template>

<style scoped>
.errstate {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-8) var(--sp-4);
  text-align: center;
  border: var(--stroke) dashed var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
}
.errstate__ic {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: var(--radius-md);
  color: var(--l-danger);
  background: var(--l-surface);
  background: var(--l-danger);  background: color-mix(in srgb, var(--l-danger) 12%, transparent);
}
.errstate__title {
  font-size: var(--fs-md);
  font-weight: 600;
}
.errstate__hint {
  margin: 0;
  max-width: 46ch;
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
}
</style>
