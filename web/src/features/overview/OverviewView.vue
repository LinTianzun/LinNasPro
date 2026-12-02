<script setup lang="ts">
// 总览仪表盘(视觉对齐原型 v9):问候头部 + 空间提醒 + 四宫格 KPI + 存储摘要 / 最近活动 / 索引状态 / 快捷入口。
// 数据全部来自真实接口:GET /api/overview、/api/storage/trend、/api/backup/devices、/api/playback/recent。
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { overview, storageTrend, type OverviewResp, type TrendResp } from '@/api/modules/storage'
import { getPhotoBackupDevices, type PhotoBackupDevice } from '@/api/modules/backup'
import { playbackRecent, type PlaybackInfo } from '@/api/modules/media'
import { useAuthStore } from '@/stores/auth'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime } from '@/lib/format'
import { sparkline } from '@/lib/charts'

const router = useRouter()
const auth = useAuthStore()

const data = ref<OverviewResp | null>(null)
const trend = ref<TrendResp | null>(null)
const devices = ref<PhotoBackupDevice[]>([])
const resume = ref<PlaybackInfo[]>([])
const loading = ref(false)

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
    devices.value = (await getPhotoBackupDevices()).devices
  } catch {
    devices.value = []
  }
  try {
    resume.value = (await playbackRecent(6)).items.filter((i) => i.found && i.duration > 0)
  } catch {
    resume.value = []
  }
}

onMounted(() => {
  void load()
  void loadExtras()
})

/** 顶部问候:按本地时间切换,名字取不到时不带称呼。 */
const WEB_VERSION = __WEB_VERSION__

const greet = computed(() => {
  const h = new Date().getHours()
  const word = h < 6 ? '夜深了' : h < 12 ? '早上好' : h < 18 ? '下午好' : '晚上好'
  return auth.username ? `${word}，${auth.username}` : word
})

const host = computed(() => (typeof location !== 'undefined' ? location.host : ''))

const uptimeText = computed(() => {
  const s = data.value?.system?.uptimeSec ?? 0
  if (s <= 0) return '—'
  const d = Math.floor(s / 86400)
  const h = Math.floor((s % 86400) / 3600)
  return d > 0 ? `${d} 天 ${h} 小时` : `${h} 小时`
})

/** 容量拆成「数值 + 单位」,单位降一级显示。 */
function splitSize(s: string): { num: string; unit: string } {
  const m = s.trim().match(/^([\d,.]+)\s*(.*)$/)
  return m ? { num: m[1], unit: m[2] } : { num: s, unit: '' }
}

const stats = computed(() => {
  const d = data.value!
  const used = splitSize(fmtSize(d.totals.bytes))
  const free = splitSize(fmtSize(d.totals.freeMB * 1024 * 1024))
  const idx = d.index
  const kinds = d.kinds
  const devOk = devices.value.filter((x) => x.ranAt > 0 && Date.now() / 1000 - x.ranAt < 7 * 86400).length
  return [
    {
      key: 'server',
      label: 'NAS 服务端',
      num: '运行中',
      numSmall: uptimeText.value,
      bar: 0,
      foot: [
        { text: `${host.value} · 局域网`, tone: 'dim' as const },
        { text: idx?.scanning ? '索引中' : '索引正常', tone: idx?.scanning ? ('warn' as const) : ('ok' as const) },
      ],
    },
    {
      key: 'space',
      label: '存储空间',
      num: used.num,
      numSmall: used.unit,
      bar: d.totals.usedPct,
      foot: [
        { text: `可用 ${free.num} ${free.unit}`, tone: 'dim' as const },
        { text: `已用 ${d.totals.usedPct}%`, tone: d.totals.usedPct >= 90 ? ('bad' as const) : ('dim' as const) },
      ],
    },
    {
      key: 'index',
      label: '文件索引',
      num: (idx ? idx.fileCount : d.totals.files).toLocaleString(),
      numSmall: '个文件',
      bar: 0,
      foot: [
        { text: `视频 ${kinds.video.toLocaleString()} · 图片 ${kinds.image.toLocaleString()} · 音频 ${kinds.audio.toLocaleString()}`, tone: 'dim' as const },
      ],
    },
    {
      key: 'backup',
      label: '照片备份',
      num: devices.value.length ? `${devOk}` : '—',
      numSmall: devices.value.length ? `/ ${devices.value.length} 台正常` : '暂无设备',
      bar: devices.value.length ? Math.round((devOk / devices.value.length) * 100) : 0,
      foot: devices.value.slice(0, 3).map((x) => ({
        text: x.name || x.id.slice(0, 8),
        tone: (x.ranAt > 0 && Date.now() / 1000 - x.ranAt < 7 * 86400 ? 'ok' : 'warn') as 'ok' | 'warn',
      })),
    },
  ]
})

