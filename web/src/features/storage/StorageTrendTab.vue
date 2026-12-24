<script setup lang="ts">
// 存储页 · 趋势:容量 / 文件数按小时快照曲线 + 容量预测 + 各存储库占用。
// 取数由主视图 StorageView.vue 调度(切页签 / 刷新时调用本组件暴露的 load)。
import { computed, onMounted, ref } from 'vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import { fmtInt, fmtSize, fmtTime } from '@/lib/format'
import { toCsv, downloadCsv } from '@/lib/csv'
import TrendChart from './TrendChart.vue'
import { forecastCapacity, forecastHeadline } from '@/lib/storageForecast'
import * as st from '@/api/modules/storage'
import type { StorageTabApi, StorageTotals } from './storageShared'

const props = defineProps<{
  libFilter: string
  trendDays: number
  trendMetric: 'bytes' | 'files'
  overviewStats: StorageTotals
}>()
const emit = defineEmits<{ 'api-ready': [api: StorageTabApi] }>()

const TREND_COLORS = [
  'var(--l-primary)',
  'var(--l-success)',
  'var(--l-amber)',
  'var(--l-danger)',
  '#8B5CF6',
  '#0EA5E9',
  '#F97316',
  '#14B8A6'
]
const trendResp = ref<st.TrendResp | null>(null)
const trendLoading = ref(false)
/** 各存储库的曲线序列:交给 TrendChart 按实际像素宽度绘制。 */
const trendSeries = computed(() =>
  (trendResp.value?.libs ?? []).map((l, i) => ({
    name: l.name || l.id,
    color: TREND_COLORS[i % TREND_COLORS.length],
    points: l.points.map((p) => ({
      t: p.t,
      v: props.trendMetric === 'bytes' ? p.bytes : p.files
    }))
  }))
)
const trendHasData = computed(() => (trendResp.value?.libs ?? []).some((l) => l.points.length > 0))
const trendDelta = computed(() => {
  const pts = trendResp.value?.total?.points ?? []
  if (pts.length < 2) return 0
  return props.trendMetric === 'bytes'
    ? pts[pts.length - 1].bytes - pts[0].bytes
    : pts[pts.length - 1].files - pts[0].files
})
const trendDeltaLabel = computed(() => {
  const d = trendDelta.value
  if (d === 0) return '区间持平'
  const word = props.trendMetric === 'bytes' ? fmtSize(Math.abs(d)) : `${fmtInt(Math.abs(d))} 个`
  return d > 0 ? `区间增长 ${word}` : `区间减少 ${word}`
})
const trendPointCount = computed(() => trendResp.value?.total?.points?.length ?? 0)
const trendLatest = computed(() => {
  const pts = trendResp.value?.total?.points ?? []
  const p = pts[pts.length - 1]
  return p ? (props.trendMetric === 'bytes' ? fmtSize(p.bytes) : `${fmtInt(p.files)} 个`) : '—'
})
const trendWeekDelta = computed(() => {
  const t = trendResp.value?.total
  if (!t || t.weekDeltaBytes == null) return '—'
  const d = t.weekDeltaBytes
  if (d === 0) return '持平'
  return `${d > 0 ? '+' : '-'}${fmtSize(Math.abs(d))}${t.weekDeltaPct != null ? ` (${d > 0 ? '+' : '-'}${Math.abs(t.weekDeltaPct).toFixed(1)}%)` : ''}`
})
const trendLibRows = computed(() => {
  const rows = trendResp.value?.libs ?? []
  const latestTotal = rows.reduce((a, l) => {
    const p = l.points[l.points.length - 1]
    return a + (p?.bytes ?? 0)
  }, 0)
  return rows.map((l, i) => {
    const first = l.points[0]
    const last = l.points[l.points.length - 1]
    const delta = last && first ? last.bytes - first.bytes : 0
    return {
      id: l.id,
      name: l.name || l.id,
      color: TREND_COLORS[i % TREND_COLORS.length],
      latest: last ? last.bytes : 0,
      files: last?.files ?? 0,
      delta,
      share: latestTotal > 0 && last ? Math.round((last.bytes / latestTotal) * 100) : 0,
      points: l.points.length
    }
  })
})
/** 容量预测:用当前趋势总容量点估算日均增长与写满日期。 */
const forecast = computed(() =>
  forecastCapacity(
    trendResp.value?.total?.points ?? [],
    props.overviewStats.total,
    props.overviewStats.used,
    {
      windowDays: props.trendDays,
      now: Math.floor(Date.now() / 1000)
    }
  )
)
const forecastText = computed(() => forecastHeadline(forecast.value))
const usedPct = computed(() => {
  const t = props.overviewStats
  return t.total > 0 ? Math.min(100, Math.max(0, Math.round((t.used / t.total) * 100))) : 0
})

