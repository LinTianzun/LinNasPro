<script setup lang="ts">
// 四个聚合范围共用的状态标语法:图标 + 文案 + 语义色 + data-status。
// 收藏失效角标、分享状态标、回收站剩余时间都走这一份,避免同一件事在不同
// 卡片里出现「有图标没颜色 / 有颜色没语义 / 只剩纯文字」三种写法。
import LnIcon from '@/components/ui/LnIcon.vue'

type AggStatusTone = 'neutral' | 'ok' | 'warn' | 'urgent' | 'info' | 'expired'

withDefaults(
  defineProps<{
    label: string
    tone?: AggStatusTone
    icon?: string
  }>(),
  { tone: 'neutral', icon: '' },
)
</script>

<template>
  <span class="aggstatus" :class="`aggstatus--${$props.tone}`" :data-status="$props.tone">
    <LnIcon v-if="$props.icon" :name="$props.icon" :size="12" />
    <span class="aggstatus__label">{{ $props.label }}</span>
  </span>
</template>

<style scoped>
.aggstatus {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 1px 7px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  line-height: 16px;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.aggstatus__label { min-width: 0; overflow: hidden; text-overflow: ellipsis; }
.aggstatus--ok {
  color: var(--l-success);
  border-color: var(--l-success);
  border-color: var(--l-success);  border-color: color-mix(in srgb, var(--l-success) 34%, transparent);
}
.aggstatus--warn {
  color: var(--l-amber);
  border-color: var(--l-amber);
  border-color: var(--l-amber);  border-color: color-mix(in srgb, var(--l-amber) 40%, transparent);
}
.aggstatus--urgent,
.aggstatus--expired {
  color: var(--l-danger);
  border-color: var(--l-danger);
  border-color: var(--l-danger);  border-color: color-mix(in srgb, var(--l-danger) 34%, transparent);
}
.aggstatus--info {
  color: var(--l-primary);
  border-color: var(--l-primary);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 32%, transparent);
}
.aggstatus--expired .aggstatus__label { text-decoration: line-through; }
</style>
