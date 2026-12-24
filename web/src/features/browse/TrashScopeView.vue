<script setup lang="ts">
// 回收站专属视图:顶部保留策略概览卡 + 筛选条 + 可排序表头 + 行/卡片 + 筛选空态。
// 从 BrowseView 拆出,避免 2500 行防回抄棘轮顶格,也让回收站可以独立演进视觉与交互。
import { computed } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { fmtSize } from '@/lib/format'
import type { AggRow } from './agg'
import type { AggSortDir, AggSortKey } from './aggRows'
import AggScopeView from './AggScopeView.vue'
import TrashRow from './TrashRow.vue'
import { TRASH_TIME_OPTIONS, type TrashTimeRange } from './trashFilter'
import { remainHeader, remainText, remainTier, trashPolicyText, trashSummary } from './trashPolicy'

type ViewMode = 'grid' | 'list'

const props = withDefaults(
  defineProps<{
    rows: AggRow[]
    loading?: boolean
    error?: string
    mode?: ViewMode
    selected?: Set<string>
    currentKey?: string
    retentionDays?: number
    /** 服务端返回的总数(可能大于当前页 rows.length)。 */
    total?: number
    emptyTitle?: string
    emptyHint?: string
    emptyCta?: { label: string; key: string } | null
    trashLib?: string
    trashTime?: TrashTimeRange
    libOptions?: { id: string; name: string }[]
    /** 是否处于任意筛选态(库/时间/类型/关键词):决定空态出口与清除按钮。 */
    filterActive?: boolean
    sortKey?: AggSortKey
    sortDir?: AggSortDir
    isAdmin?: boolean
  }>(),
  {
    loading: false,
    error: '',
    mode: 'list',
    selected: undefined,
    currentKey: '',
    retentionDays: 0,
    total: 0,
    emptyTitle: '',
    emptyHint: '',
    emptyCta: null,
    trashLib: '',
    trashTime: 'all',
    libOptions: () => [],
    filterActive: false,
    sortKey: 'name',
    sortDir: 'asc',
    isAdmin: false,
  },
)

const emit = defineEmits<{
  (e: 'retry'): void
  (e: 'select', row: AggRow): void
  (e: 'toggle', key: string): void
  (e: 'restore', row: AggRow): void
  (e: 'purge', row: AggRow): void
  (e: 'empty-cta'): void
  (e: 'clear-filters'): void
  (e: 'reset-filters'): void
  (e: 'update:trashLib', v: string): void
  (e: 'update:trashTime', v: TrashTimeRange): void
  (e: 'sort', v: { key: AggSortKey; dir: AggSortDir }): void
}>()

const policyText = computed(() => trashPolicyText(props.retentionDays))
const remainLabel = computed(() => remainHeader(props.retentionDays))
const summary = computed(() => trashSummary(props.rows, props.retentionDays, Date.now()))
const totalCount = computed(() => Math.max(props.total || 0, props.rows.length))
const hasMoreThanLoaded = computed(() => totalCount.value > props.rows.length)
const sizeText = computed(() => fmtSize(summary.value.size))
const soonCount = computed(() => summary.value.urgent + summary.value.soon)
const expiredCount = computed(() => summary.value.expired)
const showMeter = computed(() => props.retentionDays > 0 && props.rows.length > 0 && summary.value.count > 0)

/** 分段条:按紧迫度分段(正常/3 天内/1 天内/已到期),宽度即占比。 */
const meterSegs = computed(() => {
  const s = summary.value
  if (!s.count) return []
  return ([
    { key: 'calm', n: s.calm },
    { key: 'soon', n: s.soon },
    { key: 'urgent', n: s.urgent },
    { key: 'expired', n: s.expired },
  ] as const)
    .filter((x) => x.n > 0)
    .map((x) => ({ key: x.key, n: x.n, pct: (x.n / s.count) * 100 }))
})
const meterTitle = computed(() => {
  const s = summary.value
  if (!s.count) return ''
  return `正常 ${s.calm} · 3 天内到期 ${s.soon} · 1 天内到期 ${s.urgent} · 已到期 ${s.expired}`
})

const libSelectOptions = computed(() => [
  { value: '', label: '全部存储库' },
  ...props.libOptions.map((l) => ({ value: l.id, label: l.name })),
])
const timeSelectOptions = TRASH_TIME_OPTIONS.map((o) => ({ value: o.key, label: o.label }))

