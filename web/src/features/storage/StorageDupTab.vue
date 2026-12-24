<script setup lang="ts">
// 存储页 · 重复文件:按大小抽样哈希找重复,每组可指定保留项,勾选后批量清理。
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { fmtInt, fmtSize, fmtTime, fileIcon } from '@/lib/format'
import { toCsv, downloadCsv } from '@/lib/csv'
import { pickKeepPath, selectablePaths } from '@/lib/dupSelection'
import { toast } from '@/stores/toast'
import * as st from '@/api/modules/storage'
import { minSizeOptions, patchPrefs, readPrefs, useStorageItems } from './storageShared'
import type { StorageTabApi } from './storageShared'

const props = defineProps<{ libFilter: string }>()
const emit = defineEmits<{
  'api-ready': [api: StorageTabApi]
  cleanup: [payload: { kind: 'dup'; paths: string[]; bytes: number }]
}>()

const { downloadItem, locateItem, libName } = useStorageItems()

const saved = readPrefs()
const dupMinMB = ref(typeof saved.dupMinMB === 'number' ? saved.dupMinMB : 1)
const dupExclude = ref(typeof saved.dupExclude === 'string' ? saved.dupExclude : '')
watch([dupMinMB, dupExclude], () => {
  patchPrefs({ dupMinMB: dupMinMB.value, dupExclude: dupExclude.value })
})

const dups = ref<st.DupStatus | null>(null)
const dupKeep = ref<Record<number, string>>({})
const dupSelected = ref<string[]>([])
const dupLoading = ref(false)

async function load() {
  dupLoading.value = true
  try {
    dups.value = await st.dupStatus()
    if (dups.value.scanning) void pollDup()
  } finally {
    dupLoading.value = false
  }
}
const dupGroups = computed(() =>
  (dups.value?.groups ?? []).filter((g) => Array.isArray(g.files) && g.files.length > 0)
)
const dupFileTotal = computed(() => dupGroups.value.reduce((a, g) => a + g.files.length, 0))
const dupScanPct = computed(() => {
  const p = dups.value?.progress
  if (!p || p.total <= 0) return 0
  return Math.min(100, Math.round((p.done / p.total) * 100))
})
const dupTotalWaste = computed(() =>
  dups.value?.wastedBytes != null
    ? dups.value.wastedBytes
    : dupGroups.value.reduce((a, g) => a + g.size * (g.files.length - 1), 0)
)
function keptPath(i: number, g: st.DupGroup): string {
  return dupKeep.value[i] ?? pickKeepPath(g.files)
}
function setKeep(i: number, path: string) {
  dupKeep.value = { ...dupKeep.value, [i]: path }
  dupSelected.value = dupSelected.value.filter((p) => p !== path)
}
function toggleDup(path: string) {
  dupSelected.value = dupSelected.value.includes(path)
    ? dupSelected.value.filter((p) => p !== path)
    : [...dupSelected.value, path]
}
/** 把每组保留项一键设为最早修改的那个文件(通常是最原始的一份)。 */
function keepEarliest(i: number, g: st.DupGroup) {
  let best = g.files[0]
  for (const it of g.files) {
    if (it.modTime < best.modTime) best = it
  }
  if (best) setKeep(i, best.path)
}
function selectRest(i: number, g: st.DupGroup) {
  const keep = keptPath(i, g)
  const paths = selectablePaths(g.files, keep)
  const allSelected = paths.length > 0 && paths.every((p) => dupSelected.value.includes(p))
  dupSelected.value = allSelected
    ? dupSelected.value.filter((p) => !paths.includes(p))
    : Array.from(new Set([...dupSelected.value, ...paths]))
}
/** 全部重复项(排除每组保留项)。 */
const dupAllSelectable = computed(() =>
  dupGroups.value.flatMap((g, i) => selectablePaths(g.files, keptPath(i, g)))
)
const dupAllSelected = computed(
  () =>
    dupAllSelectable.value.length > 0 &&
    dupAllSelectable.value.every((p) => dupSelected.value.includes(p))
)
function toggleAllDup() {
  dupSelected.value = dupAllSelected.value ? [] : Array.from(new Set(dupAllSelectable.value))
}
const dupSelectedBytes = computed(() => {
  let sum = 0
  for (const g of dupGroups.value) {
    for (const it of g.files) if (dupSelected.value.includes(it.path)) sum += it.size
  }
  return sum
})

