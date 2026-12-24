<script setup lang="ts">
// 工具段:网格/列表切换 + 可选的全选与刷新图标按钮(参考图顶栏右侧四图标组)。
// 「我的文件」里此前有三份实现:FileToolbar 的 .ftb__toggle、BrowseView 的 .browse__viewseg、
// ComboView 的 .combo__seg——尺寸/选中态各不相同;这里承载 BrowseView 顶栏的图标组。
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import type { ViewMode } from '@/stores/browse'

withDefaults(
  defineProps<{
    mode: ViewMode
    ariaLabel?: string
    /** 显示全选图标按钮(目录列表) */
    showSelectAll?: boolean
    /** 显示刷新图标按钮 */
    showRefresh?: boolean
    /** 全选状态:决定图标显示为未选 / 半选 / 已选 */
    allSelected?: boolean
    someSelected?: boolean
    /** 全选按钮 data-testid:聚合页沿用旧 testid 兼容既有用例 */
    selectTestId?: string
  }>(),
  { ariaLabel: '视图切换', showSelectAll: false, showRefresh: false, allSelected: false, someSelected: false, selectTestId: 'toolbar-select-all' },
)
const emit = defineEmits<{
  (e: 'update:mode', v: ViewMode): void
  (e: 'toggleAll'): void
  (e: 'refresh'): void
}>()
</script>

<template>
  <div class="vseg" role="group" :aria-label="ariaLabel">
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
    <LnBtn
      v-if="showSelectAll"
      variant="ghost"
      size="sm"
      class="vseg__icon"
      :class="{ 'is-on': allSelected }"
      :icon="allSelected ? 'check-square' : someSelected ? 'minus' : 'square'"
      :title="allSelected ? '取消全选' : '全选'"
      :aria-label="allSelected ? '取消全选' : '全选'"
      :data-testid="selectTestId"
      :aria-pressed="allSelected"
      @click="emit('toggleAll')"
    />
    <LnBtn
      v-if="showRefresh"
      variant="ghost"
      size="sm"
      class="vseg__icon"
      icon="refresh"
      title="刷新"
      aria-label="刷新"
      data-testid="toolbar-refresh"
      @click="emit('refresh')"
    />
  </div>
</template>

<style scoped>
.vseg {
  display: inline-flex;
  flex: none;
  align-items: center;
  gap: 2px;
  padding: 3px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
}
.vseg__btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--l-text-dim);
  cursor: pointer;
  transition: background-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.vseg__btn:hover { color: var(--l-primary); background: var(--l-surface-high); }
/* 选中段:浅主题色底 + 主题色图标,零投影(参考图高亮方块)。 */
.vseg__btn.is-on {
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
  color: var(--l-primary);
}
.vseg :deep(.vseg__icon) {
  width: 30px;
  height: 30px;
  min-height: 0;
  padding: 0;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--l-text-dim);
}
.vseg :deep(.vseg__icon:hover:not(:disabled)),
.vseg :deep(.vseg__icon:active:not(:disabled)) {
  transform: none;
  box-shadow: none;
  filter: none;
  background: var(--l-surface-high);
  color: var(--l-primary);
}
.vseg :deep(.vseg__icon::after) { display: none; }
.vseg :deep(.vseg__icon.is-on) {
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
  color: var(--l-primary);
}
</style>