// 窄容器下表格头只保留「名称」与「剩余」两列,排序能力改由筛选条里的排序下拉承载,
// 保证「按大小 / 按删除时间」在详情面板展开后的窄内容区仍然可用。
const SORT_SELECT_OPTIONS: { value: string; label: string }[] = [
  { value: 'name:asc', label: '名称（A→Z）' },
  { value: 'name:desc', label: '名称（Z→A）' },
  { value: 'size:desc', label: '大小（大在前）' },
  { value: 'size:asc', label: '大小（小在前）' },
  { value: 'time:desc', label: '删除时间（新在前）' },
  { value: 'time:asc', label: '删除时间（旧在前）' },
]
const sortSelectValue = computed(() => `${props.sortKey}:${props.sortDir}`)
function onSortSelect(v: string): void {
  const [key, dir] = v.split(':')
  if (key !== 'name' && key !== 'size' && key !== 'time') return
  if (dir !== 'asc' && dir !== 'desc') return
  emit('sort', { key, dir })
}

const filterCountText = computed(() => {
  if (props.filterActive) return `命中 ${totalCount.value} 项`
  if (hasMoreThanLoaded.value) return `已显示 ${props.rows.length} / ${totalCount.value} 项`
  return `共 ${totalCount.value} 项`
})

/** 有筛选条件却筛出 0 行:这是「筛没了」而不是「回收站是空的」,给清除筛选出口。 */
const filterEmpty = computed(() => props.filterActive && props.rows.length === 0)
const resolvedEmptyTitle = computed(() =>
  filterEmpty.value ? '没有匹配的内容' : props.emptyTitle || '回收站是空的',
)
const resolvedEmptyHint = computed(() =>
  filterEmpty.value
    ? '当前筛选条件下没有回收站条目,清除筛选即可查看全部内容。'
    : props.emptyHint || '删除的文件会先进入回收站,在保留期内都可以恢复。',
)

function remainOf(row: AggRow): string {
  return remainText(row.time, props.retentionDays)
}
function tierOf(row: AggRow): 'calm' | 'soon' | 'urgent' | 'expired' {
  return remainTier(row.time, props.retentionDays)
}
function isSelected(row: AggRow): boolean {
  return props.selected?.has(row.key) ?? false
}
function onSelect(row: AggRow): void {
  emit('select', row)
}
function onRestore(row: AggRow): void {
  emit('restore', row)
}
function onPurge(row: AggRow): void {
  emit('purge', row)
}
function onLibChange(v: string): void {
  emit('update:trashLib', v)
}
function onTimeChange(v: string): void {
  emit('update:trashTime', v as TrashTimeRange)
}
function sortIcon(key: AggSortKey): string {
  return props.sortKey === key ? (props.sortDir === 'asc' ? 'sort-asc' : 'sort-desc') : ''
}
function sortTitle(key: AggSortKey, label: string): string {
  if (props.sortKey !== key) return `按${label}排序`
  const next = props.sortDir === 'asc' ? '降序' : '升序'
  return `当前按${label}${props.sortDir === 'asc' ? '升序' : '降序'},点击切换${next}`
}
function sortBy(key: AggSortKey): void {
  if (props.sortKey === key) {
    emit('sort', { key, dir: props.sortDir === 'asc' ? 'desc' : 'asc' })
    return
  }
  // 名称默认升序,大小/删除时间默认降序(最大/最新在前)更符合直觉。
  emit('sort', { key, dir: key === 'name' ? 'asc' : 'desc' })
}
</script>

