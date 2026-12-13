<script setup lang="ts">
// 聚合视图通用筛选条:类型 / 搜索 / 排序 / 视图切换 / 全选。
// 批 2 起由 AggScopeView 接上 filterAggRows:类型键直接 import aggRows 的 AggFilterKind,
// 不再经 string 中转(批 0 的 P3 类型漂移隐患在此消掉)。
// showSort=false 时只留类型/搜索/全选,避免与 BrowseView 既有 FileToolbar 出现两套排序与视图切换。
import { ref, watch } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import LnInput from '@/components/ui/LnInput.vue'
import type { AggFilterKind, AggScope } from './aggRows'
import type { AggSortDir, AggSortKey } from './aggRows'

type ViewMode = 'grid' | 'list'

/** 选项顺序与 aggRows.AggFilterKind 一一对应(全部 + 7 类)。 */
const KINDS: { key: AggFilterKind; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'folder', label: '文件夹' },
  { key: 'image', label: '图片' },
  { key: 'video', label: '视频' },
  { key: 'audio', label: '音乐' },
  { key: 'doc', label: '文档' },
  { key: 'archive', label: '压缩包' },
  { key: 'other', label: '其它' },
]

const props = withDefaults(
  defineProps<{
    scope: AggScope
    filter?: string
    mode?: ViewMode
    sortKey?: AggSortKey
    sortDir?: AggSortDir
    showFilters?: boolean
    showSelectAll?: boolean
    /** 关闭后不再渲染排序/视图切换(BrowseView 已由 FileToolbar 提供)。 */
    showSort?: boolean
    allSelected?: boolean
    someSelected?: boolean
    count?: number
    selectedCount?: number
  }>(),
  {
    filter: '',
    mode: 'grid',
    sortKey: 'name',
    sortDir: 'asc',
    showFilters: false,
    showSelectAll: false,
    showSort: true,
    allSelected: false,
    someSelected: false,
    count: 0,
    selectedCount: 0,
  },
)

const emit = defineEmits<{
  (e: 'update:filter', value: string): void
  (e: 'update:mode', value: ViewMode): void
  (e: 'update:sort-key', value: AggSortKey): void
  (e: 'update:sort-dir', value: AggSortDir): void
  (e: 'select-all'): void
  (e: 'kind', value: AggFilterKind): void
}>()

const keyword = ref(props.filter)
const kind = ref<AggFilterKind>('all')
watch(
  () => props.filter,
  (v) => {
    if (v !== keyword.value) keyword.value = v
  },
)
function onKeyword(v: string): void {
  keyword.value = v
  emit('update:filter', v)
}
function pickKind(k: AggFilterKind): void {
  kind.value = k
  emit('kind', k)
}
</script>

<template>
  <div class="agfilter" :data-scope="props.scope">
    <label v-if="props.showSelectAll" class="agfilter__all">
      <input
        type="checkbox"
        :checked="props.allSelected"
        :indeterminate.prop="props.someSelected"
        @change="emit('select-all')"
      >
      全选
    </label>
    <span v-if="props.selectedCount" class="agfilter__sel">已选 {{ props.selectedCount }} 项</span>
    <div v-if="props.showFilters" class="agfilter__kinds" role="group" aria-label="类型筛选">
      <button
        v-for="k in KINDS"
        :key="k.key"
        class="agfilter__kind"
        :class="{ on: kind === k.key }"
        type="button"
        @click="pickKind(k.key)"
      >
        {{ k.label }}
      </button>
    </div>
    <LnInput
      v-if="props.showFilters"
      class="agfilter__search"
      :model-value="keyword"
      placeholder="搜索名称或路径…"
      @update:model-value="onKeyword"
    />
    <span class="agfilter__spacer" />
    <span v-if="props.count" class="agfilter__count">{{ props.count }} 项</span>
    <label v-if="props.showSort" class="agfilter__sort">
      <span>排序</span>
      <LnSelect
        class="agfilter__sortsel"
        :model-value="props.sortKey"
        title="排序方式"
        :options="[
          { value: 'name', label: '名称' },
          { value: 'size', label: '大小' },
          { value: 'time', label: '时间' },
        ]"
        @update:model-value="emit('update:sort-key', $event as AggSortKey)"
      />
      <button type="button" :title="props.sortDir === 'asc' ? '当前升序' : '当前降序'" @click="emit('update:sort-dir', props.sortDir === 'asc' ? 'desc' : 'asc')">
        <LnIcon :name="props.sortDir === 'asc' ? 'arrow-up' : 'arrow-down'" :size="14" />
      </button>
    </label>
    <div v-if="props.showSort" class="agfilter__seg" role="group" aria-label="视图切换">
      <button type="button" :class="{ on: props.mode === 'list' }" @click="emit('update:mode', 'list')">列表</button>
      <button type="button" :class="{ on: props.mode === 'grid' }" @click="emit('update:mode', 'grid')">网格</button>
    </div>
  </div>
</template>

<style scoped>
.agfilter {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  min-width: 0;
}
.agfilter__all { display: inline-flex; align-items: center; gap: 6px; font-size: var(--fs-caption); cursor: pointer; }
.agfilter__sel { font-size: var(--fs-caption); color: var(--l-primary); font-weight: 600; }
.agfilter__kinds { display: flex; gap: 2px; padding: 2px; border-radius: var(--radius-pill); background: var(--l-surface-high); }
.agfilter__kind {
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.agfilter__kind.on { color: var(--l-on-primary); background: var(--l-primary); }
.agfilter__search { width: 190px; }
.agfilter__spacer { flex: 1 1 auto; }
.agfilter__count { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.agfilter__sort { display: inline-flex; align-items: center; gap: 5px; font-size: var(--fs-caption); color: var(--l-text-dim); }
.agfilter__sort select {
  min-height: var(--icon-hit-sm);
  padding: 0 6px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  color: var(--l-text);
  font-size: var(--fs-caption);
}
.agfilter__sort button {
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.agfilter__sort button:hover { color: var(--l-primary); background: var(--l-surface-high); }
.agfilter__seg {
  display: flex;
  padding: 2px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
}
.agfilter__seg button {
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.agfilter__seg button.on { color: var(--l-on-primary); background: var(--l-primary); }
@media (max-width: 720px) {
  .agfilter__search { width: 100%; }
  .agfilter__kinds { width: 100%; overflow-x: auto; }
}
</style>
