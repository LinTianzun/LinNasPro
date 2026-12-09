<script setup lang="ts">
// 四个聚合范围共用的三态出口:加载骨架 / 失败重试 / 空态。
// 有数据时失败只给一条内联提示,不再把已经加载出来的列表整块替换掉。
import LnBtn from '@/components/ui/LnBtn.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSkeleton from '@/components/ui/LnSkeleton.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import type { AggScope } from './aggRows'

const SCOPE_ICON: Record<AggScope, string> = {
  favorites: 'star',
  collections: 'film',
  shares: 'link',
  trash: 'trash',
}

const props = withDefaults(
  defineProps<{
    scope: AggScope
    loading?: boolean
    error?: string
    hasRows?: boolean
    title: string
    hint: string
  }>(),
  { loading: false, error: '', hasRows: false },
)
defineEmits<{ retry: [] }>()
</script>

<template>
  <div class="agg-state">
    <div v-if="props.error && props.hasRows" class="agg-state__inline" role="alert" data-testid="agg-error">
      <LnIcon name="alert" :size="14" />
      <span>{{ props.error }}</span>
      <LnBtn size="sm" variant="ghost" data-testid="agg-error-retry" @click="$emit('retry')">重试</LnBtn>
    </div>
    <LnSkeleton v-else-if="props.loading && !props.hasRows" :rows="5" variant="rows" class="agg-state__skel" />
    <LnErrorState
      v-else-if="props.error"
      title="这一范围没加载出来"
      :hint="props.error"
      data-testid="agg-error"
      @retry="$emit('retry')"
    />
    <slot v-else-if="!props.hasRows">
      <LnEmptyState
        compact
        :icon="SCOPE_ICON[props.scope]"
        :title="props.title"
        :hint="props.hint"
        class="agg-state__empty"
        data-testid="agg-empty"
      />
    </slot>
  </div>
</template>

<style scoped>
.agg-state { display: contents; }
.agg-state__inline {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
}
.agg-state__inline > span { flex: 1 1 auto; }
.agg-state__skel { margin: var(--sp-3) 0; }
.agg-state__empty { padding: var(--sp-4) 0; }
</style>