/** 存储库行:已用 / 总量 / 百分比,超 90% 用危险色。 */
const libRows = computed(() =>
  (data.value?.libs ?? []).map((l) => {
    const total = l.totalMB > 0 ? l.totalMB * 1024 * 1024 : 0
    const pct = total > 0 ? Math.min(100, Math.round((Math.max(0, l.bytes) / total) * 100)) : 0
    return {
      id: l.id,
      name: l.name,
      path: l.path,
      mount: (l.name || '库').slice(0, 1).toUpperCase(),
      usedText: total > 0 ? `${fmtSize(Math.max(0, l.bytes))} / ${fmtSize(total)}` : fmtSize(Math.max(0, l.bytes)),
      freeText: fmtSize(Math.max(0, l.freeMB * 1024 * 1024)),
      pct,
      warn: pct >= 90,
      offline: !!l.offline,
    }
  }),
)

const activities = computed(() => (data.value?.recent ?? []).slice(0, 6))

const alerts = computed(() => (data.value?.alerts ?? []).filter((a) => !a.acked))

const trendPoints = computed(() => (trend.value?.total?.points ?? []).slice(-24))
const trendSvg = computed(() => sparkline(trendPoints.value, { w: 320, h: 64 }))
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
  { to: '/browse', label: '文件管理', icon: 'folder' },
  { to: '/media', label: '媒体库', icon: 'film' },
  { to: '/space', label: '对话空间', icon: 'chat' },
  { to: '/vault', label: '隐私保险箱', icon: 'lock' },
]

function go(to: string) {
  void router.push(to)
}