// KeepAlive 下离开页签时等价于原来的「tab !== 重复文件」轮询守卫
const active = ref(true)

let dupTimer: number | null = null
function clearDupTimer() {
  if (dupTimer !== null) {
    window.clearTimeout(dupTimer)
    dupTimer = null
  }
}
/** 扫描中每 2 秒刷新一次进度;离开本页签(被 KeepAlive 停用)时停止。 */
async function pollDup() {
  if (dupTimer !== null) window.clearTimeout(dupTimer)
  dupTimer = window.setTimeout(async () => {
    if (!active.value) return
    try {
      dups.value = await st.dupStatus()
      if (dups.value?.scanning) void pollDup()
    } catch {
      /* 忽略 */
    }
  }, 2000)
}
async function startDupScan() {
  const exclude = dupExclude.value
    .split(/[,，\n]/)
    .map((s) => s.trim())
    .filter(Boolean)
  dupKeep.value = {}
  dupSelected.value = []
  try {
    const r = await st.dupScan({ lib: props.libFilter, minSizeMB: dupMinMB.value, exclude })
    toast(
      r.busy ? '已有扫描在进行中' : '重复文件扫描已开始(抽样哈希,清理前请人工确认)',
      r.busy ? 'info' : 'ok'
    )
    dups.value = await st.dupStatus()
    void pollDup()
  } catch (e) {
    toast(e instanceof Error ? e.message : '启动扫描失败', 'err')
  }
}

function askCleanup() {
  if (dupSelected.value.length === 0) {
    toast('请先勾选要清理的文件', 'info')
    return
  }
  emit('cleanup', { kind: 'dup', paths: dupSelected.value, bytes: dupSelectedBytes.value })
}

function exportCsv(): boolean {
  const rows: (string | number)[][] = []
  dupGroups.value.forEach((g, i) => {
    const keep = keptPath(i, g)
    g.files.forEach((it) =>
      rows.push([
        i + 1,
        g.files.length,
        g.size,
        it.path,
        fmtTime(it.modTime),
        it.path === keep ? '保留' : ''
      ])
    )
  })
  downloadCsv(
    '重复文件.csv',
    toCsv(['组', '组内数量', '单文件大小(字节)', '虚拟路径', '修改时间', '标记'], rows)
  )
  return true
}

/** 批量清理完成:服务端已在删除时同步剔除结果中的路径,重新读取即可看到效果。 */
async function afterCleanup(): Promise<number> {
  dupSelected.value = []
  dups.value = await st.dupStatus()
  dupKeep.value = {}
  return dupGroups.value.length
}

async function onFilterChange() {
  dupKeep.value = {}
  dupSelected.value = []
  await load()
}

onDeactivated(() => {
  active.value = false
  clearDupTimer()
})
onActivated(() => {
  active.value = true
})
onBeforeUnmount(clearDupTimer)

onMounted(() => emit('api-ready', { load, onFilterChange, exportCsv, afterCleanup }))
</script>

