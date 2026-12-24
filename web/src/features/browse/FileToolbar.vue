<script setup lang="ts">
// 中上工具条:类型筛选 · 排序 · 视图切换 · 全选。
// 纯受控组件:所有值来自 props,变更通过事件交回父级(偏好持久化在 browse store)。
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import LnCheck from '@/components/ui/LnCheck.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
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
    /** 窄屏:类型筛选收进「筛选」按钮 + 浮层,给排序与视图让出宽度 */
    compact?: boolean
    /** 聚合范围 / 目录内搜索:在工具条内直接提供搜索框,避免内容区再出现第二条工具条 */
    showSearch?: boolean
    search?: string
    /** 搜索框的 data-testid:聚合范围用 agg-search,目录内搜索用 dir-search,避免同 id 两义。 */
    searchTestId?: string
    searchPlaceholder?: string
    /** 列表/网格段:调用方要在别处(如「最近」左侧)渲染时关掉,避免两套按钮。 */
    showViewToggle?: boolean
    /** 分享范围:第一排胶囊改为分享状态筛选,并提供当前状态值。 */
    shareStates?: boolean
    shareState?: string
  }>(),
  {
    full: true,
    compact: false,
    showSearch: false,
    search: '',
    shareStates: false,
    shareState: 'all',
    searchTestId: 'agg-search',
    searchPlaceholder: '筛选名称或路径…',
    showViewToggle: true,
  },
)

const filterOpen = ref(false)
const filterBtn = ref<HTMLElement | null>(null)
const filterPop = ref<HTMLElement | null>(null)
const popStyle = ref<Record<string, string>>({ left: '0px', top: '0px' })
const filterList = computed(() => (props.shareStates ? SHARE_STATES : FILTERS))
const curFilter = computed(() => (props.shareStates ? props.shareState || 'all' : props.typeFilter))
const activeFilterLabel = computed(() => filterList.value.find((f) => f.key === curFilter.value)?.label ?? '筛选')

function placePop() {
  const b = filterBtn.value
  if (!b) return
  const r = b.getBoundingClientRect()
  popStyle.value = { left: `${Math.max(8, r.left)}px`, top: `${r.bottom + 4}px` }
}
function toggleFilters() {
  filterOpen.value = !filterOpen.value
  if (filterOpen.value) void nextTick(placePop)
}
function pickFilter(k: string) {
  if (props.shareStates) emit('update:shareState', k)
  else emit('update:typeFilter', k as TypeFilter)
  filterOpen.value = false
}
function onDocDown(e: MouseEvent) {
  if (!filterOpen.value) return
  const t = e.target as Node
  if (filterBtn.value?.contains(t) || filterPop.value?.contains(t)) return
  filterOpen.value = false
}
onMounted(() => document.addEventListener('pointerdown', onDocDown))
onBeforeUnmount(() => document.removeEventListener('pointerdown', onDocDown))

const showF = computed(() => props.showFilters ?? props.full)
const showS = computed(() => props.showSort ?? props.full)
const showA = computed(() => props.showSelectAll ?? props.full)

const emit = defineEmits<{
  'update:typeFilter': [v: TypeFilter]
  'update:shareState': [v: string]
  'update:sortKey': [v: SortKey]
  'update:sortDir': [v: SortDir]
  'update:mode': [v: ViewMode]
  'update:search': [v: string]
  toggleAll: []
}>()

const SORT_OPTIONS = [
  { value: 'name', label: '按名称' },
  { value: 'size', label: '按大小' },
  { value: 'time', label: '按时间' },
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

const SHARE_STATES: { key: string; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'active', label: '有效' },
  { key: 'expired', label: '已过期' },
  { key: 'disabled', label: '已停用' },
  { key: 'password', label: '有密码' },
  { key: 'onetime', label: '单次' },
  { key: 'nodl', label: '禁下载' },
]

function toggleDir() {
  emit('update:sortDir', props.sortDir === 'asc' ? 'desc' : 'asc')
}
</script>

