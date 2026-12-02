<script setup lang="ts">
// 总览仪表盘(视觉对齐原版首页):
//   「家庭云盘 · 运行中」hero 卡片(三端版本 + 存储库 + 设备在线 + 已用环形)
//   → 8 宫格 KPI → 存储容量概览 / 媒体与内容统计 → 存储趋势 / 磁盘健康
//   → 继续观看(无数据时占位) / 近期活动 → 快捷入口
// 数据全部来自真实接口:GET /api/overview、/api/storage/trend、/api/disks/health、
// /api/playback/recent、/api/app/version。
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  disksHealth,
  overview,
  storageTrend,
  type DiskHealthResp,
  type OverviewResp,
  type TrendResp,
} from '@/api/modules/storage'
import { playbackRecent, type PlaybackInfo } from '@/api/modules/media'
import { appVersion } from '@/api/modules/system'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime } from '@/lib/format'
import LnIcon from '@/components/ui/LnIcon.vue'

const router = useRouter()

const data = ref<OverviewResp | null>(null)
const trend = ref<TrendResp | null>(null)
const disks = ref<DiskHealthResp | null>(null)
const resume = ref<PlaybackInfo[]>([])
const androidVersion = ref('')
const loading = ref(false)

/** 构建期注入(见 vite.config.ts),避免页面里手写版本号。 */
const WEB_VERSION = __WEB_VERSION__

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
      .then((v) => (disks.value = v))
      .catch(() => (disks.value = null)),
    playbackRecent(6)
      .then((v) => (resume.value = v.items.filter((i) => i.found && i.duration > 0)))
      .catch(() => (resume.value = [])),
    appVersion()
      .then((v) => (androidVersion.value = v.versionName))
      .catch(() => (androidVersion.value = '')),
  ])
}

onMounted(() => {
  void load()
  void loadExtras()
})

async function refresh() {
  await Promise.all([load(), loadExtras()])
  toast('已刷新', 'ok')
}

const libs = computed(() => data.value?.libs ?? [])
const usedPct = computed(() => data.value?.totals.usedPct ?? 0)

/** hero 右侧环形:conic-gradient 直接画进度。 */
const donutStyle = computed(() => ({
  background:
    `conic-gradient(var(--l-primary) 0% ${usedPct.value}%, ` +
    `color-mix(in srgb, var(--l-text-dim) 16%, transparent) ${usedPct.value}% 100%)`,
}))

const online = computed(() => !!data.value)
const indexReady = computed(() => {
  const idx = data.value?.index
  return !!idx && !idx.scanning
})
const lastScanText = computed(() => fmtTime(data.value?.index?.lastScan ?? 0))

/** 8 宫格 KPI。 */
const kpis = computed(() => {
  const d = data.value
  const used = fmtSize(d?.totals.bytes ?? 0)
  const free = fmtSize((d?.totals.freeMB ?? 0) * 1024 * 1024)
  const totalFiles = d?.totals.files ?? 0
  const idxFiles = d?.index?.fileCount ?? totalFiles
  return [
    { key: 'used', label: '已用容量', value: used, icon: 'drive', tone: 'blue' },
    { key: 'free', label: '可用容量', value: free, icon: 'check-square', tone: 'green' },
    { key: 'files', label: '文件总数', value: totalFiles.toLocaleString(), icon: 'file', tone: 'amber' },
    { key: 'index', label: '索引文件', value: idxFiles.toLocaleString(), icon: 'search', tone: 'violet' },
    { key: 'shares', label: '分享链接', value: String(d?.shares?.count ?? 0), icon: 'link', tone: 'blue' },
    { key: 'libs', label: '存储库', value: String(libs.value.length), icon: 'folder', tone: 'green' },
    { key: 'trash', label: '回收站条目', value: String(d?.trash?.count ?? 0), icon: 'trash', tone: 'amber' },
    { key: 'devices', label: '活跃设备', value: String(d?.devices?.count ?? 0), icon: 'monitor', tone: 'violet' },
  ]
})

