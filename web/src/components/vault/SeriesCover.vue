<script setup lang="ts">
// 系列封面:外链 / 保险箱内文件缩略图 / 纯色 / 自动(系列内第一张媒体)/ 首字兜底。
// 决策交给纯函数 planSeriesCover,组件只负责渲染与加载失败降级。
import { computed, ref, watch } from 'vue'
import { planSeriesCover, type SeriesCoverInput } from '@/lib/vaultSeriesPick'

const props = withDefaults(
  defineProps<{
    input: SeriesCoverInput
    size?: 'sm' | 'md' | 'lg'
  }>(),
  { size: 'md' },
)

const failed = ref(false)
watch(
  () => [props.input.cover, props.input.autoThumb, props.input.name],
  () => {
    failed.value = false
  },
)

const plan = computed(() => planSeriesCover(props.input))
const showImg = computed(() => (plan.value.kind === 'url' || plan.value.kind === 'vault' || plan.value.kind === 'auto') && !failed.value)
</script>

<template>
  <div
    class="scov"
    :class="[`scov--${props.size}`, plan.kind === 'color' || plan.kind === 'initial' ? `scov--tone-${plan.color || 'primary'}` : '']"
    data-testid="series-cover"
    :data-kind="plan.kind"
  >
    <img v-if="showImg" :src="plan.src" class="scov__img" loading="lazy" decoding="async" alt="" @error="failed = true">
    <span v-else class="scov__initial">{{ plan.initial }}</span>
    <slot />
  </div>
</template>

<style scoped>
.scov {
  position: relative;
  flex: none;
  display: grid;
  place-items: center;
  overflow: hidden;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-on-primary);
  font-weight: 650;
  user-select: none;
}
.scov--sm { width: 40px; height: 40px; border-radius: var(--radius-sm); font-size: var(--fs-md); }
.scov--md { width: 72px; height: 72px; font-size: var(--fs-2xl); }
.scov--lg { width: 112px; height: 112px; font-size: var(--fs-display); border-radius: var(--radius-lg); }
.scov__img { width: 100%; height: 100%; object-fit: cover; display: block; }
.scov__initial { line-height: 1; }
.scov--tone-primary { background: var(--l-primary); }
.scov--tone-mint { background: var(--l-mint); color: #07231a; }
.scov--tone-amber { background: var(--l-amber); color: #2a1d06; }
.scov--tone-rose { background: #f58fa6; color: #2b0710; }
.scov--tone-violet { background: #b9a3f7; color: #170a34; }
.scov--tone-sky { background: #8ecdf7; color: #04223a; }
.scov--tone-slate { background: var(--l-outline); color: var(--l-text); }
</style>
