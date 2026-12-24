<script setup lang="ts">
// 存储空间:页面骨架(页头 + 页签条)、共享偏好、取数调度与批量清理弹窗。
// 各页签的内容与状态在 features/storage/Storage*Tab.vue 里;切页签 / 重新统计 / 存储库筛选变更时由本组件驱动它们取数,
// 请求端点 / 次数 / 时机与拆分前一致。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { useAppStore } from '@/stores/app'
import { toast } from '@/stores/toast'
import { fmtSize } from '@/lib/format'
import { invalidateOverview } from '@/api/modules/storage'
import StorageOverviewTab from './StorageOverviewTab.vue'
import StorageTrendTab from './StorageTrendTab.vue'
import StorageHealthTab from './StorageHealthTab.vue'
import StorageBigFilesTab from './StorageBigFilesTab.vue'
import StorageDupTab from './StorageDupTab.vue'
import StorageSuggestTab from './StorageSuggestTab.vue'
import StoragePatrolTab from './StoragePatrolTab.vue'
import StorageTidyTab from './StorageTidyTab.vue'
import { patchPrefs, readPrefs, TABS } from './storageShared'
import { friendlyError } from './storageUiHelpers'
import type { LargePreset, StorageTabApi, StorageTotals, TabName } from './storageShared'

const app = useAppStore()

const tab = ref<TabName>('概览')

// ---------- 偏好持久化(存储库筛选 / 趋势视窗;其余过滤项由各页签自己读写同一份 prefs) ----------
const saved = readPrefs()

const libFilter = ref(typeof saved.lib === 'string' ? saved.lib : '')
const trendDays = ref(saved.trendDays === 7 || saved.trendDays === 90 ? saved.trendDays : 30)
const trendMetric = ref<'bytes' | 'files'>(saved.trendMetric === 'files' ? 'files' : 'bytes')

watch([libFilter, trendDays, trendMetric], () => {
  patchPrefs({ lib: libFilter.value, trendDays: trendDays.value, trendMetric: trendMetric.value })
})

const libOptions = computed(() => [
  { value: '', label: '全部存储库' },
  ...app.enabledLibs.map((l) => ({ value: l.id, label: l.name }))
])

const showLibFilter = computed(() =>
  ['趋势', '磁盘健康', '大文件', '重复文件', '清理建议', '巡检'].includes(tab.value)
)
const canExport = computed(() => ['趋势', '磁盘健康', '大文件', '重复文件', '巡检'].includes(tab.value))
const refreshing = ref(false)
/** 页签加载失败时的持久内联错误(原先只 toast,一闪就没了,用户不知道刷新有没有生效)。 */
const tabError = ref('')
const updatedAt = ref('')
const TAB_ICONS: Record<TabName, string> = {
  概览: 'monitor',
  趋势: 'chart',
  磁盘健康: 'shield',
  大文件: 'archive',
  重复文件: 'copy',
  清理建议: 'star',
  巡检: 'search',
  自动整理: 'settings'
}

/** 概览页算出的合计指标(趋势页的容量预测也会用到)。 */
const overviewTotals = ref<StorageTotals>({ total: 0, used: 0, free: 0, files: 0 })

// ---------- 页签组件注册的取数 API ----------
// KeepAlive 下未激活页签的模板 ref 会被置空,所以子组件挂载时用 api-ready 事件把 load 注册过来。
const apis = new Map<TabName, StorageTabApi>()
function onApiReady(t: TabName, api: StorageTabApi) {
  apis.set(t, api)
}

async function loadTab(t: TabName, preset?: LargePreset) {
  refreshing.value = true
  tabError.value = ''
  try {
    // 首次切到某页签时组件刚挂载,等一轮渲染拿到它注册的 API
    await nextTick()
    if (!apis.has(t)) await nextTick()
    await apis.get(t)?.load(preset)
    updatedAt.value = new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
  } catch (e) {
    // 原始异常细节不直接上屏,转成简短中文友好文案(审核 §三,错误条文案友好化)
    const detail = e instanceof Error ? e.message : String(e)
    console.warn('[storage] 页签加载失败:', detail)
    tabError.value = friendlyError(e, '数据加载失败，请稍后重试')
  } finally {
    refreshing.value = false
  }
}

function switchTab(t: TabName) {
  tab.value = t
  void loadTab(t)
}

function refreshCurrent() {
  // 「重新统计」不能复用 5 秒 overview 缓存,强制重新取数
  invalidateOverview()
  void loadTab(tab.value)
}

function onLibFilterChange() {
  void loadTab(tab.value)
}

