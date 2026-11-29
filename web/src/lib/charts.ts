// 轻量 SVG 图表:面积图(存储趋势)与进度环。框架无关,输出 SVG 字符串由组件 v-html 渲染。
// 移植自旧版 app.js trSvgChart 的语义:面积 + 折线 + 网格 + 首尾值标注。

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
    gridLines.push(`<text x="${pad.left - 6}" y="${gy + 4}" text-anchor="end" class="chart-tick">${fmtAxis(val)}</text>`)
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
    <text x="${x(0)}" y="${firstLabelY}" class="chart-val">${fmt(first)}</text>
    <text x="${x(points.length - 1)}" y="${lastLabelY}" text-anchor="end" class="chart-val">${fmt(last)}</text>
  </svg>`
}

/** 轻量 sparkline 折线 SVG(总览用):不带网格/标签,只画趋势线与末端点。 */
export function sparkline(
  points: ChartPoint[],
  opts: { w?: number; h?: number; color?: string } = {},
): string {
  const w = opts.w ?? 320
  const h = opts.h ?? 56
  const color = opts.color ?? 'var(--l-primary)'
  if (points.length === 0) {
    return `<svg viewBox="0 0 ${w} ${h}" class="spark" preserveAspectRatio="none"><text x="${w / 2}" y="${h / 2}" text-anchor="middle" class="chart-empty" style="font-size:11px">暂无趋势数据</text></svg>`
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
  return `<svg viewBox="0 0 ${w} ${h}" class="spark" preserveAspectRatio="none">
    <path d="${area}" fill="${color}" opacity="0.12"/>
    <path d="${line}" fill="none" stroke="${color}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" vector-effect="non-scaling-stroke"/>
    <circle cx="${x(points.length - 1).toFixed(1)}" cy="${y(last.bytes).toFixed(1)}" r="2.5" fill="${color}"/>
  </svg>`
}

function fmtAxis(bytes: number): string {
  if (bytes >= 1024 ** 3) return `${(bytes / 1024 ** 3).toFixed(1)} GB`
  if (bytes >= 1024 ** 2) return `${(bytes / 1024 ** 2).toFixed(0)} MB`
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(0)} KB`
  return `${bytes} B`
}
