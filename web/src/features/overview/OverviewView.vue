<script setup lang="ts">
// 总览(视觉对齐原型 v4 首页):
//   「家庭云盘 · 运行中」hero(三端版本 + 存储库/设备/索引状态 + 已用环形)
//   → 告警条 → 4 张 KPI(NAS 服务端 / 存储空间 / 文件索引 / 照片备份)
//   → 两栏:左「存储摘要」+「最近活动」,右「继续观看」+「媒体与内容统计」+「快捷入口」
// 数据全部来自真实接口:GET /api/overview、/api/backup/devices、/api/playback/recent、/api/app/version。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { indexRefresh, overview, overviewFresh, type OverviewResp } from '@/api/modules/storage'
import { appVersion } from '@/api/modules/system'
import { getPhotoBackupDevices, type PhotoBackupDevice } from '@/api/modules/backup'
import { playbackRecent, type PlaybackInfo } from '@/api/modules/media'
import { toast } from '@/stores/toast'
import { useAppStore } from '@/stores/app'
import { fmtSize, fmtTime, fmtInt } from '@/lib/format'
import { fmtSpeed } from '@/lib/speedmeter'
import { resumeRowsOf } from './overviewResume'
import { MON_HIST, netScale, sparkArea, sparkLine } from './overviewMonitor'
import { recordMonitorSample } from './systemMonitorCache'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnCountUp from '@/components/ui/LnCountUp.vue'

const router = useRouter()
const app = useAppStore()

const data = ref<OverviewResp | null>(null)
const devices = ref<PhotoBackupDevice[]>([])
const resumed = ref<PlaybackInfo[]>([])
const androidVersion = ref('')
const refreshingIndex = ref(false)
const loading = ref(false)
/** 首屏拉取失败时展示重试块(不打断已渲染的部分) */
const loadError = ref('')

/** 构建期注入(见 vite.config.ts),避免页面里手写版本号。 */
const WEB_VERSION = __WEB_VERSION__

const RING_R = 50
const RING_C = 2 * Math.PI * RING_R

const WEEK_MS = 7 * 24 * 3600 * 1000

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    data.value = await overview()
    sampleMonitor()
  } catch (e) {
    const msg = e instanceof Error ? e.message : '读取总览失败'
    loadError.value = msg
    if (data.value) toast(msg, 'err')
  } finally {
    loading.value = false
  }
}

async function loadExtras() {
  await Promise.all([
    getPhotoBackupDevices()
      .then((v) => (devices.value = v.devices ?? []))
      .catch(() => (devices.value = [])),
    // 取 20 条再在本地筛(与 Android playbackRecent(20) 同量):只取 4 条时,
    // 隐藏目录里的条目会占满配额,过滤后常常只剩一两条,和手机端对不上。
    playbackRecent(20)
      .then((v) => (resumed.value = (v.items ?? []).filter((i) => i.duration > 0 && i.position > 0)))
      .catch(() => (resumed.value = [])),
    appVersion()
      .then((v) => (androidVersion.value = v.versionName))
      .catch(() => (androidVersion.value = '')),
  ])
}

async function refresh() {
  await Promise.all([load(), loadExtras()])
  toast('已刷新', 'ok')
}

let indexRefreshTimer = 0

async function refreshIndexNow() {
  if (refreshingIndex.value) return
  refreshingIndex.value = true
  try {
    await indexRefresh()
    toast('已提交索引刷新', 'ok')
    window.clearTimeout(indexRefreshTimer)
    indexRefreshTimer = window.setTimeout(() => void refresh(), 1200)
  } catch (e) {
    toast(e instanceof Error ? e.message : '刷新索引失败', 'err')
  } finally {
    refreshingIndex.value = false
  }
}

function go(to: string) {
  void router.push(to)
}

function openResume(item: PlaybackInfo) {
  const parts = item.vpath.split('/').filter(Boolean)
  const dir = '/' + parts.slice(0, Math.max(1, parts.length - 1)).join('/')
  const lib = parts[0] ?? ''
  void router.push({ path: '/browse', query: { lib, path: dir, play: item.vpath } })
}

// ---- 系统监控:5 秒轮询(服务端网络速率本身就是最近 5 秒均值,节奏对齐) ----
const SYS_POLL_MS = 5000
let sysTimer = 0

async function pollSystem() {
  if (document.visibilityState !== 'visible') return
  try {
    // 绕过 5 秒 TTL 缓存,否则网络速率可能拿到上一轮的值。
    data.value = await overviewFresh()
    sampleMonitor(true)
  } catch {
    /* 单次采样失败忽略,下一轮继续 */
  }
}

// ---- 回到页面时刷新续播与监控 ----
// 在另一个标签页 / 浏览器窗口看完视频再切回来时,页面不会重新挂载,
// 之前只在 onMounted 拉一次,表现为「继续观看没更新」。
let lastResumeSync = 0
function syncResume(force = false) {
  const now = Date.now()
  if (!force && now - lastResumeSync < 2000) return
  lastResumeSync = now
  void loadExtras()
  void pollSystem()
}
function onVisible() {
  if (document.visibilityState === 'visible') syncResume()
}
function onFocus() {
  syncResume()
}

onMounted(() => {
  lastResumeSync = Date.now()
  void load()
  void loadExtras()
  sysTimer = window.setInterval(() => void pollSystem(), SYS_POLL_MS)
  document.addEventListener('visibilitychange', onVisible)
  window.addEventListener('focus', onFocus)
})

onBeforeUnmount(() => {
  window.clearTimeout(indexRefreshTimer)
  window.clearInterval(sysTimer)
  document.removeEventListener('visibilitychange', onVisible)
  window.removeEventListener('focus', onFocus)
})

// ---- hero ----
const usedPct = computed(() => Math.round(data.value?.totals?.usedPct ?? 0))
const ringDash = computed(() => RING_C.toFixed(1) + ' ' + RING_C.toFixed(1))
const ringOffset = computed(() =>
  (RING_C * (1 - Math.max(0, Math.min(100, usedPct.value)) / 100)).toFixed(1),
)
const usedText = computed(() => {
  const t = data.value?.totals
  if (!t) return '—'
  return fmtSize((t.totalMB - t.freeMB) * 1024 * 1024)
})
const totalText = computed(() => fmtSize((data.value?.totals?.totalMB ?? 0) * 1024 * 1024))
const freeText = computed(() => fmtSize((data.value?.totals.freeMB ?? 0) * 1024 * 1024))
const verItems = computed(() => [
  { key: 'server', text: '服务端 ' + (data.value?.version ?? '—'), hint: '取自服务端 /api/health' },
  { key: 'web', text: 'Web 端 ' + WEB_VERSION, hint: '构建期注入的 web/package.json 版本' },
  {
    key: 'android',
    text: 'Android 端 ' + (androidVersion.value || '—'),
    hint: '取自已发布 APK(release/android-version.json),可能与 android/ 源码版本不同',
  },
])
const heroChips = computed(() => [
  // 服务端字段缺失时不能让 computed 抛错 —— 一次渲染异常会把整棵更新队列带崩。
  ((data.value?.libs ?? []).filter((l) => !l.offline).length) + ' 个存储库',
  (data.value?.devices?.count ?? 0) + ' 台设备在线',
  data.value?.index && !data.value.index.scanning ? '索引就绪' : '正在索引',
])