<template>
  <div class="stv__dup-head">
    <LnSelect v-model="dupMinMB" :options="minSizeOptions" title="最小文件大小" />
    <LnInput
      v-model="dupExclude"
      class="stv__dup-exclude"
      placeholder="排除目录(逗号分隔),如 /lib1/tmp"
    />
    <LnBtn
      variant="primary"
      size="sm"
      icon="search"
      :loading="dups?.scanning"
      @click="startDupScan"
    >
      {{ dups?.scanning ? '扫描中…' : '开始扫描' }}
    </LnBtn>
    <span class="stv__spacer" />
    <LnBtn v-if="dupGroups.length" variant="ghost" size="sm" @click="toggleAllDup">
      {{ dupAllSelected ? '取消全选' : '一键勾选' }}
    </LnBtn>
    <LnBtn v-if="dupSelected.length" variant="danger" size="sm" icon="trash" @click="askCleanup">
      清理选中 ({{ dupSelected.length }})
    </LnBtn>
  </div>

  <div v-if="dupLoading && !dups" class="stv__skeleton-list">
    <span v-for="n in 5" :key="n" class="stv__skeleton stv__skeleton--row" />
  </div>
  <template v-else>
    <div v-if="dups?.scanning" class="stv__patrol-progress">
      <p>
        扫描中 {{ dupScanPct }}% · {{ dups.progress?.done ?? 0 }}/{{ dups.progress?.total ?? 0 }}
      </p>
      <div class="stv__patrol-bar">
        <div class="stv__patrol-fill" :style="{ width: `${dupScanPct}%` }" />
      </div>
    </div>
    <div v-else-if="dups" class="stv__dup-overview">
      <div class="stv__dup-cards">
        <div class="stv__dup-stat">
          <span>重复组</span>
          <b>{{ dupGroups.length }}</b>
          <small>组</small>
        </div>
        <div class="stv__dup-stat">
          <span>涉及文件</span>
          <b>{{ dupFileTotal }}</b>
          <small>个</small>
        </div>
        <div class="stv__dup-stat stv__dup-stat--ok">
          <span>最多可释放</span>
          <b>{{ fmtSize(dupTotalWaste) }}</b>
        </div>
      </div>
      <p class="stv__dim stv__dup-note">
        <template v-if="dups.scannedFiles"
          >已扫描 {{ fmtInt(dups.scannedFiles) }} 个文件 ·
        </template>
        <template v-if="dups.scannedAt">扫描于 {{ fmtTime(dups.scannedAt) }} · </template>
        已勾选 {{ dupSelected.length }} 项({{ fmtSize(dupSelectedBytes) }}),清理前请确认「保留」项
      </p>
    </div>

    <LnEmptyState
      v-if="!dups?.scanning && dupGroups.length === 0"
      icon="copy"
      title="还没有重复文件结果"
      hint="设置最小大小后可开始扫描;扫描只读,清理前必须人工确认"
    >
      <LnBtn variant="primary" icon="search" @click="startDupScan">开始扫描</LnBtn>
    </LnEmptyState>

    <div v-for="(g, i) in dupGroups" :key="g.hash || `${i}-${g.size}`" class="stv__dupgroup">
      <div class="stv__dupg-head">
        <p class="stv__dupg-title">
          {{ g.files.length }} 个文件 · 每个 {{ fmtSize(g.size) }}
          <span class="stv__dim">· 最多可释放 {{ fmtSize(g.size * (g.files.length - 1)) }}</span>
        </p>
        <LnBtn variant="ghost" size="sm" icon="star" @click="keepEarliest(i, g)"
          >保留最早</LnBtn
        >
        <LnBtn variant="ghost" size="sm" @click="selectRest(i, g)">勾选其余</LnBtn>
      </div>
      <div
        v-for="it in g.files"
        :key="it.path"
        class="stv__duprow"
        :class="{ 'stv__duprow--keep': it.path === keptPath(i, g) }"
      >
        <button
          class="stv__check"
          :class="{ 'stv__check--on': dupSelected.includes(it.path) }"
          type="button"
          :disabled="it.path === keptPath(i, g)"
          :title="it.path === keptPath(i, g) ? '已标记保留' : '选择清理'"
          @click="toggleDup(it.path)"
        >
          <LnIcon :name="dupSelected.includes(it.path) ? 'check' : 'square'" :size="16" />
        </button>
        <label class="stv__keep" :class="{ 'stv__keep--on': it.path === keptPath(i, g) }">
          <input type="radio" :checked="it.path === keptPath(i, g)" @change="setKeep(i, it.path)" />
          保留
        </label>
        <span class="stv__dupfile stv__clip" :title="it.path">
          <LnIcon :name="fileIcon(it.name, false)" :size="14" />
          <b>{{ it.name }}</b>
          <small>{{ it.path }}</small>
        </span>
        <span
          class="stv__dupmeta stv__clip"
          :title="`${libName(it.libId)} · ${fmtTime(it.modTime)}`"
          >{{ libName(it.libId) }} · {{ fmtTime(it.modTime) }}</span
        >
        <span class="stv__ops">
          <LnBtn variant="ghost" size="sm" icon="folder" title="在文件浏览中定位" @click="locateItem(it)" />
          <LnBtn variant="ghost" size="sm" icon="download" title="下载" @click="downloadItem(it.path)" />
        </span>
      </div>
    </div>
  </template>
