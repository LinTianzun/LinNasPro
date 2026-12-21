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

<style scoped src="./overviewView.css"></style>
