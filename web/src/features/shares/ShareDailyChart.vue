<script setup lang="ts">
// 分享访问统计的每日趋势图:近 N 天「访问 / 下载」分组柱状图(纯 SVG,无第三方依赖)。
// 数据来自 GET /api/shares/access 的 daily(旧后端 / 测试桩缺 daily 时传入全 0 序列)。
import { computed } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import type { ShareDailyPoint } from '@/lib/shareAccess'

const props = withDefaults(defineProps<{ daily: ShareDailyPoint[] }>(), { daily: () => [] })
const emit = defineEmits<{ 'update:days': [v: number] }>()

const W = 440
const H = 132
const PAD_L = 26
const PAD_R = 8
const PAD_T = 10
const PAD_B = 22

const points = computed(() => (props.daily && props.daily.length ? props.daily : []))
const maxVal = computed(() => {
  let m = 0
  for (const p of points.value) m = Math.max(m, p.visits || 0, p.downloads || 0)
  return Math.max(1, m)
})
const niceMax = computed(() => {
  const m = maxVal.value
  // 小数值取 ≥2 的偶数,保证 0 / 50% / 100% 三条网格刻度是三个互不相同的整数(避免 0/1/1)。
  if (m <= 4) return Math.max(2, m + (m % 2))
  const pow = Math.pow(10, Math.floor(Math.log10(m)))
  const step = pow / 2 || 1
  return Math.ceil(m / step) * step
})
/** X 轴最多 5 个等距日期标签(首尾必含),避免 14/30 天时相邻日期文字重叠。 */
const labelIdx = computed(() => {
  const n = points.value.length
  const idx = new Set<number>()
  if (n <= 5) { for (let i = 0; i < n; i++) idx.add(i); return idx }
  const maxLabels = 5
  for (let k = 0; k < maxLabels; k++) idx.add(Math.round((k * (n - 1)) / (maxLabels - 1)))
  return idx
})
const slotW = computed(() => (W - PAD_L - PAD_R) / Math.max(1, points.value.length))
const barW = computed(() => Math.max(3, Math.min(10, slotW.value * 0.28)))
const plotH = H - PAD_T - PAD_B
const yOf = (v: number): number => PAD_T + plotH - (Math.max(0, v) / niceMax.value) * plotH
const bars = computed(() =>
  points.value.map((p, i) => {
    const cx = PAD_L + slotW.value * i + slotW.value / 2
    const vh = Math.max(0, PAD_T + plotH - yOf(p.visits || 0))
    const dh = Math.max(0, PAD_T + plotH - yOf(p.downloads || 0))
    return {
      ...p,
      cx,
      vx: cx - barW.value - 1,
      dx: cx + 1,
      vy: yOf(p.visits || 0),
      dy: yOf(p.downloads || 0),
      vh,
      dh,
      short: p.date.slice(5),
      showLabel: labelIdx.value.has(i),
    }
  }),
)
const totals = computed(() => {
  let visits = 0
  let downloads = 0
  for (const p of points.value) { visits += p.visits || 0; downloads += p.downloads || 0 }
  return { visits, downloads }
})
const peak = computed(() => {
  let best: ShareDailyPoint | null = null
  for (const p of points.value) {
    if (!best || (p.visits || 0) + (p.downloads || 0) > (best.visits || 0) + (best.downloads || 0)) best = p
  }
  return best && (best.visits || 0) + (best.downloads || 0) > 0 ? best : null
})
const gridLines = computed(() => [0, 0.5, 1].map((r) => ({ y: PAD_T + plotH - r * plotH, v: Math.round(niceMax.value * r) })))
const isEmpty = computed(() => totals.value.visits + totals.value.downloads === 0)
</script>