// ---- 告警 ----
const alerts = computed(() => (data.value?.alerts ?? []).filter((a) => !a.acked).slice(0, 2))

// ---- KPI:NAS 服务端 ----
const uptimeText = computed(() => {
  const s = data.value?.system?.uptimeSec ?? 0
  if (s <= 0) return '刚刚启动'
  const d = Math.floor(s / 86400)
  const h = Math.floor((s % 86400) / 3600)
  const m = Math.floor((s % 3600) / 60)
  if (d > 0) return d + ' 天 ' + h + ' 小时'
  if (h > 0) return h + ' 小时 ' + m + ' 分'
  if (m > 0) return m + ' 分钟'
  return '刚刚启动'
})
const hostText = computed(() => (typeof window === 'undefined' ? '' : window.location.host))
const indexScanText = computed(() => {
  const t = data.value?.index?.lastScan
  if (!t) return '尚未扫描'
  const step = data.value?.index?.refreshSeconds ?? 0
  return fmtTime(t) + (step > 0 ? ' · 对账每 ' + step + ' 秒' : '')
})

// ---- KPI:存储空间 ----
const barSegments = computed(() => {
  const t = data.value?.totals
  if (!t || t.totalMB <= 0) return []
  const libPct = ((data.value?.libs ?? []).reduce((s, l) => s + l.bytes, 0) / (t.totalMB * 1024 * 1024)) * 100
  const usedPctAll = t.usedPct
  return [
    { w: Math.max(0, Math.min(100, libPct)) },
    { w: Math.max(0, Math.min(100, usedPctAll - libPct)) },
  ]
})

// ---- KPI:文件索引 / 媒体统计 ----
const mediaTiles = computed(() => {
  const k = data.value?.kinds
  const video = k?.video ?? 0
  const image = k?.image ?? 0
  const audio = k?.audio ?? 0
  const other = k?.other ?? 0
  return [
    { key: 'video', icon: 'film', label: '视频', value: fmtInt(video) },
    { key: 'image', icon: 'image', label: '图片', value: fmtInt(image) },
    { key: 'audio', icon: 'music', label: '音频', value: fmtInt(audio) },
    { key: 'other', icon: 'file', label: '其他文件', value: fmtInt(other) },
    { key: 'dir', icon: 'folder', label: '文件夹', value: fmtInt(k?.dir ?? 0) },
    // 第六张:汇总前四类文件(不含文件夹),补齐 3×2 网格并给出一眼可见的总量
    { key: 'all', icon: 'list', label: '全部文件', value: fmtInt(video + image + audio + other) },
  ]
})
const indexRows = computed(() => {
  const d = data.value
  const step = d?.index?.refreshSeconds ?? 0
  return [
    { k: '已索引文件', v: fmtInt(d?.index?.fileCount ?? 0) },
    { k: '增量扫描', v: d?.index?.lastScan ? fmtTime(d.index.lastScan) : '—' },
    { k: '全量对账', v: step > 0 ? '每 ' + step + ' 秒' : '—' },
  ]
})
const kindRows = computed(() => [
  { key: 'video', icon: 'film', label: '视频', value: fmtInt(data.value?.kinds?.video ?? 0) },
  { key: 'image', icon: 'image', label: '图片', value: fmtInt(data.value?.kinds?.image ?? 0) },
  { key: 'audio', icon: 'music', label: '音频', value: fmtInt(data.value?.kinds?.audio ?? 0) },
])

// ---- KPI:照片备份 ----
// 展示名优先设备管理别名(与设备页一致),stale 判定取 ranAt/lastTs 较新者。
// ranAt 是最近一次成功备份(服务端 merge 后写入),lastTs 是最后一次上报;设备刚
// 备份过却因旧 lastTs 误报「未运行」是上一版的问题。
function devName(d: { alias?: string; name?: string; id: string }): string {
  return (d.alias || d.name || d.id.slice(0, 8)) ?? ''
}
function devActiveAt(d: { ranAt?: number; lastTs?: number }): number {
  return Math.max(d.ranAt ?? 0, d.lastTs ?? 0)
}
const backupStat = computed(() => {
  const list = devices.value ?? []
  const now = Date.now()
  const total = list.length
  const ok = list.filter((d) => devActiveAt(d) > 0 && now - devActiveAt(d) * 1000 < WEEK_MS).length
  const names = list.slice(0, 3).map((d) => devName(d)).join(' · ')
  const stale = list.find((d) => devActiveAt(d) > 0 && now - devActiveAt(d) * 1000 >= WEEK_MS)
  const staleText = stale
    ? devName(stale) + ' 已 ' + Math.floor((now - devActiveAt(stale) * 1000) / 86400000) + ' 天未运行'
    : ''
  return { total, ok, names, staleText, pct: total > 0 ? Math.round((ok / total) * 100) : 0 }
})

// ---- 存储摘要 ----
const libRows = computed(() =>
  (data.value?.libs ?? []).map((l) => {
    const pct = l.totalMB > 0 ? Math.round(((l.totalMB - l.freeMB) / l.totalMB) * 100) : 0
    return {
      id: l.id,
      name: l.name,
      letter: (l.name || '?').slice(0, 1).toUpperCase(),
      usedText: fmtSize((l.totalMB - l.freeMB) * 1024 * 1024),
      totalText: fmtSize(l.totalMB * 1024 * 1024),
      freeText: fmtSize(l.freeMB * 1024 * 1024),
      files: fmtInt(l.files),
      pct,
      warn: pct >= 90,
      offline: !!l.offline,
    }
  }),
)

// ---- 快捷入口 ----
const quickTiles = computed(() => {
  const d = data.value
  return [
    { to: '/browse', label: '文件管理', sub: fmtInt(d?.totals.files ?? 0) + ' 个', icon: 'folder' },
    { to: '/media', label: '媒体', sub: '照片/视频/音乐', icon: 'film' },
    { to: '/space', label: '对话空间', sub: (d?.shares.count ?? 0) > 0 ? '房内即时沟通' : '房内即时沟通', icon: 'chat' },
    { to: '/vault', label: '保险箱', sub: 'AES-256', icon: 'lock' },
    { to: '/storage', label: '存储空间', sub: ((d?.libs ?? []).length) + ' 个库', icon: 'drive' },
    { to: '/browse?scope=shares', label: '分享链接', sub: (d?.shares.count ?? 0) + ' 条有效', icon: 'link' },
    { to: '/browse?scope=trash', label: '回收站', sub: (d?.trash.count ?? 0) + ' 项', icon: 'trash' },
    { to: '/settings', label: '系统设置', sub: '用户/设备', icon: 'settings' },
  ]
})

// ---- 继续观看 ----
// 筛选/排序/格式化都在 overviewResume.ts(纯函数,单测覆盖),这里只喂数据。
const resumeRows = computed(() => resumeRowsOf(resumed.value, 3))

