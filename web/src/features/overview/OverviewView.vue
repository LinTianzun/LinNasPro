<script setup lang="ts">
// 总览仪表盘(视觉对齐原型 v4 首页):
//   「家庭云盘 · 运行中」hero(三端版本 + 存储库/设备/索引状态 + 已用环形)
//   → 告警条 → 8 宫格 KPI(图片是 2 行 × 4 列,不是 4 个)
//   → 存储容量概览 | 媒体与内容统计 → 存储趋势 | 磁盘健康 → 快捷入口 | 近期活动
// 数据全部来自真实接口:GET /api/overview、/api/storage/trend、/api/disks/health、/api/app/version。
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  disksHealth,
  indexRefresh,
  overview,
  storageTrend,
  type DiskHealthEntry,
  type OverviewResp,
  type TrendResp,
} from '@/api/modules/storage'
import { appVersion } from '@/api/modules/system'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime } from '@/lib/format'
import LnIcon from '@/components/ui/LnIcon.vue'

const router = useRouter()

const data = ref<OverviewResp | null>(null)
const trend = ref<TrendResp | null>(null)
const disks = ref<DiskHealthEntry[]>([])
const androidVersion = ref('')
const refreshingIndex = ref(false)
const loading = ref(false)

/** 构建期注入(见 vite.config.ts),避免页面里手写版本号。 */
const WEB_VERSION = __WEB_VERSION__

const RING_R = 50
const RING_C = 2 * Math.PI * RING_R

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
  await Promise.all([
    storageTrend(30)
      .then((v) => (trend.value = v))
      .catch(() => (trend.value = null)),
    disksHealth()
      .then((v) => (disks.value = v.disks ?? []))
      .catch(() => (disks.value = [])),
    appVersion()
      .then((v) => (androidVersion.value = v.versionName))
      .catch(() => (androidVersion.value = '')),
  ])
}

async function refresh() {
  await Promise.all([load(), loadExtras()])
  toast('已刷新', 'ok')
}

async function refreshIndexNow() {
  if (refreshingIndex.value) return
  refreshingIndex.value = true
  try {
    await indexRefresh()
    toast('已提交索引刷新', 'ok')
    window.setTimeout(() => void refresh(), 1200)
  } catch (e) {
    toast(e instanceof Error ? e.message : '刷新索引失败', 'err')
  } finally {
    refreshingIndex.value = false
  }
}

function go(to: string) {
  void router.push(to)
}

onMounted(() => {
  void load()
  void loadExtras()
})

// ---- hero ----
const usedPct = computed(() => Math.round(data.value?.totals.usedPct ?? 0))
const ringDash = computed(() => RING_C.toFixed(1) + ' ' + RING_C.toFixed(1))
const ringOffset = computed(() => (RING_C * (1 - Math.max(0, Math.min(100, usedPct.value)) / 100)).toFixed(1))
const usedText = computed(() => fmtSize(data.value?.totals.totalMB && data.value.totals.freeMB ? (data.value.totals.totalMB - data.value.totals.freeMB) * 1024 * 1024 : 0))
const totalText = computed(() => fmtSize((data.value?.totals.totalMB ?? 0) * 1024 * 1024))
const verItems = computed(() => {
  const items = ['服务端 ' + (data.value?.version ?? '—'), 'Web 端 ' + WEB_VERSION]
  items.push('Android 端 ' + (androidVersion.value || '—'))
  return items
})
const heroChips = computed(() => [
  (data.value?.libs.filter((l) => !l.offline).length ?? 0) + ' 个存储库',
  (data.value?.devices.count ?? 0) + ' 台设备在线',
  data.value?.index && !data.value.index.scanning ? '索引就绪' : '正在索引',
])

// ---- 告警 ----
const alerts = computed(() => (data.value?.alerts ?? []).filter((a) => !a.acked).slice(0, 2))