/** 存储容量概览:每个存储库一条,末尾合计 + 图例。 */
const libRows = computed(() =>
  libs.value.map((l) => {
    const total = l.totalMB > 0 ? l.totalMB * 1024 * 1024 : 0
    const pct = total > 0 ? Math.min(100, Math.round((Math.max(0, l.bytes) / total) * 100)) : 0
    return {
      id: l.id,
      name: l.name,
      usedText: total > 0 ? `${fmtSize(Math.max(0, l.bytes))} / ${fmtSize(total)}` : fmtSize(Math.max(0, l.bytes)),
      pct,
      warn: pct >= 90,
    }
  }),
)

const totalsRow = computed(() => {
  const t = data.value?.totals
  const total = (t?.totalMB ?? 0) * 1024 * 1024
  return {
    usedText: `${fmtSize(t?.bytes ?? 0)} / ${fmtSize(total)}`,
    freeText: fmtSize((t?.freeMB ?? 0) * 1024 * 1024),
    pct: t?.usedPct ?? 0,
  }
})

/** 非存储库占用 = 磁盘已用 - 各库索引字节(截断到 0)。 */
const otherUsedText = computed(() => {
  const t = data.value?.totals
  if (!t) return fmtSize(0)
  const diskUsed = Math.max(0, t.totalMB - t.freeMB) * 1024 * 1024
  const libBytes = libs.value.reduce((s, l) => s + Math.max(0, l.bytes), 0)
  return fmtSize(Math.max(0, diskUsed - libBytes))
})
const libsUsedText = computed(() => fmtSize(libs.value.reduce((s, l) => s + Math.max(0, l.bytes), 0)))

/** 媒体与内容统计。 */
const mediaTiles = computed(() => {
  const k = data.value?.kinds
  return [
    { label: '视频', value: (k?.video ?? 0).toLocaleString() },
    { label: '图片', value: (k?.image ?? 0).toLocaleString() },
    { label: '音频', value: (k?.audio ?? 0).toLocaleString() },
    { label: '其他文件', value: (k?.other ?? 0).toLocaleString() },
    { label: '文件夹', value: (k?.dir ?? 0).toLocaleString() },
  ]
})

const alerts = computed(() => (data.value?.alerts ?? []).filter((a) => !a.acked))

/** 存储趋势:面积图 + 较上周增量。 */
const trendChart = computed(() => {
  const pts = trend.value?.total?.points ?? []
  if (pts.length < 2) return ''
  const w = 640
  const h = 200
  const padX = 6
  const padY = 14
  const vals = pts.map((p) => p.bytes)
  const min = Math.min(...vals)
  const max = Math.max(...vals)
  const span = max - min || 1
  const step = (w - padX * 2) / (pts.length - 1)
  const xy = vals.map((v, i) => {
    const x = padX + i * step
    const y = h - padY - ((v - min) / span) * (h - padY * 2)
    return `${x.toFixed(1)},${y.toFixed(1)}`
  })
  const line = xy.join(' ')
  const area = `${padX},${h - padY} ${line} ${(w - padX).toFixed(1)},${h - padY}`
  return (
    `<svg viewBox="0 0 ${w} ${h}" preserveAspectRatio="none" class="ovtrend__svg">` +
    `<polygon points="${area}" fill="var(--l-primary)" fill-opacity="0.12" />` +
    `<polyline points="${line}" fill="none" stroke="var(--l-primary)" stroke-width="2" ` +
    `stroke-linejoin="round" stroke-linecap="round" vector-effect="non-scaling-stroke" />` +
    `</svg>`
  )
})

const trendDelta = computed(() => {
  const t = trend.value?.total
  if (!t) return { text: '暂无采样', up: true }
  const pct = t.weekDeltaPct ?? 0
  const bytes = t.weekDeltaBytes ?? 0
  const sign = bytes >= 0 ? '+' : '-'
  return { text: `较上周 ${pct >= 0 ? '+' : ''}${pct.toFixed(1)}% · ${sign}${fmtSize(Math.abs(bytes))}`, up: bytes >= 0 }
})