<template>
  <div class="trash" data-testid="trash-table">
    <!-- 保留策略 + 概览:实际保留天数来自设置;管理员可直达设置;概览统计自动随筛选变化。 -->
    <section class="trash__hero" data-testid="trash-policy">
      <span class="trash__hero-ic" aria-hidden="true">
        <LnIcon name="trash" :size="18" />
      </span>
      <div class="trash__hero-main">
        <div class="trash__hero-line">
          <span class="trash__hero-title">{{ policyText }}</span>
          <RouterLink
            v-if="props.isAdmin"
            class="trash__policy-link"
            :to="{ path: '/settings', query: { section: 'trash' } }"
          >
            <LnIcon name="settings" :size="13" /><span>调整保留天数</span>
          </RouterLink>
        </div>
        <div v-if="!props.loading && props.rows.length" class="trash__hero-stats">
          <span class="trash__stat">{{ totalCount }} 项</span>
          <span class="trash__stat">{{ hasMoreThanLoaded ? `本页占用 ${sizeText}` : `占用 ${sizeText}` }}</span>
          <span v-if="expiredCount" class="trash__stat trash__stat--danger">
            <LnIcon name="alert" :size="12" />已到期 {{ expiredCount }} 项
          </span>
          <span v-if="soonCount" class="trash__stat trash__stat--warn">
            <LnIcon name="alert" :size="12" />3 天内到期 {{ soonCount }} 项
          </span>
          <span v-if="!expiredCount && !soonCount && props.retentionDays > 0" class="trash__stat trash__stat--ok">
            <LnIcon name="shield" :size="12" />保留期内可随时恢复
          </span>
        </div>
        <div v-if="showMeter" class="trash__meter" :title="meterTitle" aria-hidden="true">
          <span
            v-for="seg in meterSegs"
            :key="seg.key"
            class="trash__meter-seg"
            :class="`trash__meter-seg--${seg.key}`"
            :style="{ width: `${seg.pct}%` }"
          />
        </div>
      </div>
    </section>

    <AggScopeView
      scope="trash"
      :rows="props.rows"
      :loading="props.loading"
      :error="props.error"
      :mode="props.mode"
      :selected="props.selected"
      grid-class="agscope__grid--trash"
      :empty-title="resolvedEmptyTitle"
      :empty-hint="resolvedEmptyHint"
      @retry="emit('retry')"
    >
      <template #before>
        <div class="trash__filters" data-testid="trash-filters">
          <span class="trash__filters-lead"><LnIcon name="sort-desc" :size="14" /><span>筛选</span></span>
          <label class="trash__filter">
            <span class="trash__flabel">存储库</span>
            <LnSelect
              :model-value="props.trashLib"
              data-testid="trash-lib-filter"
              title="按存储库筛选"
              :options="libSelectOptions"
              @update:model-value="onLibChange"
            />
          </label>
          <label class="trash__filter">
            <span class="trash__flabel">删除时间</span>
            <LnSelect
              :model-value="props.trashTime"
              data-testid="trash-time-filter"
              title="按删除时间筛选"
              :options="timeSelectOptions"
              @update:model-value="onTimeChange"
            />
          </label>
          <LnBtn
            v-if="props.filterActive"
            size="sm"
            variant="ghost"
            icon="x"
            data-testid="trash-filter-reset"
            @click="emit('reset-filters')"
          >清除筛选</LnBtn>
          <span class="trash__filter-count">{{ filterCountText }}</span>
        </div>
        <!-- 窄容器专用排序下拉:放在筛选条外,不改变原有「筛选条内 2 个自定义下拉」的 e2e 契约。 -->
        <div class="trash__narrow-sort">
          <label class="trash__filter">
            <span class="trash__flabel">排序</span>
            <LnSelect
              :model-value="sortSelectValue"
              data-testid="trash-sort-select"
              title="排序方式"
              :options="SORT_SELECT_OPTIONS"
              @update:model-value="onSortSelect"
            />
          </label>
        </div>
        <!-- 表头只放列名且仅列表模式出现;名称/大小/删除时间可点击切换排序。 -->
        <div v-if="props.mode === 'list'" class="trash__head">
          <span />
          <LnBtn
            class="trash__sort"
            :class="{ 'trash__sort--active': props.sortKey === 'name' }"
            size="sm"
            variant="ghost"
            :icon="sortIcon('name')"
            :title="sortTitle('name', '名称')"
            @click="sortBy('name')"
          >名称</LnBtn>
          <LnBtn
            class="trash__sort"
            :class="{ 'trash__sort--active': props.sortKey === 'size' }"
            size="sm"
            variant="ghost"
            :icon="sortIcon('size')"
            :title="sortTitle('size', '大小')"
            @click="sortBy('size')"
          >大小</LnBtn>
          <span class="trash__col">原位置</span>
          <LnBtn
            class="trash__sort"
            :class="{ 'trash__sort--active': props.sortKey === 'time' }"
            size="sm"
            variant="ghost"
            :icon="sortIcon('time')"
            :title="sortTitle('time', '删除时间')"
            @click="sortBy('time')"
          >删除时间</LnBtn>
          <span class="trash__col">{{ remainLabel }}</span>
          <span />
        </div>
      </template>

      <template #card="{ row }">
        <TrashRow
          :row="row"
          :mode="props.mode"
          :selected="isSelected(row)"
          :current="props.currentKey === row.key"
          :remain="remainOf(row)"
          :remain-label="remainLabel"
          :tier="tierOf(row)"
          @toggle="emit('toggle', $event)"
          @select="onSelect"
          @restore="onRestore"
          @purge="onPurge"
        />
      </template>

      <template #empty>
        <LnEmptyState
          compact
          icon="trash"
          :title="resolvedEmptyTitle"
          :hint="resolvedEmptyHint"
          class="trash__empty"
          data-testid="agg-empty"
        >
          <LnBtn
            v-if="filterEmpty"
            size="sm"
            variant="tonal"
            icon="x"
            data-testid="agg-empty-cta"
            @click="emit('clear-filters')"
          >清除筛选</LnBtn>
          <LnBtn
            v-else-if="props.emptyCta"
            size="sm"
            variant="tonal"
            data-testid="agg-empty-cta"
            @click="emit('empty-cta')"
          >{{ props.emptyCta.label }}</LnBtn>
        </LnEmptyState>
      </template>
    </AggScopeView>
  </div>