// ---- 8 宫格 KPI ----
function bytesOf(mb: number | undefined): string {
  return fmtSize((mb ?? 0) * 1024 * 1024)
}
const kpiCards = computed(() => {
  const d = data.value
  const usedBytes = d ? (d.totals.totalMB - d.totals.freeMB) * 1024 * 1024 : 0
  return [
    { key: 'used', icon: 'drive', label: '已用容量', value: fmtSize(usedBytes), sub: '占总量 ' + usedPct.value + '%' },
    { key: 'free', icon: 'folder', label: '可用容量', value: bytesOf(d?.totals.freeMB), sub: '共 ' + totalText.value },
    { key: 'files', icon: 'file', label: '文件总数', value: (d?.totals.files ?? 0).toLocaleString(), sub: '含 ' + (d?.kinds.dir ?? 0).toLocaleString() + ' 个文件夹' },
    { key: 'indexed', icon: 'list', label: '索引文件', value: (d?.index?.fileCount ?? 0).toLocaleString(), sub: d?.index?.lastScan ? '上次扫描 ' + fmtTime(d.index.lastScan) : '尚未扫描' },
    { key: 'shares', icon: 'link', label: '分享链接', value: (d?.shares.count ?? 0).toLocaleString(), sub: '有效链接' },
    { key: 'libs', icon: 'server', label: '存储库', value: String(d?.libs.length ?? 0), sub: (d?.libs.filter((l) => l.offline).length ?? 0) + ' 个离线' },
    { key: 'trash', icon: 'trash', label: '回收站条目', value: (d?.trash.count ?? 0).toLocaleString(), sub: '占用 ' + fmtSize(d?.trash.bytes ?? 0) },
    { key: 'devices', icon: 'smartphone', label: '活跃设备', value: String(d?.devices.count ?? 0), sub: '近 7 天访问' },
  ]
})

// ---- 存储容量概览 ----
const libRows = computed(() =>
  (data.value?.libs ?? []).map((l) => {
    const total = l.totalMB * 1024 * 1024
    const used = (l.totalMB - l.freeMB) * 1024 * 1024
    const pct = l.totalMB > 0 ? Math.round(((l.totalMB - l.freeMB) / l.totalMB) * 100) : 0
    return {
      id: l.id,
      name: l.name,
      letter: (l.name || '?').slice(0, 1).toUpperCase(),
      totalText: fmtSize(total),
      usedText: fmtSize(used),
      freeText: fmtSize(l.freeMB * 1024 * 1024),
      pct,
      warn: pct >= 90,
      offline: !!l.offline,
    }
  }),
)
const storageLegend = computed(() => {
  const t = data.value?.totals
  if (!t) return []
  const totalBytes = t.totalMB * 1024 * 1024
  const libBytes = (data.value?.libs ?? []).reduce((s, l) => s + l.bytes, 0)
  const otherBytes = Math.max(0, totalBytes - t.freeMB * 1024 * 1024 - libBytes)
  return [
    { label: '存储库', text: fmtSize(libBytes), tone: 'primary' },
    { label: '非存储库', text: fmtSize(otherBytes), tone: 'violet' },
    { label: '可用', text: bytesOf(t.freeMB), tone: 'muted' },
  ]
})

// ---- 媒体与内容统计 ----
const mediaTiles = computed(() => {
  const k = data.value?.kinds
  return [
    { key: 'video', icon: 'film', label: '视频', value: (k?.video ?? 0).toLocaleString(), tone: 'blue' },
    { key: 'image', icon: 'image', label: '图片', value: (k?.image ?? 0).toLocaleString(), tone: 'green' },
    { key: 'audio', icon: 'music', label: '音频', value: (k?.audio ?? 0).toLocaleString(), tone: 'amber' },
    { key: 'other', icon: 'file', label: '其他文件', value: (k?.other ?? 0).toLocaleString(), tone: 'violet' },
    { key: 'dir', icon: 'folder', label: '文件夹', value: (k?.dir ?? 0).toLocaleString(), tone: 'muted' },
  ]
})
const indexRows = computed(() => {
  const d = data.value
  return [
    { k: '已索引文件', v: (d?.index?.fileCount ?? 0).toLocaleString() },
    { k: '增量扫描', v: d?.index?.lastScan ? fmtTime(d.index.lastScan) : '—' },
    { k: '全量对账', v: d?.index?.refreshSeconds ? '每 ' + d.index.refreshSeconds + ' 秒' : '—' },
  ]
})