/** 磁盘健康。 */
const diskRows = computed(() => {
  const d = disks.value
  if (!d || !d.supported) return []
  return d.disks.map((x) => {
    const raw = x.healthStatus || x.operationalStatus || ''
    // 服务端多为英文枚举,统一成中文标签;认不出的枚举原样显示。
    const state =
      /^healthy$|^ok$/i.test(raw) ? '正常'
        : /caution|warn/i.test(raw) ? '注意'
          : /bad|fail|unknown/i.test(raw) ? '异常'
            : raw || '未知'
    return {
      drive: x.drive,
      model: x.model || '未知型号',
      state,
      ok: !/注意|异常|警告|错误/.test(state),
      free: fmtSize(x.freeGB * 1024 ** 3),
    }
  })
})

const activities = computed(() => (data.value?.recent ?? []).slice(0, 8))

const QUICK = [
  { to: '/browse', label: '文件浏览', icon: 'folder' },
  { to: '/media', label: '媒体库', icon: 'image' },
  { to: '/storage', label: '存储空间', icon: 'drive' },
  { to: '/shares', label: '分享链接', icon: 'link' },
  { to: '/trash', label: '回收站', icon: 'trash' },
  { to: '/media?type=audio', label: '音乐', icon: 'music' },
]

function go(to: string) {
  void router.push(to)
}

function libOfVPath(vpath: string): string {
  const m = vpath.match(/^\/(lib\d+)/)
  return m ? m[1] : ''
}

function baseName(vpath: string): string {
  return vpath.slice(vpath.lastIndexOf('/') + 1)
}

function pctOf(item: PlaybackInfo): number {
  return item.duration > 0 ? Math.min(100, Math.round((item.position / item.duration) * 100)) : 0
}

function openResume(item: PlaybackInfo) {
  const lib = libOfVPath(item.vpath)
  if (!lib) {
    toast('该条目所属存储库已移除', 'err')
    return
  }
  const dir = item.vpath.slice(0, item.vpath.lastIndexOf('/'))
  void router.push({ path: '/browse', query: { lib, path: dir } })
}
</script>