function libOfVPath(vpath: string): string {
  const m = vpath.match(/^\/(lib\d+)/)
  return m ? m[1] : ''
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

function baseName(vpath: string): string {
  return vpath.slice(vpath.lastIndexOf('/') + 1)
}

function pctOf(item: PlaybackInfo): number {
  return item.duration > 0 ? Math.min(100, Math.round((item.position / item.duration) * 100)) : 0
}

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
</script>

<template>
  <div class="ov">
    <!-- 头部:问候 + 版本 + 操作 -->
    <div class="ov__head">
      <div class="ov__headmain">
        <div class="ov__crumb">总览</div>
        <h1 class="ov__h1">{{ greet }}</h1>
        <p v-if="data" class="ov__sub">
          家里 NAS 正常运转，{{ (data.index?.fileCount ?? data.totals.files).toLocaleString() }} 个文件已索引，
          {{ data.libs.length }} 个存储库在线{{ devices.length ? `，照片备份覆盖 ${devices.length} 台设备` : '' }}
        </p>
        <div v-if="data" class="ov__vers">
          <span class="ov__ver"><i class="ov__dot" />服务端 {{ data.version }}</span>
          <span class="ov__ver"><i class="ov__dot" />Web {{ WEB_VERSION }}</span>
          <span class="ov__ver"><i class="ov__dot" />局域网 {{ host }}</span>
        </div>
      </div>
      <div class="ov__acts">
        <button class="btn" type="button" @click="go('/audit')">查看日志</button>
        <button class="btn btn--pri" type="button" @click="go('/browse')">上传文件</button>
      </div>
    </div>

    <!-- 空间提醒 -->
    <div v-if="alerts.length" class="banner">
      <span class="banner__txt"><b>空间提醒</b>　{{ alerts[0].text }}</span>
      <button class="btn btn--sm" type="button" @click="go('/storage')">去清理</button>
    </div>

    <!-- 四宫格 KPI -->
    <div v-if="data" class="grid g4">
      <div v-for="s in stats" :key="s.key" class="stat">
        <div class="stat__label">{{ s.label }}</div>
        <div class="stat__num">{{ s.num }}<s>{{ s.numSmall }}</s></div>
        <div class="stat__bar">
          <div class="progress"><i :style="{ width: `${s.bar}%` }" /></div>
        </div>
        <div class="stat__foot">
          <span v-for="(f, i) in s.foot" :key="i" :class="`tone--${f.tone}`">{{ f.text }}</span>
        </div>
      </div>
    </div>

    <!-- 两栏主体 -->
    <div v-if="data" class="ov__cols">
      <div class="stack">
        <!-- 存储摘要 -->
        <section class="card">
          <div class="card__hd">
            <div class="card__title">存储摘要</div>
            <button class="link-btn" type="button" @click="go('/storage')">管理存储库</button>
          </div>
          <div v-for="l in libRows" :key="l.id" class="lib">
            <div class="lib__top">
              <span class="lib__mount">{{ l.mount }}</span>
              <div class="lib__main">
                <div class="lib__name">{{ l.name }}</div>
                <div class="lib__path">{{ l.path }}</div>
              </div>
              <div class="lib__used">{{ l.usedText }}</div>
            </div>
            <div class="progress" :class="{ 'progress--thin': !l.warn }">
              <i :style="{ width: `${l.pct}%`, background: l.warn ? 'var(--l-danger)' : 'var(--l-primary)' }" />
            </div>
            <div class="lib__foot">
              <span>已用 {{ l.pct }}% · 可用 {{ l.freeText }}</span>
              <span v-if="l.offline" class="tone--bad">离线</span>
              <span v-else-if="l.warn" class="tone--bad">建议清理</span>
            </div>
          </div>
          <div class="empty" v-if="!libRows.length">还没有添加存储库</div>
          <div class="divider" />
          <div class="card__footline">
            索引状态：{{ data.index?.scanning ? '正在扫描' : '正常' }}
            <template v-if="data.index"> · 增量扫描 {{ fmtTime(data.index.lastScan) }}</template>
          </div>
        </section>

        <!-- 最近活动 -->
        <section class="card">
          <div class="card__hd">
            <div class="card__title">最近活动</div>
            <button class="link-btn" type="button" @click="go('/audit')">审计日志</button>
          </div>
          <table class="tbl">
            <tbody>
              <tr v-for="(a, i) in activities" :key="i">
                <td class="tbl__ico"><span class="ico-box">{{ a.action.slice(0, 1) }}</span></td>
                <td>
                  <div class="tbl__main">{{ a.user || '系统' }} · {{ a.action }}</div>
                  <div class="tbl__sub">{{ a.target }}</div>
                </td>
                <td class="tbl__time">{{ fmtTime(a.time) }}</td>
              </tr>
            </tbody>
          </table>
          <div class="empty" v-if="!activities.length">暂无活动记录</div>
        </section>
      </div>

      <div class="stack">
        <!-- 继续观看 -->
        <section v-if="resume.length" class="card">
          <div class="card__hd">
            <div class="card__title">继续观看</div>
            <span class="card__hint">跨设备续播</span>
          </div>
          <button v-for="r in resume.slice(0, 2)" :key="r.vpath" class="resume" type="button" @click="openResume(r)">
            <span class="resume__poster"><i :style="{ width: `${pctOf(r)}%` }" /></span>
            <span class="resume__main">
              <span class="resume__name">{{ baseName(r.vpath) }}</span>
              <span class="resume__meta">已看 {{ pctOf(r) }}%</span>
            </span>
          </button>
        </section>

        <!-- 索引状态 -->
        <section class="card">
          <div class="card__hd"><div class="card__title">索引状态</div></div>
          <div class="kv"><span>已索引文件</span><b>{{ (data.index?.fileCount ?? 0).toLocaleString() }}</b></div>
          <div class="kv"><span>存储库文件</span><b>{{ data.totals.files.toLocaleString() }}</b></div>
          <div class="kv"><span>回收站</span><b>{{ data.trash.count }} 项 · {{ fmtSize(data.trash.bytes) }}</b></div>
          <div class="kv"><span>分享链接</span><b>{{ data.shares?.count ?? 0 }}</b></div>
          <div class="divider" />
          <div class="trend">
            <div class="trend__hd">
              <span>近 30 天占用</span>
              <b :class="trendDelta.up ? 'tone--bad' : 'tone--ok'">{{ trendDelta.text }}</b>
            </div>
            <div v-if="trendPoints.length >= 2" class="trend__svg" v-html="trendSvg" />
            <div v-else class="empty">采样点不足，暂无趋势</div>
          </div>
        </section>

        <!-- 告警 + 快捷入口 -->
        <section class="card">
          <div class="card__hd">
            <div class="card__title">告警</div>
            <button v-if="alerts.length" class="link-btn" type="button" @click="ackAll">全部已读</button>
          </div>
          <div v-for="(a, i) in alerts.slice(0, 3)" :key="i" class="alertrow">
            <span :class="`dot dot--${a.level === 'error' || a.level === 'critical' ? 'bad' : 'warn'}`" />
            <span class="alertrow__txt">{{ a.text }}</span>
          </div>
          <div v-if="!alerts.length" class="empty">没有未读告警</div>
          <div class="divider" />
          <div class="quick">
            <button v-for="q in QUICK" :key="q.to" class="quick__btn" type="button" @click="go(q.to)">
              {{ q.label }}
            </button>
          </div>
        </section>
      </div>
    </div>

    <div v-else-if="loading" class="empty">正在读取总览…</div>
    <div v-else class="empty">读取总览失败，稍后重试</div>
  </div>
</template>

<style scoped>
.ov {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
}

/* 头部 */
.ov__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-4);
  flex-wrap: wrap;
}
.ov__crumb {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.ov__h1 {
  margin: 2px 0 0;
  font-size: var(--fs-2xl);
  font-weight: 700;
  letter-spacing: -0.02em;
  color: var(--l-text);
}
.ov__sub {
  margin: 6px 0 0;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.ov__vers {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: var(--sp-2);
}
.ov__ver {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 9px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  background: var(--l-surface);
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-pill);
}
.ov__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--l-primary);
}
.ov__acts {
  display: flex;
  gap: var(--sp-2);
}