// ---- 存储趋势 ----
const trendPoints = computed(() => trend.value?.total?.points ?? [])
const trendPath = computed(() => {
  const pts = trendPoints.value
  if (pts.length < 2) return { line: '', area: '' }
  const max = Math.max(...pts.map((p) => p.bytes), 1)
  const min = Math.min(...pts.map((p) => p.bytes))
  const span = Math.max(1, max - min)
  const stepX = 640 / (pts.length - 1)
  const coords = pts.map((p, i) => {
    const x = i * stepX
    const y = 176 - ((p.bytes - min) / span) * 150
    return x.toFixed(1) + ',' + y.toFixed(1)
  })
  return {
    line: coords.join(' '),
    area: '0,196 ' + coords.join(' ') + ' 640,196',
  }
})
const trendDelta = computed(() => {
  const t = trend.value?.total
  if (!t || t.weekDeltaBytes === undefined) return null
  const bytes = t.weekDeltaBytes
  const sign = bytes >= 0 ? '+' : '-'
  const pct = t.weekDeltaPct !== undefined ? (t.weekDeltaPct >= 0 ? '+' : '') + t.weekDeltaPct.toFixed(1) + '%' : ''
  return { text: sign + fmtSize(Math.abs(bytes)), pct }
})

// ---- 磁盘健康 ----
const HEALTH_MAP: Record<string, { text: string; tone: string }> = {
  healthy: { text: '正常', tone: 'ok' },
  ok: { text: '正常', tone: 'ok' },
  caution: { text: '注意', tone: 'warn' },
  warn: { text: '注意', tone: 'warn' },
  warning: { text: '注意', tone: 'warn' },
  bad: { text: '异常', tone: 'bad' },
  fail: { text: '异常', tone: 'bad' },
  unhealthy: { text: '异常', tone: 'bad' },
  unknown: { text: '未知', tone: 'muted' },
}
function healthOf(e: DiskHealthEntry) {
  const key = (e.healthStatus || e.operationalStatus || '').toLowerCase()
  return HEALTH_MAP[key] ?? { text: e.healthStatus || '未知', tone: 'muted' }
}
const diskRows = computed(() =>
  disks.value.map((d) => ({
    drive: d.drive || d.model,
    model: d.model || '—',
    state: healthOf(d),
    free: '可用 ' + fmtSize((d.freeGB ?? 0) * 1024 * 1024 * 1024),
  })),
)

// ---- 快捷入口 ----
const QUICK = [
  { to: '/browse', label: '文件管理', icon: 'folder' },
  { to: '/media', label: '媒体库', icon: 'film' },
  { to: '/storage', label: '存储空间', icon: 'drive' },
  { to: '/space', label: '对话空间', icon: 'chat' },
  { to: '/vault', label: '隐私保险箱', icon: 'lock' },
  { to: '/shares', label: '分享链接', icon: 'link' },
]

// ---- 近期活动 ----
const activities = computed(() => (data.value?.recent ?? []).slice(0, 6))
function feedIcon(action: string): string {
  const a = (action || '').toLowerCase()
  if (a.includes('login') || a.includes('登录')) return 'user'
  if (a.includes('upload') || a.includes('上传')) return 'upload'
  if (a.includes('delete') || a.includes('删除')) return 'trash'
  if (a.includes('share') || a.includes('分享')) return 'link'
  if (a.includes('lib') || a.includes('库')) return 'server'
  return 'info'
}
function statusTone(status: number): string {
  if (status >= 500) return 'bad'
  if (status >= 400) return 'warn'
  return 'ok'
}
</script>

