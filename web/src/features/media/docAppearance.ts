// 文档阅读器外观偏好：字号 / 行距 / 段距 / 字体 / 底色 / 版心宽度。
// 纯逻辑集中在这里，组件只负责渲染与调度，偏好走 safeStorage 持久化。

export type DocThemeKey = 'paper' | 'green' | 'sepia' | 'night'
export type DocFontFamily = 'serif' | 'sans'

export interface DocAppearance {
  fontSize: number
  lineHeight: number
  paraGap: number
  fontFamily: DocFontFamily
  theme: DocThemeKey
  contentWidth: number
}

export const DOC_APPEARANCE_KEY = 'linnas.doc.appearance.v1'
export const DOC_FONT_MIN = 13
export const DOC_FONT_MAX = 24
export const DOC_LINE_HEIGHTS = [1.6, 1.9, 2.2] as const
export const DOC_PARA_GAPS = [0.5, 0.9, 1.3, 1.7] as const
export const DOC_CONTENT_WIDTHS = [
  { key: 'narrow', label: '窄', value: 640 },
  { key: 'standard', label: '标准', value: 760 },
  { key: 'wide', label: '宽', value: 920 },
] as const
export const DOC_THEMES: { key: DocThemeKey; label: string }[] = [
  { key: 'paper', label: '纸白' },
  { key: 'green', label: '护眼绿' },
  { key: 'sepia', label: '羊皮纸' },
  { key: 'night', label: '夜间' },
]

export const DOC_APPEARANCE_DEFAULTS: DocAppearance = {
  fontSize: 16,
  lineHeight: 1.9,
  paraGap: 0.9,
  fontFamily: 'serif',
  theme: 'paper',
  contentWidth: 760,
}

function numOr(raw: unknown, fallback: number): number {
  return typeof raw === 'number' && Number.isFinite(raw) ? raw : fallback
}

function nearest<T extends number>(arr: readonly T[], value: number, fallback: T): T {
  let best = fallback
  let gap = Infinity
  for (const x of arr) {
    const d = Math.abs(x - value)
    if (d < gap) { gap = d; best = x }
  }
  return best
}

export function normalizeDocAppearance(raw: unknown): DocAppearance {
  const o = (raw && typeof raw === 'object' ? raw : {}) as Record<string, unknown>
  const d = DOC_APPEARANCE_DEFAULTS
  const theme = DOC_THEMES.some((t) => t.key === o.theme) ? (o.theme as DocThemeKey) : d.theme
  const fontFamily: DocFontFamily = o.fontFamily === 'sans' || o.fontFamily === 'serif' ? o.fontFamily : d.fontFamily
  const widthRaw = numOr(o.contentWidth, d.contentWidth)
  const width = DOC_CONTENT_WIDTHS.reduce((best, w) => (Math.abs(w.value - widthRaw) < Math.abs(best - widthRaw) ? w.value : best), d.contentWidth)
  return {
    fontSize: Math.min(DOC_FONT_MAX, Math.max(DOC_FONT_MIN, Math.round(numOr(o.fontSize, d.fontSize)))),
    lineHeight: nearest(DOC_LINE_HEIGHTS, numOr(o.lineHeight, d.lineHeight), d.lineHeight),
    paraGap: nearest(DOC_PARA_GAPS, numOr(o.paraGap, d.paraGap), d.paraGap),
    fontFamily,
    theme,
    contentWidth: width,
  }
}

/** 在固定档位里循环取下一档；当前值不在档位里时从头开始。 */
export function cycleValue<T>(arr: readonly T[], cur: T): T {
  if (!arr.length) return cur
  const i = arr.indexOf(cur)
  return arr[(i + 1) % arr.length]
}

export function themeLabelOf(theme: DocThemeKey): string {
  return DOC_THEMES.find((t) => t.key === theme)?.label || DOC_THEMES[0].label
}

export function widthLabelOf(width: number): string {
  return DOC_CONTENT_WIDTHS.find((w) => w.value === width)?.label || '标准'
}