<script setup lang="ts">
// 列表 / 网格视图段(两枚图标胶囊)。
// 「我的文件」里此前有三份实现:FileToolbar 的 .ftb__toggle、BrowseView 的 .browse__viewseg、
// ComboView 的 .combo__seg——尺寸/选中态各不相同,改一次要改三处。这里先收 BrowseView 的两处
// (按类型页 + 全部文件根),FileToolbar 与 ComboView 后续再并。
import LnIcon from '@/components/ui/LnIcon.vue'
import type { ViewMode } from '@/stores/browse'

withDefaults(defineProps<{ mode: ViewMode; ariaLabel?: string }>(), { ariaLabel: '视图切换' })
const emit = defineEmits<{ (e: 'update:mode', v: ViewMode): void }>()
</script>

<template>
  <div class="vseg" role="group" :aria-label="ariaLabel">
    <button
      class="vseg__btn"
      :class="{ 'is-on': mode === 'list' }"
      type="button"
      title="列表"
      aria-label="列表"
      data-testid="view-list"
      :aria-pressed="mode === 'list'"
      @click="emit('update:mode', 'list')"
    >
      <LnIcon name="list" :size="16" />
    </button>
    <button
      class="vseg__btn"
      :class="{ 'is-on': mode === 'grid' }"
      type="button"
      title="网格"
      aria-label="网格"
      data-testid="view-grid"
      :aria-pressed="mode === 'grid'"
      @click="emit('update:mode', 'grid')"
    >
      <LnIcon name="grid" :size="16" />
    </button>
  </div>
</template>

<style scoped>
.vseg {
  display: inline-flex;
  flex: none;
  gap: 2px;
  padding: 2px;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
}
.vseg__btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 26px;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.vseg__btn:hover { color: var(--l-primary); }
/* 选中段:底色 + 内描边,零投影(扁平约束;outline 1px/-1px 才不会有方角)。 */
.vseg__btn.is-on {
  background: var(--l-surface);
  color: var(--l-primary);
  outline: var(--stroke) solid rgb(15 23 42 / 0.10);
  outline: var(--stroke) solid color-mix(in srgb, var(--l-ink) 12%, transparent);
  outline-offset: -1px;
}
</style>