<template>
  <div class="ov">
    <!-- 标题行:总览 + 刷新 -->
    <div class="ov__head">
      <h1 class="ov__title">总览</h1>
      <button class="ov__refresh" type="button" title="刷新" aria-label="刷新" :disabled="loading" @click="refresh">
        <LnIcon name="refresh" :size="16" />
      </button>
    </div>

    <!-- hero:家庭云盘运行中 -->
    <section class="ovhero">
      <div class="ovhero__main">
        <div class="ovhero__state">
          <i class="ovhero__led" :class="{ 'ovhero__led--off': !online }" />
          家庭云盘 · {{ online ? '运行中' : '未连接' }}
        </div>
        <h2 class="ovhero__title">LinNasPro</h2>
        <p class="ovhero__sub">所有文件都保存在你自己的硬盘上，局域网内随时访问。</p>
        <div class="ovhero__chips">
          <span class="ovchip"><b>服务端</b> {{ data?.version ?? '—' }}</span>
          <span class="ovchip"><b>Web</b> {{ WEB_VERSION }}</span>
          <span class="ovchip"><b>Android</b> {{ androidVersion || '—' }}</span>
          <span class="ovchip">{{ libs.length }} 个存储库</span>
          <span class="ovchip">{{ data?.devices?.count ?? 0 }} 台设备在线</span>
          <span class="ovchip">{{ indexReady ? '索引就绪' : '索引进行中' }}</span>
        </div>
      </div>
      <div class="ovhero__ring">
        <div class="ovhero__donut" :style="donutStyle">
          <div class="ovhero__donut-in">
            <b>{{ usedPct }}%</b>
            <small>已使用</small>
          </div>
        </div>
      </div>
    </section>

    <!-- 告警条(有未读才出现) -->
    <section v-if="alerts.length" class="ovalert">
      <span class="ovalert__ic"><LnIcon name="alert" :size="15" /></span>
      <span class="ovalert__txt">{{ alerts[0].text }}</span>
      <span class="ovalert__n">{{ alerts.length }} 条未读</span>
    </section>

    <template v-if="data">
      <!-- 8 宫格 KPI -->
      <div class="ovkpi">
        <div v-for="k in kpis" :key="k.key" class="ovkpi__item">
          <span class="ovkpi__ic" :class="'ovkpi__ic--' + k.tone"><LnIcon :name="k.icon" :size="16" /></span>
          <div class="ovkpi__body">
            <div class="ovkpi__v">{{ k.value }}</div>
            <div class="ovkpi__l">{{ k.label }}</div>
          </div>
        </div>
      </div>

      <!-- 存储容量概览 / 媒体与内容统计 -->
      <div class="ovgrid">
        <section class="ovcard">
          <div class="ovcard__hd">
            <span class="ovcard__ic"><LnIcon name="drive" :size="15" /></span>
            <b class="ovcard__title">存储容量概览</b>
          </div>
          <div class="ovstore">
            <div v-for="l in libRows" :key="l.id" class="ovstore__row">
              <div class="ovstore__top">
                <span class="ovstore__nm">{{ l.name }}</span>
                <span class="ovstore__amt">{{ l.usedText }} <b>{{ l.pct }}%</b></span>
              </div>
              <div class="progress">
                <i :style="{ width: l.pct + '%', background: l.warn ? 'var(--l-danger)' : 'var(--l-primary)' }" />
              </div>
            </div>
            <div class="ovstore__row">
              <div class="ovstore__top">
                <span class="ovstore__nm">合计</span>
                <span class="ovstore__amt">{{ totalsRow.usedText }} <b>{{ totalsRow.pct }}%</b></span>
              </div>
              <div class="progress">
                <i :style="{ width: totalsRow.pct + '%', background: 'var(--l-primary)' }" />
              </div>
            </div>
            <div class="ovstore__legend">
              <span><i class="ovstore__dot" style="background: var(--l-amber)" />非存储库占用 {{ otherUsedText }}</span>
              <span><i class="ovstore__dot" style="background: var(--l-primary)" />存储库占用 {{ libsUsedText }}</span>
              <span><i class="ovstore__dot" style="background: color-mix(in srgb, var(--l-text-dim) 35%, transparent)" />可用 {{ totalsRow.freeText }}</span>
            </div>
          </div>
        </section>

        <section class="ovcard">
          <div class="ovcard__hd">
            <span class="ovcard__ic"><LnIcon name="grid" :size="15" /></span>
            <b class="ovcard__title">媒体与内容统计</b>
          </div>
          <div class="ovmedia">
            <div v-for="m in mediaTiles" :key="m.label" class="ovmedia__tile">
              <b>{{ m.value }}</b>
              <small>{{ m.label }}</small>
            </div>
          </div>
          <div class="ovmedia__foot">
            <span>系统版本 {{ data.version }}</span>
            <span>索引 · 上次扫描 {{ lastScanText }}</span>
          </div>
        </section>
      </div>

      <!-- 存储趋势 / 磁盘健康 -->
      <div class="ovgrid">
        <section class="ovcard">
          <div class="ovcard__hd">
            <span class="ovcard__ic"><LnIcon name="arrow-up" :size="15" /></span>
            <b class="ovcard__title">存储趋势</b>
            <span class="ovcard__meta" :class="trendDelta.up ? 'tone--bad' : 'tone--ok'">{{ trendDelta.text }}</span>
          </div>
          <div v-if="trendChart" class="ovtrend" v-html="trendChart" />
          <div v-else class="ovempty">近 30 天采样点不足，暂无趋势</div>
        </section>

        <section class="ovcard">
          <div class="ovcard__hd">
            <span class="ovcard__ic"><LnIcon name="drive" :size="15" /></span>
            <b class="ovcard__title">磁盘健康</b>
          </div>
          <div v-if="diskRows.length" class="ovdisk">
            <div v-for="d in diskRows" :key="d.drive" class="ovdisk__row">
              <b class="ovdisk__drive">{{ d.drive }}</b>
              <span class="ovdisk__model">{{ d.model }}</span>
              <span class="ovdisk__state" :class="d.ok ? 'tone--ok' : 'tone--bad'">{{ d.state }}</span>
              <span class="ovdisk__free">可用 {{ d.free }}</span>
            </div>
          </div>
          <div v-else class="ovempty">未读取到磁盘健康信息</div>
        </section>
      </div>

      <!-- 继续观看 / 近期活动 -->
      <div class="ovgrid">
        <section class="ovcard">
          <div class="ovcard__hd">
            <span class="ovcard__ic"><LnIcon name="play" :size="15" /></span>
            <b class="ovcard__title">继续观看</b>
            <span class="ovcard__meta tone--dim">跨设备续播</span>
          </div>
          <div v-if="resume.length" class="ovwatch">
            <button v-for="r in resume" :key="r.vpath" class="ovwatch__card" type="button" @click="openResume(r)">
              <span class="ovwatch__cover"><LnIcon name="play" :size="16" /></span>
              <span class="ovwatch__info">
                <b>{{ baseName(r.vpath) }}</b>
                <small>{{ fmtTime(r.updated) }} · 已看 {{ pctOf(r) }}%</small>
                <span class="progress progress--thin"><i :style="{ width: pctOf(r) + '%' }" /></span>
              </span>
            </button>
          </div>
          <div v-else class="ovwatch__empty">
            <span class="ovwatch__cover"><LnIcon name="play" :size="16" /></span>
            <div>
              <b>暂无续播记录</b>
              <small>在任意设备播放过的视频会出现在这里，进度跨端同步。</small>
            </div>
          </div>
        </section>

        <section class="ovcard">
          <div class="ovcard__hd">
            <span class="ovcard__ic"><LnIcon name="list" :size="15" /></span>
            <b class="ovcard__title">近期活动</b>
            <button class="ovcard__link" type="button" @click="go('/audit')">审计日志</button>
          </div>
          <div v-if="activities.length" class="ovact">
            <div v-for="a in activities" :key="`${a.time}-${a.user}-${a.action}`" class="ovact__row">
              <span class="ovact__time">{{ fmtTime(a.time) }}</span>
              <span class="ovact__user">{{ a.user || '—' }}</span>
              <span class="ovact__act">{{ a.action }} <em>{{ a.target }}</em></span>
              <span class="ovact__code" :class="a.status < 300 ? 'tone--ok' : 'tone--bad'">{{ a.status }}</span>
            </div>
          </div>
          <div v-else class="ovempty">还没有操作记录</div>
        </section>
      </div>

      <!-- 快捷入口 -->
      <section class="ovcard">
        <div class="ovcard__hd">
          <span class="ovcard__ic"><LnIcon name="grid" :size="15" /></span>
          <b class="ovcard__title">快捷入口</b>
        </div>
        <div class="ovquick">
          <button v-for="q in QUICK" :key="q.to" class="ovquick__tile" type="button" @click="go(q.to)">
            <span class="ovquick__ic"><LnIcon :name="q.icon" :size="17" /></span>
            <span class="ovquick__label">{{ q.label }}</span>
          </button>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.ov {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  /* 右下角有任务中心悬浮球,留出避让空间 */
  padding-bottom: 56px;
}