async function load() {
  trendLoading.value = true
  try {
    trendResp.value = await st.storageTrend(props.trendDays, props.libFilter)
  } finally {
    trendLoading.value = false
  }
}

/** 导出趋势快照:时间 / 存储库 / 容量(字节) / 文件数。 */
function exportCsv(): boolean {
  const rows: (string | number)[][] = []
  for (const l of trendResp.value?.libs ?? []) {
    for (const p of l.points) {
      rows.push([l.name || l.id, fmtTime(p.t), p.bytes, p.files])
    }
  }
  if (!rows.length) return false
  downloadCsv(
    '存储趋势.csv',
    toCsv(['存储库', '时间', '容量(字节)', '文件数'], rows)
  )
  return true
}

onMounted(() => emit('api-ready', { load, exportCsv }))
</script>

<template>
  <div class="stv__stats">
    <div class="stv__stat">
      <span>当前{{ trendMetric === 'bytes' ? '容量' : '文件数' }}</span
      ><strong>{{ trendLatest }}</strong>
    </div>
    <div class="stv__stat">
      <span>区间变化</span><strong>{{ trendDeltaLabel }}</strong>
    </div>
    <div class="stv__stat">
      <span>近 7 天</span><strong>{{ trendWeekDelta }}</strong>
    </div>
    <div class="stv__stat">
      <span>快照点数</span><strong>{{ trendPointCount }}</strong>
    </div>
  </div>
  <LnCard class="stv__card">
    <div class="stv__hb-head">
      <h3 class="stv__card-title">容量预测</h3>
      <span class="stv__dim">基于近 {{ trendDays }} 天总容量快照</span>
    </div>
    <p class="stv__forecast-main" :class="`stv__forecast-main--${forecast.status}`">
      {{ forecastText }}
    </p>
    <p class="stv__dim">
      日均增长 <b>{{ forecast.dailyBytes > 0 ? `+${fmtSize(forecast.dailyBytes)}` : '—' }}</b>
      <template v-if="forecast.windowDays"> · 近 {{ forecast.windowDays }} 天</template>
      · 剩余 {{ fmtSize(forecast.remainingBytes) }}
    </p>
    <div
      v-if="overviewStats.total > 0"
      class="stv__fc-bar"
      role="progressbar"
      :aria-valuenow="usedPct"
      aria-valuemin="0"
      aria-valuemax="100"
    >
      <i :class="{ 'stv__fc-bar--risk': forecast.status === 'risk' }" :style="{ width: `${usedPct}%` }" />
    </div>
    <div v-if="overviewStats.total > 0" class="stv__fc-meta">
      <span>已用 {{ fmtSize(overviewStats.used) }} ({{ usedPct }}%)</span>
      <span>可用 {{ fmtSize(overviewStats.free) }} / 共 {{ fmtSize(overviewStats.total) }}</span>
    </div>
  </LnCard>
  <LnCard class="stv__card">
    <div class="stv__trend-head">
      <div class="stv__trend-sum">
        <h3 class="stv__card-title">容量趋势</h3>
        <span class="stv__dim"
          >{{ trendMetric === 'bytes' ? '按容量统计' : '按文件数统计' }} · 近
          {{ trendDays }} 天 · 共 {{ trendPointCount }} 个快照</span
        >
      </div>
      <div class="stv__trend-kpi">
        <span class="stv__dim">区间变化</span>
        <strong>{{ trendDeltaLabel }}</strong>
      </div>
    </div>
    <div v-if="trendLoading && !trendResp" class="stv__skeleton-list">
      <span v-for="n in 6" :key="n" class="stv__skeleton stv__skeleton--row" />
    </div>
    <div v-else-if="trendHasData" class="stv__chart">
      <TrendChart :series="trendSeries" :unit="trendMetric" />
    </div>
    <LnEmptyState
      v-else
      icon="info"
      title="暂无趋势数据"
      hint="索引扫描或对账成功后才会生成按小时快照,稍后再来看看"
    />
  </LnCard>

  <LnCard v-if="trendHasData && trendLibRows.length" class="stv__card">
    <h3 class="stv__card-title">各存储库占用</h3>
    <div class="stv__table stv__table--flat">
      <div class="stv__tr stv__tr--head stv__tr--trend">
        <span>存储库</span><span>最新占用</span><span>文件数</span><span>区间变化</span
        ><span>占比</span>
      </div>
      <div v-for="l in trendLibRows" :key="l.id" class="stv__tr stv__tr--trend">
        <span class="stv__cell stv__clip" data-label="存储库">
          <i class="stv__dot" :style="{ background: l.color }" />{{ l.name }}
        </span>
        <span class="stv__cell" data-label="最新占用">{{ fmtSize(l.latest) }}</span>
        <span class="stv__cell" data-label="文件数">{{ fmtInt(l.files) }}</span>
        <span
          class="stv__cell"
          data-label="区间变化"
          :class="l.delta > 0 ? 'stv__up' : l.delta < 0 ? 'stv__down' : ''"
        >
          {{ l.delta === 0 ? '持平' : `${l.delta > 0 ? '+' : '-'}${fmtSize(Math.abs(l.delta))}` }}
        </span>
        <span class="stv__cell" data-label="占比">{{ l.share }}%</span>
      </div>
    </div>
  </LnCard>