// ---- 系统监控 ----
// 口径说明:cpuPct 是服务端按 goroutine 调度密度估算的活跃度(不是整机 CPU),
// memPct 是 Go 堆 Alloc/HeapSys 占比(不是整机内存),网络是进程实际收发的最近 5 秒均值。
// 硬盘温度 / 转速 / SMART 服务端没有数据源,不在这里编造。
const SPARK_VB = '0 0 100 40'
const sys = computed(() => data.value?.system ?? null)
// 时序采样:每 5 秒轮询追加一个点,保留最近 2 分钟(24 点)。只搬真实值,不做随机抖动。
const histCpu = ref<number[]>([])
const histMem = ref<number[]>([])
const histUp = ref<number[]>([])
const histDown = ref<number[]>([])
function sampleMonitor(force = false) {
  // 与存储概览共用采样历史:重新进入页面先恢复已有曲线,
  // 只有间隔到期或显式刷新才追加新点,不再每次从空数组「采样中」开始。
  const h = recordMonitorSample(data.value?.system, { force })
  histCpu.value = h.cpu.slice(-MON_HIST)
  histMem.value = h.mem.slice(-MON_HIST)
  histUp.value = h.up.slice(-MON_HIST)
  histDown.value = h.down.slice(-MON_HIST)
}
const monBars = computed(() => {
  const s = sys.value
  const cpu = Math.max(0, Math.min(100, s?.cpuPct ?? 0))
  const mem = Math.max(0, Math.min(100, s?.memPct ?? 0))
  return [
    {
      key: 'cpu',
      icon: 'chart',
      label: '服务进程负载',
      value: s ? Math.round(cpu) + '%' : '—',
      pct: cpu,
      high: cpu >= 85,
      sub: s ? (s.numCpu > 0 ? s.numCpu + ' 核 · 调度密度估算' : '调度密度估算') : '等待采样',
      line: sparkLine(histCpu.value),
      area: sparkArea(histCpu.value),
    },
    {
      key: 'mem',
      icon: 'server',
      label: '服务进程内存',
      value: s ? Math.round(mem) + '%' : '—',
      pct: mem,
      high: mem >= 85,
      sub: s ? fmtSize(s.memAlloc) + ' / ' + fmtSize(s.memHeapSys) + ' 堆' : '等待采样',
      line: sparkLine(histMem.value),
      area: sparkArea(histMem.value),
    },
  ]
})
const netUp = computed(() => fmtSpeed(sys.value?.upBps ?? 0))
const netDown = computed(() => fmtSpeed(sys.value?.downBps ?? 0))
const netMax = computed(() => netScale(histUp.value, histDown.value))
const netUpLine = computed(() => sparkLine(histUp.value, netMax.value))
const netDownLine = computed(() => sparkLine(histDown.value, netMax.value))
const netDownArea = computed(() => sparkArea(histDown.value, netMax.value))
/** 监控卡底部的运行指标条(补足卡片信息密度,不再只有一行 goroutine)。 */
const monStats = computed(() => {
  const s = sys.value
  const active = data.value?.uploads?.active ?? 0
  return [
    { key: 'goroutine', label: 'Goroutines', value: s ? fmtInt(s.goroutine) : '—', hot: false },
    { key: 'gc', label: 'GC 次数', value: s ? fmtInt(s.gcCount ?? 0) : '—', hot: false },
    { key: 'uptime', label: '运行时长', value: s ? uptimeText.value : '—', hot: false },
    { key: 'uploads', label: '活跃上传', value: fmtInt(active), hot: active > 0 },
  ]
})

// ---- 最近活动 ----
// 接口最多给 12 条;超出卡片高度时在卡片内部滚动(不再截到 6 条丢掉新记录)。
const activities = computed(() => (data.value?.recent ?? []).slice(0, 12))
const ACT_TONE_CLS = ['tone-blue', 'tone-green', 'tone-amber', 'tone-rose', 'tone-teal']
function actToneCls(index: number): string {
  return ACT_TONE_CLS[index % ACT_TONE_CLS.length] ?? 'tone-blue'
}
/** 按动作挑一个图标,让列表一眼能扫出「谁做了什么」。 */
function actIcon(action: string): string {
  const a = action || ''
  if (a.includes('上传') || a.includes('导入')) return 'upload'
  if (a.includes('下传') || a.includes('下载')) return 'download'
  if (a.includes('删除') || a.includes('清空')) return 'trash'
  if (a.includes('重命名') || a.includes('修改') || a.includes('编辑')) return 'edit'
  if (a.includes('移动') || a.includes('复制')) return 'move'
  if (a.includes('新建') || a.includes('创建')) return 'folder'
  if (a.includes('分享')) return 'link'
  if (a.includes('登录') || a.includes('退出')) return 'user'
  if (a.includes('设置') || a.includes('配置')) return 'settings'
  return 'list'
}
/** 最近活动用「刚刚 / N 分钟前」更好读;超过 1 天退回日期时间。 */
function actAgo(sec: number): string {
  const now = Math.floor(Date.now() / 1000)
  const d = Math.max(0, now - sec)
  if (d < 60) return '刚刚'
  if (d < 3600) return `${Math.floor(d / 60)} 分钟前`
  if (d < 86400) return `${Math.floor(d / 3600)} 小时前`
  return fmtTime(sec)
}

/** 最近活动目标:把虚拟路径 /libN/... 或 /api/... 原始串转成人类可读文案。 */
function actTargetText(target: string): string {
  if (!target) return ''
  // 虚拟路径:/lib2/xxx/yyy → 去库前缀,保留相对路径
  const lib = target.match(/^\/lib\d+\/(.+)$/)
  if (lib) return lib[1]
  // 其它 /api/... 等原始接口串:只留末段,避免一长串路径刷屏
  const parts = target.split('/').filter(Boolean)
  return parts.length ? parts[parts.length - 1] : target
}
</script>