function setTrendDays(d: number) {
  trendDays.value = d
  void apis.get('趋势')?.load()
}
function setTrendMetric(m: 'bytes' | 'files') {
  trendMetric.value = m
  void apis.get('趋势')?.load()
}

/** 概览页的空间构成下钻:带上筛选预设切到大文件页签。 */
function onDrillLarge(preset: LargePreset) {
  tab.value = '大文件'
  void loadTab('大文件', preset)
}

/** 大文件页归档完成:刷新概览页的「长期未访问」预览(与原实现多取一次一致)。 */
function onArchived() {
  void apis.get('概览')?.reloadStale?.()
}

/** 清理建议页一键清理完成:清 overview 缓存并刷新概览数据(用量 / 回收站等)。 */
function onSuggestCleaned() {
  invalidateOverview()
  void apis.get('概览')?.load()
}

function exportCsv() {
  const ok = apis.get(tab.value)?.exportCsv?.()
  if (ok === false) toast('当前页签没有可导出的表格', 'info')
}

// ---------- 批量清理(大文件 / 重复文件共用) ----------
const cleanupOpen = ref(false)
const cleanupBusy = ref(false)
const cleanupKind = ref<'large' | 'dup'>('large')
const cleanupPaths = ref<string[]>([])
const cleanupBytes = ref(0)
/** 批量清理进度,让用户能确认清理正在执行 / 已完成多少。 */
const cleanupDone = ref(0)

function askCleanup(p: { kind: 'large' | 'dup'; paths: string[]; bytes: number }) {
  cleanupKind.value = p.kind
  cleanupPaths.value = p.paths
  cleanupBytes.value = p.bytes
  cleanupDone.value = 0
  cleanupOpen.value = true
}

async function runCleanup() {
  if (cleanupBusy.value) return
  cleanupBusy.value = true
  cleanupDone.value = 0
  const { remove } = await import('@/api/modules/files')
  let ok = 0
  let fail = 0
  let firstErr = ''
  for (const p of cleanupPaths.value) {
    try {
      await remove(p)
      ok++
    } catch (e) {
      fail++
      // 原始异常细节不直接上屏,转成简短中文友好文案(审核 §三,错误条文案友好化)
      const detail = e instanceof Error ? e.message : String(e)
      console.warn('[storage] 批量清理失败:', detail)
      if (!firstErr) firstErr = friendlyError(e, '部分文件移入回收站失败')
    } finally {
      cleanupDone.value++
    }
  }
  const wasDup = cleanupKind.value === 'dup'
  cleanupBusy.value = false
  cleanupOpen.value = false
  // 子组件清空勾选并重新取数:重复文件页会返回剩余组数用于提示
  let left = ''
  if (wasDup) {
    const groups = await apis.get('重复文件')?.afterCleanup?.()
    left = typeof groups === 'number' ? `,重复列表已更新(剩余 ${groups} 组)` : ''
  } else {
    await apis.get('大文件')?.afterCleanup?.()
  }
  toast(
    fail
      ? `已移入回收站 ${ok} 个,失败 ${fail} 个${firstErr ? `:${firstErr}` : ''}${left}`
      : `已移入回收站 ${ok} 个${left}`,
    fail ? 'err' : 'ok'
  )
}

// ---------- 概览页实时采样 ----------
// 历史窗口 / 采样间隔由概览组件自己维护,这里只负责按页签与可见性驱动它轮询。
// 15s 采样:overview() 的缓存 TTL 是 5s,5s 轮询会每次都撞缓存边界,
// 停留 1 分钟约发 12 次全量 /api/overview;拉到 15s 后约 4 次,趋势图仍够用。
const SAMPLE_MS = 15000
let stvHistTimer: number | null = null

onMounted(() => {
  void app.refreshLibs()
  void loadTab('概览')
  // 实时采样 CPU / 内存 / 存储使用率(页面可见且停留在概览时,守卫在概览组件内)
  stvHistTimer = window.setInterval(() => void apis.get('概览')?.poll?.(), SAMPLE_MS)
})
onBeforeUnmount(() => {
  if (stvHistTimer !== null) {
    window.clearInterval(stvHistTimer)
    stvHistTimer = null
  }
})
</script>

