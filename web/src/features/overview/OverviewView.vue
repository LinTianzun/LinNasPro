<script setup lang="ts">
// 总览仪表盘(对齐原版):KPI、三色容量概览、媒体统计+系统信息、趋势 sparkline、
// 磁盘健康摘要、快捷入口、近期活动、告警(已读即消失)。
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { overview, storageTrend, disksHealth, type OverviewResp, type TrendResp, type DiskHealthResp } from '@/api/modules/storage'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime } from '@/lib/format'
import { sparkline } from '@/lib/charts'

const router = useRouter()
const data = ref<OverviewResp | null>(null)
const loading = ref(false)
const trend = ref<TrendResp | null>(null)
const health = ref<DiskHealthResp | null>(null)

async function load() {
  loading.value = true
  try {
    data.value = await overview()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取总览失败', 'err')
  } finally {
    loading.value = false
  }
}
async function loadExtras() {
  try {
    trend.value = await storageTrend(30)
  } catch {
    trend.value = null
  }
  try {
    health.value = await disksHealth('libs')
  } catch {
    health.value = null
  }
}
onMounted(() => {
  void load()
  void loadExtras()
})

const totalBytes = computed(() => (data.value ? fmtSize(data.value.totals.bytes) : '—'))
const freeBytes = computed(() => (data.value ? fmtSize(data.value.totals.freeMB * 1024 * 1024) : '—'))
const fileCount = computed(() => (data.value ? data.value.totals.files.toLocaleString() : '—'))
const indexCount = computed(() => (data.value?.index ? data.value.index.fileCount.toLocaleString() : '—'))
const shareCount = computed(() => (data.value ? data.value.shares?.count ?? 0 : '—'))

/** 未读告警:后端 acked:true 会随 overview 返回,前端过滤掉。 */
const unreadAlerts = computed(() => (data.value?.alerts ?? []).filter((a) => !a.acked))

/** 单库容量三段:存储库占用 / 非存储库占用 / 可用(轨道底色)。 */
function libSegments(l: OverviewResp['libs'][number]) {
  const total = l.totalMB > 0 ? l.totalMB * 1024 * 1024 : 0
  const libUsed = Math.max(0, l.bytes)
  const nonLibUsed = total > 0 ? Math.max(0, total - l.freeMB * 1024 * 1024 - libUsed) : 0
  const pctOf = (b: number) => (total > 0 ? Math.min(100, Math.max(0, (b / total) * 100)) : 0)
  return {
    libPct: pctOf(libUsed),
    nonLibPct: pctOf(nonLibUsed),
    usedPct: total > 0 ? Math.min(100, Math.round(((libUsed + nonLibUsed) / total) * 100)) : 0,
    warn: total > 0 && (libUsed + nonLibUsed) / total > 0.9,
    total,
  }
}

/** 合计三段:按所有库求和。 */
const totalSegments = computed(() => {
  if (!data.value) return null
  const libs = data.value.libs
  const total = libs.reduce((a, l) => a + (l.totalMB > 0 ? l.totalMB * 1024 * 1024 : 0), 0)
  const libUsed = libs.reduce((a, l) => a + Math.max(0, l.bytes), 0)
  const nonLibUsed = libs.reduce((a, l) => {
    const t = l.totalMB > 0 ? l.totalMB * 1024 * 1024 : 0
    return a + (t > 0 ? Math.max(0, t - l.freeMB * 1024 * 1024 - Math.max(0, l.bytes)) : 0)
  }, 0)
  const pctOf = (b: number) => (total > 0 ? Math.min(100, Math.max(0, (b / total) * 100)) : 0)
  return {
    libPct: pctOf(libUsed),
    nonLibPct: pctOf(nonLibUsed),
    usedPct: total > 0 ? Math.round(((libUsed + nonLibUsed) / total) * 100) : 0,
    warn: total > 0 && (libUsed + nonLibUsed) / total > 0.9,
    libLabel: fmtSize(libUsed),
    nonLibLabel: fmtSize(nonLibUsed),
    freeLabel: fmtSize(Math.max(0, total - libUsed - nonLibUsed)),
    totalLabel: fmtSize(total),
  }
})

