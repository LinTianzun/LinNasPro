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
import { getPhotoBackupDevices, type PhotoBackupDevice } from '@/api/modules/backup'
import { indexRefresh } from '@/api/modules/storage'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime } from '@/lib/format'
import LnIcon from '@/components/ui/LnIcon.vue'

const router = useRouter()

const data = ref<OverviewResp | null>(null)
const trend = ref<TrendResp | null>(null)
const disks = ref<DiskHealthResp | null>(null)
const resume = ref<PlaybackInfo[]>([])
const androidVersion = ref('')
const photoDevices = ref<PhotoBackupDevice[]>([])
const refreshingIndex = ref(false)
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
    getPhotoBackupDevices()
      .then((v) => (photoDevices.value = v.devices))
      .catch(() => (photoDevices.value = [])),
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

const online = computed(() => !!data.value)
const indexReady = computed(() => {
  const idx = data.value?.index
  return !!idx && !idx.scanning
})
const lastScanText = computed(() => fmtTime(data.value?.index?.lastScan ?? 0))

/** hero 环形:SVG 圆环,数值用 dasharray 控制,带渐变与圆角端点。 */
const RING_R = 50
const RING_C = 2 * Math.PI * RING_R
const ringGradId = 'ovring-grad'
const ringDash = computed(() => {
  const len = (Math.max(0, Math.min(100, usedPct.value)) / 100) * RING_C
  return `${len.toFixed(2)} ${RING_C.toFixed(2)}`
})
const usedText = computed(() => fmtSize(data.value?.totals.bytes ?? 0))
const totalText = computed(() => fmtSize((data.value?.totals.totalMB ?? 0) * 1024 * 1024))

/** 运行时长文案:不足 1 天显示小时。 */
const uptimeText = computed(() => {
  const sec = data.value?.system?.uptimeSec ?? 0
  if (sec <= 0) return '—'
  const days = Math.floor(sec / 86400)
  if (days >= 1) return `${days} 天`
  const hours = Math.floor(sec / 3600)
  return hours >= 1 ? `${hours} 小时` : `${Math.max(1, Math.floor(sec / 60))} 分钟`
})

const hostText = computed(() => (typeof window === 'undefined' ? '' : window.location.host))

/** 照片备份:7 天内有运行记录算正常。 */
const photoStat = computed(() => {
  const list = photoDevices.value
  const now = Date.now() / 1000
  const stale = list.filter((d) => !d.lastTs || now - d.lastTs > 7 * 86400)
  const ok = list.length - stale.length
  return {
    total: list.length,
    ok,
    names: list.slice(0, 3).map((d) => d.name || d.id),
    staleText: stale.length ? `${stale[0].name || stale[0].id} 已 ${Math.max(1, Math.floor((now - (stale[0].lastTs || 0)) / 86400))} 天未运行` : '',
  }
})

/** 4 张 KPI(对齐原型:服务端 / 存储空间 / 文件索引 / 照片备份)。 */
const kpiCards = computed(() => {
  const d = data.value
  const k = d?.kinds
  const idx = d?.index
  return [
    {
      key: 'server',
      icon: 'server',
      label: 'NAS 服务端',
      value: `运行中 ${uptimeText.value}`,
      subs: [
        { text: hostText.value, tone: '' },
        { text: '局域网', tone: '' },
        { text: indexReady.value ? '索引正常' : '索引进行中', tone: indexReady.value ? 'ok' : 'dim' },
      ],
      extra: '',
    },
    {
      key: 'space',
      icon: 'drive',
      label: '存储空间',
      value: usedText.value,
      subs: [
        { text: `可用 ${totalsRow.value.freeText}`, tone: '' },
        { text: trendDelta.value.text, tone: trendDelta.value.up ? 'dim' : 'ok' },
      ],
      extra: '',
    },
    {
      key: 'index',
      icon: 'search',
      label: '文件索引',
      value: (idx?.fileCount ?? d?.totals.files ?? 0).toLocaleString(),
      subs: [
        { text: `视频 ${(k?.video ?? 0).toLocaleString()}`, tone: '' },
        { text: `图片 ${(k?.image ?? 0).toLocaleString()}`, tone: '' },
        { text: `音频 ${(k?.audio ?? 0).toLocaleString()}`, tone: '' },
      ],
      extra: `上次扫描 ${lastScanText.value}`,
    },
    {
      key: 'photo',
      icon: 'smartphone',
      label: '照片备份',
      value: photoStat.value.total ? `${photoStat.value.ok} / ${photoStat.value.total} 台正常` : '未配置',
      subs: photoStat.value.names.length
        ? photoStat.value.names.map((n) => ({ text: n, tone: '' }))
        : [{ text: '在手机端开启相册备份后显示', tone: 'dim' }],
      extra: photoStat.value.staleText,
    },
  ]
})

