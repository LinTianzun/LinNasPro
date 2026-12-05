<script setup lang="ts">
// P0 占位视图:各功能视图将在 P1~P4 阶段逐个替换为真实实现。
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import LnCard from '@/components/ui/LnCard.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'

const route = useRoute()
const title = computed(() => (route.meta.title as string) ?? '视图')
const icon = computed(() => (route.meta.icon as string) ?? 'info')
</script>

<template>
  <div class="ph">
    <div class="ph__head">
      <h1 class="ph__title">{{ title }}</h1>
    </div>
    <LnCard>
      <LnEmptyState
        :icon="icon"
        :title="`${title} 视图施工中`"
        hint="此视图属于 Web 端重构的后续阶段(P1~P4),当前阶段交付了导航骨架、主题系统与登录会话。"
      >
      </LnEmptyState>
    </LnCard>
  </div>
</template>

<style scoped>
.ph {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.ph__title {
  font-size: var(--fs-2xl);
  font-weight: 700;
  letter-spacing: -0.01em;
}
</style>