/* 标题行 */
.ov__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
}

.ov__title {
  margin: 0;
  font-size: var(--fs-xl);
  font-weight: 700;
}

.ov__refresh {
  width: var(--touch-target);
  height: var(--touch-target);
  display: grid;
  place-items: center;
  border-radius: var(--radius-md);
  border: 1px solid var(--l-outline);
  background: var(--l-surface);
  color: var(--l-text-dim);
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}

.ov__refresh:hover:not(:disabled) {
  background: var(--l-surface-high);
  color: var(--l-text);
}

.ov__refresh:disabled {
  opacity: 0.6;
  cursor: default;
}

/* hero */
.ovhero {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-5);
  padding: var(--sp-5);
  border-radius: var(--radius-lg);
  border: 1px solid color-mix(in srgb, var(--l-primary) 18%, var(--l-outline));
  background:
    radial-gradient(120% 140% at 0% 0%, color-mix(in srgb, var(--l-primary) 14%, transparent) 0%, transparent 58%),
    linear-gradient(135deg, color-mix(in srgb, var(--l-primary) 8%, var(--l-surface)) 0%, var(--l-surface) 52%, color-mix(in srgb, var(--l-primary) 5%, var(--l-surface)) 100%);
}

.ovhero__state {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--l-success);
}

.ovhero__led {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--l-success);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--l-success) 22%, transparent);
}