</template>

<style scoped>
.stv__card {
  padding: var(--sp-3);
}
.stv__card-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-sm);
  font-weight: 600;
  letter-spacing: 0.01em;
  color: var(--l-text);
  margin-bottom: var(--sp-2);
}
/* 小标题前加一段主色短杠,和正文拉开层级 */
.stv__card-title::before {
  content: '';
  flex: none;
  width: 3px;
  height: 13px;
  border-radius: 2px;
  background: var(--l-primary);
}
.stv__legend {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  font-size: var(--fs-xs);
}
.stv__legend i {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  display: inline-block;
  margin-right: 2px;
  vertical-align: middle;
}
.stv__stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
}
.stv__stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--sp-3) var(--sp-4);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.stv__stat span {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__stat strong {
  font-size: var(--fs-lg);
  font-variant-numeric: tabular-nums;
}
.stv__hb-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.stv__hb-head .stv__card-title {
  margin-bottom: 0;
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
.stv__trend-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  flex-wrap: wrap;
  gap: var(--sp-2);
}
.stv__trend-sum {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.stv__trend-sum .stv__card-title {
  margin-bottom: 0;
}
.stv__trend-kpi {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  flex: none;
}
.stv__trend-kpi strong {
  font-size: var(--fs-md);
  font-weight: 700;
  color: var(--l-text);
  font-variant-numeric: tabular-nums;
}
.stv__chart {
  margin-top: var(--sp-3);
  min-height: 200px;
}
.stv__table {
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
}
.stv__table--flat {
  border: none;
  background: transparent;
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

.stv__tr--trend {
  grid-template-columns: minmax(0, 1fr) 110px 90px 120px 70px;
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
.stv__dim {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__kind-top .stv__clip {
  min-width: 0;
  flex: 1;
}
.stv__dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  margin-right: 6px;
  vertical-align: middle;
}
.stv__up {
  color: var(--l-danger);
}
.stv__down {
  color: var(--l-success);
}
.stv__fc-bar {
  height: 7px;
  margin-top: var(--sp-2);
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.stv__fc-bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, var(--l-primary), var(--l-success));
  transition: width var(--dur) var(--ease);
}
.stv__fc-bar i.stv__fc-bar--risk {
  background: linear-gradient(90deg, var(--l-amber), var(--l-danger));
}
.stv__fc-meta {
  display: flex;
  justify-content: space-between;
  gap: var(--sp-2);
  flex-wrap: wrap;
  margin-top: 6px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
.stv__forecast-main {
  font-size: var(--fs-xl);
  font-weight: 750;
  letter-spacing: -0.01em;
  margin-bottom: var(--sp-1);
}
.stv__forecast-main--risk {
  color: var(--l-danger);
}
.stv__forecast-main--safe {
  color: var(--l-success);
}
.stv__forecast-main--flat {
  color: var(--l-amber);
}
.stv__patrol-ok .stv__card-title {
  margin-bottom: 4px;
  color: var(--l-text);
}
@media (max-width: 720px) {
  .stv__stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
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