<template>
  <div class="ov">
    <LnErrorState v-if="loadError && !data" :hint="loadError" :busy="loading" @retry="refresh" />
    <header class="ov__head">
      <div class="ov__headmain">
        <h1 class="ov__h1">总览</h1>
        <p class="ov__sub">家庭云盘的实时状态、存储用量与最近动作</p>
      </div>
      <button class="ov__refresh" type="button" :disabled="loading" title="刷新" @click="refresh()">
        <LnIcon name="refresh" :size="16" />
      </button>
    </header>

    <!-- hero -->
    <section class="ovhero">
      <div class="ovhero__main">
        <div class="ovhero__led"><i class="ovhero__dot ln-breathe" />家庭云盘 · 运行中</div>
        <h2 class="ovhero__title" data-testid="hero-title">{{ app.serverName }}</h2>
        <p class="ovhero__sub">所有文件都保存在你自己的硬盘上，局域网内随时访问。</p>
        <p class="ovhero__verline">
          <span
            v-for="v in verItems"
            :key="v.key"
            class="ovhero__ver"
            :title="v.hint"
            :data-testid="'hero-ver-' + v.key"
          >{{ v.text }}</span>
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
          <div class="ovring__c"><b>{{ usedPct }}%</b><small class="ovring__hint">已使用</small></div>
        </div>
      </div>
    </section>

    <!-- 告警 -->
    <div v-for="a in alerts" :key="a.text" class="ovalert">
      <LnIcon name="alert" :size="15" />
      <span>{{ a.text }}</span>
    </div>

    <!-- 4 张 KPI -->
    <section class="ovk4">
      <article class="ovk">
        <header class="ovk__hd"><span class="ovk__dot ln-breathe" /><span class="ovk__lbl">NAS 服务端</span></header>
        <div class="ovk__val ovk__val--ok">运行中 <small>· {{ uptimeText }}</small></div>
        <div class="ovk__foot">{{ hostText }} · 局域网</div>
        <div class="ovk__foot ovk__foot--ok">
          <LnIcon name="check" :size="12" /> 索引正常 · {{ indexScanText }}
        </div>
      </article>

      <article class="ovk">
        <header class="ovk__hd"><span class="ovk__lbl">存储空间</span></header>
        <div class="ovk__val ovk__val--accent">{{ usedText }} <small>/ {{ totalText }}</small></div>
        <div class="ovk__bar">
          <i v-for="(s, i) in barSegments" :key="i" class="ovk__bar-seg" :class="`ovk__bar-seg--${i}`" :style="{ width: s.w + '%' }" />
        </div>
        <div class="ovk__foot">可用 {{ freeText }} · 已用 {{ usedPct }}%</div>
      </article>

      <article class="ovk">
        <header class="ovk__hd"><span class="ovk__lbl">文件索引</span></header>
        <div class="ovk__val ovk__val--amber"><LnCountUp :value="data?.index?.fileCount ?? 0" /></div>
        <div class="ovk__kinds">
          <span v-for="k in kindRows" :key="k.key" class="ovk__kind">
            <LnIcon :name="k.icon" :size="12" /> {{ k.value }}
          </span>
        </div>
        <div class="ovk__foot">上次扫描 {{ indexScanText }}</div>
      </article>

      <article class="ovk">
        <header class="ovk__hd"><span class="ovk__lbl">照片备份</span></header>
        <div class="ovk__val" :class="backupStat.staleText ? 'ovk__val--danger' : ''">
          <template v-if="backupStat.total">{{ backupStat.ok }} <small>/ {{ backupStat.total }} 台正常</small></template>
          <template v-else>未启用</template>
        </div>
        <div v-if="backupStat.total" class="ovk__bar">
          <i :style="{ width: backupStat.pct + '%', background: 'var(--l-success)' }" />
        </div>
        <div class="ovk__foot">
          {{ backupStat.total ? backupStat.names || '暂无设备' : '在手机端开启相册备份后显示' }}
        </div>
        <div v-if="backupStat.staleText" class="ovk__foot ovk__foot--warn">
          <LnIcon name="alert" :size="12" /> {{ backupStat.staleText }}
        </div>
      </article>
    </section>

    <!-- 两栏 -->
    <section class="ovcols">
      <div class="ovcol">
        <article class="ovpanel">
          <header class="ovpanel__hd">
            <span class="ovpanel__ic"><LnIcon name="drive" :size="15" /></span>
            <h3>存储摘要</h3>
            <LnBtn variant="ghost" size="sm" class="ovpanel__link" @click="go('/storage')">管理存储库 →</LnBtn>
          </header>
          <div class="ovpanel__bd">
            <div v-for="l in libRows" :key="l.id" class="ovlib" :class="{ 'ovlib--warn': l.warn, 'ovlib--off': l.offline }">
              <span class="ovlib__ic">{{ l.letter }}</span>
              <div class="ovlib__body">
                <div class="ovlib__top">
                  <span class="ovlib__nm">{{ l.name }}</span>
                  <span v-if="l.warn" class="ovlib__badge">空间告警</span>
                  <span v-if="l.offline" class="ovlib__badge ovlib__badge--off">离线</span>
                  <span class="ovlib__amt">{{ l.usedText }} / {{ l.totalText }}</span>
                </div>
                <div class="ovlib__bar"><i :style="{ width: Math.min(100, l.pct) + '%' }" /></div>
                <div class="ovlib__foot" :class="{ 'ovlib__foot--warn': l.warn }">
                  <span>已用 {{ l.pct }}% · {{ l.files }} 个文件</span>
                  <span>可用 {{ l.freeText }}</span>
                </div>
              </div>
            </div>
            <LnEmptyState
              v-if="!libRows.length"
              compact
              icon="drive"
              title="还没有存储库"
              hint="去「存储空间」添加一个目录,文件与媒体都从这里来。"
            />
          </div>
        </article>

        <article class="ovpanel" data-testid="ov-card-monitor">
          <header class="ovpanel__hd">
            <span class="ovpanel__ic"><LnIcon name="monitor" :size="15" /></span>
            <h3>系统监控</h3>
            <span class="ovpanel__meta">每 5 秒刷新</span>
          </header>
          <div class="ovpanel__bd ovpanel__bd--monitor">
            <div class="ovmon">
              <div v-for="m in monBars" :key="m.key" class="ovmon__cell" :class="{ 'ovmon__cell--high': m.high }">
                <div class="ovmon__top">
                  <span class="ovmon__lbl">
                    <span class="ovmon__ic" :class="`ovmon__ic--${m.key}`"><LnIcon :name="m.icon" :size="12" /></span>
                    {{ m.label }}
                  </span>
                  <span class="ovmon__val" :class="[`ovmon__val--${m.key}`, { 'ovmon__val--high': m.high }]">{{ m.value }}</span>
                </div>
                <div class="ovmon__chart">
                  <svg v-if="m.line" :viewBox="SPARK_VB" preserveAspectRatio="none" class="ovmon__spark" aria-hidden="true">
                    <path class="ovmon__area" :class="`ovmon__area--${m.key}`" :d="m.area" />
                    <path class="ovmon__line" :class="[`ovmon__line--${m.key}`, { 'ovmon__line--high': m.high }]" :d="m.line" />
                  </svg>
                  <span v-else class="ovmon__wait">采样中…</span>
                </div>
                <div class="ovmon__bar"><i :class="[`ovmon__bar--${m.key}`, { 'ovmon__bar--high': m.high }]" :style="{ width: m.pct + '%' }" /></div>
                <div class="ovmon__sub">{{ m.sub }}</div>
              </div>
              <div class="ovmon__cell ovmon__cell--net">
                <div class="ovmon__top">
                  <span class="ovmon__lbl">
                    <span class="ovmon__ic ovmon__ic--net"><LnIcon name="wifi" :size="12" /></span>
                    实时网络
                  </span>
                  <span class="ovmon__live"><i class="ln-breathe" />实时</span>
                </div>
                <div class="ovmon__chart">
                  <svg v-if="netDownLine" :viewBox="SPARK_VB" preserveAspectRatio="none" class="ovmon__spark" aria-hidden="true">
                    <path class="ovmon__area ovmon__area--net" :d="netDownArea" />
                    <path class="ovmon__line ovmon__line--up" :d="netUpLine" />
                    <path class="ovmon__line ovmon__line--down" :d="netDownLine" />
                  </svg>
                  <span v-else class="ovmon__wait">采样中…</span>
                </div>
                <div class="ovmon__net">
                  <span class="ovmon__net-item ovmon__net-item--up">
                    <LnIcon name="upload" :size="12" />{{ netUp }}
                  </span>
                  <span class="ovmon__net-item ovmon__net-item--down">
                    <LnIcon name="download" :size="12" />{{ netDown }}
                  </span>
                </div>
                <div class="ovmon__sub">最近 5 秒均值 · 上行 / 下行</div>
              </div>
            </div>
            <div class="ovmon__stats">
              <div v-for="st in monStats" :key="st.key" class="ovmon__stat">
                <span class="ovmon__stat-k">{{ st.label }}</span>
                <span class="ovmon__stat-v" :class="{ 'ovmon__stat-v--hot': st.hot }">{{ st.value }}</span>
              </div>
            </div>
          </div>
        </article>

        <article class="ovpanel ovpanel--activity" data-testid="ov-card-activity">
          <header class="ovpanel__hd">
            <span class="ovpanel__ic"><LnIcon name="list" :size="15" /></span>
            <h3>最近活动</h3>
            <LnBtn variant="ghost" size="sm" class="ovpanel__link" @click="go('/audit')">审计日志 →</LnBtn>
          </header>
          <div class="ovpanel__bd ovpanel__bd--scroll">
            <div v-for="(a, i) in activities" :key="a.time + a.action" class="ovact">
              <span class="ovact__ic" :class="actToneCls(i)">
                <LnIcon :name="actIcon(a.action)" :size="14" />
              </span>
              <span class="ovact__body">
                <span class="ovact__txt">
                  <b>{{ a.user }}</b> {{ a.action }}<template v-if="a.target"> · <code class="ovact__tg" :title="a.target">{{ actTargetText(a.target) }}</code></template>
                </span>
              </span>
              <span class="ovact__time" :title="fmtTime(a.time)">{{ actAgo(a.time) }}</span>
            </div>
            <LnEmptyState v-if="!activities.length" compact icon="list" title="暂无活动记录" hint="上传、移动、删除等操作会记录在这里。" />
          </div>
        </article>

      </div>

      <div class="ovcol">
        <article class="ovpanel" data-testid="ov-card-resume">
          <header class="ovpanel__hd">
            <span class="ovpanel__ic"><LnIcon name="play" :size="15" /></span>
            <h3>继续观看</h3>
            <span class="ovpanel__meta">跨设备续播</span>
          </header>
          <div class="ovpanel__bd">
            <button
              v-for="r in resumeRows"
              :key="r.vpath"
              class="ovresume"
              type="button"
              :data-testid="'ov-resume-' + r.name"
              :title="r.vpath"
              @click="openResume(r.item)"
            >
              <span class="ovresume__cv" :data-kind="r.kind"><LnIcon :name="r.icon" :size="16" /></span>
              <span class="ovresume__tx">
                <span class="ovresume__nm">{{ r.name }}</span>
                <span class="ovresume__sub">还剩 {{ r.left }} · 已看 {{ r.pct }}%</span>
                <span class="ovresume__bar"><i :style="{ width: r.pct + '%' }" /></span>
              </span>
            </button>
            <LnEmptyState
              v-if="!resumeRows.length"
              compact
              icon="play"
              title="暂无续播记录"
              hint="在 Web 或手机播放视频后,进度会同步到这里。"
              data-testid="ov-resume-empty"
            />
          </div>
        </article>

        <article class="ovpanel" data-testid="ov-card-quick">
          <header class="ovpanel__hd">
            <span class="ovpanel__ic"><LnIcon name="grid" :size="15" /></span>
            <h3>快捷入口</h3>
          </header>
          <div class="ovpanel__bd">
            <div class="ovquick">
              <button v-for="q in quickTiles" :key="q.to" class="ovquick__t" type="button" @click="go(q.to)">
                <span class="ovquick__ic"><LnIcon :name="q.icon" :size="15" /></span>
                <span class="ovquick__l">{{ q.label }}</span>
                <span class="ovquick__s">{{ q.sub }}</span>
              </button>
            </div>
          </div>
        </article>

        <article class="ovpanel">
          <header class="ovpanel__hd">
            <span class="ovpanel__ic"><LnIcon name="image" :size="15" /></span>
            <h3>媒体与内容统计</h3>
            <span class="ovpanel__meta">索引快照</span>
          </header>
          <div class="ovpanel__bd">
            <div class="ovtiles">
              <div v-for="t in mediaTiles" :key="t.key" class="ovtile" :class="{ 'ovtile--total': t.key === 'all' }">
                <span class="ovtile__ic"><LnIcon :name="t.icon" :size="13" /></span>
                <span class="ovtile__v">{{ t.value }}</span>
                <span class="ovtile__l">{{ t.label }}</span>
              </div>
            </div>
            <div class="ovkv">
              <div v-for="r in indexRows" :key="r.k" class="ovkv__row">
                <span class="ovkv__k">{{ r.k }}</span>
                <span class="ovkv__v">{{ r.v }}</span>
              </div>
            </div>
            <button class="ovpanel__act" type="button" :disabled="refreshingIndex" @click="refreshIndexNow()">
              <LnIcon name="refresh" :size="13" />
              {{ refreshingIndex ? '刷新中…' : '立即刷新索引' }}
            </button>
          </div>
        </article>
      </div>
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
.ov__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-bottom: var(--sp-1);
}
.ov__h1 {
  margin: 0;
  font-size: var(--fs-2xl);
  font-weight: 700;
  letter-spacing: -0.01em;
  color: var(--l-text);
}
.ov__sub {
  margin: 5px 0 0;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.ov__refresh {
  display: grid;
  place-items: center;
  flex: none;
  width: var(--touch-target);
  height: var(--touch-target);
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text-dim);
  cursor: pointer;
  transition: color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease),
    background var(--dur-fast) var(--ease);
}
.ov__refresh:hover {
  color: var(--l-primary);
  border-color: var(--l-outline); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline));
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface));
}
.ov__refresh:disabled { opacity: 0.55; cursor: default; }

