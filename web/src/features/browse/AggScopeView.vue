<script setup lang="ts">
// 四个 scope 的共用外壳:标题/计数 + 筛选条 + 网格/列表 + 多选工具栏 + 空态。
// 关键约束(方案 §12.4):只做「共用外壳 + scope 专属 slot」,不做通吃组件——
// 卡片内容语义(收藏 vpath / 合集条目 / 分享链接字段 / 回收站恢复操作)由 slot 交给调用方。
// 路由派生与加载编排仍留在 BrowseView;本组件只负责渲染与事件转发。
import { computed } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import AggCard from './AggCard.vue'
import AggStatePane from './AggStatePane.vue'
import AggFilterBar from './AggFilterBar.vue'
import { aggEmptyCopy, type AggFilterKind, type AggScope, type AggSortDir, type AggSortKey } from './aggRows'
import type { AggRow } from './agg'

type ViewMode = 'grid' | 'list'

const SCOPE_ICON: Record<AggScope, string> = {
  favorites: 'star',
  collections: 'film',
  shares: 'link',
  trash: 'trash',
}
const SCOPE_LABEL: Record<AggScope, string> = {
  favorites: '我的收藏',
  collections: '我的合集',
  shares: '文件分享',
  trash: '回收站',
}

const props = withDefaults(
  defineProps<{
    scope: AggScope
    rows: AggRow[]
    loading?: boolean
    /** 总数(后端分页时可能大于 rows.length);不传则用 rows.length。 */
    counts?: number
    mode?: ViewMode
    selected?: Set<string>
    filter?: string
    /** 外壳标题;不传用 scope 中文名(与空态标题分开,避免有内容时还写着「还没有合集」)。 */
    label?: string
    showFilters?: boolean
    showSelectAll?: boolean
    /** 批 0 默认不渲染 AggFilterBar,避免与既有 FileToolbar 出现两套视图切换。 */
    showToolbar?: boolean
    /** 关闭后 AggFilterBar 只保留类型/搜索/全选,不再重复 FileToolbar 的排序与视图切换。 */
    showSort?: boolean
    /** 给网格容器附加 scope 专属 class(如分享需要更宽的列)。 */
    gridClass?: string
    sortKey?: AggSortKey
    sortDir?: AggSortDir
    emptyTitle?: string
    emptyHint?: string
    /** 加载失败文案;有值时显示统一重试出口,而不是误报「空」。 */
    error?: string
  }>(),
  {
    loading: false,
    mode: 'grid',
    selected: undefined,
    label: '',
    showFilters: false,
    showSelectAll: false,
    showToolbar: false,
    showSort: true,
    gridClass: '',
    sortKey: 'name',
    sortDir: 'asc',
    emptyTitle: '',
    emptyHint: '',
    error: '',
  },
)

const emit = defineEmits<{
  (e: 'select', row: AggRow): void
  (e: 'open', row: AggRow): void
  (e: 'filter', value: string): void
  (e: 'kind', value: AggFilterKind): void
  (e: 'mode', value: ViewMode): void
  (e: 'select-all'): void
  (e: 'toggle-select', row: AggRow): void
  (e: 'retry'): void
  (e: 'action', payload: { row: AggRow; key: string }): void
  (e: 'more', payload: { row: AggRow; event: MouseEvent }): void
  (e: 'dragstart', payload: { row: AggRow; event: DragEvent }): void
  (e: 'update:sort-key', value: AggSortKey): void
  (e: 'update:sort-dir', value: AggSortDir): void
}>()

const copy = computed(() => aggEmptyCopy(props.scope))
const title = computed(() => props.emptyTitle || copy.value.title)
const hint = computed(() => props.emptyHint || copy.value.hint)
const total = computed(() => props.counts ?? props.rows.length)
const selectedCount = computed(() => props.selected?.size ?? 0)
const allSelected = computed(() => props.rows.length > 0 && selectedCount.value === props.rows.length)
const someSelected = computed(() => selectedCount.value > 0 && !allSelected.value)

function isSelected(row: AggRow): boolean {
  return props.selected?.has(row.key) ?? false
}
</script>