/** 趋势:最近 14 点使用量 + 较上周变化。 */
const trendPoints = computed(() => {
  const p = trend.value?.total?.points ?? []
  return p.slice(-14)
})
const trendSvg = computed(() => sparkline(trendPoints.value, { w: 420, h: 56 }))
const trendDelta = computed(() => {
  const t = trend.value?.total
  if (!t) return { text: '—', up: false }
  const pct = t.weekDeltaPct ?? 0
  const bytes = t.weekDeltaBytes ?? 0
  return {
    text: `${pct >= 0 ? '+' : ''}${pct.toFixed(1)}% · ${pct >= 0 ? '+' : ''}${fmtSize(Math.abs(bytes))}`,
    up: bytes >= 0,
  }
})

const QUICK = [
  { to: '/browse', label: '文件浏览', icon: 'folder' },
  { to: '/media', label: '媒体库', icon: 'film' },
  { to: '/storage', label: '存储空间', icon: 'drive' },
  { to: '/shares', label: '分享链接', icon: 'link' },
  { to: '/trash', label: '回收站', icon: 'trash' },
  { to: '/music', label: '音乐', icon: 'music' },
]

async function ackAll() {
  try {
    const { api } = await import('@/api/client')
    await api('/api/alerts/ack', { method: 'POST', body: { all: true } })
    toast('告警已全部标记已读', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

const healthOf = (d: { healthStatus?: string; operationalStatus?: string }) => {
  const s = `${d.healthStatus ?? ''} ${d.operationalStatus ?? ''}`.toLowerCase()
  return s.includes('healthy') && s.includes('ok') ? '正常' : (d.healthStatus || d.operationalStatus || '未知')
}
</script>

<template>
  <div class="ov">
    <div class="ov__head">
      <h1 class="ov__title">总览</h1>
      <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading" @click="() => { load(); loadExtras() }">刷新</LnBtn>
    </div>

    <LnSpinner v-if="loading && !data" class="ov__loading" />
    <template v-else-if="data">
      <!-- 告警(只显示未读) -->
      <div v-if="unreadAlerts.length > 0" class="ov__alerts">
        <div v-for="a in unreadAlerts" :key="a.id ?? a.text" class="ov__alert" :class="`ov__alert--${a.level}`">
          <LnIcon name="info" :size="15" />
          <span>{{ a.text }}</span>
        </div>
        <button class="ov__ack" type="button" @click="ackAll">全部已读({{ unreadAlerts.length }})</button>
      </div>

      <!-- KPI:8 项 -->
      <div class="ov__kpis">
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ totalBytes }}</span><span class="ov__kpi-label">已用容量</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ freeBytes }}</span><span class="ov__kpi-label">可用容量</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ fileCount }}</span><span class="ov__kpi-label">文件总数</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ indexCount }}</span><span class="ov__kpi-label">索引文件</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ shareCount }}</span><span class="ov__kpi-label">分享链接</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ data.libs.length }}</span><span class="ov__kpi-label">存储库</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ data.trash.count }}</span><span class="ov__kpi-label">回收站条目</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ data.devices.count }}</span><span class="ov__kpi-label">活跃设备</span></LnCard>
      </div>

      <!-- 12 列栅格 -->
      <div class="ov__grid">
        <!-- 容量概览(span 7) -->
        <LnCard class="ov__card ov__card--7">
          <h3 class="ov__card-title"><LnIcon name="drive" :size="15" />存储容量概览</h3>
          <div class="ov__libs">
            <div v-for="l in data.libs" :key="l.id" class="ov__lib">
              <div class="ov__lib-row">
                <span class="ov__lib-name">{{ l.name }}</span>
                <span class="ov__lib-meta">{{ fmtSize(l.bytes) }} / {{ fmtSize(l.totalMB * 1024 * 1024) }}
                  <b :class="{ 'ov__pct--warn': libSegments(l).warn }">{{ libSegments(l).usedPct }}%</b>
                </span>
              </div>
              <div class="ov__lib-bar">
                <div class="ov__seg ov__seg--lib" :style="{ width: `${libSegments(l).libPct}%` }" title="存储库占用" />
                <div class="ov__seg ov__seg--nonlib" :style="{ width: `${libSegments(l).nonLibPct}%` }" title="非存储库占用" />
              </div>
            </div>
            <p v-if="data.libs.length === 0" class="ov__empty">还没有存储库</p>
            <div v-if="totalSegments" class="ov__lib ov__lib--total">
              <div class="ov__lib-row"><span class="ov__lib-name">合计</span><span class="ov__lib-meta">{{ totalSegments.totalLabel }}<b> {{ totalSegments.usedPct }}%</b></span></div>
              <div class="ov__lib-bar">
                <div class="ov__seg ov__seg--lib" :style="{ width: `${totalSegments.libPct}%` }" />
                <div class="ov__seg ov__seg--nonlib" :style="{ width: `${totalSegments.nonLibPct}%` }" />
              </div>
              <div class="ov__legend">
                <span><i class="ov__dot ov__dot--lib" />存储库占用 {{ totalSegments.libLabel }}</span>
                <span><i class="ov__dot ov__dot--nonlib" />非存储库占用 {{ totalSegments.nonLibLabel }}</span>
                <span><i class="ov__dot ov__dot--free" />可用 {{ totalSegments.freeLabel }}</span>
              </div>
            </div>
          </div>
        </LnCard>

        <!-- 媒体统计 + 系统信息(span 5) -->
        <LnCard class="ov__card ov__card--5">
          <h3 class="ov__card-title"><LnIcon name="film" :size="15" />媒体与内容统计</h3>
          <div class="ov__kinds">
            <button class="ov__kind" type="button" @click="router.push('/media')"><span class="ov__kind-num">{{ data.kinds.video }}</span><span>视频</span></button>
            <button class="ov__kind" type="button" @click="router.push('/media')"><span class="ov__kind-num">{{ data.kinds.image }}</span><span>图片</span></button>
            <button class="ov__kind" type="button" @click="router.push('/music')"><span class="ov__kind-num">{{ data.kinds.audio }}</span><span>音频</span></button>
            <div class="ov__kind"><span class="ov__kind-num">{{ data.kinds.other }}</span><span>其他文件</span></div>
            <div class="ov__kind"><span class="ov__kind-num">{{ data.kinds.dir }}</span><span>文件夹</span></div>
          </div>
          <div class="ov__sys">
            <span>系统版本 <b>{{ data.version }}</b></span>
            <span v-if="data.index">索引 {{ data.index.scanning ? '扫描中…' : `上次扫描 ${fmtTime(data.index.lastScan)}` }}</span>
          </div>
        </LnCard>

        <!-- 存储趋势 sparkline(span 7) -->
        <LnCard class="ov__card ov__card--7">
          <h3 class="ov__card-title">
            <LnIcon name="info" :size="15" />存储趋势
            <span class="ov__trend-delta" :class="trendDelta.up ? 'ov__trend-up' : 'ov__trend-down'">较上周 {{ trendDelta.text }}</span>
          </h3>
          <div class="ov__spark" v-html="trendSvg" />
        </LnCard>

        <!-- 磁盘健康摘要(span 5) -->
        <LnCard class="ov__card ov__card--5">
          <h3 class="ov__card-title"><LnIcon name="drive" :size="15" />磁盘健康</h3>
          <div class="ov__disks">
            <div v-for="d in health?.disks ?? []" :key="d.drive" class="ov__disk">
              <span class="ov__disk-drive">{{ d.drive }}</span>
              <span class="ov__disk-model" :title="d.model">{{ d.model }}</span>
              <span class="ov__disk-health" :class="{ 'ov__disk-health--bad': healthOf(d) !== '正常' }">{{ healthOf(d) }}</span>
              <span class="ov__disk-use">{{ fmtSize((d.totalGB - d.freeGB) * 1024 ** 3) }} / {{ fmtSize(d.totalGB * 1024 ** 3) }}</span>
            </div>
            <p v-if="!health || health.disks.length === 0" class="ov__empty">{{ health?.note || '暂无磁盘健康数据' }}</p>
          </div>
        </LnCard>

        <!-- 快捷入口(span 4) -->
        <LnCard class="ov__card ov__card--4">
          <h3 class="ov__card-title"><LnIcon name="grid" :size="15" />快捷入口</h3>
          <div class="ov__quick">
            <button v-for="q in QUICK" :key="q.to" class="ov__quick-item" type="button" @click="router.push(q.to)">
              <LnIcon :name="q.icon" :size="18" />
              <span>{{ q.label }}</span>
            </button>
          </div>
        </LnCard>

        <!-- 近期活动(span 8) -->
        <LnCard class="ov__card ov__card--8">
          <h3 class="ov__card-title"><LnIcon name="list" :size="15" />近期活动</h3>
          <div class="ov__recent">
            <div v-for="(r, i) in data.recent.slice(0, 10)" :key="i" class="ov__recent-row">
              <span class="ov__recent-time">{{ fmtTime(r.time) }}</span>
              <span class="ov__recent-text">{{ r.user || '—' }} {{ r.action }} {{ r.target }}</span>
              <span class="ov__recent-status" :class="{ 'ov__recent-status--bad': r.status >= 400 }">{{ r.status }}</span>
            </div>
            <p v-if="data.recent.length === 0" class="ov__empty">暂无活动记录</p>
          </div>
          <button class="ov__more" type="button" @click="router.push('/audit')">查看全部 →</button>
        </LnCard>
      </div>
    </template>
  </div>