.ovhero {
  position: relative;
  display: flex;
  align-items: center;
  gap: var(--sp-6);
  padding: var(--sp-6) var(--sp-7);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
  color: var(--l-text);
  background: linear-gradient(135deg, #0d1a26, #122a3d 48%, #0b141d);
  background: linear-gradient(
    135deg,
    color-mix(in srgb, var(--l-primary) 26%, var(--l-ink)),
    color-mix(in srgb, var(--l-primary) 40%, var(--l-ink)) 48%,
    color-mix(in srgb, var(--l-primary) 18%, var(--l-ink))
  );
  box-shadow: var(--sh-2);
}
/* 细网格纹理:纯 CSS 两层线性渐变交叉,无图片依赖;遮罩让纹理只在左侧显现 */
.ovhero::before {
  content: '';
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(to right, rgb(255 255 255 / 6%) 1px, transparent 1px),
    linear-gradient(to bottom, rgb(255 255 255 / 6%) 1px, transparent 1px);
  background-size: 32px 32px;
  -webkit-mask-image: linear-gradient(to right, #000 0%, transparent 72%);
  mask-image: linear-gradient(to right, #000 0%, transparent 72%);
  pointer-events: none;
}
.ovhero::after {
  content: '';
  position: absolute;
  inset: 0;
  background: radial-gradient(circle at 80% 28%, rgb(110 168 254 / 0.42), transparent 56%);
  background: radial-gradient(circle at 80% 28%, color-mix(in srgb, var(--l-primary) 42%, transparent), transparent 56%);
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
  color: var(--l-text);
  color: color-mix(in srgb, var(--l-text) 72%, transparent);
}
.ovhero__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--l-mint);
  box-shadow: var(--sh-ring-mint);
}
.ovhero__title {
  margin: 8px 0 4px;
  font-size: var(--fs-display);
  font-weight: var(--fw-bold);
  letter-spacing: -0.02em;
  line-height: 1.15;
}
.ovhero__sub {
  margin: 0;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  color: color-mix(in srgb, var(--l-text) 66%, transparent);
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
  font-size: var(--fs-xs);
  color: var(--l-text);
  color: color-mix(in srgb, var(--l-text) 78%, transparent);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-text) 8%, transparent);
  border: 1px solid var(--l-outline);
  border: 1px solid color-mix(in srgb, var(--l-text) 12%, transparent);
}
.ovhero__verlink {
  padding: 3px 4px;
  border: 0;
  background: none;
  font-size: var(--fs-xs);
  color: var(--l-mint);
  cursor: pointer;
}
.ovhero__chip {
  padding: 3px 9px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  color: var(--l-text);
  color: color-mix(in srgb, var(--l-text) 86%, transparent);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-text) 10%, transparent);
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
  stroke: var(--l-outline);
  stroke: color-mix(in srgb, var(--l-text) 14%, transparent);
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
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 1px;
}
.ovring__hint {
  font-size: var(--fs-xs);
  letter-spacing: 0.04em;
  color: var(--l-text-dim);
  color: color-mix(in srgb, var(--l-text) 58%, transparent);
}
.ovring__c b {
  font-size: var(--fs-2xl);
  font-weight: 700;
  color: var(--l-text);
}