</template>

<style scoped>
.stv__spacer {
  flex: 1;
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
.stv__clip {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stv__ops {
  display: inline-flex;
  gap: var(--sp-1);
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
.stv__keep {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  white-space: nowrap;
}
.stv__keep--on {
  color: var(--l-success);
}
.stv__keep input {
  accent-color: var(--l-success);
}
.stv__dup-overview {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.stv__dup-cards {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--sp-2);
}
.stv__dup-stat {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 4px 6px;
  padding: 10px var(--sp-3);
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  min-width: 0;
}
.stv__dup-stat span {
  flex-basis: 100%;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__dup-stat b {
  font-size: var(--fs-lg);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--l-text);
}
.stv__dup-stat small {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__dup-stat--ok b {
  color: var(--l-success);
}
.stv__dup-note {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
@media (max-width: 720px) {
  .stv__dup-cards {
    grid-template-columns: 1fr;
  }
}
.stv__pill {
  display: inline-block;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  border: var(--stroke) solid var(--l-outline);
}
.stv__pill--ok {
  color: var(--l-success);
  border-color: var(--l-success);
}
.stv__pill--warn {
  color: var(--l-amber);
  border-color: var(--l-amber);
}
.stv__pill--idle {
  color: var(--l-text-dim);
}
.stv__dim {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__dup-head,
.stv__patrol-head,
.stv__org-head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.stv__dup-exclude {
  flex: 1;
  min-width: 220px;
  max-width: 380px;
}
.stv__dupgroup {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  padding: var(--sp-3);
}
.stv__dupg-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
}
.stv__dupg-title {
  font-size: var(--fs-sm);
  font-weight: 600;
}
.stv__duprow {
  display: grid;
  grid-template-columns: 24px auto minmax(0, 1fr) minmax(0, 190px) 60px;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
  padding: 3px 0;
  border-top: var(--stroke) solid transparent;
}
.stv__duprow--keep {
  background: rgb(22 163 74 / 0.06);
  background: var(--l-success);  background: color-mix(in srgb, var(--l-success) 6%, transparent);
  border-radius: var(--radius-sm);
}
.stv__dupmeta {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.stv__duprow .stv__ops {
  justify-content: flex-end;
}
.stv__patrol-progress {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  font-size: var(--fs-sm);
}
.stv__patrol-bar {
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
}
.stv__patrol-fill {
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
  transition: width var(--dur) var(--ease);
}
.stv__kind-top .stv__clip {
  min-width: 0;
  flex: 1;
}
.stv__dup-summary {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.stv__dupfile {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.stv__dupfile b {
  font-weight: 600;
  white-space: nowrap;
}
.stv__dupfile small {
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
@media (max-width: 720px) {
  .stv__spacer {
    display: none;
  }
}
@media (max-width: 720px) {
  .stv__duprow {
    grid-template-columns: 24px auto minmax(0, 1fr);
  }
  .stv__duprow .stv__dupmeta {
    grid-column: 3;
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