</template>

<style scoped>
/* 回收站外壳:表头与 TrashRow 行槽共用 --trash-cols,避免两处列宽漂移。 */
.trash {
  --trash-cols: 34px minmax(0, 1.6fr) 86px minmax(0, 1.1fr) 132px 100px 184px;
  container-type: inline-size;
  container-name: trash;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
}
.trash :deep(.agscope) { gap: 0; }

/* 顶部保留策略概览卡 */
.trash__hero {
  display: flex; align-items: flex-start; gap: var(--sp-3);
  padding: var(--sp-3) var(--sp-4);
  border-bottom: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  background: linear-gradient(
    180deg,
    color-mix(in srgb, var(--l-primary) 7%, var(--l-surface)),
    var(--l-surface) 86%
  );
}
.trash__hero-ic {
  flex: none; display: grid; place-items: center; width: 38px; height: 38px;
  border-radius: var(--radius-lg);
  color: var(--l-primary);
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
  border: var(--stroke) solid var(--l-primary);
  border: var(--stroke);  border: var(--stroke) solid color-mix(in srgb, var(--l-primary) 22%, transparent);
}
.trash__hero-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6px; }
.trash__hero-line { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; min-height: 24px; }
.trash__hero-title { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.trash__policy-link {
  margin-left: auto; flex: none;
  display: inline-flex; align-items: center; gap: 4px;
  padding: 3px 9px; border-radius: var(--radius-pill);
  border: var(--stroke) solid transparent;
  font-size: var(--fs-xs); color: var(--l-primary); text-decoration: none;
  transition: background-color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.trash__policy-link:hover {
  background: var(--l-surface);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 10%, transparent);
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 24%, transparent);
}
.trash__hero-stats {
  display: flex; align-items: center; flex-wrap: wrap; gap: 6px;
  font-size: var(--fs-xs); color: var(--l-text-dim);
}
.trash__stat {
  display: inline-flex; align-items: center; gap: 4px;
  padding: 2px 8px; border-radius: var(--radius-pill);
  background: var(--l-surface);
  background: var(--l-text);  background: color-mix(in srgb, var(--l-text) 5%, transparent);
  white-space: nowrap; font-variant-numeric: tabular-nums;
}
.trash__stat--warn { color: var(--l-amber); background: var(--l-surface); background: color-mix(in srgb, var(--l-amber) 12%, transparent); }
.trash__stat--danger { color: var(--l-danger); background: var(--l-surface); background: color-mix(in srgb, var(--l-danger) 12%, transparent); }
.trash__stat--ok { color: var(--l-success); background: var(--l-surface); background: color-mix(in srgb, var(--l-success) 10%, transparent); }
.trash__meter {
  display: flex; height: 6px; margin-top: 2px;
  border-radius: var(--radius-pill); overflow: hidden;
  background: var(--l-surface-high);
}
.trash__meter-seg { flex: none; height: 100%; min-width: 3px; transition: width 0.3s ease; }
.trash__meter-seg--calm { background: var(--l-outline); background: color-mix(in srgb, var(--l-primary) 45%, transparent); }
.trash__meter-seg--soon { background: var(--l-amber); }
.trash__meter-seg--urgent { background: var(--l-amber); background: color-mix(in srgb, var(--l-amber) 70%, var(--l-danger)); }
.trash__meter-seg--expired { background: var(--l-danger); }