/** 存储摘要:每个存储库一条(盘符徽标 + 进度 + 已用/可用)。 */
const libRows = computed(() =>
  libs.value.map((l) => {
    const total = l.totalMB > 0 ? l.totalMB * 1024 * 1024 : 0
    const used = Math.max(0, l.bytes)
    const pct = total > 0 ? Math.min(100, Math.round((used / total) * 100)) : 0
    const letter = (l.path.match(/^([A-Za-z]):/) || [])[1] || l.name.slice(0, 1)
    return {
      id: l.id,
      name: l.name,
      letter: letter.toUpperCase(),
      path: l.path,
      usedText: fmtSize(used),
      totalText: fmtSize(total),
      freeText: fmtSize((l.freeMB ?? 0) * 1024 * 1024),
      pct,
      warn: pct >= 90,
    }
  }),
)

const totalsRow = computed(() => {
  const t = data.value?.totals
  const total = (t?.totalMB ?? 0) * 1024 * 1024
  return {
    usedText: fmtSize(t?.bytes ?? 0),
    totalText: fmtSize(total),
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

const trendDelta = computed(() => {
  const t = trend.value?.total
  if (!t) return { text: '暂无采样', up: true }
  const pct = t.weekDeltaPct ?? 0
  const bytes = t.weekDeltaBytes ?? 0
  const sign = bytes >= 0 ? '+' : '-'
  return { text: `较上周 ${pct >= 0 ? '+' : ''}${pct.toFixed(1)}% · ${sign}${fmtSize(Math.abs(bytes))}`, up: bytes >= 0 }
})

/** 磁盘健康(英文枚举 → 中文)。 */
const diskRows = computed(() => {
  const d = disks.value
  if (!d || !d.supported) return []
  return d.disks.map((x) => {
    const raw = x.healthStatus || x.operationalStatus || ''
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

const diskSummaryText = computed(() => {
  if (!diskRows.value.length) return '未读取到磁盘信息'
  return diskRows.value.map((d) => `${d.drive.replace(/:$/, '')} 盘${d.state}`).join(' · ')
})

const activities = computed(() => (data.value?.recent ?? []).slice(0, 6))

/** 审计条目 -> 图标/标题(日志里只有 action 文本,这里按关键词映射)。 */
function feedIcon(a: { action: string; status: number }) {
  if (a.status >= 400) return 'alert'
  if (/登录|logout|login/i.test(a.action)) return 'key'
  if (/上传|upload/i.test(a.action)) return 'upload'
  if (/下载|download/i.test(a.action)) return 'download'
  if (/删除|delete/i.test(a.action)) return 'trash'
  if (/备份|backup/i.test(a.action)) return 'archive'
  if (/巡检|scan|index/i.test(a.action)) return 'search'
  if (/分享|share/i.test(a.action)) return 'link'
  return 'file'
}

function feedTone(a: { status: number }) {
  return a.status >= 400 ? 'ovfeed__ic--bad' : 'ovfeed__ic--ok'
}

const QUICK = [
  { to: '/browse', label: '文件管理', icon: 'folder' },
  { to: '/media', label: '媒体库', icon: 'image' },
  { to: '/space', label: '对话空间', icon: 'chat' },
  { to: '/vault', label: '保险箱', icon: 'lock' },
]

/** 立即刷新索引(admin):触发增量扫描后稍等片刻重载概览。 */
async function refreshIndexNow() {
  refreshingIndex.value = true
  try {
    await indexRefresh()
    toast('已提交索引刷新', 'ok')
    window.setTimeout(() => void refresh(), 1500)
  } catch (e) {
    toast(e instanceof Error ? e.message : '刷新索引失败', 'err')
  } finally {
    refreshingIndex.value = false
  }
}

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
        <svg class="ovring" viewBox="0 0 120 120" role="img" :aria-label="`已使用 ${usedPct}%`">
          <defs>
            <linearGradient :id="ringGradId" x1="0" y1="0" x2="1" y2="1">
              <stop offset="0%" stop-color="var(--l-primary)" />
              <stop offset="100%" stop-color="color-mix(in srgb, var(--l-primary) 45%, var(--l-amber))" />
            </linearGradient>
          </defs>
          <circle class="ovring__track" cx="60" cy="60" :r="RING_R" />
          <circle
            class="ovring__val"
            cx="60"
            cy="60"
            :r="RING_R"
            :stroke="`url(#${ringGradId})`"
            :stroke-dasharray="ringDash"
          />
        </svg>
        <div class="ovhero__donut-in">
          <b>{{ usedPct }}%</b>
          <small>已使用</small>
          <em>{{ usedText }} / {{ totalText }}</em>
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
      <!-- 4 张 KPI(对齐原型) -->
      <div class="ovk4">
        <section v-for="k in kpiCards" :key="k.key" class="ovk4__card">
          <div class="ovk4__lbl">
            <LnIcon :name="k.icon" :size="15" />
            <span>{{ k.label }}</span>
          </div>
          <div class="ovk4__val">{{ k.value }}</div>
          <div class="ovk4__sub">
            <template v-for="(sub, i) in k.subs" :key="i">
              <span :class="sub.tone ? 'tone--' + sub.tone : ''">{{ sub.text }}</span>
              <i v-if="i < k.subs.length - 1" class="ovk4__sep">·</i>
            </template>
          </div>
          <div v-if="k.extra" class="ovk4__extra">{{ k.extra }}</div>
        </section>
      </div>

      <div class="ovcols">
        <!-- 左列:存储摘要 + 最近活动 -->
        <div class="ovcols__main">
          <section class="ovcard">
            <div class="ovcard__hd">
              <b class="ovcard__title">存储摘要</b>
              <button class="ovcard__link" type="button" @click="go('/storage')">管理存储库 ›</button>
            </div>
            <div class="ovsum">
              <div v-for="l in libRows" :key="l.id" class="ovsum__row">
                <span class="ovsum__badge">{{ l.letter }}</span>
                <div class="ovsum__body">
                  <div class="ovsum__top">
                    <b>{{ l.name }}</b>
                    <span class="ovsum__amt">{{ l.usedText }} / {{ l.totalText }}</span>
                  </div>
                  <div class="progress">
                    <i
                      :style="{ width: l.pct + '%', background: l.warn ? 'var(--l-danger)' : 'var(--l-primary)' }"
                    />
                  </div>
                  <div class="ovsum__meta">
                    <span>已用 {{ l.pct }}%</span>
                    <span>可用 {{ l.freeText }}</span>
                    <button v-if="l.warn" class="ovsum__fix" type="button" @click="go('/storage')">建议清理</button>
                  </div>
                </div>
              </div>
              <div class="ovsum__row ovsum__row--total">
                <span class="ovsum__badge ovsum__badge--sum">Σ</span>
                <div class="ovsum__body">
                  <div class="ovsum__top">
                    <b>合计</b>
                    <span class="ovsum__amt">{{ totalsRow.usedText }} / {{ totalsRow.totalText }} · {{ totalsRow.pct }}%</span>
                  </div>
                  <div class="progress"><i :style="{ width: totalsRow.pct + '%' }" /></div>
                  <div class="ovsum__legend">
                    <span><i class="ovdot ovdot--amber" />非存储库 {{ otherUsedText }}</span>
                    <span><i class="ovdot ovdot--pri" />存储库 {{ libsUsedText }}</span>
                    <span><i class="ovdot ovdot--dim" />可用 {{ totalsRow.freeText }}</span>
                  </div>
                </div>
              </div>
            </div>
            <button class="ovsum__disk" type="button" @click="go('/storage')">
              <LnIcon name="drive" :size="15" />
              <span>磁盘健康：{{ diskSummaryText }}</span>
              <LnIcon name="right" :size="14" />
            </button>
          </section>

          <section class="ovcard">
            <div class="ovcard__hd">
              <b class="ovcard__title">最近活动</b>
              <button class="ovcard__link" type="button" @click="go('/audit')">审计日志 ›</button>
            </div>
            <div v-if="activities.length" class="ovfeed">
              <div v-for="a in activities" :key="`${a.time}-${a.user}-${a.action}`" class="ovfeed__row">
                <span class="ovfeed__ic" :class="feedTone(a)"><LnIcon :name="feedIcon(a)" :size="15" /></span>
                <div class="ovfeed__body">
                  <b>{{ a.user || '匿名' }} · {{ a.action }}</b>
                  <small>{{ a.target }}</small>
                </div>
                <span class="ovfeed__time">{{ fmtTime(a.time) }}</span>
              </div>
            </div>
            <div v-else class="ovempty">还没有操作记录</div>
          </section>
        </div>

        <!-- 右列:继续观看 + 媒体与内容统计 + 快捷入口 -->
        <div class="ovcols__side">
          <section class="ovcard">
            <div class="ovcard__hd">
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
              <b class="ovcard__title">媒体与内容统计</b>
              <span class="ovcard__meta" :class="indexReady ? 'tone--ok' : 'tone--dim'">
                {{ indexReady ? '索引就绪' : '索引进行中' }}
              </span>
            </div>
            <div class="ovmedia">
              <div v-for="m in mediaTiles" :key="m.label" class="ovmedia__tile">
                <b>{{ m.value }}</b>
                <small>{{ m.label }}</small>
              </div>
            </div>
            <div class="ovmedia__kv">
              <div><span>已索引文件</span><b>{{ (data.index?.fileCount ?? 0).toLocaleString() }}</b></div>
              <div><span>增量扫描</span><b>{{ lastScanText }}</b></div>
              <div><span>全量对账</span><b>{{ data.index?.refreshSeconds ? `每 ${data.index.refreshSeconds} 秒自动对账` : '未启用' }}</b></div>
            </div>
            <button class="ovmedia__refresh" type="button" :disabled="refreshingIndex" @click="refreshIndexNow">
              <LnIcon name="refresh" :size="15" />
              {{ refreshingIndex ? '正在刷新…' : '立即刷新索引' }}
            </button>
          </section>

          <section class="ovcard">
            <div class="ovcard__hd">
              <b class="ovcard__title">快捷入口</b>
            </div>
            <div class="ovquick">
              <button v-for="q in QUICK" :key="q.to" class="ovquick__tile" type="button" @click="go(q.to)">
                <span class="ovquick__ic"><LnIcon :name="q.icon" :size="17" /></span>
                <span class="ovquick__label">{{ q.label }}</span>
              </button>
            </div>
          </section>
        </div>
      </div>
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

/* ---------- 环形进度(SVG) ---------- */
.ovhero__ring {
  position: relative;
  width: 122px;
  height: 122px;
  flex: none;
  display: grid;
  place-items: center;
}
.ovring {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  transform: rotate(-90deg);
  overflow: visible;
}
.ovring__track {
  fill: none;
  stroke: color-mix(in srgb, var(--l-text) 13%, transparent);
  stroke-width: 10;
}
.ovring__val {
  fill: none;
  stroke-width: 10;
  stroke-linecap: round;
  filter: drop-shadow(0 3px 8px color-mix(in srgb, var(--l-primary) 35%, transparent));
  transition: stroke-dasharray 0.6s var(--ease);
}
.ovhero__donut-in {
  position: relative;
  display: grid;
  place-content: center;
  gap: 2px;
  text-align: center;
  color: var(--l-text);
}
.ovhero__donut-in b { font-size: 22px; font-weight: 700; line-height: 1; letter-spacing: -0.5px; }
.ovhero__donut-in small { font-size: 10px; opacity: 0.75; color: var(--l-text-dim); }
.ovhero__donut-in em { font-size: 10px; font-style: normal; color: var(--l-text-dim); opacity: 0.9; }

/* ---------- 4 张 KPI ---------- */
.ovk4 {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
}
.ovk4__card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: var(--sp-4);
  border-radius: var(--radius-lg);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  box-shadow: var(--card-shadow);
  min-width: 0;
}
.ovk4__lbl {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.ovk4__val {
  font-size: calc(var(--fs-xl) + 1px);
  font-weight: 700;
  line-height: 1.2;
  letter-spacing: -0.3px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.ovk4__sub {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.ovk4__sep { font-style: normal; opacity: 0.5; }
.ovk4__extra { font-size: var(--fs-xs); color: var(--l-danger); }

/* ---------- 两栏 ---------- */
.ovcols {
  display: grid;
  grid-template-columns: minmax(0, 1.62fr) minmax(0, 1fr);
  gap: var(--sp-3);
  align-items: start;
}
.ovcols { align-items: stretch; }
.ovcols__main,
.ovcols__side { display: flex; flex-direction: column; gap: var(--sp-3); min-width: 0; height: 100%; }
.ovcols__main > :last-child,
.ovcols__side > :last-child { flex: 1; }

/* ---------- 存储摘要 ---------- */
.ovsum { display: flex; flex-direction: column; gap: var(--sp-3); padding: var(--sp-4); }
.ovsum__row { display: flex; gap: var(--sp-3); align-items: flex-start; }
.ovsum__badge {
  width: 30px;
  height: 30px;
  flex: none;
  border-radius: 9px;
  display: grid;
  place-items: center;
  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
  color: var(--l-primary);
  font-size: var(--fs-sm);
  font-weight: 700;
}
.ovsum__badge--sum {
  background: var(--l-surface-high);
  color: var(--l-text-dim);
}
.ovsum__body { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6px; }
.ovsum__top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--sp-2);
  font-size: var(--fs-sm);
}
.ovsum__top b { font-weight: 600; }
.ovsum__amt { color: var(--l-text-dim); font-size: var(--fs-caption); font-variant-numeric: tabular-nums; }
.ovsum__meta {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.ovsum__fix {
  color: var(--l-danger);
  font-size: var(--fs-xs);
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  background: color-mix(in srgb, var(--l-danger) 12%, transparent);
}
.ovsum__row--total { border-top: var(--stroke) dashed var(--l-outline); padding-top: var(--sp-3); }
.ovsum__legend {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-3);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.ovdot {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  margin-right: 5px;
}
.ovdot--amber { background: var(--l-amber); }
.ovdot--pri { background: var(--l-primary); }
.ovdot--dim { background: color-mix(in srgb, var(--l-text-dim) 45%, transparent); }
.ovsum__disk {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  width: 100%;
  padding: 10px var(--sp-4);
  border-top: var(--stroke) solid var(--l-outline);
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  text-align: left;
}
.ovsum__disk span { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ovsum__disk:hover { color: var(--l-text); background: var(--l-surface-high); }

/* ---------- 最近活动(信息流) ---------- */
.ovfeed { display: flex; flex-direction: column; padding: var(--sp-2) var(--sp-4) var(--sp-3); }
.ovfeed__row {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: 9px 0;
  border-bottom: var(--stroke) solid color-mix(in srgb, var(--l-outline) 60%, transparent);
}
.ovfeed__row:last-child { border-bottom: 0; }
.ovfeed__ic {
  width: 30px;
  height: 30px;
  flex: none;
  border-radius: 9px;
  display: grid;
  place-items: center;
}
.ovfeed__ic--ok { background: color-mix(in srgb, var(--l-primary) 12%, transparent); color: var(--l-primary); }
.ovfeed__ic--bad { background: color-mix(in srgb, var(--l-danger) 14%, transparent); color: var(--l-danger); }
.ovfeed__body { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 1px; }
.ovfeed__body b { font-size: var(--fs-sm); font-weight: 600; }
.ovfeed__body small {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ovfeed__time { font-size: var(--fs-xs); color: var(--l-text-dim); flex: none; }

/* ---------- 媒体与内容统计 ---------- */
.ovmedia { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--sp-2); padding: var(--sp-4) var(--sp-4) var(--sp-2); }
.ovmedia__kv {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: var(--sp-2) var(--sp-4) var(--sp-3);
  border-top: var(--stroke) solid var(--l-outline);
}
.ovmedia__kv > div { display: flex; align-items: baseline; justify-content: space-between; gap: var(--sp-3); font-size: var(--fs-xs); color: var(--l-text-dim); }
.ovmedia__kv b { color: var(--l-text); font-size: var(--fs-xs); font-weight: 600; }
.ovmedia__refresh {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  width: calc(100% - var(--sp-4) * 2);
  margin: 0 var(--sp-4) var(--sp-4);
  min-height: calc(var(--touch-target) - 8px);
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
  color: var(--l-text);
  font-size: var(--fs-sm);
  font-weight: 600;
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.ovmedia__refresh:hover:not(:disabled) { border-color: var(--l-primary); color: var(--l-primary); }
.ovmedia__refresh:disabled { opacity: 0.6; cursor: default; }

/* 快捷入口改 4 列(对齐原型) */
.ovquick { grid-template-columns: repeat(2, minmax(0, 1fr)); }

@media (max-width: 1180px) {
  .ovk4 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .ovcols { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 720px) {
  .ovk4 { grid-template-columns: minmax(0, 1fr); }
  .ovmedia { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
