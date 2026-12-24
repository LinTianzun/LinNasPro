<script setup lang="ts">
// 存储页 · 清理建议:把只读建议升级为一键闭环。
// 勾选建议条目(重复 / 长期未改动 / 大文件)→ 实时汇总「将清理 X 项 / 可回收 Y」→ 二次确认 → 逐项移入回收站 → 刷新建议与概览。
// 可回收口径与服务端 totalReclaimBytes 一致:只累计 duplicate + stale,大文件不计入(UI 上注明)。
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import { fmtSize } from '@/lib/format'
import { toast } from '@/stores/toast'
import { useAppStore } from '@/stores/app'
import { storageSuggestions } from '@/api/modules/storage'
import type { SuggestItem, SuggestKind } from '@/api/modules/storage'
import type { StorageTabApi } from './storageShared'
import {
  allSuggestIds,
  groupSuggestions,
  invertSelection,
  isGroupSelected,
  libIdFromVpath,
  pruneSelection,
  suggestDeletePaths,
  suggestSelectionSummary,
  toggleGroupSelection
} from './suggestLogic'
import type { SuggestGroup } from './suggestLogic'

const props = defineProps<{ libFilter: string }>()
const emit = defineEmits<{
  'api-ready': [api: StorageTabApi]
  /** 清理完成:让父视图刷新存储概览。 */
  cleaned: []
}>()

const app = useAppStore()
const router = useRouter()

const items = ref<SuggestItem[]>([])
const loading = ref(false)
const error = ref('')
const loaded = ref(false)
const selected = ref<string[]>([])
const expanded = ref<Record<string, boolean>>({})

const groups = computed(() => groupSuggestions(visibleItems.value))
const selectedSet = computed(() => new Set(selected.value))
const summary = computed(() => suggestSelectionSummary(items.value, selected.value))
const allSelected = computed(
  () =>
    visibleItems.value.length > 0 &&
    visibleItems.value.every((it) => selectedSet.value.has(it.id))
)
const targetLibText = computed(
  () => summary.value.targetLibIds.map(libName).join('、') || '—'
)

const KIND_ICON: Record<SuggestKind, string> = { duplicate: 'copy', stale: 'rotate', large: 'file' }
const KINDS: SuggestKind[] = ['duplicate', 'stale', 'large']
const KIND_LABEL: Record<SuggestKind, string> = { duplicate: '重复文件', stale: '长期未改动', large: '大文件' }

/** 类型筛选(仅影响列表展示与全选/反选;切换时清空勾选避免误删被隐藏的条目)。 */
const kindFilter = ref<'all' | SuggestKind>('all')
const kindCounts = computed<Record<SuggestKind, number>>(() => {
  const c: Record<SuggestKind, number> = { duplicate: 0, stale: 0, large: 0 }
  for (const it of items.value) c[it.kind]++
  return c
})
const visibleItems = computed(() =>
  kindFilter.value === 'all' ? items.value : items.value.filter((it) => it.kind === kindFilter.value)
)
const filteredKindLabel = computed(() =>
  kindFilter.value === 'all' ? '' : KIND_LABEL[kindFilter.value]
)
function setKind(k: 'all' | SuggestKind) {
  if (kindFilter.value === k) return
  kindFilter.value = k
  selected.value = []
}

let lastLib: string | null = null

async function load() {
  loading.value = true
  error.value = ''
  try {
    const r = await storageSuggestions(props.libFilter)
    // 切换存储库时旧勾选已无意义(id 在不同库里会重复,不能只靠 prune 判断),整体清空。
    if (lastLib !== null && lastLib !== props.libFilter) {
      selected.value = []
      expanded.value = {}
      kindFilter.value = 'all'
    }
    lastLib = props.libFilter
    items.value = r.items
    selected.value = pruneSelection(r.items, selected.value)
    loaded.value = true
  } catch (e) {
    error.value = e instanceof Error ? e.message : '读取清理建议失败'
  } finally {
    loading.value = false
  }
}

function libName(id: string): string {
  return app.libs.find((l) => l.id === id)?.name || id || '未知存储库'
}