</template>

<style scoped>
.ov { display: flex; flex-direction: column; gap: var(--sp-3); }
.ov__head { display: flex; align-items: center; justify-content: space-between; }
.ov__title { font-size: var(--fs-xl); }
.ov__loading { align-self: center; margin: var(--sp-8) 0; }

.ov__alerts { display: flex; flex-direction: column; gap: var(--sp-1); position: relative; }
.ov__alert { display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-md); font-size: var(--fs-sm); }
.ov__alert--warn { background: color-mix(in srgb, var(--l-amber) 12%, transparent); color: var(--l-amber); }
.ov__alert--info { background: color-mix(in srgb, var(--l-primary) 10%, transparent); color: var(--l-primary); }
.ov__ack { align-self: flex-end; font-size: var(--fs-caption); color: var(--l-primary); padding: var(--sp-1) var(--sp-2); }

.ov__kpis { display: grid; grid-template-columns: repeat(8, minmax(0, 1fr)); gap: var(--sp-3); }
.ov__kpi { display: flex; flex-direction: column; gap: var(--sp-1); }
.ov__kpi-num { font-size: var(--fs-xl); font-weight: 700; font-variant-numeric: tabular-nums; }
.ov__kpi-label { font-size: var(--fs-caption); color: var(--l-text-dim); }