.ovhero__led--off {
  background: var(--l-text-dim);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--l-text-dim) 22%, transparent);
}

.ovhero__title {
  margin: 6px 0 4px;
  font-size: 22px;
  font-weight: 700;
  letter-spacing: -0.01em;
}

.ovhero__sub {
  margin: 0 0 var(--sp-3);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}

.ovhero__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.ovchip {
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  border: 1px solid color-mix(in srgb, var(--l-text-dim) 24%, transparent);
  background: color-mix(in srgb, var(--l-surface) 72%, transparent);
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  white-space: nowrap;
}

.ovchip b {
  color: var(--l-text);
  font-weight: 600;
}

.ovhero__ring {
  flex: none;
}

.ovhero__donut {
  width: 104px;
  height: 104px;
  border-radius: 50%;
  display: grid;
  place-items: center;
}

.ovhero__donut-in {
  width: 78px;
  height: 78px;
  border-radius: 50%;
  background: var(--l-surface);
  display: grid;
  place-content: center;
  text-align: center;
  gap: 1px;
}

.ovhero__donut-in b {
  font-size: 19px;
  font-weight: 700;
  line-height: 1;
}

.ovhero__donut-in small {
  font-size: 10px;
  color: var(--l-text-dim);
}

/* 告警条 */
.ovalert {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: 9px var(--sp-3);
  border-radius: var(--radius-md);
  border: 1px solid color-mix(in srgb, var(--l-amber) 40%, transparent);
  background: color-mix(in srgb, var(--l-amber) 12%, var(--l-surface));
  font-size: var(--fs-sm);
}

.ovalert__ic {
  display: grid;
  place-items: center;
  color: var(--l-amber);
}

.ovalert__txt {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ovalert__n {
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  white-space: nowrap;
}

/* 8 宫格 */
.ovkpi {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
}

.ovkpi__item {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-3);
  border-radius: var(--radius-md);
  border: 1px solid var(--l-outline);
  background: var(--l-surface);
  min-width: 0;
}

.ovkpi__ic {
  width: 36px;
  height: 36px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
}

.ovkpi__ic--blue {
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
  color: var(--l-primary);
}

.ovkpi__ic--green {
  background: color-mix(in srgb, var(--l-success) 16%, transparent);
  color: var(--l-success);
}

.ovkpi__ic--amber {
  background: color-mix(in srgb, var(--l-amber) 20%, transparent);
  color: color-mix(in srgb, var(--l-amber) 70%, var(--l-text));
}

.ovkpi__ic--violet {
  background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface-high));
  color: color-mix(in srgb, var(--l-primary) 60%, var(--l-text));
}

.ovkpi__body {
  min-width: 0;
}

.ovkpi__v {
  font-size: var(--fs-lg);
  font-weight: 700;
  line-height: 1.2;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.ovkpi__l {
  margin-top: 2px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}

/* 栅格 */
.ovgrid {
  display: grid;
  grid-template-columns: minmax(0, 1.32fr) minmax(0, 1fr);
  gap: var(--sp-4);
  align-items: stretch;
}

.ovcard {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  padding: var(--sp-4);
  border-radius: var(--radius-lg);
  border: 1px solid var(--l-outline);
  background: var(--l-surface);
  min-width: 0;
}

.ovcard__hd {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}

.ovcard__ic {
  display: grid;
  place-items: center;
  color: var(--l-primary);
}

.ovcard__title {
  font-size: var(--fs-md);
  font-weight: 600;
}

.ovcard__meta {
  margin-left: auto;
  font-size: var(--fs-caption);
  white-space: nowrap;
}

.ovcard__link {
  margin-left: auto;
  border: 0;
  background: transparent;
  color: var(--l-primary);
  font-size: var(--fs-caption);
  cursor: pointer;
  padding: 0;
}

/* 存储容量概览 */
.ovstore {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.ovstore__top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-bottom: 5px;
}

.ovstore__nm {
  font-size: var(--fs-sm);
  font-weight: 600;
}

.ovstore__amt {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  white-space: nowrap;
}

.ovstore__amt b {
  margin-left: 6px;
  color: var(--l-text);
}

.ovstore__legend {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-3);
  margin-top: 2px;
  padding-top: 10px;
  border-top: 1px solid var(--l-outline);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}