<template>
  <div class="ftb">
    <div v-if="showF && compact" class="ftb__filterbar">
      <button
        ref="filterBtn"
        class="ftb__filterbtn"
        :class="{ 'is-on': curFilter !== 'all' }"
        type="button"
        data-testid="filter-btn"
        @click.stop="toggleFilters"
      >
        <LnIcon name="filter" :size="15" />
        <span>{{ activeFilterLabel }}</span>
      </button>
      <Teleport to="body">
        <div v-if="filterOpen" ref="filterPop" class="ftb__filterpop ln-pop" data-testid="filter-pop" :style="popStyle">
          <LnChip
            v-for="f in filterList"
            :key="f.key"
            :active="curFilter === f.key"
            clickable
            @click.stop="pickFilter(f.key)"
          >
            {{ f.label }}
          </LnChip>
        </div>
      </Teleport>
    </div>
    <div v-else-if="showF" class="ftb__filters" :data-testid="shareStates ? 'share-state-filters' : undefined">
      <LnChip
        v-for="f in filterList"
        :key="f.key"
        :active="curFilter === f.key"
        clickable
        :data-testid="shareStates ? `share-state-${f.key}` : undefined"
        @click="shareStates ? emit('update:shareState', f.key) : emit('update:typeFilter', f.key as TypeFilter)"
      >
        {{ f.label }}
      </LnChip>
    </div>

    <div class="ftb__ops">
      <LnInput
        v-if="props.showSearch"
        class="ftb__search"
        :model-value="props.search"
        :placeholder="props.searchPlaceholder"
        :data-testid="props.searchTestId"
        @update:model-value="emit('update:search', $event)"
      />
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

      <div v-if="showViewToggle" class="ftb__toggle" role="group" aria-label="视图切换">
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

      <LnCheck
        v-if="showA"
        class="ftb__selectall"
        data-testid="select-all"
        :checked="allSelected"
        :indeterminate="someSelected"
        :disabled="entryCount === 0"
        :title="allSelected ? '取消全选' : '全选(Ctrl+A)'"
        @change="emit('toggleAll')"
      >全选</LnCheck>
    </div>
  </div>
</template>

<style scoped>
.ftb {
  display: flex;
  flex: 1 1 auto;
  align-items: center;
  justify-content: space-between;
  gap: 6px var(--sp-2);
  min-width: 0;
  /* 主区被详情面板 / 侧栏挤窄时整体换行(类型一行、搜索排序一行),
     而不是让子项在同一个滚动容器里互相压住或溢出到相邻栏。 */
  flex-wrap: wrap;
  overflow: visible;
  scrollbar-width: thin;
}
.ftb__filterbar { display: flex; flex: 1 1 240px; align-items: center; min-width: 0; }
.ftb__filterbtn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 32px;
  padding: 0 10px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  white-space: nowrap;
  cursor: pointer;
}
.ftb__filterbtn:hover { color: var(--l-primary); border-color: var(--l-primary); }
.ftb__filterbtn.is-on { color: var(--l-primary); border-color: var(--l-primary); background: var(--l-surface); /* fallback */ background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface)); }
.ftb__filterpop {
  position: fixed;
  z-index: 900;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  max-width: min(92vw, 320px);
}
.ftb__filters { display: flex; flex: 1 1 240px; gap: 2px; min-width: 0; flex-wrap: nowrap; overflow-x: auto; scrollbar-width: thin; }
.ftb__filters > *, .ftb__filters :deep(.ln-chip) { flex: 0 0 auto; white-space: nowrap; }
/* 参考图:类型胶囊无边框,普通态灰字透明底;选中态浅主题色底 + 主题色粗字。 */
.ftb__filters :deep(.ln-chip) {
  height: 28px;
  padding: 0 12px;
  border-color: transparent;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
}
.ftb__filters :deep(.ln-chip:hover) { color: var(--l-text); background: var(--l-surface-high); }
.ftb__filters :deep(.ln-chip--active) {
  background: var(--l-primary); /* fallback */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 13%, transparent);
  border-color: var(--l-primary); /* fallback */
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 28%, transparent);
  color: var(--l-primary);
  font-weight: 600;
}
.ftb__ops { display: flex; flex: 0 1 auto; align-items: center; gap: 6px; flex-wrap: nowrap; min-width: 0; margin-left: auto; max-width: 100%; }
.ftb__search { flex: 0 1 200px; width: 200px; min-width: 120px; }
/* 工具条内输入框与筛选胶囊/分段控件同高,胶囊圆角与参考图一致。 */
.ftb__search :deep(.ln-input__el) {
  min-height: var(--icon-hit-sm);
  padding: 0 12px;
  border-color: transparent;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  font-size: var(--fs-sm);
}
.ftb__search :deep(.ln-input__el:focus) {
  border-color: var(--l-primary);
}
.ftb__sort { width: 104px; min-width: 104px; }
.ftb__dir {
  width: 32px;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text-dim);
}
.ftb__dir:hover { color: var(--l-primary); border-color: var(--l-primary); background: var(--l-surface-high); }
.ftb__selectall {
  padding: 0 var(--sp-2);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.ftb__selectall:hover { color: var(--l-text); }
.ftb__toggle {
  display: inline-flex;
  gap: 2px;
  padding: 2px;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
}
.ftb__vt {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 26px;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
/* 扁平约束:选中段用底色 + 内描边区分,不投影(投影会让分段控件看起来浮起来)。 */
.ftb__vt--on {
  background: var(--l-surface);
  color: var(--l-primary);
  outline: var(--stroke) solid rgb(15 23 42 / 0.10);
  outline: var(--stroke);  outline: var(--stroke) solid color-mix(in srgb, var(--l-ink) 12%, transparent);
  outline-offset: -1px;
}
@media (max-width: 720px) {
  .ftb { gap: var(--sp-1); }
  .ftb__search { flex: 1 1 100%; width: auto; }
}
</style>