.ov__grid { display: grid; grid-template-columns: repeat(12, minmax(0, 1fr)); gap: var(--sp-3); }
.ov__card--7 { grid-column: span 7; }
.ov__card--5 { grid-column: span 5; }
.ov__card--4 { grid-column: span 4; }
.ov__card--8 { grid-column: span 8; }
.ov__card { display: flex; flex-direction: column; gap: var(--sp-3); min-width: 0; }
.ov__card-title { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-md); color: var(--l-text-dim); }
.ov__empty { font-size: var(--fs-sm); color: var(--l-text-dim); }

.ov__libs { display: flex; flex-direction: column; gap: var(--sp-3); }
.ov__lib-row { display: flex; justify-content: space-between; gap: var(--sp-2); font-size: var(--fs-sm); margin-bottom: var(--sp-1); }
.ov__lib-name { font-weight: 600; }
.ov__lib-meta { color: var(--l-text-dim); font-size: var(--fs-caption); font-variant-numeric: tabular-nums; }
.ov__lib-meta b { color: var(--l-text); }
.ov__pct--warn { color: var(--l-danger) !important; }
.ov__lib-bar { display: flex; height: 10px; border-radius: var(--radius-pill); background: var(--l-surface-high); overflow: hidden; }
.ov__seg { height: 100%; transition: width var(--dur) var(--ease); }
.ov__seg--lib { background: var(--l-primary); }
.ov__seg--nonlib { background: var(--l-amber); }
.ov__lib--total { padding-top: var(--sp-2); border-top: var(--stroke) solid var(--l-outline); }
.ov__legend { display: flex; flex-wrap: wrap; gap: var(--sp-3); font-size: var(--fs-caption); color: var(--l-text-dim); margin-top: var(--sp-1); }
.ov__legend span { display: inline-flex; align-items: center; gap: 4px; }
.ov__dot { width: 8px; height: 8px; border-radius: 2px; display: inline-block; }
.ov__dot--lib { background: var(--l-primary); }
.ov__dot--nonlib { background: var(--l-amber); }
.ov__dot--free { background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }

.ov__kinds { display: grid; grid-template-columns: repeat(auto-fit, minmax(90px, 1fr)); gap: var(--sp-2); }
.ov__kind { display: flex; flex-direction: column; align-items: center; gap: 2px; padding: var(--sp-2); border-radius: var(--radius-md); background: var(--l-surface-high); font-size: var(--fs-caption); color: var(--l-text-dim); }
.ov__kind-num { font-size: var(--fs-lg); font-weight: 700; color: var(--l-text); }
.ov__sys { display: flex; flex-direction: column; gap: 4px; font-size: var(--fs-caption); color: var(--l-text-dim); }

.ov__trend-delta { margin-left: auto; font-size: var(--fs-caption); }
.ov__trend-up { color: var(--l-danger); }
.ov__trend-down { color: var(--l-success); }
.ov__spark { width: 100%; }
.ov__spark :deep(.spark) { width: 100%; height: 56px; display: block; }

.ov__disks { display: flex; flex-direction: column; gap: var(--sp-1); }
.ov__disk { display: grid; grid-template-columns: 34px 1fr auto auto; align-items: center; gap: var(--sp-2); font-size: var(--fs-caption); padding: var(--sp-1) 0; border-bottom: var(--stroke) solid var(--l-outline); }
.ov__disk-drive { font-weight: 700; }
.ov__disk-model { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--l-text-dim); }
.ov__disk-health { color: var(--l-success); }
.ov__disk-health--bad { color: var(--l-danger); }
.ov__disk-use { color: var(--l-text-dim); font-variant-numeric: tabular-nums; }

.ov__quick { display: grid; grid-template-columns: repeat(auto-fit, minmax(100px, 1fr)); gap: var(--sp-2); }
.ov__quick-item { display: flex; flex-direction: column; align-items: center; gap: var(--sp-1); padding: var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); color: var(--l-text-dim); font-size: var(--fs-caption); transition: all var(--dur-fast) var(--ease); }
.ov__quick-item:hover { color: var(--l-primary); }

.ov__recent { display: flex; flex-direction: column; gap: var(--sp-1); }
.ov__recent-row { display: flex; align-items: baseline; gap: var(--sp-2); font-size: var(--fs-caption); }
.ov__recent-time { color: var(--l-text-dim); flex: none; min-width: 84px; }
.ov__recent-text { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--l-text); }
.ov__recent-status { flex: none; color: var(--l-success); }
.ov__recent-status--bad { color: var(--l-danger); }
.ov__more { align-self: flex-end; font-size: var(--fs-caption); color: var(--l-primary); }

@media (max-width: 980px) {
  .ov__kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .ov__card--7, .ov__card--5, .ov__card--4, .ov__card--8 { grid-column: span 12; }
}
</style>