/* 按钮 */
.btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: calc(var(--touch-target) - 10px);
  padding: 0 var(--sp-3);
  font-size: var(--fs-sm);
  color: var(--l-text);
  background: var(--l-surface);
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  cursor: pointer;
  white-space: nowrap;
}
.btn:hover {
  border-color: var(--l-primary);
  color: var(--l-primary);
}
.btn--pri {
  background: var(--l-primary);
  border-color: var(--l-primary);
  color: var(--l-on-primary);
}
.btn--pri:hover {
  color: var(--l-on-primary);
  filter: brightness(1.04);
}
.btn--sm {
  min-height: calc(var(--touch-target) - 16px);
  font-size: var(--fs-caption);
}
.link-btn {
  border: 0;
  background: none;
  padding: 0;
  font-size: var(--fs-caption);
  color: var(--l-primary);
  cursor: pointer;
}

/* 提醒条 */
.banner {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: 10px var(--sp-3);
  font-size: var(--fs-sm);
  color: var(--l-text);
  background: color-mix(in srgb, var(--l-amber, #f2c879) 16%, var(--l-surface));
  border: 1px solid color-mix(in srgb, var(--l-amber, #f2c879) 42%, var(--l-outline));
  border-radius: var(--radius-md);
}
.banner__txt {
  flex: 1;
  min-width: 0;
}

/* 栅格 */
.grid {
  display: grid;
  gap: var(--sp-3);
}
.g4 {
  grid-template-columns: repeat(4, minmax(0, 1fr));
}
.stack {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}

/* KPI 卡 */
.stat {
  display: flex;
  flex-direction: column;
  padding: var(--sp-3) var(--sp-4);
  background: var(--l-surface);
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.stat__label {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stat__num {
  margin-top: 2px;
  font-size: 21px;
  font-weight: 700;
  color: var(--l-text);
  font-variant-numeric: tabular-nums;
}
.stat__num s {
  margin-left: 4px;
  font-size: var(--fs-sm);
  font-weight: 500;
  color: var(--l-text-dim);
  text-decoration: none;
}
.stat__bar {
  margin-top: 8px;
}
.stat__foot {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}

/* 进度条 */
.progress {
  height: 6px;
  background: var(--l-surface-high);
  border-radius: var(--radius-pill);
  overflow: hidden;
}
.progress > i {
  display: block;
  height: 100%;
  background: var(--l-primary);
  border-radius: inherit;
}
.stat__bar .progress {
  height: 4px;
}

/* 卡片 */
.card {
  padding: var(--sp-4);
  background: var(--l-surface);
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.card__hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  margin-bottom: var(--sp-3);
}
.card__title {
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--l-text);
}
.card__hint,
.card__footline {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.card__footline {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.divider {
  height: 1px;
  margin: var(--sp-3) 0;
  background: var(--l-outline);
}

/* 存储库行 */
.lib {
  padding: 6px 0 10px;
}
.lib__top {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-bottom: 7px;
}
.lib__mount {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  flex: 0 0 28px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  font-weight: 700;
  color: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
}
.lib__main {
  min-width: 0;
  flex: 1;
}
.lib__name {
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-text);
}
.lib__path {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.lib__used {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
.lib__foot {
  display: flex;
  justify-content: space-between;
  gap: var(--sp-2);
  margin-top: 6px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}

/* 表格 */
.tbl {
  width: 100%;
  border-collapse: collapse;
}
.tbl td {
  padding: 8px 6px;
  border-bottom: 1px solid var(--l-outline);
  vertical-align: middle;
}
.tbl tr:last-child td {
  border-bottom: 0;
}
.tbl__ico {
  width: 34px;
}
.ico-box {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  color: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
}
.tbl__main {
  font-size: var(--fs-sm);
  color: var(--l-text);
}
.tbl__sub {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tbl__time {
  width: 110px;
  text-align: right;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}

/* 继续观看 */
.resume {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  width: 100%;
  padding: 7px 0;
  border: 0;
  background: none;
  text-align: left;
  cursor: pointer;
}
.resume__poster {
  position: relative;
  width: 92px;
  aspect-ratio: 16 / 10;
  flex: 0 0 92px;
  border-radius: var(--radius-sm);
  background: linear-gradient(135deg, #e8eefc, #dfe7fb);
  overflow: hidden;
}
.resume__poster > i {
  position: absolute;
  left: 0;
  bottom: 0;
  height: 3px;
  background: var(--l-primary);
}
.resume__main {
  min-width: 0;
}
.resume__name {
  display: block;
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.resume__meta {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}

/* 键值 */
.kv {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: 6px 0;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.kv b {
  color: var(--l-text);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

/* 趋势 */
.trend__hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.trend__svg {
  margin-top: 6px;
}
.trend__svg :deep(svg) {
  width: 100%;
  height: auto;
  display: block;
}

/* 告警 */
.alertrow {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 5px 0;
  font-size: var(--fs-caption);
  color: var(--l-text);
}
.alertrow__txt {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dot {
  width: 7px;
  height: 7px;
  flex: 0 0 7px;
  border-radius: 50%;
}
.dot--bad {
  background: var(--l-danger);
}
.dot--warn {
  background: var(--l-amber, #f2c879);
}

/* 快捷入口 */
.quick {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}
.quick__btn {
  min-height: calc(var(--touch-target) - 4px);
  font-size: var(--fs-caption);
  color: var(--l-text);
  background: var(--l-surface-high);
  border: 1px solid transparent;
  border-radius: var(--radius-md);
  cursor: pointer;
}
.quick__btn:hover {
  border-color: var(--l-primary);
  color: var(--l-primary);
}

/* 色调 */
.tone--ok {
  color: var(--l-success);
}
.tone--warn {
  color: var(--l-amber, #f2c879);
}
.tone--bad {
  color: var(--l-danger);
}
.tone--dim {
  color: var(--l-text-dim);
}

.empty {
  padding: var(--sp-3) 0;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  text-align: center;
}

/* 两栏 */
.ov__cols {
  display: grid;
  grid-template-columns: minmax(0, 1.55fr) minmax(0, 1fr);
  gap: var(--sp-3);
  align-items: start;
}

@media (max-width: 1180px) {
  .g4 {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .ov__cols {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 720px) {
  .g4 {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