<template>
  <div class="agscope" :data-scope="props.scope">
    <!-- 工具条只在调用方显式要 head/actions 或 showToolbar 时出现;
         聚合页已把类型/搜索/全选/排序统一到页头,内容区不再多一行。 -->
    <div v-if="props.showToolbar || $slots.head || $slots.actions" class="agscope__bar">
      <slot name="head">
        <span class="agscope__head">
          <LnIcon :name="SCOPE_ICON[props.scope]" :size="15" />
          <b>{{ props.label || SCOPE_LABEL[props.scope] }}</b>
        </span>
      </slot>
      <span class="agscope__count">{{ total }} 项</span>
      <slot name="actions" />
      <AggFilterBar
        v-if="props.showToolbar"
        class="agscope__filter"
        :scope="props.scope"
        :filter="props.filter"
        :mode="props.mode"
        :sort-key="props.sortKey"
        :sort-dir="props.sortDir"
        :show-filters="props.showFilters"
        :show-select-all="props.showSelectAll"
        :show-sort="props.showSort"
        :all-selected="allSelected"
        :some-selected="someSelected"
        :count="total"
        :selected-count="selectedCount"
        @update:filter="(v) => emit('filter', v)"
        @kind="(v) => emit('kind', v)"
        @update:mode="(v) => emit('mode', v)"
        @update:sort-key="(v) => emit('update:sort-key', v)"
        @update:sort-dir="(v) => emit('update:sort-dir', v)"
        @select-all="emit('select-all')"
      />
    </div>
    <slot name="before" />
    <AggStatePane
      :scope="props.scope"
      :loading="props.loading"
      :error="props.error"
      :has-rows="props.rows.length > 0"
      :title="title"
      :hint="hint"
      @retry="emit('retry')"
    >
      <slot name="empty">
        <LnEmptyState compact :icon="SCOPE_ICON[props.scope]" :title="title" :hint="hint" class="agscope__empty" />
      </slot>
    </AggStatePane>
    <div
      v-if="props.rows.length"
      class="agscope__grid"
      :class="[props.gridClass, { 'agscope__grid--list': props.mode === 'list' }]"
    >
      <div v-for="row in props.rows" :key="row.key" class="agscope__cell" :data-agg-key="row.key">
        <slot name="card" :row="row" :selected="isSelected(row)">
          <AggCard
            :row="row"
            :scope="props.scope"
            :mode="props.mode"
            :selected="isSelected(row)"
            :show-filters="props.showFilters"
            @select="emit('select', $event)"
            @open="emit('open', $event)"
            @action="emit('action', $event)"
            @more="emit('more', $event)"
            @dragstart="emit('dragstart', $event)"
            @toggle-select="emit('toggle-select', $event)"
          />
        </slot>
      </div>
    </div>
    <slot name="after" />
  </div>
</template>

<style scoped>
.agscope {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  min-width: 0;
}
.agscope__bar {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  flex-wrap: wrap;
}
.agscope__head { display: inline-flex; align-items: center; gap: 6px; font-size: var(--fs-sm); }
.agscope__head b { font-weight: 600; }
.agscope__head :deep(.ln-ic) { color: var(--l-primary); }
.agscope__count { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.agscope__filter { flex: 1 1 260px; }
.agscope__skel { margin: var(--sp-3) 0; }
.agscope__empty { padding: var(--sp-4) 0; }
.agscope__grid {
  /* 密度自适应:缩略图卡(收藏/合集)用 180px,信息卡(分享)用 260px;
     min(列宽, 100%) 保证窄屏不会出现「一列都放不下」的横向溢出。 */
  --agg-col: 180px;
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(var(--agg-col), 100%), 1fr));
  gap: var(--sp-3);
  min-width: 0;
}
/* 分享卡片改版后与合集同档:封面区 + 名称 + 元信息 + 操作行,230px 起步可铺 3~4 列。 */
.agscope__grid--shares { --agg-col: 230px; }
/* 合集卡片与收藏夹卡片同宽同间距(212px):拼贴封面 + 名称 + 项数/更新时间一行放得下。 */
.agscope__grid--collections { --agg-col: 212px; gap: var(--sp-4); }
.agscope__cell { min-width: 0; }
/* 长列表渲染兜底:只用在网格卡片上。
   列表行是 44px 的密集交互行(勾选 / 恢复 / 永久删除都在行尾),content-visibility
   会让滚动后的命中点落在渲染前的坐标上,e2e 与快速点击都会点偏,所以列表不启用。 */
.agscope__grid:not(.agscope__grid--list) .agscope__cell {
  content-visibility: auto;
  contain-intrinsic-size: auto 238px;
  /* content-visibility 隐式 paint containment 会裁掉子卡片 hover 的 translateY(-2px);
     留 6px 顶部头寸并用负 margin 抵消,卡片静止位置不变。 */
  padding-top: 6px;
  margin-top: -6px;
}
.agscope__grid--list {
  display: flex;
  flex-direction: column;
  gap: 0;
  padding: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  overflow: hidden;
}
.agscope__grid--list .agscope__cell { border-bottom: var(--stroke) solid var(--l-outline); }
.agscope__grid--list .agscope__cell:last-child { border-bottom: 0; }
/* 列表行由容器负责边框与分隔线,卡片自身必须去掉边框/圆角/底色,否则双层描边。 */
.agscope__grid--list :deep(.aggcard) {
  border: 0;
  border-radius: 0;
  outline: 0;
  background: transparent;
  padding: 0 var(--sp-3);
}
.agscope__grid--list :deep(.aggcard:hover) { background: var(--l-surface-high); }
/* 选中底色铺满整行(卡片本身占满 cell),与容器圆角由 overflow:hidden 统一裁切。 */
.agscope__grid--list :deep(.aggcard--sel),
.agscope__grid--list :deep(.aggcard--cur) {
  outline: 0;
  border-color: transparent;
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface));
}
.agscope__grid--list :deep(.aggcard--sel) {
  background: var(--l-surface);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
  box-shadow: inset 3px 0 0 var(--l-primary);
  box-shadow: none; box-shadow: inset 3px 0 0 color-mix(in srgb, var(--l-primary) 75%, transparent);
}
.agscope__grid--list :deep(.aggcard--sel .aggcard__name) { color: var(--l-primary); font-weight: 600; }
@media (max-width: 720px) {
  .agscope__grid { --agg-col: 132px; }
  .agscope__grid--collections { --agg-col: 150px; gap: var(--sp-3); }
  .agscope__grid--shares {
    --agg-col: 220px;
    grid-template-columns: repeat(auto-fill, minmax(min(var(--agg-col), 100%), 1fr));
  }
}
</style>