/* ---- 告警 ---- */
.ovalert {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px var(--sp-4);
  border-radius: var(--radius-md);
  border: 1px solid var(--l-outline);
  border: 1px solid color-mix(in srgb, #f59e0b 40%, var(--l-outline));
  background: var(--l-surface);
  background: color-mix(in srgb, #f59e0b 10%, var(--l-surface));
  color: var(--l-text);
  font-size: var(--fs-caption);
}

/* ---- 4 张 KPI ---- */
.ovk4 {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
}
.ovk {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: var(--sp-4);
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  box-shadow: var(--card-shadow);
  min-width: 0;
  transition: border-color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease),
    transform var(--dur-fast) var(--ease);
}
/* 卡片悬停统一:描边变主色 + 底色轻微提亮 + 上浮 2px(不加发光阴影,见 AGENTS 悬停约定) */
.ovk:hover {
  border-color: var(--l-outline);
  border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline));
  transform: translateY(-2px);
}
.ovk__hd {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.ovk__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--l-success);
  box-shadow: var(--sh-ring-success);
}
.ovk__lbl {
  font-weight: 500;
}
.ovk__val {
  font-size: var(--fs-xl);
  font-weight: 700;
  letter-spacing: -0.01em;
  line-height: 1.2;
}
.ovk__val small {
  font-size: var(--fs-caption);
  font-weight: 500;
  color: var(--l-text-dim);
}
/* KPI 数值语义色(全部走主题 token,跟随 10 套主题):
   运行中=绿(success)、存储用量=主色(primary)、索引数=琥珀(amber)、备份过期=红(danger)。
   注意 --l-mint 在默认深色主题与 --l-success 同值(#79E2B6),所以不拿它当第四种颜色。 */