/* 筛选条 */
.trash__filters {
  display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap;
  padding: 10px var(--sp-3);
  border-bottom: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  background: var(--l-surface-high);  background: color-mix(in srgb, var(--l-surface-high) 32%, transparent);
}
.trash__filters-lead {
  display: inline-flex; align-items: center; gap: 5px;
  font-size: var(--fs-xs); color: var(--l-text-dim); margin-right: 2px;
}
.trash__filter { display: inline-flex; align-items: center; gap: 6px; font-size: var(--fs-xs); color: var(--l-text-dim); }
/* 排序下拉只在窄容器出现(宽容器直接点表头排序,不重复占位置);放在筛选条外,保持筛选条 e2e 契约。 */
.trash__narrow-sort { display: none; }
.trash__flabel { color: var(--l-text-dim); white-space: nowrap; }
.trash__filter :deep(.ln-select) { min-width: 120px; }
.trash__filter-count {
  margin-left: auto; padding: 2px 9px; white-space: nowrap;
  border-radius: var(--radius-pill);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  font-size: var(--fs-xs); color: var(--l-text-dim); font-variant-numeric: tabular-nums;
}

/* 共用外壳清零:边框/底色/圆角统一由 .trash 承担,避免双层描边。 */
.trash :deep(.agscope__grid),
.trash :deep(.agscope__grid--list) {
  display: flex; flex-direction: column; gap: 0; padding: 0;
  border: 0; border-radius: 0; background: transparent;
}
.trash :deep(.agscope__grid--list .agscope__cell) { border-bottom: 0; }
.trash__head {
  display: grid; grid-template-columns: var(--trash-cols);
  align-items: center; gap: var(--sp-2);
  height: 40px; padding: 0 var(--sp-3);
  border-bottom: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
  font-size: var(--fs-xs); color: var(--l-text-dim);
}
.trash__col { font-size: var(--fs-xs); color: var(--l-text-dim); }
.trash__head .trash__sort {
  min-height: 26px; height: 26px; padding: 0 6px; margin-left: -6px;
  justify-content: flex-start; gap: 4px;
  font-size: var(--fs-xs); font-weight: 500; color: var(--l-text-dim);
  border-radius: var(--radius-sm);
}
.trash__head .trash__sort:hover { color: var(--l-text); background: var(--l-surface); }
.trash__head .trash__sort--active { color: var(--l-primary); }
.trash__head .trash__sort :deep(.ln-ic) { color: currentColor; }
.trash__empty { padding: var(--sp-8) 0; }
/* 网格模式:结构化卡片栅格(列表模式仍走表格行)。 */
.trash :deep(.agscope__grid:not(.agscope__grid--list)) {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(200px, 100%), 1fr));
  gap: var(--sp-3);
  padding: var(--sp-3);
}
.trash :deep(.agscope__cell) { min-width: 0; }

@container trash (max-width: 900px) {
  .trash__head { grid-template-columns: 30px minmax(0, 1.6fr) 74px 110px 86px 150px; }
  .trash__head > :nth-child(4) { display: none; }
}
@container trash (max-width: 640px) {
  .trash__head { grid-template-columns: 28px minmax(0, 1fr) 84px 146px; }
  .trash__head > :nth-child(3),
  .trash__head > :nth-child(4),
  .trash__head > :nth-child(5) { display: none; }
  .trash__hero { padding: var(--sp-3); gap: var(--sp-2); }
  .trash__policy-link { margin-left: auto; }
  .trash__filters { padding: 10px var(--sp-3); }
  .trash__filters-lead { display: none; }
  .trash__filter { flex: 1 1 140px; }
  .trash__filter :deep(.ln-select) { flex: 1; min-width: 0; }
  .trash__narrow-sort {
    display: flex; align-items: center; flex-wrap: wrap;
    padding: 8px var(--sp-3);
    border-bottom: var(--stroke) solid var(--l-outline);
  }
  .trash__narrow-sort .trash__filter { flex: 1 1 100%; min-width: 0; }
  .trash__filter-count { margin-left: 0; }
}
</style>