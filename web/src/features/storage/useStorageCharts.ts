import type { Ref } from 'vue'
import type * as st from '@/api/modules/storage'

export function useStorageCharts(libOverview: Ref<st.OverviewResp | null>) {
const HIST_WINDOW = 36 // 保留最近 36 次采样 // 每 5 秒采样一次
const STV_MIN_SAMPLES = 3 // 少于 3 个采样点时折线看不出趋势,先显示「采样中」占位
const stvCpuHist = ref<number[]>([])
const stvMemHist = ref<number[]>([])
const stvUpHist = ref<number[]>([])
const stvDnHist = ref<number[]>([])

function stvPush(arr: number[], v: number) {
  arr.push(Math.max(0, v))
  if (arr.length > HIST_WINDOW) arr.shift()
}

/** 把当前 overview 的真实值追加到时序,不做随机抖动。 */
function stvSample() {
  const o = libOverview.value
  if (!o) return
  stvPush(stvCpuHist.value, o.system?.cpuPct ?? 0)
  stvPush(stvMemHist.value, o.system?.memPct ?? 0)
  stvPush(stvUpHist.value, o.system?.upBps ?? 0)
  stvPush(stvDnHist.value, o.system?.downBps ?? 0)
}

/** 三张趋势图是否已攒够采样点:不足时改用占位块,避免出现纯空框。 */
const stvChartsReady = computed(
  () =>
    stvCpuHist.value.length >= STV_MIN_SAMPLES &&
    stvMemHist.value.length >= STV_MIN_SAMPLES &&
    stvUpHist.value.length >= STV_MIN_SAMPLES
)

/** 概览页轮询:只刷新 overview 轻量数据并采样,不触发磁盘 / 索引等重查询。 */
async function poll() {
  if (!active.value || document.visibilityState !== 'visible') return
  try {
    libOverview.value = await st.overview()
    stvSample()
  } catch {
    /* 单次采样失败忽略,下一次继续 */
  }
}

/** SVG viewBox — 折线图 100×40 网格, preserveAspectRatio none 撑满容器 */
const sparkViewBox = '0 0 100 40'

/** 折线 path — 把 0..max 映射到 0-40(Y 轴翻转,上方=高值) */
function sparkLine(arr: number[], max = 100): string {
  if (arr.length < 2) return ''
  const w = 100
  const h = 40
  const step = w / (arr.length - 1)
  const top = Math.max(1, max)
  return arr
    .map(
      (v, i) => `${i === 0 ? 'M' : 'L'}${(i * step).toFixed(1)},${(h - (v / top) * h).toFixed(1)}`
    )
    .join(' ')
}

/** 面积 path — 折线 + 下底线闭合 */
function sparkArea(arr: number[], max = 100): string {
  if (arr.length < 2) return ''
  const w = 100
  const h = 40
  const step = w / (arr.length - 1)
  const top = Math.max(1, max)
  let d = arr
    .map(
      (v, i) => `${i === 0 ? 'M' : 'L'}${(i * step).toFixed(1)},${(h - (v / top) * h).toFixed(1)}`
    )
    .join(' ')
  d += ` L${w},${h} L0,${h} Z`
  return d
}

/** 网络折线的动态上限:至少 1 KB/s,跟随窗口内峰值,避免小流量被压成直线。 */
const stvNetMax = computed(() => Math.max(1024, ...stvUpHist.value, ...stvDnHist.value))
const stvUpBps = computed(() => libOverview.value?.system?.upBps ?? 0)
const stvDownBps = computed(() => libOverview.value?.system?.downBps ?? 0)

/** uptime 友好化 */
const stvUptimeStr = computed(() => {
  const sec = libOverview.value?.system?.uptimeSec ?? 0
  if (sec < 60) return `${sec}s`
  if (sec < 3600) return `${Math.floor(sec / 60)}m ${sec % 60}s`
  const h = Math.floor(sec / 3600)
  if (h < 24) return `${h}h ${Math.floor((sec % 3600) / 60)}m`
  return `${Math.floor(h / 24)}d ${h % 24}h`
})

  return {
    stvCpuHist, stvMemHist, stvUpHist, stvDnHist,
    stvChartsReady, stvNetMax, stvUpBps, stvDownBps, stvUptimeStr,
    sparkLine, sparkArea, poll,
  }
}
