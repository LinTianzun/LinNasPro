<script setup lang="ts">
// 中上工具条:类型筛选 · 排序 · 视图切换 · 全选。
// 纯受控组件:所有值来自 props,变更通过事件交回父级(偏好持久化在 browse store)。
import { computed, ref, watch } from 'vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import type { SortDir, SortKey, TypeFilter, ViewMode } from '@/stores/browse'

const props = withDefaults(
  defineProps<{
    typeFilter: TypeFilter
    sortKey: SortKey
    sortDir: SortDir
    mode: ViewMode
    /** 当前视图是否已全部勾选 */
    allSelected: boolean
    /** 已勾选但不全(复选框半选态) */
    someSelected: boolean
    /** 当前视图条目数,0 时全选不可用 */
    entryCount: number
    /** 库内目录才显示筛选/排序/全选;库入口页只留视图切换。 */
    full?: boolean
    /** 单独覆盖三块可见性:聚合视图保留排序与视图切换、隐藏筛选与全选。 */
    showFilters?: boolean
    showSort?: boolean
    showSelectAll?: boolean
  }>(),
  { full: true },
)

const showF = computed(() => props.showFilters ?? props.full)
const showS = computed(() => props.showSort ?? props.full)
const showA = computed(() => props.showSelectAll ?? props.full)

const emit = defineEmits<{
  'update:typeFilter': [v: TypeFilter]
  'update:sortKey': [v: SortKey]
  'update:sortDir': [v: SortDir]
  'update:mode': [v: ViewMode]
  toggleAll: []
}>()

const SORT_OPTIONS = [
  { value: 'name', label: '名称' },
  { value: 'size', label: '大小' },
  { value: 'time', label: '时间' },
]

const FILTERS: { key: TypeFilter; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'folder', label: '文件夹' },
  { key: 'video', label: '视频' },
  { key: 'image', label: '图片' },
  { key: 'audio', label: '音频' },
  { key: 'doc', label: '文档' },
  { key: 'archive', label: '压缩包' },
  { key: 'other', label: '其他' },
]

// 半选态只能用 DOM 属性设置,无法靠模板绑定。
const selectAllRef = ref<HTMLInputElement | null>(null)
watch(
  () => props.someSelected,
  (v) => {
    if (selectAllRef.value) selectAllRef.value.indeterminate = v
  },
  { immediate: true },
)

function toggleDir() {
  emit('update:sortDir', props.sortDir === 'asc' ? 'desc' : 'asc')
}
</script>

<template>
  <div class="ftb">
    <div v-if="showF" class="ftb__filters">
      <LnChip
        v-for="f in FILTERS"
        :key="f.key"
        :active="typeFilter === f.key"
        clickable
        @click="emit('update:typeFilter', f.key)"
      >
        {{ f.label }}
      </LnChip>
    </div>

    <div class="ftb__ops">
      <template v-if="showS">
        <LnSelect
          :model-value="sortKey"
          class="ftb__sort"
          :options="SORT_OPTIONS"
          title="排序字段"
          @update:model-value="emit('update:sortKey', $event as SortKey)"
        />
        <button
          class="ftb__dir"
          type="button"
          :title="sortDir === 'asc' ? '升序(点击切换)' : '降序(点击切换)'"
          data-testid="sort-dir"
          @click="toggleDir"
        >
          <LnIcon :name="sortDir === 'asc' ? 'arrow-up' : 'arrow-down'" :size="15" />
        </button>
      </template>

      <div class="ftb__toggle">
        <button
          class="ftb__vt"
          :class="{ 'ftb__vt--on': mode === 'list' }"
          type="button"
          title="列表"
          data-testid="view-list"
          @click="emit('update:mode', 'list')"
        >
          <LnIcon name="list" :size="16" />
        </button>
        <button
          class="ftb__vt"
          :class="{ 'ftb__vt--on': mode === 'grid' }"
          type="button"
          title="网格"
          data-testid="view-grid"
          @click="emit('update:mode', 'grid')"
        >
          <LnIcon name="grid" :size="16" />
        </button>
      </div>

      <label v-if="showA" class="ftb__selectall" data-testid="select-all" :title="allSelected ? '取消全选' : '全选(Ctrl+A)'">
        <input
          ref="selectAllRef"
          type="checkbox"
          :checked="allSelected"
          :disabled="entryCount === 0"
          @change="emit('toggleAll')"
        >
        <span>全选</span>
      </label>
    </div>
  </div>
</template>

<style scoped>
.ftb {
  display: flex;
  flex: 1 1 auto;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  min-width: 0;
  flex-wrap: nowrap;
  overflow-x: auto;
  scrollbar-width: thin;
}
.ftb__filters { display: flex; flex: 1 1 auto; gap: 4px; min-width: 0; flex-wrap: nowrap; overflow-x: auto; scrollbar-width: thin; }
.ftb__filters > *, .ftb__filters :deep(.ln-chip) { flex: 0 0 auto; white-space: nowrap; }
.ftb__filters :deep(.ln-chip) { --chip-h: 24px; padding: 0 9px; font-size: var(--fs-caption); }
.ftb__filters :deep(.ln-chip__tx) { font-size: var(--fs-caption); white-space: nowrap; }
.ftb__ops { display: flex; flex: 0 0 auto; align-items: center; gap: 4px; flex-wrap: nowrap; }
.ftb__sort { width: auto; min-width: 92px; }
.ftb__dir {
  width: 32px;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
}
.ftb__dir:hover { color: var(--l-primary); background: var(--l-surface-high); }
.ftb__selectall {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0 var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  cursor: pointer;
  user-select: none;
}
.ftb__selectall span { font-size: var(--fs-caption); }
.ftb__selectall input { width: 16px; height: 16px; accent-color: var(--l-primary); cursor: pointer; }
.ftb__selectall input:indeterminate { accent-color: var(--l-primary); }
.ftb__toggle {
  display: inline-flex;
  gap: 2px;
  padding: 2px;
  border-radius: 9px;
  background: var(--l-surface-high);
}
.ftb__vt {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 26px;
  border-radius: 6px;
  color: var(--l-text-dim);
}
.ftb__vt--on {
  background: var(--l-surface);
  color: var(--l-primary);
  box-shadow: 0 1px 2px rgb(15 23 42 / 0.10);
  box-shadow: 0 1px 2px color-mix(in srgb, var(--l-ink) 10%, transparent);
}
@media (max-width: 720px) {
  .ftb { gap: var(--sp-1); }
}
</style>