<template>
  <div class="stv">
    <!-- 页头(对齐原型 v9 存储空间) -->
    <div class="stv__head">
      <div class="stv__hd-main">
        <div class="stv__crumb">
          <b>存储</b>
          <LnIcon name="chevron-right" :size="12" />
          <b>存储空间</b>
        </div>
        <h1 class="stv__h1">存储空间</h1>
        <p class="stv__sub">
          <template v-if="overviewTotals.total">
            已用 {{ fmtSize(overviewTotals.used) }} / {{ fmtSize(overviewTotals.total) }} · 剩余
            {{ fmtSize(overviewTotals.free) }} ·
          </template>
          {{ app.libs.length }} 个存储库<template v-if="updatedAt"> · 更新于 {{ updatedAt }}</template>
        </p>
      </div>
      <div class="stv__hd-acts">
        <LnBtn
          variant="ghost"
          size="sm"
          icon="refresh"
          :loading="refreshing"
          @click="refreshCurrent"
          >重新统计</LnBtn
        >
        <LnBtn variant="ghost" size="sm" icon="shield" @click="switchTab('磁盘健康')"
          >磁盘健康</LnBtn
        >
        <LnBtn v-if="canExport" variant="ghost" size="sm" icon="download" @click="exportCsv"
          >导出 CSV</LnBtn
        >
      </div>
    </div>

    <div class="stv__tabs">
      <div class="stv__tabs-left">
        <button
          v-for="t in TABS"
          :key="t"
          type="button"
          class="stv__chip"
          :data-testid="`storage-tab-${t}`"
          :class="{ on: tab === t }"
          :aria-current="tab === t ? 'page' : undefined"
          @click="switchTab(t)"
        >
          <LnIcon :name="TAB_ICONS[t]" :size="14" />
          <span>{{ t }}</span>
        </button>
        <LnSelect
          v-if="showLibFilter"
          v-model="libFilter"
          class="stv__select"
          :options="libOptions"
          title="按存储库过滤"
          @change="onLibFilterChange"
        />
        <template v-if="tab === '趋势'">
          <div class="stv__seg">
            <LnChip
              v-for="d in [7, 30, 90]"
              :key="d"
              :active="trendDays === d"
              clickable
              @click="setTrendDays(d)"
              >{{ d }} 天</LnChip
            >
          </div>
          <div class="stv__seg">
            <LnChip :active="trendMetric === 'bytes'" clickable @click="setTrendMetric('bytes')"
              >容量</LnChip
            >
            <LnChip :active="trendMetric === 'files'" clickable @click="setTrendMetric('files')"
              >文件数</LnChip
            >
          </div>
        </template>
      </div>
    </div>

    <!-- 页签加载失败:持久内联错误条 + 重试(与页签自身的数据/空态并存,不整块替换) -->
    <div v-if="tabError" class="stv__tab-err" role="alert" data-testid="storage-tab-error">
      <LnIcon name="alert" :size="14" />
      <span>{{ tabError }}</span>
      <LnBtn size="sm" variant="ghost" data-testid="storage-tab-error-retry" @click="refreshCurrent">重试</LnBtn>
    </div>

    <KeepAlive>
      <StorageOverviewTab
        v-if="tab === '概览'"
        @api-ready="onApiReady('概览', $event)"
        @switch-tab="switchTab"
        @drill-large="onDrillLarge"
        @totals="overviewTotals = $event"
      />
      <StorageTrendTab
        v-else-if="tab === '趋势'"
        :lib-filter="libFilter"
        :trend-days="trendDays"
        :trend-metric="trendMetric"
        :overview-stats="overviewTotals"
        @api-ready="onApiReady('趋势', $event)"
      />
      <StorageHealthTab
        v-else-if="tab === '磁盘健康'"
        :lib-filter="libFilter"
        @api-ready="onApiReady('磁盘健康', $event)"
      />
      <StorageBigFilesTab
        v-else-if="tab === '大文件'"
        :lib-filter="libFilter"
        :overview-stats="overviewTotals"
        @api-ready="onApiReady('大文件', $event)"
        @cleanup="askCleanup"
        @archived="onArchived"
      />
      <StorageDupTab
        v-else-if="tab === '重复文件'"
        :lib-filter="libFilter"
        @api-ready="onApiReady('重复文件', $event)"
        @cleanup="askCleanup"
      />
      <StorageSuggestTab
        v-else-if="tab === '清理建议'"
        :lib-filter="libFilter"
        @api-ready="onApiReady('清理建议', $event)"
        @cleaned="onSuggestCleaned"
      />
      <StoragePatrolTab
        v-else-if="tab === '巡检'"
        :lib-filter="libFilter"
        @api-ready="onApiReady('巡检', $event)"
      />
      <StorageTidyTab v-else @api-ready="onApiReady('自动整理', $event)" />
    </KeepAlive>

    <LnModal v-model="cleanupOpen" title="移入回收站" width="440px">
      <p class="stv__cleanup-text">
        将把 <b>{{ cleanupPaths.length }}</b> 个文件移入回收站(可恢复),合计
        <b>{{ fmtSize(cleanupBytes) }}</b>。
      </p>
      <p class="stv__dim">不会永久删除;确认后逐个执行,失败会汇总提示。</p>
      <div v-if="cleanupBusy" class="stv__cleanup-prog" role="progressbar" :aria-valuenow="cleanupDone" aria-valuemin="0" :aria-valuemax="cleanupPaths.length">
        <i :style="{ width: `${cleanupPaths.length ? Math.round((cleanupDone / cleanupPaths.length) * 100) : 0}%` }" />
      </div>
      <p v-if="cleanupBusy" class="stv__dim">
        正在清理 {{ cleanupDone }} / {{ cleanupPaths.length }} …
      </p>
      <template #footer>
        <LnBtn variant="ghost" :disabled="cleanupBusy" @click="cleanupOpen = false">取消</LnBtn>
        <LnBtn variant="danger" :loading="cleanupBusy" @click="runCleanup">确认移入回收站</LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.stv {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.stv__tabs {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.stv__tabs-left {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  min-width: 0;
}
.stv__tabs-right {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
.stv__bar {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.stv__seg {
  display: flex;
  align-items: center;
  gap: var(--sp-1);
}
.stv__tab-err {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-danger);
  border-radius: var(--radius-md);
  /* 静态回退先行,旧 WebView 不支持 color-mix 时退回纯 surface */
  background: var(--l-surface);
  background: var(--l-danger);  background: color-mix(in srgb, var(--l-danger) 8%, var(--l-surface));
  color: var(--l-danger);
  font-size: var(--fs-caption);
}
.stv__tab-err span {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stv__select {
  min-width: 148px;
}
.stv__hb-actions {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
.stv__dim {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__cleanup-text {
  font-size: var(--fs-md);
}
.stv__cleanup-text b {
  color: var(--l-danger);
}
.stv__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-4);
  margin-bottom: var(--sp-3);
}
.stv__crumb {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  margin-bottom: 6px;
}
.stv__crumb b {
  font-weight: 600;
}
.stv__h1 {
  font-size: var(--fs-2xl);
  font-weight: 700;
  letter-spacing: -0.01em;
}
.stv__sub {
  margin-top: 4px;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.stv__hd-acts {
  display: flex;
  gap: var(--sp-2);
  flex: none;
  flex-wrap: wrap;
}
.stv__tabs {
  margin-bottom: var(--sp-3);
}
.stv__chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: calc(var(--touch-target) - 8px);
  padding: 0 13px;
  border-radius: var(--radius-pill, 999px);
  border: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  background: var(--l-surface);
  cursor: pointer;
  transition:
    background var(--dur-fast) var(--ease),
    border-color var(--dur-fast) var(--ease),
    color var(--dur-fast) var(--ease),
    box-shadow var(--dur-fast) var(--ease);
}
.stv__chip:hover {
  color: var(--l-text);
  border-color: var(--l-text-dim);
}
.stv__chip:focus-visible {
  outline: 2px solid var(--l-primary);
  outline-offset: 2px;
}
.stv__chip.on {
  background: var(--l-primary);
  border-color: var(--l-primary);
  color: var(--l-on-primary);
  font-weight: 600;
  box-shadow: none; box-shadow: 0 2px 8px color-mix(in srgb, var(--l-primary) 32%, transparent);
}
.stv__cleanup-prog {
  height: 6px;
  margin: var(--sp-2) 0;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.stv__cleanup-prog i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--l-primary);
  transition: width var(--dur) var(--ease);
}
.stv__sub {
  margin-top: 5px;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
@media (max-width: 720px) {
  .stv__bar {
    align-items: stretch;
  }
  /* 7 个页签在 430px 下折成 5+2 两行,拥挤且首行与次行错位;
     改为单行横向滚动,配合 -webkit-overflow-scrolling 惯性,更贴近移动端习惯。 */
  .stv__tabs {
    flex-wrap: nowrap;
    overflow-x: auto;
    scrollbar-width: none;
  }
  .stv__tabs::-webkit-scrollbar { display: none; }
  .stv__tabs-left {
    flex-wrap: nowrap;
    overflow-x: auto;
    scrollbar-width: none;
    -webkit-overflow-scrolling: touch;
    padding-bottom: 2px;
  }
  .stv__tabs-left::-webkit-scrollbar { display: none; }
  .stv__chip { flex: none; }
}

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .stv__h1 { font-size: var(--fs-xl); }
}
</style>
