<script setup lang="ts">
// 存储趋势曲线:自适应宽度的多序列平滑面积图,支持图例显隐与悬停十字准线读数。
// 不用固定 viewBox 拉伸,而是按容器实际像素宽度排版,保证窄屏字号 / 刻度不缩小变形。
import { computed, onBeforeUnmount, onMounted, ref, useId } from 'vue'
import LnChip from '@/components/ui/LnChip.vue'
import { fmtInt, fmtSize, fmtTime } from '@/lib/format'

interface TrendChartPoint {
  t: number
  v: number
}
interface TrendChartSeries {
  name: string
  color: string
  points: TrendChartPoint[]
}

const props = defineProps<{
  series: TrendChartSeries[]
  unit: 'bytes' | 'files'
}>()

const wrapRef = ref<HTMLDivElement | null>(null)
const width = ref(720)
let ro: ResizeObserver | null = null

onMounted(() => {
  const el = wrapRef.value
  if (!el) return
  width.value = Math.max(280, Math.round(el.clientWidth || 720))
  if (typeof ResizeObserver !== 'undefined') {
    ro = new ResizeObserver((entries) => {
      const w = entries[0]?.contentRect.width
      if (w && w > 0) width.value = Math.round(w)
    })
    ro.observe(el)
  }
})
onBeforeUnmount(() => ro?.disconnect())

const uid = useId().replace(/[^a-zA-Z0-9_-]/g, '')
const hidden = ref<string[]>([])
function toggleSeries(name: string) {
  hidden.value = hidden.value.includes(name)
    ? hidden.value.filter((n) => n !== name)
    : [...hidden.value, name]
}

const validSeries = computed(() => props.series.filter((s) => s.points.length > 0))
const shownSeries = computed(() =>
  validSeries.value.filter((s) => !hidden.value.includes(s.name))
)

const narrow = computed(() => width.value < 560)
const height = computed(() => (narrow.value ? 230 : 300))
const pad = computed(() => ({
  top: 18,
  right: narrow.value ? 12 : 20,
  bottom: 26,
  left: narrow.value ? 46 : 62
}))
const plotW = computed(() => Math.max(10, width.value - pad.value.left - pad.value.right))
const plotH = computed(() => Math.max(10, height.value - pad.value.top - pad.value.bottom))

const timeAxis = computed(() => {
  const set = new Set<number>()
  for (const s of validSeries.value) for (const p of s.points) set.add(p.t)
  return [...set].sort((a, b) => a - b)
})
const minT = computed(() => timeAxis.value[0] ?? 0)
const maxT = computed(() => timeAxis.value[timeAxis.value.length - 1] ?? 1)

const useTimeAxis = computed(() => maxT.value - minT.value > 0 && maxT.value - minT.value <= 36 * 3600)

const domain = computed(() => {
  const vals = shownSeries.value.flatMap((s) => s.points.map((p) => p.v))
  const src = vals.length ? vals : validSeries.value.flatMap((s) => s.points.map((p) => p.v))
  if (!src.length) return { lo: 0, hi: 1 }
  let lo = Math.min(...src)
  let hi = Math.max(...src)
  if (hi === lo) {
    const bump = Math.max(hi * 0.08, props.unit === 'bytes' ? 1024 : 1)
    lo = Math.max(0, lo - bump)
    hi = hi + bump
  } else {
    const padV = (hi - lo) * 0.14
    lo = Math.max(0, lo - padV)
    hi = hi + padV
  }
  return { lo, hi }
})

function fmtValue(v: number): string {
  return props.unit === 'bytes' ? fmtSize(v) : fmtInt(Math.round(v))
}

function niceVal(v: number): string {
  if (props.unit === 'files') return fmtInt(Math.round(v))
  return fmtSize(v)
}

const yTicks = computed(() => {
  const { lo, hi } = domain.value
  const n = narrow.value ? 4 : 5
  const out: { v: number; y: number }[] = []
  for (let i = 0; i < n; i++) {
    const ratio = i / (n - 1)
    const v = hi - (hi - lo) * ratio
    out.push({ v, y: pad.value.top + plotH.value * ratio })
  }
  return out
})