function toggle(id: string) {
  selected.value = selectedSet.value.has(id)
    ? selected.value.filter((x) => x !== id)
    : [...selected.value, id]
}
function toggleGroup(g: SuggestGroup) {
  selected.value = toggleGroupSelection(g, selected.value)
}
function toggleAll() {
  selected.value = allSelected.value ? [] : allSuggestIds(visibleItems.value)
}
function invertAll() {
  selected.value = invertSelection(visibleItems.value, selected.value)
}
function toggleExpand(id: string) {
  expanded.value = { ...expanded.value, [id]: !expanded.value[id] }
}
function locate(path: string) {
  const i = path.lastIndexOf('/')
  const dir = i > 0 ? path.slice(0, i) : `/${libIdFromVpath(path)}`
  router.push({ path: '/browse', query: { lib: libIdFromVpath(path), path: dir } })
}

// ---------- 一键清理 ----------
const confirmOpen = ref(false)
const cleaning = ref(false)
const done = ref(0)
const totalToDelete = computed(() => summary.value.fileCount)
/** 清理进行中禁止关闭弹窗(ESC / 点遮罩)以免过程不可见。 */
watch(confirmOpen, (v) => {
  if (!v && cleaning.value) confirmOpen.value = true
})
const cleanPct = computed(() =>
  totalToDelete.value > 0 ? Math.min(100, Math.round((done.value / totalToDelete.value) * 100)) : 0
)

function askCleanup() {
  if (summary.value.selectedCount === 0) {
    toast('请先勾选要清理的建议', 'info')
    return
  }
  if (totalToDelete.value === 0) {
    toast('当前勾选没有可清理的文件', 'info')
    return
  }
  done.value = 0
  confirmOpen.value = true
}

async function runCleanup() {
  if (cleaning.value) return
  cleaning.value = true
  done.value = 0
  const { remove } = await import('@/api/modules/files')
  const targets: string[] = []
  for (const it of items.value) {
    if (selectedSet.value.has(it.id)) targets.push(...suggestDeletePaths(it))
  }
  let ok = 0
  let fail = 0
  let firstErr = ''
  for (const p of targets) {
    try {
      await remove(p)
      ok++
    } catch (e) {
      fail++
      if (!firstErr) firstErr = e instanceof Error ? e.message : String(e)
    } finally {
      done.value++
    }
  }
  cleaning.value = false
  confirmOpen.value = false
  selected.value = []
  await load()
  emit('cleaned')
  toast(
    fail
      ? `已移入回收站 ${ok} 项，失败 ${fail} 项${firstErr ? `：${firstErr}` : ''}`
      : `已移入回收站 ${ok} 项，可在回收站恢复`,
    fail ? 'err' : 'ok'
  )
}

async function onFilterChange() {
  selected.value = []
  expanded.value = {}
  await load()
}

onMounted(() => emit('api-ready', { load, onFilterChange }))
</script>