.ovk__val--ok { color: var(--l-success); }
.ovk__val--accent { color: var(--l-primary); }
.ovk__val--amber { color: var(--l-amber); }
.ovk__val--danger { color: var(--l-danger); }
.ovk__bar {
  display: flex;
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-text-dim) 16%, transparent);
  overflow: hidden;
  margin: 2px 0;
}
.ovk__bar > i {
  display: block;
  height: 100%;
  background: var(--l-primary);
  transition: width 0.4s var(--ease);
}
.ovk__bar-seg--1 {
  background: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 45%, var(--l-ink));
}
.ovk__kinds {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.ovk__kind {
  display: inline-flex;
  align-items: center;
  gap: 3px;
}
.ovk__foot {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  min-height: 16px;
}
.ovk__foot--ok {
  color: var(--l-success);
}
.ovk__foot--warn {
  color: #d97706;
}
.ovk__act {
  margin-left: auto;
  padding: 2px 8px;
  border: 1px solid var(--l-outline); /* fallback: color-mix 不支持时 */
  border: 1px solid color-mix(in srgb, var(--l-primary) 36%, var(--l-outline));
  border-radius: var(--radius-pill);
  background: none;
  color: var(--l-primary);
  font-size: var(--fs-xs);
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
}
.ovk__act:hover {
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
}
.ovk__act:disabled {
  opacity: 0.6;
  cursor: default;
}

/* ---- 两栏 ---- */
.ovcols {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: var(--sp-4);
  align-items: stretch;
}
.ovcol {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  min-width: 0;
}
/* 两列等高:每列最后一张卡补满剩余高度(原型里就是 flex:1) */
.ovcol > .ovpanel:last-child {
  flex: 1;
}
/* 支持 subgrid 时:两列共享 3 条行轨,同排卡片顶部对齐且等高(底部自然也对齐)。
   不支持时退回上面的 flex 方案:两列总高一致、底部对齐。 */
@supports (grid-template-rows: subgrid) {
  .ovcol {
    display: grid;
    grid-template-rows: subgrid;
    grid-row: span 3;
  }
  .ovcol > .ovpanel:last-child {
    flex: none;
  }
  /* 最近活动:行高由同排的「媒体与内容统计」决定,自身不参与行高计算(contain:size),
     再靠网格拉伸吃满该行、列表在卡片内部滚动 —— 不把整行撑高,也不留空白。 */
  .ovpanel--activity {
    contain: size;
  }
}
.ovpanel {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  box-shadow: var(--card-shadow);
  overflow: hidden;
  min-width: 0;
  transition: border-color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease),
    transform var(--dur-fast) var(--ease);
}
.ovpanel:hover {
  border-color: var(--l-outline);
  border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline));
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 3%, var(--l-surface));
  transform: translateY(-2px);
}
.ovpanel__hd {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: var(--sp-3) var(--sp-4);
  border-bottom: 1px solid var(--l-outline);
}
.ovpanel__hd h3 {
  margin: 0;
  font-size: var(--fs-md);
  font-weight: 600;
}
.ovpanel__ic {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: var(--radius-sm);
  color: var(--l-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
}
.ovpanel__meta {
  margin-left: auto;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.ovpanel__link { margin-left: auto; }
.ovpanel__bd {
  padding: var(--sp-3) var(--sp-4) var(--sp-4);
}
/* 最近活动:列表区撑满卡片剩余高度(与右列末卡等高),条数多时在卡片内部滚动。
   之前写死 max-height 会把卡片撑开却留下大片空白 —— 用 flex:1 + min-height:0 让
   滚动区跟着卡片高度走,条数少时也不会空出一截。 */
.ovpanel__bd--scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
  scrollbar-color: var(--l-outline) transparent;
  scrollbar-color: color-mix(in srgb, var(--l-text-dim) 42%, transparent) transparent;
}
.ovpanel__bd--scroll::-webkit-scrollbar {
  width: 6px;
}
.ovpanel__bd--scroll::-webkit-scrollbar-track {
  background: transparent;
}
.ovpanel__bd--scroll::-webkit-scrollbar-thumb {
  border-radius: var(--radius-pill);
  background: var(--l-outline);
  background: color-mix(in srgb, var(--l-text-dim) 34%, transparent);
}
.ovpanel__bd--scroll::-webkit-scrollbar-thumb:hover {
  background: var(--l-text-dim);
  background: color-mix(in srgb, var(--l-text-dim) 55%, transparent);
}

/* 系统监控 */
/* 监控卡被同行卡片拉高时:三格跟着撑满,折线区域自动长高填满空间,不留大片空白 */
.ovpanel__bd--monitor {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}
.ovmon {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--sp-3);
  flex: 1;
  min-height: 0;
}
.ovmon__cell {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface-high) 62%, var(--l-surface));
  min-width: 0;
  min-height: 0;
  transition: border-color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.ovmon__cell:hover {
  border-color: var(--l-outline); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-primary) 38%, var(--l-outline));
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 5%, var(--l-surface));
}
.ovmon__cell--high {
  border-color: var(--l-danger); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-danger) 46%, var(--l-outline));
}
.ovmon__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  min-width: 0;
}
.ovmon__lbl {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ovmon__ic {
  display: grid;
  place-items: center;
  width: 20px;
  height: 20px;
  flex: none;
  border-radius: var(--radius-sm);
  color: var(--l-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
}
.ovmon__ic--mem {
  color: var(--l-mint);
  background: var(--l-mint); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-mint) 16%, transparent);
}
.ovmon__ic--net {
  color: var(--l-amber);
  background: var(--l-amber); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-amber) 16%, transparent);
}
.ovmon__val {
  flex: none;
  font-size: var(--fs-md);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.ovmon__val--cpu { color: var(--l-primary); }
.ovmon__val--mem { color: var(--l-mint); }
.ovmon__val--high { color: var(--l-danger); }
.ovmon__live {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  flex: none;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  color: var(--l-success);
  background: var(--l-success); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-success) 14%, transparent);
}
.ovmon__live > i {
  width: 5px;
  height: 5px;
  border-radius: var(--radius-pill);
  background: var(--l-success);
}
.ovmon__chart {
  position: relative;
  display: flex;
  flex: 1 1 44px;
  min-height: 0;
}
.ovmon__spark {
  display: block;
  width: 100%;
  height: 100%;
  overflow: visible;
}
.ovmon__line {
  fill: none;
  stroke-width: 1.6;
  stroke-linecap: round;
  stroke-linejoin: round;
  vector-effect: non-scaling-stroke;
}
.ovmon__line--cpu { stroke: var(--l-primary); }
.ovmon__line--mem { stroke: var(--l-mint); }
.ovmon__line--up { stroke: var(--l-amber); }
.ovmon__line--down { stroke: var(--l-primary); }
.ovmon__line--high { stroke: var(--l-danger); }
.ovmon__area {
  stroke: none;
  fill-opacity: 0.14;
}
.ovmon__area--cpu { fill: var(--l-primary); }
.ovmon__area--mem { fill: var(--l-mint); }
.ovmon__area--net {
  fill: var(--l-primary);
  fill-opacity: 0.08;
}
.ovmon__wait {
  margin: auto;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.ovmon__bar {
  height: 5px;
  border-radius: var(--radius-pill);
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-text-dim) 16%, transparent);
  overflow: hidden;
}
.ovmon__bar > i {
  display: block;
  height: 100%;
  border-radius: inherit;
  transition: width 0.4s var(--ease);
}
.ovmon__bar--cpu { background: var(--l-primary); }
.ovmon__bar--mem { background: var(--l-mint); }
.ovmon__bar--high { background: var(--l-danger); }
.ovmon__sub {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ovmon__net {
  display: flex;
  flex-wrap: wrap;
  gap: 3px 10px;
  font-size: var(--fs-caption);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.ovmon__net-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  white-space: nowrap;
}
.ovmon__net-item--up { color: var(--l-amber); }
.ovmon__net-item--down { color: var(--l-primary); }
/* 底部运行指标条:4 个等宽小格,补足信息密度 */
.ovmon__stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  margin-top: var(--sp-3);
  padding-top: var(--sp-3);
  border-top: 1px solid var(--l-text-dim); /* fallback: color-mix 不支持时 */
  border-top: 1px dashed color-mix(in srgb, var(--l-text-dim) 18%, transparent);
}
.ovmon__stat {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  padding: 2px 8px;
  min-width: 0;
}
.ovmon__stat + .ovmon__stat {
  border-left: 1px solid var(--l-outline);
  border-left: 1px solid color-mix(in srgb, var(--l-outline) 70%, transparent);
}
.ovmon__stat-k {
  max-width: 100%;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.ovmon__stat-v {
  max-width: 100%;
  font-size: var(--fs-sm);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.ovmon__stat-v--hot { color: var(--l-amber); }

/* 存储摘要 */
.ovlib {
  display: grid;
  grid-template-columns: 30px minmax(0, 1fr);
  gap: 10px;
  padding: 10px 0;
  align-items: start;
}
.ovlib + .ovlib {
  border-top: 1px solid var(--l-text-dim); /* fallback: color-mix 不支持时 */
  border-top: 1px dashed color-mix(in srgb, var(--l-text-dim) 18%, transparent);
}
.ovlib:first-child {
  padding-top: 2px;
}
.ovlib__ic {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  font-weight: 700;
  color: #fff;
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: linear-gradient(135deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 55%, #8b5cf6));
}
.ovlib--warn .ovlib__ic {
  background: linear-gradient(135deg, #ef4444, #dc2626);
}
.ovlib--off {
  opacity: 0.62;
}
.ovlib__body {
  min-width: 0;
}
.ovlib__top {
  display: flex;
  align-items: baseline;
  gap: 6px;
  font-size: var(--fs-sm);
  min-width: 0;
}
.ovlib__nm {
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ovlib__badge {
  flex: none;
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  color: #b45309;
  background: rgb(245 158 11 / 0.18);
  background: color-mix(in srgb, #f59e0b 18%, transparent);
}
.ovlib__badge--off {
  color: var(--l-text-dim);
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-text-dim) 16%, transparent);
}
.ovlib__amt {
  margin-left: auto;
  flex: none;
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
.ovlib__bar {
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-text-dim) 16%, transparent);
  margin: 6px 0 5px;
  overflow: hidden;
}
.ovlib__bar > i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--l-primary);
  transition: width 0.4s var(--ease);
}
.ovlib--warn .ovlib__bar > i {
  background: #dc2626;
}
.ovlib__foot {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.ovlib__foot--warn {
  color: #dc2626;
}

/* 快捷入口 */
.ovquick {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
}
.ovquick__t {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding: 10px;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 94%, var(--l-ink));
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease),
    background-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.ovquick__t:hover {
  border-color: var(--l-primary);
  border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline));
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 5%, var(--l-surface));
  transform: translateY(-2px);
}
.ovquick__t:active { transform: translateY(0); }
.ovquick__ic {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: var(--radius-sm);
  color: var(--l-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
}
.ovquick__l {
  font-size: var(--fs-caption);
  font-weight: 600;
}
.ovquick__s {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 媒体与内容统计 */
.ovtiles {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.ovtile {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 3px;
  padding: 9px 6px;
  border: 1px solid var(--l-outline); /* fallback: color-mix 不支持时 */
  border: 1px solid color-mix(in srgb, var(--l-outline) 80%, transparent);
  border-radius: var(--radius-md);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface-high) 62%, var(--l-surface));
}
.ovtile__ic {
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border-radius: var(--radius-sm);
  color: var(--l-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
}
/* 第六张「全部文件」:汇总卡,底色/描边带一点主色,和其余五张区分开 */
.ovtile--total {
  border-color: var(--l-outline); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-primary) 30%, var(--l-outline));
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 7%, var(--l-surface));
}
.ovtile--total .ovtile__ic {
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 20%, transparent);
}
.ovtile--total .ovtile__v {
  color: var(--l-primary);
}
.ovtile__v {
  font-size: var(--fs-md);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.ovtile__l {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.ovkv {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: var(--sp-3);
  padding-top: var(--sp-3);
  border-top: 1px solid var(--l-text-dim); /* fallback: color-mix 不支持时 */
  border-top: 1px dashed color-mix(in srgb, var(--l-text-dim) 18%, transparent);
}
.ovkv__row {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: var(--fs-caption);
}
.ovkv__k {
  color: var(--l-text-dim);
}
.ovkv__v {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.ovpanel__act {
  margin-top: var(--sp-3);
  width: 100%;
  min-height: var(--icon-hit-sm);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  color: var(--l-text);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
}
.ovpanel__act:hover {
  border-color: var(--l-outline); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-primary) 40%, var(--l-outline));
  color: var(--l-primary);
}
.ovpanel__act:disabled {
  opacity: 0.6;
  cursor: default;
}

/* 继续观看 */
.ovresume {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 8px 0;
  border: 0;
  background: none;
  text-align: left;
  cursor: pointer;
}
.ovresume + .ovresume {
  border-top: 1px solid var(--l-text-dim); /* fallback: color-mix 不支持时 */
  border-top: 1px dashed color-mix(in srgb, var(--l-text-dim) 18%, transparent);
}
.ovresume__cv {
  display: grid;
  place-items: center;
  width: 54px;
  height: 34px;
  border-radius: var(--radius-sm);
  flex: none;
  color: #fff;
  background: linear-gradient(135deg, #1e293b, var(--l-primary));
}
.ovresume__tx {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  flex: 1;
}
.ovresume__nm {
  font-size: var(--fs-caption);
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ovresume__sub {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.ovresume__bar {
  display: block;
  height: 4px;
  border-radius: var(--radius-pill);
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-text-dim) 16%, transparent);
  overflow: hidden;
}
.ovresume__bar > i {
  display: block;
  height: 100%;
  background: var(--l-primary);
}

/* 最近活动 */
.ovact {
  position: relative;
  display: grid;
  grid-template-columns: 30px minmax(0, 1fr) auto;
  gap: 10px;
  align-items: center;
  padding: 8px;
  border-radius: var(--radius-sm);
  transition: background-color var(--dur-fast) var(--ease);
}
.ovact:hover {
  background: var(--l-surface-high);
}
/* 悬停左侧强调条:用伪元素代替 inset box-shadow,与卡片悬停口径一致 */
.ovact:hover::before {
  content: '';
  position: absolute;
  left: 0;
  top: 6px;
  bottom: 6px;
  width: 2px;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
}
.ovact + .ovact { border-top: 1px solid var(--l-outline); }
.ovact__ic {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-sm);
  border: 1px solid transparent;
}
.ovact__ic.tone-blue { color: #2f6bd8; background: rgb(47 107 216 / 10%); border-color: rgb(47 107 216 / 18%); }
.ovact__ic.tone-green { color: #1f8a5f; background: rgb(31 138 95 / 10%); border-color: rgb(31 138 95 / 18%); }
.ovact__ic.tone-amber { color: #a86713; background: rgb(168 103 19 / 11%); border-color: rgb(168 103 19 / 20%); }
.ovact__ic.tone-rose { color: #b8447c; background: rgb(184 68 124 / 10%); border-color: rgb(184 68 124 / 18%); }
.ovact__ic.tone-teal { color: #137a86; background: rgb(19 122 134 / 10%); border-color: rgb(19 122 134 / 18%); }
.ovact__body { min-width: 0; }
.ovact__txt {
  display: block;
  font-size: var(--fs-caption);
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ovact__txt b { font-weight: 600; }
.ovact__tg {
  padding: 1px 5px;
  border-radius: 5px;
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: var(--fs-xs);
}
.ovact__time {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  white-space: nowrap;
}


@media (max-width: 1200px) {
  .ovk4 {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .ovcols {
    grid-template-columns: minmax(0, 1fr);
  }
  /* 单列:活动卡恢复自身高度并限高滚动(双栏时它靠 contain:size + 网格拉伸吃满行高) */
  .ovpanel--activity {
    contain: none;
    max-height: 420px;
  }
}

@media (max-width: 720px) {
  .ovk4 {
    grid-template-columns: minmax(0, 1fr);
  }
  .ovmon {
    grid-template-columns: minmax(0, 1fr);
  }
  .ovmon__stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    row-gap: var(--sp-2);
  }
  .ovmon__stat:nth-child(odd) {
    border-left: 0;
  }
  .ovhero {
    flex-direction: column;
    align-items: flex-start;
    padding: var(--sp-5);
    /* 移动端 hero 压到 250px 内,避免大色块占据首屏 */
    min-height: 0;
    max-height: 250px;
    overflow: hidden;
  }
  .ovhero__title { font-size: var(--fs-2xl); }
  .ovring { width: 88px; height: 88px; }
  .ovquick {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .ov__h1 { font-size: var(--fs-xl); }
}
</style>
