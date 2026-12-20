<script setup lang="ts">
// 能力标签徽章:统一走 AggStatusTag(图标 + 文案 + 语义色 + data-status),
// 不在各处手写带色 chip。标签→文案/色阶的映射固定在 lib/toolsCapabilities.ts。
import { computed } from 'vue'
import AggStatusTag from '@/features/browse/AggStatusTag.vue'
import { capabilityMeta } from '@/lib/toolsCapabilities'

const props = withDefaults(
  defineProps<{
    value: string
    /** 紧凑模式(列表行里)只显示文案,不显示解释。 */
    compact?: boolean
  }>(),
  { compact: false },
)

const meta = computed(() => capabilityMeta(props.value))
</script>

<template>
  <AggStatusTag
    class="toolcap"
    :class="{ 'toolcap--compact': compact }"
    :label="meta.label"
    :tone="meta.tone"
    :icon="meta.icon"
    :data-capability="$props.value"
    :title="meta.hint"
  />
</template>

<style scoped>
/* 只加定位/密度,不加颜色:颜色语义归 AggStatusTag */
.toolcap { max-width: 100%; }
.toolcap--compact { font-size: var(--fs-micro); }
</style>
