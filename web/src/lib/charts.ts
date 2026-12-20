// 轻量 SVG 图表:面积图(存储趋势)与进度环。框架无关,输出 SVG 字符串由组件 v-html 渲染。
// 移植自旧版 app.js trSvgChart 的语义:面积 + 折线 + 网格 + 首尾值标注。

import { fmtInt } from '@/lib/format'

export interface ChartPoint {
  t: number
  bytes: number
}

/** 生成面积图 SVG。w/h 为视口尺寸,pad 为内边距。 */
export function areaChart(
  points: ChartPoint[],
  opts: { w?: number; h?: number; pad?: { top: number; right: number; bottom: number; left: number }; label?: (p: ChartPoint) => string } = {},
): string {
  const w = opts.w ?? 640
  const h = opts.h ?? 180
  const pad = opts.pad ?? { top: 12, right: 12, bottom: 20, left: 56 }
  const iw = w - pad.left - pad.right
  const ih = h - pad.top - pad.bottom
  if (points.length === 0) {
    return `<svg viewBox="0 0 ${w} ${h}" class="chart"><text x="${w / 2}" y="${h / 2}" text-anchor="middle" class="chart-empty">暂无数据</text></svg>`
  }
  const max = Math.max(...points.map((p) => p.bytes), 1)
  const min = Math.min(...points.map((p) => p.bytes), 0)
  const span = Math.max(max - min, 1)
  const x = (i: number) => pad.left + (iw * i) / Math.max(points.length - 1, 1)
  const y = (v: number) => pad.top + ih - (ih * (v - min)) / span

  const line = points.map((p, i) => `${i === 0 ? 'M' : 'L'}${x(i).toFixed(1)},${y(p.bytes).toFixed(1)}`).join('')
  const area = `${line}L${x(points.length - 1).toFixed(1)},${(pad.top + ih).toFixed(1)}L${pad.left},${(pad.top + ih).toFixed(1)}Z`

  // 三条水平网格 + 数值标签
  const gridLines: string[] = []
  for (let g = 0; g <= 2; g++) {
    const gy = pad.top + (ih * g) / 2
    const val = max - (span * g) / 2
    gridLines.push(`<line x1="${pad.left}" y1="${gy}" x2="${w - pad.right}" y2="${gy}" class="chart-grid"/>`)
    gridLines.push(`<text x="${pad.left - 6}" y="${gy + 4}" text-anchor="end" class="chart-tick">${escapeXml(fmtAxis(val))}</text>`)
  }

  const fmt = opts.label ?? ((p: ChartPoint) => fmtAxis(p.bytes))
  const first = points[0]
  const last = points[points.length - 1]
  const firstLabelY = Math.max(pad.top + 9, y(first.bytes) - 8)
  const lastLabelY = Math.max(pad.top + 9, y(last.bytes) - 8)
  const dots = [
    `<circle cx="${x(0)}" cy="${y(first.bytes)}" r="3" class="chart-dot"/>`,
    `<circle cx="${x(points.length - 1)}" cy="${y(last.bytes)}" r="3" class="chart-dot"/>`,
  ].join('')

  return `<svg viewBox="0 0 ${w} ${h}" class="chart">
    ${gridLines.join('')}
    <path d="${area}" class="chart-area"/>
    <path d="${line}" class="chart-line"/>
    ${dots}
    <text x="${x(0)}" y="${firstLabelY}" class="chart-val">${escapeXml(fmt(first))}</text>
    <text x="${x(points.length - 1)}" y="${lastLabelY}" text-anchor="end" class="chart-val">${escapeXml(fmt(last))}</text>
  </svg>`
}

export interface SeriesPoint {
  t: number
  v: number
}

export interface ChartSeries {
  name: string
  color: string
  points: SeriesPoint[]
}

/**
 * 多序列面积图(存储趋势):每个库一条面积+折线,共用时间轴与纵轴。
 * 每个数据点带一个透明圆 + <title>,鼠标悬停可看到该点的时间与数值。
 * 图例由调用方用色点 + name 渲染,不塞进 SVG。
 */