const xTicks = computed(() => {
  const axis = timeAxis.value
  if (!axis.length) return []
  const target = narrow.value ? 4 : 6
  const idx: number[] = []
  if (axis.length <= target) {
    for (let i = 0; i < axis.length; i++) idx.push(i)
  } else {
    for (let i = 0; i < target; i++) {
      idx.push(Math.round((i * (axis.length - 1)) / (target - 1)))
    }
  }
  return [...new Set(idx)].map((i) => {
    const t = axis[i]
    const d = new Date(t * 1000)
    const label = useTimeAxis.value
      ? `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
      : `${d.getMonth() + 1}/${d.getDate()}`
    return { t, label, x: xPos(t) }
  })
})

function xPos(t: number): number {
  if (maxT.value === minT.value) return pad.value.left + plotW.value / 2
  return pad.value.left + ((t - minT.value) / (maxT.value - minT.value)) * plotW.value
}
function yPos(v: number): number {
  const { lo, hi } = domain.value
  return pad.value.top + (1 - (v - lo) / Math.max(hi - lo, 1e-9)) * plotH.value
}

interface DrawSeries {
  name: string
  color: string
  gid: string
  line: string
  area: string
  last: { x: number; y: number } | null
  firstX: number
  lastX: number
  points: { t: number; v: number; x: number; y: number }[]
}

function buildPath(pts: { x: number; y: number }[]): string {
  if (pts.length === 0) return ''
  if (pts.length === 1) return `M${pts[0].x.toFixed(1)},${pts[0].y.toFixed(1)}`
  const k = 0.18
  let d = `M${pts[0].x.toFixed(1)},${pts[0].y.toFixed(1)}`
  for (let i = 0; i < pts.length - 1; i++) {
    const p0 = pts[i - 1] ?? pts[i]
    const p1 = pts[i]
    const p2 = pts[i + 1]
    const p3 = pts[i + 2] ?? p2
    const c1x = p1.x + (p2.x - p0.x) * k
    const c1y = p1.y + (p2.y - p0.y) * k
    const c2x = p2.x - (p3.x - p1.x) * k
    const c2y = p2.y - (p3.y - p1.y) * k
    d += ` C${c1x.toFixed(1)},${c1y.toFixed(1)} ${c2x.toFixed(1)},${c2y.toFixed(1)} ${p2.x.toFixed(1)},${p2.y.toFixed(1)}`
  }
  return d
}

const drawn = computed<DrawSeries[]>(() =>
  shownSeries.value.map((s, i) => {
    const pts = s.points
      .slice()
      .sort((a, b) => a.t - b.t)
      .map((p) => ({ t: p.t, v: p.v, x: xPos(p.t), y: yPos(p.v) }))
    const line = buildPath(pts)
    const firstX = pts[0]?.x ?? pad.value.left
    const lastX = pts[pts.length - 1]?.x ?? pad.value.left
    const baseY = pad.value.top + plotH.value
    const area = pts.length
      ? `${line} L${lastX.toFixed(1)},${baseY.toFixed(1)} L${firstX.toFixed(1)},${baseY.toFixed(1)} Z`
      : ''
    const last = pts[pts.length - 1] ?? null
    return {
      name: s.name,
      color: s.color,
      gid: `tcg-${uid}-${i}`,
      line,
      area,
      last: last ? { x: last.x, y: last.y } : null,
      firstX,
      lastX,
      points: pts
    }
  })
)

// ---------- 悬停读数 ----------
const hoverT = ref<number | null>(null)
const hoverX = computed(() => (hoverT.value == null ? 0 : xPos(hoverT.value)))
const hoverRows = computed(() => {
  const t = hoverT.value
  if (t == null) return []
  return drawn.value
    .map((s) => {
      const p = nearestPoint(s.points, t)
      return p ? { name: s.name, color: s.color, v: p.v, y: p.y, x: p.x } : null
    })
    .filter(Boolean) as { name: string; color: string; v: number; y: number; x: number }[]
})
function nearestPoint(
  pts: { t: number; v: number; x: number; y: number }[],
  t: number
): { t: number; v: number; x: number; y: number } | null {
  if (!pts.length) return null
  let lo = 0
  let hi = pts.length - 1
  while (lo < hi) {
    const mid = (lo + hi) >> 1
    if (pts[mid].t < t) lo = mid + 1
    else hi = mid
  }
  const a = pts[lo]
  const b = pts[lo - 1]
  if (!b) return a
  return Math.abs(a.t - t) <= Math.abs(b.t - t) ? a : b
}
const tipLeft = computed(() => {
  const ratio = hoverX.value / width.value
  return `${Math.min(88, Math.max(12, ratio * 100))}%`
})

function onMove(ev: PointerEvent) {
  const svg = ev.currentTarget as SVGSVGElement
  const rect = svg.getBoundingClientRect()
  if (!rect.width) return
  const px = ((ev.clientX - rect.left) / rect.width) * width.value
  if (px < pad.value.left - 8 || px > width.value - pad.value.right + 8) {
    hoverT.value = null
    return
  }
  const axis = timeAxis.value
  if (!axis.length) return
  const t = minT.value + ((px - pad.value.left) / plotW.value) * (maxT.value - minT.value)
  let best = axis[0]
  let bestD = Math.abs(best - t)
  for (const a of axis) {
    const d = Math.abs(a - t)
    if (d < bestD) {
      best = a
      bestD = d
    }
  }
  hoverT.value = best
}
function onLeave() {
  hoverT.value = null
}
</script>

<template>
  <div class="tc">
    <div class="tc__legend" role="group" aria-label="切换显示的趋势曲线">
      <LnChip
        v-for="s in validSeries"
        :key="s.name"
        :active="!hidden.includes(s.name)"
        clickable
        :title="hidden.includes(s.name) ? `显示 ${s.name}` : `隐藏 ${s.name}`"
        @click="toggleSeries(s.name)"
      >
        <span class="tc__dot" :style="{ background: s.color }" />{{ s.name }}
      </LnChip>
    </div>
    <div ref="wrapRef" class="tc__canvas">
      <svg
        :width="width"
        :height="height"
        :viewBox="`0 0 ${width} ${height}`"
        role="img"
        :aria-label="`存储趋势曲线:${shownSeries.length} 条存储库曲线`"
        @pointermove="onMove"
        @pointerleave="onLeave"
      >
        <defs>
          <linearGradient
            v-for="d in drawn"
            :id="d.gid"
            :key="d.gid"
            x1="0"
            y1="0"
            x2="0"
            y2="1"
          >
            <stop offset="0%" :stop-color="d.color" stop-opacity="0.32" />
            <stop offset="70%" :stop-color="d.color" stop-opacity="0.06" />
            <stop offset="100%" :stop-color="d.color" stop-opacity="0" />
          </linearGradient>
        </defs>

        <!-- 横向网格与纵轴刻度 -->
        <g v-for="(tick, i) in yTicks" :key="`y-${i}`">
          <line
            :x1="pad.left"
            :x2="width - pad.right"
            :y1="tick.y"
            :y2="tick.y"
            class="tc__grid"
            :class="{ 'tc__grid--base': i === yTicks.length - 1 }"
          />
          <text
            :x="pad.left - 8"
            :y="tick.y + 4"
            text-anchor="end"
            class="tc__axis"
          >
            {{ niceVal(tick.v) }}
          </text>
        </g>

        <!-- 横轴时间刻度 -->
        <text
          v-for="(tick, i) in xTicks"
          :key="`x-${i}`"
          :x="tick.x"
          :y="height - 8"
          :text-anchor="i === 0 ? 'start' : i === xTicks.length - 1 ? 'end' : 'middle'"
          class="tc__axis"
        >
          {{ tick.label }}
        </text>

        <!-- 系列面积 + 平滑曲线 + 末端点 -->
        <g v-for="d in drawn" :key="d.name">
          <path v-if="d.area" :d="d.area" :fill="`url(#${d.gid})`" />
          <path v-if="d.line" :d="d.line" :stroke="d.color" class="tc__line" />
          <circle
            v-if="d.last"
            :cx="d.last.x"
            :cy="d.last.y"
            r="6"
            :fill="d.color"
            opacity="0.18"
          />
          <circle v-if="d.last" :cx="d.last.x" :cy="d.last.y" r="3" :fill="d.color" />
        </g>

        <!-- 悬停十字准线与数据点 -->
        <g v-if="hoverT != null" pointer-events="none">
          <line
            :x1="hoverX"
            :x2="hoverX"
            :y1="pad.top"
            :y2="height - pad.bottom"
            class="tc__cross"
          />
          <circle
            v-for="r in hoverRows"
            :key="r.name"
            :cx="r.x"
            :cy="r.y"
            r="4.5"
            :fill="r.color"
            stroke="var(--l-surface)"
            stroke-width="2"
          />
        </g>
      </svg>

      <div
        v-if="hoverT != null && hoverRows.length"
        class="tc__tip"
        :style="{ left: tipLeft }"
        role="status"
      >
        <p class="tc__tip-time">{{ fmtTime(hoverT) }}</p>
        <p v-for="r in hoverRows" :key="r.name" class="tc__tip-row">
          <span class="tc__dot" :style="{ background: r.color }" />
          <span class="tc__tip-name">{{ r.name }}</span>
          <b>{{ fmtValue(r.v) }}</b>
        </p>
      </div>
    </div>
  </div>
</template>

<style scoped>
.tc {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.tc__legend {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--sp-2);
}
.tc__dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
}
.tc__canvas {
  position: relative;
  width: 100%;
  user-select: none;
  touch-action: pan-y;
}
.tc__canvas svg {
  display: block;
  max-width: 100%;
  overflow: visible;
}
.tc__grid {
  stroke: var(--l-outline);
  stroke-width: 1;
  stroke-dasharray: 3 5;
  opacity: 0.75;
}
.tc__grid--base {
  stroke-dasharray: none;
  opacity: 1;
}
.tc__axis {
  fill: var(--l-text-dim);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
}
.tc__line {
  fill: none;
  stroke-width: 2.2;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.tc__cross {
  stroke: var(--l-primary);
  stroke-width: 1;
  stroke-dasharray: 4 4;
  opacity: 0.75;
}
.tc__tip {
  position: absolute;
  top: 6px;
  transform: translateX(-50%);
  min-width: 132px;
  max-width: 240px;
  padding: 8px 10px;
  border-radius: var(--radius-md);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  box-shadow: var(--sh-ink-3);
  pointer-events: none;
  z-index: 2;
}
.tc__tip-time {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  margin-bottom: 4px;
  white-space: nowrap;
}
.tc__tip-row {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  line-height: 1.6;
}
.tc__tip-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tc__tip-row b {
  color: var(--l-text);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
@media (prefers-reduced-motion: reduce) {
  .tc__canvas svg {
    transition: none;
  }
}
</style>