.ovstore__legend span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.ovstore__dot {
  width: 8px;
  height: 8px;
  border-radius: 2px;
}

/* 媒体与内容统计 */
.ovmedia {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--sp-2);
}

.ovmedia__tile {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  padding: 10px 6px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  min-width: 0;
}

.ovmedia__tile b {
  font-size: var(--fs-lg);
  font-weight: 700;
  line-height: 1.1;
}

.ovmedia__tile small {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}

.ovmedia__foot {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-3);
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--l-outline);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}

/* 存储趋势 */
.ovtrend {
  flex: 1;
  min-height: 150px;
  display: flex;
}

.ovtrend :deep(svg) {
  width: 100%;
  height: 100%;
}

/* 磁盘健康 */
.ovdisk {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.ovdisk__row {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: 7px 0;
  font-size: var(--fs-sm);
  border-bottom: 1px solid color-mix(in srgb, var(--l-outline) 60%, transparent);
  min-width: 0;
}

.ovdisk__row:last-child {
  border-bottom: 0;
}

.ovdisk__drive {
  width: 22px;
  flex: none;
  font-weight: 700;
}

.ovdisk__model {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
}

.ovdisk__state {
  flex: none;
  font-size: var(--fs-caption);
}

.ovdisk__free {
  flex: none;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  white-space: nowrap;
}

/* 继续观看 */
.ovwatch {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}

.ovwatch__card {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: 8px;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  text-align: left;
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease);
}

.ovwatch__card:hover {
  background: var(--l-surface-high);
}

.ovwatch__cover {
  width: 44px;
  height: 44px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  background: color-mix(in srgb, var(--l-primary) 14%, var(--l-surface-high));
  color: var(--l-primary);
}

.ovwatch__info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.ovwatch__info b {
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ovwatch__info small {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}

.ovwatch__empty {
  flex: 1;
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-3);
  border: 1px dashed color-mix(in srgb, var(--l-text-dim) 32%, transparent);
  border-radius: var(--radius-md);
  background: color-mix(in srgb, var(--l-surface-high) 60%, transparent);
}

.ovwatch__empty b {
  display: block;
  font-size: var(--fs-sm);
}

.ovwatch__empty small {
  display: block;
  margin-top: 3px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}

/* 近期活动 */
.ovact {
  display: flex;
  flex-direction: column;
}

.ovact__row {
  display: grid;
  grid-template-columns: 82px 62px minmax(0, 1fr) 40px;
  align-items: center;
  gap: var(--sp-2);
  padding: 6px 0;
  font-size: var(--fs-caption);
  border-bottom: 1px solid color-mix(in srgb, var(--l-outline) 55%, transparent);
}

.ovact__row:last-child {
  border-bottom: 0;
}

.ovact__time {
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}

.ovact__user {
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ovact__act {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ovact__act em {
  margin-left: 4px;
  font-style: normal;
  color: var(--l-text-dim);
}

.ovact__code {
  text-align: right;
  font-variant-numeric: tabular-nums;
}

/* 快捷入口 */
.ovquick {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: var(--sp-2);
}

.ovquick__tile {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 12px 6px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  border: 1px solid transparent;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}

.ovquick__tile:hover {
  border-color: color-mix(in srgb, var(--l-primary) 40%, transparent);
  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface));
}

.ovquick__ic {
  color: var(--l-primary);
}

.ovquick__label {
  font-size: var(--fs-caption);
  color: var(--l-text);
}

/* 空态 */
.ovempty {
  padding: var(--sp-4);
  text-align: center;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}

@media (max-width: 1180px) {
  .ovkpi {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .ovgrid {
    grid-template-columns: minmax(0, 1fr);
  }

  .ovquick {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 720px) {
  .ovhero {
    flex-direction: column;
    align-items: flex-start;
  }

  .ovhero__ring {
    align-self: flex-end;
  }

  .ovkpi,
  .ovmedia,
  .ovquick {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .ovact__row {
    grid-template-columns: 70px minmax(0, 1fr) 34px;
  }

  .ovact__user {
    display: none;
  }
}
</style>