export function multiAreaChart(
  series: ChartSeries[],
  opts: { w?: number; h?: number; unit?: 'bytes' | 'files'; label?: (p: SeriesPoint) => string } = {},
): string {
  const w = opts.w ?? 720
  const h = opts.h ?? 220
  const pad = { top: 14, right: 16, bottom: 22, left: 60 }
  const iw = w - pad.left - pad.right
  const ih = h - pad.top - pad.bottom
  const unit = opts.unit ?? 'bytes'
  const fmtVal = opts.label ?? ((p: SeriesPoint) => (unit === 'bytes' ? fmtAxis(p.v) : fmtInt(p.v)))

  const active = series.filter((s) => s.points.length > 0)
  if (active.length === 0) {
    return `<svg viewBox="0 0 ${w} ${h}" class="chart"><text x="${w / 2}" y="${h / 2}" text-anchor="middle" class="chart-empty">暂无数据</text></svg>`
  }

  const all = active.flatMap((s) => s.points)
  const minT = Math.min(...all.map((p) => p.t))
  const maxT = Math.max(...all.map((p) => p.t))
  const maxV = Math.max(...all.map((p) => p.v), 1)
  const minV = Math.min(...all.map((p) => p.v), 0)
  const spanV = Math.max(maxV - minV, 1)
  const spanT = Math.max(maxT - minT, 1)
  const x = (t: number) => (all.length === 1 || maxT === minT ? pad.left + iw / 2 : pad.left + (iw * (t - minT)) / spanT)
  const y = (v: number) => pad.top + ih - (ih * (v - minV)) / spanV

  const gridLines: string[] = []
  for (let g = 0; g <= 2; g++) {
    const gy = pad.top + (ih * g) / 2
    const val = maxV - (spanV * g) / 2
    gridLines.push(`<line x1="${pad.left}" y1="${gy}" x2="${w - pad.right}" y2="${gy}" class="chart-grid"/>`)
    const text = unit === 'bytes' ? fmtAxis(val) : fmtInt(val)
    gridLines.push(`<text x="${pad.left - 6}" y="${gy + 4}" text-anchor="end" class="chart-tick">${escapeXml(text)}</text>`)
  }

  const paths: string[] = []
  const dots: string[] = []
  const hovers: string[] = []
  for (const s of active) {
    const color = escapeXml(s.color)
    const line = s.points.map((p, i) => `${i === 0 ? 'M' : 'L'}${x(p.t).toFixed(1)},${y(p.v).toFixed(1)}`).join('')
    const lastX = x(s.points[s.points.length - 1].t).toFixed(1)
    const area = `${line}L${lastX},${(pad.top + ih).toFixed(1)}L${x(s.points[0].t).toFixed(1)},${(pad.top + ih).toFixed(1)}Z`
    paths.push(`<path d="${area}" fill="${color}" opacity="0.12"/>`)
    paths.push(`<path d="${line}" fill="none" stroke="${color}" stroke-width="2" stroke-linejoin="round"/>`)
    const last = s.points[s.points.length - 1]
    dots.push(`<circle cx="${lastX}" cy="${y(last.v).toFixed(1)}" r="3" fill="${color}"/>`)
    // 点太多时按步长抽样,避免 DOM 过重;悬停仍能读到趋势值。
    const stride = Math.max(1, Math.ceil(s.points.length / 90))
    for (let i = 0; i < s.points.length; i += stride) {
      const p = s.points[i]
      const tip = `${fmtDate(p.t)} · ${fmtVal(p)}`
      hovers.push(
        `<circle cx="${x(p.t).toFixed(1)}" cy="${y(p.v).toFixed(1)}" r="7" fill="transparent" class="chart-hover"><title>${escapeXml(tip)}</title></circle>`,
      )
    }
  }

  const xLabels = [
    `<text x="${pad.left}" y="${h - 6}" class="chart-tick">${fmtDate(minT)}</text>`,
    `<text x="${w - pad.right}" y="${h - 6}" text-anchor="end" class="chart-tick">${fmtDate(maxT)}</text>`,
  ].join('')

  return `<svg viewBox="0 0 ${w} ${h}" class="chart">
    ${gridLines.join('')}
    ${paths.join('')}
    ${dots.join('')}
    ${hovers.join('')}
    ${xLabels}
  </svg>`
}

function fmtDate(unix: number): string {
  if (!Number.isFinite(unix) || unix <= 0) return ''
  const d = new Date(unix * 1000)
  return `${d.getMonth() + 1}/${d.getDate()}`
}

function escapeXml(s: string): string {
  return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')
}

/** 轻量 sparkline 折线 SVG(总览用):不带网格/标签,只画趋势线与末端点。 */export function sparkline(
  points: ChartPoint[],
  opts: { w?: number; h?: number; color?: string } = {},
): string {
  const w = opts.w ?? 320
  const h = opts.h ?? 56
  const color = opts.color ?? 'var(--l-primary)'
  if (points.length === 0) {
    return `<svg viewBox="0 0 ${w} ${h}" class="spark" preserveAspectRatio="none"><text x="${w / 2}" y="${h / 2}" text-anchor="middle" class="chart-empty" style="font-size: var(--fs-xs)">暂无趋势数据</text></svg>`
  }
  const pad = 3
  const iw = w - pad * 2
  const ih = h - pad * 2
  const vals = points.map((p) => p.bytes)
  const min = Math.min(...vals)
  const max = Math.max(...vals)
  const span = Math.max(max - min, 1)
  const x = (i: number) => pad + (iw * i) / Math.max(points.length - 1, 1)
  const y = (v: number) => pad + ih - ((v - min) * ih) / span
  const line = points.map((p, i) => `${i === 0 ? 'M' : 'L'}${x(i).toFixed(1)},${y(p.bytes).toFixed(1)}`).join('')
  const area = `${line}L${x(points.length - 1).toFixed(1)},${(h - pad).toFixed(1)}L${x(0).toFixed(1)},${(h - pad).toFixed(1)}Z`
  const last = points[points.length - 1]
  const safeColor = escapeXml(color)
  return `<svg viewBox="0 0 ${w} ${h}" class="spark" preserveAspectRatio="none">
    <path d="${area}" fill="${safeColor}" opacity="0.12"/>
    <path d="${line}" fill="none" stroke="${safeColor}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" vector-effect="non-scaling-stroke"/>
    <circle cx="${x(points.length - 1).toFixed(1)}" cy="${y(last.bytes).toFixed(1)}" r="2.5" fill="${safeColor}"/>
  </svg>`
}

function fmtAxis(bytes: number): string {
  if (bytes >= 1024 ** 3) return `${(bytes / 1024 ** 3).toFixed(1)} GB`
  if (bytes >= 1024 ** 2) return `${(bytes / 1024 ** 2).toFixed(0)} MB`
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(0)} KB`
  return `${bytes} B`
}