<template>
  <div class="sdc" data-testid="share-daily-chart">
    <div class="sdc__head">
      <div class="sdc__summary">
        <span class="sdc__total"><b>{{ totals.visits }}</b> 次访问</span>
        <span class="sdc__total sdc__total--dl"><b>{{ totals.downloads }}</b> 次下载</span>
        <span v-if="peak" class="sdc__peak">峰值 {{ peak.date.slice(5) }} · {{ (peak.visits || 0) + (peak.downloads || 0) }} 次</span>
      </div>
      <div class="sdc__range" role="group" aria-label="统计窗口">
        <LnBtn size="sm" variant="ghost" class="sdc__rangebtn" :class="{ 'is-on': points.length === 7 }" @click="emit('update:days', 7)">7 天</LnBtn>
        <LnBtn size="sm" variant="ghost" class="sdc__rangebtn" :class="{ 'is-on': points.length === 14 }" @click="emit('update:days', 14)">14 天</LnBtn>
        <LnBtn size="sm" variant="ghost" class="sdc__rangebtn" :class="{ 'is-on': points.length === 30 }" @click="emit('update:days', 30)">30 天</LnBtn>
      </div>
    </div>
    <svg class="sdc__svg" :viewBox="`0 0 ${W} ${H}`" role="img" aria-label="近期待访问与下载趋势">
      <g v-for="g in gridLines" :key="g.v">
        <line class="sdc__grid" :x1="PAD_L" :x2="W - PAD_R" :y1="g.y" :y2="g.y" />
        <text class="sdc__axis" :x="PAD_L - 4" :y="g.y + 3" text-anchor="end">{{ g.v }}</text>
      </g>
      <g v-for="b in bars" :key="b.date">
        <rect class="sdc__bar sdc__bar--visit" :x="b.vx" :y="b.vy" :width="barW" :height="b.vh" rx="2">
          <title>{{ b.date }} · 访问 {{ b.visits }} 次</title>
        </rect>
        <rect class="sdc__bar sdc__bar--dl" :x="b.dx" :y="b.dy" :width="barW" :height="b.dh" rx="2">
          <title>{{ b.date }} · 下载 {{ b.downloads }} 次</title>
        </rect>
        <text v-if="b.showLabel" class="sdc__axis" :x="b.cx" :y="H - 6" text-anchor="middle">{{ b.short }}</text>
      </g>
    </svg>
    <div class="sdc__legend">
      <span class="sdc__dot sdc__dot--visit" /> <span>访问</span>
      <span class="sdc__dot sdc__dot--dl" /> <span>下载</span>
      <span v-if="isEmpty" class="sdc__empty">近 {{ points.length }} 天暂无访问数据</span>
    </div>
  </div>
</template>

<style scoped>
.sdc { margin-bottom: var(--sp-3); padding: var(--sp-3); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface); }
.sdc__head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); flex-wrap: wrap; margin-bottom: var(--sp-2); }
.sdc__summary { display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap; font-size: var(--fs-caption); color: var(--l-text-dim); }
.sdc__total b { margin-right: 2px; color: var(--l-primary); font-size: var(--fs-sm); font-weight: 700; }
.sdc__total--dl b { color: var(--l-success); }
.sdc__peak { color: var(--l-text-dim); }
.sdc__range { display: inline-flex; gap: 2px; padding: 2px; border-radius: var(--radius-sm); background: var(--l-surface-high); }
.sdc__rangebtn { min-height: 24px; height: 24px; padding: 0 8px; border: 0; border-radius: var(--radius-sm); background: transparent; color: var(--l-text-dim); font-size: var(--fs-caption); }
.sdc__rangebtn:hover { color: var(--l-text); }
.sdc__rangebtn.is-on { background: var(--l-surface); color: var(--l-primary); font-weight: 600; }
.sdc__svg { display: block; width: 100%; height: auto; }
.sdc__grid { stroke: var(--l-outline); stroke-width: 1; stroke-dasharray: 3 3; }
.sdc__axis { fill: var(--l-text-dim); font-size: var(--fs-xs); }
.sdc__bar { transition: opacity 0.15s ease; }
.sdc__bar:hover { opacity: 0.78; }
.sdc__bar--visit { fill: var(--l-primary); }
.sdc__bar--dl { fill: var(--l-success); }
.sdc__legend { display: flex; align-items: center; gap: 6px; margin-top: var(--sp-1); font-size: var(--fs-xs); color: var(--l-text-dim); }
.sdc__dot { display: inline-block; width: 8px; height: 8px; border-radius: var(--radius-pill); }
.sdc__dot--visit { background: var(--l-primary); }
.sdc__dot--dl { margin-left: var(--sp-2); background: var(--l-success); }
.sdc__empty { margin-left: auto; }
</style>