<template>
  <div class="sg">
    <!-- 类型筛选 -->
    <div class="sg-filters" role="group" aria-label="按建议类型筛选">
      <LnChip :active="kindFilter === 'all'" clickable @click="setKind('all')">
        全部 ({{ items.length }})
      </LnChip>
      <LnChip
        v-for="k in KINDS"
        :key="k"
        :active="kindFilter === k"
        clickable
        :icon="KIND_ICON[k]"
        @click="setKind(k)"
        >{{ KIND_LABEL[k] }} ({{ kindCounts[k] }})</LnChip
      >
    </div>
    <!-- 汇总条 -->
    <div class="sg-bar">
      <span v-if="summary.selectedCount" class="sg-sum">
        已选 <b>{{ summary.selectedCount }}</b> 项 · 将清理
        <b>{{ summary.fileCount }}</b> 个文件 · 可回收
        <b class="sg-sum__reclaim">{{ fmtSize(summary.reclaimBytes) }}</b>
      </span>
      <span v-else class="sg-sum">
        共 <b>{{ items.length }}</b> 条建议
        <template v-if="loaded"> · 建议可回收 {{ fmtSize(items.filter((i) => i.kind !== 'large').reduce((a, i) => a + i.bytes, 0)) }}</template>
      </span>
      <span class="sg-note">大文件项不计入「可回收」（仅重复文件 / 长期未改动计量）</span>
      <span class="sg-spacer" />
      <template v-if="visibleItems.length">
        <LnBtn variant="ghost" size="sm" @click="toggleAll">{{
          allSelected ? '取消全选' : '全选'
        }}</LnBtn>
        <LnBtn variant="ghost" size="sm" @click="invertAll">反选</LnBtn>
      </template>
      <LnBtn
        v-if="summary.selectedCount"
        variant="danger"
        size="sm"
        icon="trash"
        @click="askCleanup"
        >清理选中 ({{ summary.selectedCount }})</LnBtn
      >
    </div>

    <!-- 错误态:首次加载失败整块错误;已有数据时给内联错误条 -->
    <LnErrorState
      v-if="error && !loaded"
      title="清理建议加载失败"
      :hint="error"
      :busy="loading"
      @retry="load"
    />
    <template v-else>
      <div v-if="error" class="sg-inline-err">
        <LnIcon name="alert" :size="14" />{{ error }}
        <LnBtn variant="ghost" size="sm" @click="load">重试</LnBtn>
      </div>

      <!-- 加载骨架 -->
      <div v-if="loading && items.length === 0" class="sg-skeleton-list">
        <span v-for="n in 4" :key="n" class="sg-skeleton sg-skeleton--row" />
      </div>

      <!-- 空态 -->
      <LnEmptyState
        v-else-if="loaded && items.length === 0"
        icon="check"
        title="暂无清理建议"
        hint="索引扫描后会自动给出重复文件、长期未改动与大文件的清理建议"
      >
        <LnBtn variant="ghost" icon="refresh" @click="load">重新获取</LnBtn>
      </LnEmptyState>
      <!-- 当前筛选下为空 -->
      <LnEmptyState
        v-else-if="loaded && visibleItems.length === 0"
        icon="check"
        title="该类型暂无建议"
        :hint="`${filteredKindLabel} 下没有需要清理的条目`"
      >
        <LnBtn variant="ghost" @click="setKind('all')">查看全部建议</LnBtn>
      </LnEmptyState>

      <!-- 分组列表 -->
      <template v-else-if="visibleItems.length">
        <section v-for="g in groups" :key="g.kind" class="sg-group">
          <div class="sg-group-head">
            <label class="sg-cb" :title="isGroupSelected(g, selected) ? '取消全选本组' : '全选本组'">
              <input
                type="checkbox"
                :checked="isGroupSelected(g, selected)"
                :aria-label="`全选${g.label}`"
                @change="toggleGroup(g)"
              />
            </label>
            <LnIcon :name="KIND_ICON[g.kind]" :size="16" class="sg-group-ic" />
            <b class="sg-group-title">{{ g.label }}</b>
            <span class="sg-dim">{{ g.items.length }} 条</span>
          </div>

          <div
            v-for="it in g.items"
            :key="it.id"
            class="sg-item"
            :class="{ 'sg-item--on': selectedSet.has(it.id) }"
          >
            <label class="sg-cb sg-cb--item" :title="selectedSet.has(it.id) ? '取消选择' : '选择'">
              <input
                type="checkbox"
                :checked="selectedSet.has(it.id)"
                :aria-label="`选择 ${it.title}`"
                @change="toggle(it.id)"
              />
            </label>
            <div class="sg-main">
              <div class="sg-title-row">
                <b class="sg-title">{{ it.title }}</b>
                <span class="sg-bytes">{{ fmtSize(it.bytes) }}</span>
              </div>
              <p class="sg-detail">{{ it.detail }}</p>
              <div class="sg-item-acts">
                <LnBtn
                  variant="ghost"
                  size="sm"
                  :icon="expanded[it.id] ? 'chevron-down' : 'chevron-right'"
                  @click="toggleExpand(it.id)"
                  >{{ expanded[it.id] ? '收起路径' : '展开路径' }} ({{ it.paths.length }})</LnBtn
                >
              </div>
              <div v-if="expanded[it.id]" class="sg-paths">
                <div
                  v-for="(p, idx) in it.paths"
                  :key="p"
                  class="sg-path"
                  :title="p"
                  @click="locate(p)"
                >
                  <LnIcon name="file" :size="13" />
                  <span class="sg-path__txt">{{ p }}</span>
                  <span v-if="it.kind === 'duplicate' && idx === 0" class="sg-keep">保留</span>
                </div>
              </div>
            </div>
          </div>
        </section>
      </template>
    </template>

    <!-- 二次确认 -->
    <LnModal v-model="confirmOpen" title="移入回收站" width="460px">
      <p class="sg-confirm-text">
        将把 <b>{{ summary.fileCount }}</b> 个文件移入回收站（可恢复），合计
        <b>{{ fmtSize(summary.totalBytes) }}</b>。
      </p>
      <p class="sg-dim">目标库：<b>{{ targetLibText }}</b></p>
      <p v-if="summary.largeCount" class="sg-dim">
        其中 {{ summary.largeCount }} 条为大文件建议，不计入「可回收」，但同样会移入回收站。
      </p>
      <p class="sg-dim">不会永久删除;确认后逐个执行,失败会汇总提示。</p>
      <div v-if="cleaning" class="sg-prog">
        <div
          class="sg-prog__bar"
          role="progressbar"
          :aria-valuenow="cleanPct"
          aria-valuemin="0"
          aria-valuemax="100"
        >
          <i :style="{ width: `${cleanPct}%` }" />
        </div>
        <p class="sg-dim">正在清理 {{ done }} / {{ totalToDelete }} …（{{ cleanPct }}%）</p>
      </div>
      <template #footer>
        <LnBtn variant="ghost" :disabled="cleaning" @click="confirmOpen = false">取消</LnBtn>
        <LnBtn variant="danger" :loading="cleaning" @click="runCleanup">确认移入回收站</LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.sg {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.sg-filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--sp-2);
}
.sg-prog {
  margin-top: var(--sp-2);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.sg-prog__bar {
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.sg-prog__bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, var(--l-primary), var(--l-success));
  transition: width var(--dur) var(--ease);
}
.sg-bar {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.sg-sum {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.sg-sum b {
  color: var(--l-text);
  font-weight: 600;
}
.sg-sum__reclaim {
  color: var(--l-success);
}
.sg-note {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.sg-spacer {
  flex: 1;
}
.sg-inline-err {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-sm);
  color: var(--l-danger);
  border: var(--stroke) solid var(--l-danger);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  background: var(--l-danger);  background: color-mix(in srgb, var(--l-danger) 8%, transparent);
}
.sg-skeleton-list {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-3);
}
.sg-skeleton {
  display: block;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  background: linear-gradient(
    90deg,
    var(--l-surface-high) 25%,
    color-mix(in srgb, var(--l-surface-high) 55%, var(--l-outline)) 50%,
    var(--l-surface-high) 75%
  );
  background-size: 200% 100%;
  animation: sgSkeleton 1.2s ease-in-out infinite;
}
.sg-skeleton--row {
  height: 18px;
}
.sg-group {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  padding: var(--sp-3);
}
.sg-group-head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding-bottom: var(--sp-2);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.sg-group-ic {
  color: var(--l-primary);
}
.sg-group-title {
  font-size: var(--fs-md);
  font-weight: 600;
}
.sg-cb {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  cursor: pointer;
}
.sg-cb input {
  width: 16px;
  height: 16px;
  accent-color: var(--l-primary);
  cursor: pointer;
  margin: 0;
}
.sg-item {
  display: grid;
  grid-template-columns: 20px minmax(0, 1fr);
  align-items: start;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-2);
  border: var(--stroke) solid transparent;
  border-radius: var(--radius-md);
  transition:
    background var(--dur-fast) var(--ease),
    border-color var(--dur-fast) var(--ease);
}
.sg-item:hover {
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 7%, transparent);
}
.sg-item--on {
  border-color: var(--l-primary);
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 8%, transparent);
}
.sg-cb--item {
  padding-top: 2px;
}
.sg-main {
  min-width: 0;
}
.sg-title-row {
  display: flex;
  align-items: baseline;
  gap: var(--sp-2);
}
.sg-title {
  font-size: var(--fs-sm);
  font-weight: 600;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sg-bytes {
  flex: none;
  font-size: var(--fs-xs);
  font-weight: 600;
  color: var(--l-amber);
}
.sg-detail {
  margin: 2px 0 0;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.sg-item-acts {
  margin-top: var(--sp-1);
}
.sg-paths {
  margin-top: var(--sp-1);
  display: flex;
  flex-direction: column;
  gap: 2px;
  border-left: 2px solid var(--l-outline);
  padding-left: var(--sp-2);
}
.sg-path {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  cursor: pointer;
  padding: 2px 4px;
  border-radius: var(--radius-sm);
}
.sg-path:hover {
  color: var(--l-text);
  background: var(--l-surface-high);
}
.sg-path__txt {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sg-keep {
  flex: none;
  font-size: var(--fs-xs);
  color: var(--l-success);
  border: var(--stroke) solid var(--l-success);
  border-radius: var(--radius-pill);
  padding: 0 6px;
}
.sg-dim {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.sg-confirm-text {
  font-size: var(--fs-md);
}
.sg-confirm-text b {
  color: var(--l-danger);
}
@media (max-width: 720px) {
  .sg-spacer {
    display: none;
  }
  .sg-note {
    flex-basis: 100%;
  }
}
@keyframes sgSkeleton {
  from {
    background-position: 200% 0;
  }
  to {
    background-position: -200% 0;
  }
}
</style>

<style scoped src="./storageTabs.css"></style>