<template>
  <div class="ov">
    <!-- hero -->
    <section class="ovhero">
      <div class="ovhero__main">
        <div class="ovhero__led"><i class="ovhero__dot" />家庭云盘 · 运行中</div>
        <h2 class="ovhero__title">LinNasPro</h2>
        <p class="ovhero__sub">所有文件都保存在你自己的硬盘上，局域网内随时访问。</p>
        <p class="ovhero__verline">
          <span v-for="v in verItems" :key="v" class="ovhero__ver">{{ v }}</span>
          <button class="ovhero__verlink" type="button" @click="go('/settings')">+ 添加</button>
        </p>
        <p class="ovhero__chips">
          <span v-for="c in heroChips" :key="c" class="ovhero__chip">{{ c }}</span>
        </p>
      </div>
      <div class="ovhero__ring">
        <div class="ovring" :title="'已用 ' + usedText + ' / ' + totalText">
          <svg viewBox="0 0 120 120" class="ovring__svg" aria-hidden="true">
            <defs>
              <linearGradient id="ovRingGrad" x1="0" y1="0" x2="1" y2="1">
                <stop offset="0%" stop-color="var(--l-mint)" />
                <stop offset="100%" stop-color="var(--l-primary)" />
              </linearGradient>
            </defs>
            <circle class="ovring__track" cx="60" cy="60" :r="RING_R" />
            <circle
              class="ovring__val"
              cx="60"
              cy="60"
              :r="RING_R"
              stroke="url(#ovRingGrad)"
              :stroke-dasharray="ringDash"
              :stroke-dashoffset="ringOffset"
            />
          </svg>
          <div class="ovring__c"><b>{{ usedPct }}%</b></div>
        </div>
      </div>
    </section>

    <!-- 告警 -->
    <div v-for="a in alerts" :key="a.text" class="ovalert">
      <LnIcon name="alert" :size="15" />
      <span>{{ a.text }}</span>
    </div>

    <!-- 8 宫格 KPI -->
    <section class="ovkpi">
      <article v-for="k in kpiCards" :key="k.key" class="ovkpi__item">
        <span class="ovkpi__ic"><LnIcon :name="k.icon" :size="16" /></span>
        <div class="ovkpi__tx">
          <span class="ovkpi__lbl">{{ k.label }}</span>
          <b class="ovkpi__val">{{ k.value }}</b>
          <small class="ovkpi__sub">{{ k.sub }}</small>
        </div>
      </article>
    </section>

    <!-- 存储容量概览 | 媒体与内容统计 -->
    <section class="ovrow">
      <article class="ovcard">
        <header class="ovcard__hd">
          <span class="ovcard__ic"><LnIcon name="drive" :size="16" /></span>
          <h3 class="ovcard__title">存储容量概览</h3>
          <span class="ovcard__meta">{{ totalText }} 总量</span>
        </header>
        <div class="ovstore">
          <div v-for="l in libRows" :key="l.id" class="ovstore__row">
            <span class="ovstore__badge">{{ l.letter }}</span>
            <div class="ovstore__body">
              <div class="ovstore__top">
                <span class="ovstore__nm">{{ l.name }}</span>
                <span class="ovstore__amt"><b>{{ l.usedText }}</b> / {{ l.totalText }}</span>
              </div>
              <div class="ovstore__bar">
                <i :class="{ 'ovstore__fill--warn': l.warn }" :style="{ width: l.pct + '%' }" />
              </div>
              <div class="ovstore__foot">
                <span>{{ l.pct }}% 已用</span>
                <span>{{ l.offline ? '已离线' : '可用 ' + l.freeText }}</span>
              </div>
            </div>
          </div>
          <div v-if="!libRows.length" class="ovempty">还没有存储库</div>
          <div class="ovstore__legend">
            <span v-for="g in storageLegend" :key="g.label" :class="'ovdot ovdot--' + g.tone">
              <i />{{ g.label }} {{ g.text }}
            </span>
          </div>
        </div>
      </article>

      <article class="ovcard">
        <header class="ovcard__hd">
          <span class="ovcard__ic"><LnIcon name="image" :size="16" /></span>
          <h3 class="ovcard__title">媒体与内容统计</h3>
        </header>
        <div class="ovmedia">
          <div v-for="m in mediaTiles" :key="m.key" class="ovmedia__tile">
            <span :class="'ovmedia__ic ovmedia__ic--' + m.tone"><LnIcon :name="m.icon" :size="15" /></span>
            <b>{{ m.value }}</b>
            <small>{{ m.label }}</small>
          </div>
        </div>
        <div class="ovmedia__kv">
          <div v-for="r in indexRows" :key="r.k" class="ovmedia__kvrow">
            <span>{{ r.k }}</span>
            <b>{{ r.v }}</b>
          </div>
        </div>
        <button class="ovmedia__refresh" type="button" :disabled="refreshingIndex" @click="refreshIndexNow">
          <LnIcon name="refresh" :size="15" />
          {{ refreshingIndex ? '正在刷新…' : '立即刷新索引' }}
        </button>
      </article>
    </section>

    <!-- 存储趋势 | 磁盘健康 -->
    <section class="ovrow">
      <article class="ovcard">
        <header class="ovcard__hd">
          <span class="ovcard__ic"><LnIcon name="chart" :size="16" /></span>
          <h3 class="ovcard__title">存储趋势</h3>
          <span v-if="trendDelta" class="ovcard__meta">
            较上周 <b>{{ trendDelta.text }}</b><i v-if="trendDelta.pct"> · {{ trendDelta.pct }}</i>
          </span>
        </header>
        <div class="ovtrend">
          <svg v-if="trendPath.line" viewBox="0 0 640 200" preserveAspectRatio="none" class="ovtrend__svg">
            <polygon :points="trendPath.area" class="ovtrend__area" />
            <polyline :points="trendPath.line" class="ovtrend__line" />
          </svg>
          <div v-else class="ovempty">近 30 天采样点不足，无法绘制趋势</div>
        </div>
      </article>

      <article class="ovcard">
        <header class="ovcard__hd">
          <span class="ovcard__ic"><LnIcon name="monitor" :size="16" /></span>
          <h3 class="ovcard__title">磁盘健康</h3>
        </header>
        <div class="ovdisk">
          <div v-for="d in diskRows" :key="d.drive" class="ovdisk__row">
            <span class="ovdisk__drive">{{ d.drive }}</span>
            <span class="ovdisk__model">{{ d.model }}</span>
            <span :class="'ovpill ovpill--' + d.state.tone">{{ d.state.text }}</span>
            <span class="ovdisk__free">{{ d.free }}</span>
          </div>
          <div v-if="!diskRows.length" class="ovempty">未获取到磁盘健康信息</div>
        </div>
      </article>
    </section>

    <!-- 快捷入口 | 近期活动 -->
    <section class="ovrow">
      <article class="ovcard">
        <header class="ovcard__hd">
          <span class="ovcard__ic"><LnIcon name="grid" :size="16" /></span>
          <h3 class="ovcard__title">快捷入口</h3>
        </header>
        <div class="ovquick">
          <button v-for="q in QUICK" :key="q.to" class="ovquick__tile" type="button" @click="go(q.to)">
            <span class="ovquick__ic"><LnIcon :name="q.icon" :size="16" /></span>
            {{ q.label }}
          </button>
        </div>
      </article>

      <article class="ovcard">
        <header class="ovcard__hd">
          <span class="ovcard__ic"><LnIcon name="list" :size="16" /></span>
          <h3 class="ovcard__title">近期活动</h3>
          <button class="ovcard__link" type="button" @click="go('/audit')">全部 ›</button>
        </header>
        <div class="ovact">
          <div v-for="(a, i) in activities" :key="i" class="ovact__row">
            <span class="ovact__time">{{ fmtTime(a.time) }}</span>
            <span class="ovact__ic"><LnIcon :name="feedIcon(a.action)" :size="13" /></span>
            <span class="ovact__tx"><b>{{ a.user }}</b> {{ a.action }} <i>{{ a.target }}</i></span>
            <span :class="'ovact__st ovact__st--' + statusTone(a.status)">{{ a.status }}</span>
          </div>
          <div v-if="!activities.length" class="ovempty">暂无活动记录</div>
        </div>
      </article>
    </section>
  </div>
