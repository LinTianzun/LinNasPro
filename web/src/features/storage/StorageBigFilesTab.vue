<script setup lang="ts">
// 存储页 · 大文件:按大小 / 修改时间 / 类型筛选,支持勾选后批量归档或移入回收站。
import { computed, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import LnPagination from '@/components/ui/LnPagination.vue'
import FolderPickModal from '@/features/browse/FolderPickModal.vue'
import { fmtSize, fmtTime, fileIcon } from '@/lib/format'
import { toCsv, downloadCsv } from '@/lib/csv'
import { askConfirm } from '@/lib/confirm'
import { toast } from '@/stores/toast'
import * as st from '@/api/modules/storage'
import { minSizeOptions, patchPrefs, readPrefs, useStorageItems } from './storageShared'
import type { StorageTabApi, StorageTotals } from './storageShared'

const props = defineProps<{ libFilter: string; overviewStats: StorageTotals }>()
const emit = defineEmits<{
  'api-ready': [api: StorageTabApi]
  cleanup: [payload: { kind: 'large'; paths: string[]; bytes: number }]
  archived: []
}>()

const { downloadItem, locateItem } = useStorageItems()

const saved = readPrefs()
const largeMinMB = ref(typeof saved.largeMinMB === 'number' ? saved.largeMinMB : 100)
const largeKind = ref(typeof saved.largeKind === 'string' ? saved.largeKind : '')
const largeSort = ref<'size' | 'time' | 'name'>(
  saved.largeSort === 'time' || saved.largeSort === 'name' ? saved.largeSort : 'size'
)
const largeOrder = ref<'asc' | 'desc'>(saved.largeOrder === 'asc' ? 'asc' : 'desc')
const largeOlderDays = ref(typeof saved.largeOlderDays === 'number' ? saved.largeOlderDays : 0)

watch([largeMinMB, largeKind, largeSort, largeOrder, largeOlderDays], () => {
  patchPrefs({
    largeMinMB: largeMinMB.value,
    largeKind: largeKind.value,
    largeSort: largeSort.value,
    largeOrder: largeOrder.value,
    largeOlderDays: largeOlderDays.value
  })
})

const largeKindOptions = [
  { value: '', label: '全部类型' },
  { value: 'video', label: '视频' },
  { value: 'image', label: '图片' },
  { value: 'audio', label: '音频' },
  { value: 'other', label: '其他' }
]
const largeSortOptions = [
  { value: 'size', label: '按大小' },
  { value: 'time', label: '按修改时间' },
  { value: 'name', label: '按名称' }
]
const staleAgeOptions = [
  { value: 0, label: '不限时间' },
  { value: 180, label: '早于 180 天' },
  { value: 365, label: '早于 1 年' },
  { value: 730, label: '早于 2 年' }
]

const large = ref<st.LargeItem[]>([])
const largeTotal = ref(0)
const largeTotalSize = ref(0)
const largePage = ref(1)
const largePageSize = ref(50)
const largeSelected = ref<string[]>([])
const largeLoading = ref(false)

async function load(preset?: { kind?: string; olderDays?: number }) {
  if (preset) {
    if (preset.kind !== undefined) largeKind.value = preset.kind
    if (preset.olderDays !== undefined) largeOlderDays.value = preset.olderDays
    largePage.value = 1
  }
  largeLoading.value = true
  try {
    const r = await st.storageLarge({
      lib: props.libFilter,
      kind: largeKind.value,
      minSizeMB: largeMinMB.value,
      olderThanDays: largeOlderDays.value || undefined,
      sort: largeSort.value,
      order: largeOrder.value,
      limit: largePageSize.value,
      offset: (largePage.value - 1) * largePageSize.value
    })
    large.value = r.items
    largeTotal.value = r.total
    largeTotalSize.value = r.totalSize
    const visible = new Set(r.items.map((i) => i.path))
    largeSelected.value = largeSelected.value.filter((p) => visible.has(p))
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取大文件失败', 'err')
  } finally {
    largeLoading.value = false
  }
}
function reloadLarge() {
  largePage.value = 1
  void load()
}
function clearLargeKind() {
  largeKind.value = ''
  reloadLarge()
}
function onLargePage(p: number) {
  largePage.value = p
  void load()
}
function onLargePageSize(n: number) {
  largePageSize.value = n
  largePage.value = 1
  void load()
}
function toggleLargeOrder() {
  largeOrder.value = largeOrder.value === 'desc' ? 'asc' : 'desc'
  reloadLarge()
}
const largeAllSelected = computed(
  () => large.value.length > 0 && large.value.every((i) => largeSelected.value.includes(i.path))
)
function toggleLarge(path: string) {
  largeSelected.value = largeSelected.value.includes(path)
    ? largeSelected.value.filter((p) => p !== path)
    : [...largeSelected.value, path]
}
function toggleLargeAll() {
  if (largeAllSelected.value) largeSelected.value = []
  else largeSelected.value = large.value.map((i) => i.path)
}
const largeSelectedBytes = computed(() =>
  large.value.filter((i) => largeSelected.value.includes(i.path)).reduce((a, i) => a + i.size, 0)
)
const largePct = computed(() => {
  const used = props.overviewStats.used
  if (used <= 0) return 0
  return Math.min(100, Math.round((largeTotalSize.value / used) * 100))
})

async function deleteLarge(item: st.LargeItem) {
  if (!(await askConfirm(`把「${item.name}」移入回收站?`))) return
  try {
    const { remove } = await import('@/api/modules/files')
    await remove(item.path)
    toast('已移入回收站', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

/** 勾选后的批量清理交给主视图统一弹确认框(与大文件 / 重复文件共用一套流程)。 */
function askCleanup() {
  if (largeSelected.value.length === 0) {
    toast('请先勾选要清理的文件', 'info')
    return
  }
  emit('cleanup', { kind: 'large', paths: largeSelected.value, bytes: largeSelectedBytes.value })
}

// 批量归档(长期未访问 / 大文件):移动到用户选择的目录
const archivePickOpen = ref(false)
const archiveBusy = ref(false)
function startArchive() {
  if (!largeSelected.value.length) {
    toast('请先勾选要归档的文件', 'info')
    return
  }
  archivePickOpen.value = true
}
async function onArchiveDest(dest: string) {
  archivePickOpen.value = false
  if (!dest || archiveBusy.value || !largeSelected.value.length) return
  archiveBusy.value = true
  try {
    const { move } = await import('@/api/modules/files')
    const r = await move(largeSelected.value, dest)
    if (r.errors?.length) {
      toast(`已归档 ${r.count} 个,${r.errors.length} 个失败`, 'err')
    } else {
      toast(`已归档 ${r.count} 个文件`, 'ok')
    }
    largeSelected.value = []
    await load()
    emit('archived')
  } catch (e) {
    toast(e instanceof Error ? e.message : '归档失败', 'err')
  } finally {
    archiveBusy.value = false
  }
}

function exportCsv(): boolean {
  const csv = toCsv(
    ['文件', '虚拟路径', '大小(字节)', '修改时间'],
    large.value.map((i) => [i.name, i.path, i.size, fmtTime(i.modTime)])
  )
  downloadCsv('大文件.csv', csv)
  return true
}

/** 批量清理完成:清空勾选并重新取数(请求次数与原实现一致)。 */
async function afterCleanup() {
  largeSelected.value = []
  await load()
}

async function onFilterChange() {
  largePage.value = 1
  await load()
}

onMounted(() => emit('api-ready', { load, onFilterChange, exportCsv, afterCleanup }))
</script>

<template>
  <div class="stv__filters">
    <LnSelect
      v-model="largeMinMB"
      :options="minSizeOptions"
      title="最小文件大小"
      @change="reloadLarge"
    />
    <LnSelect
      v-model="largeOlderDays"
      :options="staleAgeOptions"
      title="修改时间"
      @change="reloadLarge"
    />
    <LnSelect
      v-model="largeKind"
      :options="largeKindOptions"
      title="文件类型"
      @change="reloadLarge"
    />
    <LnBtn v-if="largeKind" variant="ghost" size="sm" icon="x" @click="clearLargeKind"
      >清除类型筛选</LnBtn
    >
    <LnSelect
      v-model="largeSort"
      :options="largeSortOptions"
      title="排序字段"
      @change="reloadLarge"
    />
    <LnChip :active="largeOrder === 'desc'" clickable @click="toggleLargeOrder">{{
      largeOrder === 'desc' ? '从大到小' : '从小到大'
    }}</LnChip>
    <span class="stv__spacer" />
    <span class="stv__dim">
      共 {{ largeTotal }} 个 · 合计 {{ fmtSize(largeTotalSize) }}
      <template v-if="overviewStats.used > 0"> · 占已用 {{ largePct }}%</template>
    </span>
    <LnBtn
      v-if="largeSelected.length"
      variant="tonal"
      size="sm"
      icon="archive"
      @click="startArchive"
    >
      归档到目录 ({{ largeSelected.length }})
    </LnBtn>
    <LnBtn v-if="largeSelected.length" variant="danger" size="sm" icon="trash" @click="askCleanup">
      移入回收站 ({{ largeSelected.length }})
    </LnBtn>
  </div>

  <div class="stv__table">
    <div class="stv__tr stv__tr--head stv__tr--large">
      <span class="stv__checkcell">
        <button
          class="stv__check"
          :class="{ 'stv__check--on': largeAllSelected }"
          type="button"
          title="全选本页"
          @click="toggleLargeAll"
        >
          <LnIcon :name="largeAllSelected ? 'check' : 'square'" :size="16" />
        </button>
      </span>
      <span>文件</span><span>大小</span><span>修改时间</span><span></span>
    </div>
    <div v-for="it in large" :key="it.path" class="stv__tr stv__tr--large">
      <span class="stv__checkcell" data-label="">
        <button
          class="stv__check"
          :class="{ 'stv__check--on': largeSelected.includes(it.path) }"
          type="button"
          :title="largeSelected.includes(it.path) ? '取消选择' : '选择'"
          @click="toggleLarge(it.path)"
        >
          <LnIcon :name="largeSelected.includes(it.path) ? 'check' : 'square'" :size="16" />
        </button>
      </span>
      <span class="stv__cell stv__clip stv__filecell" data-label="文件" :title="it.path">
        <LnIcon :name="fileIcon(it.name, false)" :size="14" />{{ it.name }}
      </span>
      <span class="stv__cell" data-label="大小">{{ fmtSize(it.size) }}</span>
      <span class="stv__cell" data-label="修改时间">{{ fmtTime(it.modTime) }}</span>
      <span class="stv__cell stv__ops" data-label="操作">
        <LnBtn variant="ghost" size="sm" icon="folder" title="在文件浏览中定位" @click="locateItem(it)" />
        <LnBtn variant="ghost" size="sm" icon="download" title="下载" @click="downloadItem(it.path)" />
        <LnBtn variant="ghost" size="sm" icon="trash" title="移入回收站" @click="deleteLarge(it)" />
      </span>
    </div>
    <p v-if="!largeLoading && large.length === 0" class="stv__empty-hint">没有符合条件的大文件</p>
    <div v-if="largeLoading && large.length === 0" class="stv__skeleton-list">
      <span v-for="n in 5" :key="n" class="stv__skeleton stv__skeleton--row" />
    </div>
  </div>
  <LnPagination
    v-if="largeTotal > 0"
    :page="largePage"
    :page-size="largePageSize"
    :total="largeTotal"
    :sizes="[50, 100, 200]"
    @update:page="onLargePage"
    @update:page-size="onLargePageSize"
  />

  <FolderPickModal
    v-model:open="archivePickOpen"
    title="选择归档目录"
    :busy="archiveBusy"
    @pick="onArchiveDest"
  />
</template>

<style scoped>
.stv__spacer {
  flex: 1;
}
.stv__filters {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.stv__empty-hint {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  padding: var(--sp-3);
}
.stv__skeleton {
  display: block;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: linear-gradient(
    90deg,
    var(--l-surface-high) 25%,
    color-mix(in srgb, var(--l-surface-high) 55%, var(--l-outline)) 50%,
    var(--l-surface-high) 75%
  );
  background-size: 200% 100%;
  animation: stvSkeleton 1.2s ease-in-out infinite;
}
.stv__skeleton-list {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-3);
}
.stv__skeleton--row {
  height: 18px;
}
.stv__table {
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
}
.stv__tr {
  display: grid;
  grid-template-columns: 2fr 1fr 1fr 1fr auto;
  gap: var(--sp-2);
  align-items: center;
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-sm);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.stv__tr:not(.stv__tr--head):hover {
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 7%, transparent);
  box-shadow: inset 2px 0 0 var(--l-primary);
}

.stv__tr--large {
  grid-template-columns: 28px minmax(0, 1fr) 100px 140px 96px;
}
.stv__tr:last-child {
  border-bottom: none;
}
.stv__tr--head {
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  background: var(--l-surface-high);
}
.stv__clip {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stv__filecell {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  color: var(--l-text);
}
.stv__ops {
  display: inline-flex;
  gap: var(--sp-1);
  justify-content: flex-end;
}
.stv__ops :deep(.ln-btn) {
  position: relative;
  width: 26px;
  height: 26px;
  min-height: var(--icon-hit-sm);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 0;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
  /* 命中区伪元素会超出按钮盒;LnBtn 默认 overflow:hidden 会裁掉它,这里放开 */
  overflow: visible;
}
/* 命中区:透明覆盖层,扩大可点击范围(审核 §三.6 桌面 ≥36 / 移动 ≥44),不改变视觉布局 */
.stv__ops :deep(.ln-btn::before) {
  content: '';
  position: absolute;
  inset: 50% auto auto 50%;
  transform: translate(-50%, -50%);
  width: 36px;
  height: 36px;
}
@media (max-width: 900px) {
  .stv__ops :deep(.ln-btn::before) {
    width: 44px;
    height: 44px;
  }
}
.stv__ops :deep(.ln-btn:hover) {
  color: var(--l-text);
  background: var(--l-surface-high);
}
.stv__ops :deep(.ln-btn--danger) {
  color: var(--l-danger);
}
.stv__checkcell {
  display: inline-flex;
  align-items: center;
}
.stv__check {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--l-text-dim);
  border-radius: var(--radius-sm);
}
.stv__check:hover:not(:disabled) {
  color: var(--l-primary);
}
.stv__check--on {
  color: var(--l-primary);
}
.stv__check:disabled {
  opacity: 0.35;
}
.stv__dim {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__duprow .stv__ops {
  justify-content: flex-end;
}
.stv__kind-top .stv__clip {
  min-width: 0;
  flex: 1;
}
@media (max-width: 720px) {
  .stv__spacer {
    display: none;
  }
}
@media (max-width: 720px) {
  .stv__tr--head {
    display: none;
  }
  .stv__tr {
    grid-template-columns: 1fr !important;
    gap: 4px;
    padding: var(--sp-3);
    border-bottom: var(--stroke) solid var(--l-outline);
  }
  .stv__tr .stv__cell {
    display: flex;
    align-items: center;
    gap: var(--sp-2);
  }
  .stv__tr .stv__cell[data-label]:not([data-label=''])::before {
    content: attr(data-label);
    flex: none;
    min-width: 68px;
    color: var(--l-text-dim);
  }
  .stv__tr .stv__checkcell {
    justify-content: flex-end;
  }
  .stv__duprow .stv__ops {
    grid-column: 3;
  }
  .stv__patrolrow .stv__ops {
    justify-content: flex-end;
  }
}
@keyframes stvSkeleton {
  from {
    background-position: 200% 0;
  }
  to {
    background-position: -200% 0;
  }
}
</style>

<style scoped src="./storageTabs.css"></style>