</template>

<style scoped>
.ov {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  padding-bottom: 56px;
}

/* ---- hero ---- */
.ovhero {
  position: relative;
  display: flex;
  align-items: center;
  gap: var(--sp-5);
  padding: var(--sp-5);
  border-radius: var(--radius-lg);
  overflow: hidden;
  color: #fff;
  background: linear-gradient(135deg, #0d1a26, #122a3d 48%, #0b141d);
  box-shadow: var(--card-shadow);
}
.ovhero::after {
  content: '';
  position: absolute;
  inset: 0;
  background: radial-gradient(circle at 78% 30%, color-mix(in srgb, var(--l-primary) 42%, transparent), transparent 58%);
  pointer-events: none;
}
.ovhero__main {
  position: relative;
  z-index: 1;
  min-width: 0;
  flex: 1;
}
.ovhero__led {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-xs);
  letter-spacing: 0.02em;
  color: rgb(255 255 255 / 72%);
}
.ovhero__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--l-mint);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--l-mint) 28%, transparent);
}
.ovhero__title {
  margin: 6px 0 2px;
  font-size: var(--fs-xl);
  font-weight: 700;
  letter-spacing: -0.01em;
}
.ovhero__sub {
  margin: 0;
  font-size: var(--fs-sm);
  color: rgb(255 255 255 / 66%);
}
.ovhero__verline,
.ovhero__chips {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin: 10px 0 0;
}
.ovhero__ver {
  padding: 3px 9px;
  border-radius: var(--radius-pill);
  font-size: 11px;
  color: rgb(255 255 255 / 78%);
  background: rgb(255 255 255 / 8%);
  border: 1px solid rgb(255 255 255 / 12%);
}
.ovhero__verlink {
  padding: 3px 4px;
  border: 0;
  background: none;
  font-size: 11px;
  color: var(--l-mint);
  cursor: pointer;
}
.ovhero__chip {
  padding: 3px 9px;
  border-radius: var(--radius-pill);
  font-size: 11px;
  color: rgb(255 255 255 / 86%);
  background: rgb(255 255 255 / 10%);
}

.ovhero__ring {
  position: relative;
  z-index: 1;
  flex: none;
}
.ovring {
  position: relative;
  width: 118px;
  height: 118px;
}
.ovring__svg {
  width: 100%;
  height: 100%;
  transform: rotate(-90deg);
}
.ovring__track {
  fill: none;
  stroke: rgb(255 255 255 / 14%);
  stroke-width: 10;
}
.ovring__val {
  fill: none;
  stroke-width: 10;
  stroke-linecap: round;
  transition: stroke-dasharray 0.6s var(--ease), stroke-dashoffset 0.6s var(--ease);
  filter: drop-shadow(0 0 6px color-mix(in srgb, var(--l-mint) 55%, transparent));
}
.ovring__c {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
}
.ovring__c b {
  font-size: 23px;
  font-weight: 700;
  color: #fff;
}

/* ---- 告警 ---- */
.ovalert {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px var(--sp-4);
  border-radius: var(--radius-md);
  border: 1px solid color-mix(in srgb, var(--l-amber) 40%, transparent);
  background: color-mix(in srgb, var(--l-amber) 12%, var(--l-surface));
  color: var(--l-text);
  font-size: var(--fs-sm);
}

/* ---- 8 宫格 KPI ---- */
.ovkpi {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
}
.ovkpi__item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: var(--sp-4);
  border-radius: var(--radius-lg);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  box-shadow: var(--card-shadow);
  min-width: 0;
}
.ovkpi__ic {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  flex: none;
  border-radius: var(--radius-sm);
  color: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
}
.ovkpi__tx {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.ovkpi__lbl {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.ovkpi__val {
  font-size: var(--fs-lg);
  font-weight: 700;
  line-height: 1.2;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ovkpi__sub {
  font-size: 11px;
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* ---- 行 / 卡 ---- */
.ovrow {
  display: grid;
  grid-template-columns: minmax(0, 1.2fr) minmax(0, 1fr);
  gap: var(--sp-4);
  align-items: stretch;
}
.ovcard {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  padding: var(--sp-4);
  border-radius: var(--radius-lg);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  box-shadow: var(--card-shadow);
  min-width: 0;
}
.ovcard__hd {
  display: flex;
  align-items: center;
  gap: 8px;
}
.ovcard__ic {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
  background: var(--l-surface-high);
}
.ovcard__title {
  margin: 0;
  font-size: var(--fs-md);
  font-weight: 600;
}
.ovcard__meta {
  margin-left: auto;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.ovcard__meta b {
  color: var(--l-text);
}
.ovcard__link {
  margin-left: auto;
  border: 0;
  background: none;
  font-size: var(--fs-caption);
  color: var(--l-primary);
  cursor: pointer;
}
.ovempty {
  padding: var(--sp-4) 0;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  text-align: center;
}

/* ---- 存储容量概览 ---- */
.ovstore {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.ovstore__row {
  display: flex;
  gap: 10px;
  min-width: 0;
}
.ovstore__badge {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  flex: none;
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  font-weight: 700;
  color: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
}
.ovstore__body {
  flex: 1;
  min-width: 0;
}
.ovstore__top {
  display: flex;
  align-items: baseline;
  gap: 8px;
}
.ovstore__nm {
  font-size: var(--fs-sm);
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ovstore__amt {
  margin-left: auto;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  white-space: nowrap;
}
.ovstore__amt b {
  color: var(--l-text);
}
.ovstore__bar {
  height: 6px;
  margin: 6px 0 4px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.ovstore__bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--l-primary);
}
.ovstore__bar i.ovstore__fill--warn {
  background: var(--l-amber);
}
.ovstore__foot {
  display: flex;
  justify-content: space-between;
  font-size: 11px;
  color: var(--l-text-dim);
}
.ovstore__legend {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-3);
  margin-top: 2px;
  padding-top: var(--sp-3);
  border-top: var(--stroke) dashed var(--l-outline);
  font-size: 11px;
  color: var(--l-text-dim);
}
.ovdot {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.ovdot i {
  width: 8px;
  height: 8px;
  border-radius: 2px;
  background: var(--l-text-dim);
}
.ovdot--primary i {
  background: var(--l-primary);
}
.ovdot--violet i {
  background: #8b5cf6;
}
.ovdot--muted i {
  background: color-mix(in srgb, var(--l-text-dim) 40%, transparent);
}

/* ---- 媒体与内容统计 ---- */
.ovmedia {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 8px;
}
.ovmedia__tile {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 3px;
  padding: 10px 4px;
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
  min-width: 0;
}
.ovmedia__ic {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 7px;
  color: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
}
.ovmedia__ic--green {
  color: #16a34a;
  background: color-mix(in srgb, #16a34a 12%, transparent);
}
.ovmedia__ic--amber {
  color: #d97706;
  background: color-mix(in srgb, #d97706 14%, transparent);
}
.ovmedia__ic--violet {
  color: #8b5cf6;
  background: color-mix(in srgb, #8b5cf6 14%, transparent);
}
.ovmedia__ic--muted {
  color: var(--l-text-dim);
  background: color-mix(in srgb, var(--l-text-dim) 14%, transparent);
}
.ovmedia__tile b {
  font-size: var(--fs-sm);
  font-weight: 700;
}
.ovmedia__tile small {
  font-size: 10.5px;
  color: var(--l-text-dim);
}
.ovmedia__kv {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding-top: 2px;
}
.ovmedia__kvrow {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.ovmedia__kvrow b {
  margin-left: auto;
  color: var(--l-text);
  font-weight: 600;
}
.ovmedia__refresh {
  margin-top: auto;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  align-self: flex-start;
  min-height: calc(var(--touch-target) - 8px);
  padding: 0 var(--sp-3);
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
  color: var(--l-text);
  font-size: var(--fs-caption);
  cursor: pointer;
}
.ovmedia__refresh:hover {
  border-color: var(--l-primary);
  color: var(--l-primary);
}
.ovmedia__refresh:disabled {
  opacity: 0.6;
  cursor: default;
}

/* ---- 存储趋势 ---- */
.ovtrend {
  flex: 1;
  min-height: 132px;
}
.ovtrend__svg {
  width: 100%;
  height: 132px;
  display: block;
}
.ovtrend__line {
  fill: none;
  stroke: var(--l-primary);
  stroke-width: 2;
  stroke-linejoin: round;
  stroke-linecap: round;
  vector-effect: non-scaling-stroke;
}
.ovtrend__area {
  fill: var(--l-primary);
  fill-opacity: 0.12;
  stroke: none;
}

/* ---- 磁盘健康 ---- */
.ovdisk {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.ovdisk__row {
  display: grid;
  grid-template-columns: 56px minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 8px;
  padding: 7px 10px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  font-size: var(--fs-caption);
}
.ovdisk__drive {
  font-weight: 700;
}
.ovdisk__model {
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ovdisk__free {
  color: var(--l-text-dim);
  white-space: nowrap;
}
.ovpill {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: 10.5px;
  font-weight: 600;
  white-space: nowrap;
}
.ovpill--ok {
  color: #15803d;
  background: color-mix(in srgb, #16a34a 16%, transparent);
}
.ovpill--warn {
  color: #b45309;
  background: color-mix(in srgb, #f59e0b 18%, transparent);
}
.ovpill--bad {
  color: #b91c1c;
  background: color-mix(in srgb, #ef4444 16%, transparent);
}
.ovpill--muted {
  color: var(--l-text-dim);
  background: var(--l-surface);
}

/* ---- 快捷入口 ---- */
.ovquick {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.ovquick__tile {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: calc(var(--touch-target) + 2px);
  padding: 0 10px;
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
  color: var(--l-text);
  font-size: var(--fs-caption);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.ovquick__tile:hover {
  border-color: var(--l-primary);
  transform: translateY(-1px);
}
.ovquick__ic {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  flex: none;
  border-radius: 7px;
  color: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
}

/* ---- 近期活动 ---- */
.ovact {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.ovact__row {
  display: grid;
  grid-template-columns: 74px 22px minmax(0, 1fr) 34px;
  align-items: center;
  gap: 8px;
  padding: 6px 4px;
  font-size: var(--fs-caption);
  border-bottom: var(--stroke) dashed var(--l-outline);
}
.ovact__row:last-child {
  border-bottom: 0;
}
.ovact__time {
  color: var(--l-text-dim);
  font-size: 11px;
}
.ovact__ic {
  display: grid;
  place-items: center;
  width: 20px;
  height: 20px;
  border-radius: 6px;
  color: var(--l-text-dim);
  background: var(--l-surface-high);
}
.ovact__tx {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ovact__tx b {
  font-weight: 600;
}
.ovact__tx i {
  font-style: normal;
  color: var(--l-text-dim);
}
.ovact__st {
  font-size: 10.5px;
  text-align: right;
}
.ovact__st--ok {
  color: #15803d;
}
.ovact__st--warn {
  color: #b45309;
}
.ovact__st--bad {
  color: #b91c1c;
}

@media (max-width: 1180px) {
  .ovkpi {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .ovrow {
    grid-template-columns: minmax(0, 1fr);
  }
  .ovquick {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 720px) {
  .ovhero {
    flex-direction: column;
    align-items: flex-start;
  }
  .ovhero__ring {
    align-self: center;
  }
  .ovmedia {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
</style>
