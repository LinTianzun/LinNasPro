// 「视频画质增强」纯逻辑:滤镜白名单 / clamp / CSS 预览映射 / 流地址拼装。
//
// 与 docs/VIDEO_QUALITY_ARCHITECTURE.md §7.1 同源:
//   - Web 滤镜面板只在浏览器里做 CSS filter 实时预览(零请求、零落盘);
//   - 真正烧录由服务端 ffmpeg 按同一张白名单 + clamp 执行,视觉近似但非像素级相同;
//   - 白名单之外的 kind 一律忽略,数值一律夹到区间内,绝不让任意 CSS / 任意值进 style。
/** 服务端白名单内的滤镜种类(§7.1)。 */
export type FilterKind = 'brightness' | 'contrast' | 'saturate' | 'grayscale' | 'sepia' | 'blur' | 'sharpen'

/** 白名单有序列表(预览 CSS 的输出顺序也按它)。 */
export const FILTER_KINDS: readonly FilterKind[] = [
  'brightness',
  'contrast',
  'saturate',
  'grayscale',
  'sepia',
  'blur',
  'sharpen',
] as const

/** 单条滤镜的区间与映射(CSS 与 ffmpeg 的实现差异见 §7.1)。 */
export interface FilterRule {
  kind: FilterKind
  /** 管理端滑杆 / 标签用的中文名。 */
  label: string
  min: number
  max: number
  step: number
  unit: string
  /** 中性值:等于它时预览 CSS 里省略,画面不变。 */
  neutral: number
  /** CSS filter 函数名;sharpen 没有 CSS 等价函数,只在服务端烧录生效。 */
  cssFn?: 'brightness' | 'contrast' | 'saturate' | 'grayscale' | 'sepia' | 'blur'
  /** 服务端 ffmpeg 映射(仅用于设置页展示与单测核对)。 */
  ffmpeg: string
}

export const FILTER_RULES: Record<FilterKind, FilterRule> = {
  brightness: {
    kind: 'brightness',
    label: '亮度',
    min: 0,
    max: 2,
    step: 0.05,
    unit: '',
    neutral: 1,
    cssFn: 'brightness',
    ffmpeg: 'eq=brightness=(v-1)*0.5',
  },
  contrast: {
    kind: 'contrast',
    label: '对比度',
    min: 0,
    max: 2,
    step: 0.05,
    unit: '',
    neutral: 1,
    cssFn: 'contrast',
    ffmpeg: 'eq=contrast=v',
  },
  saturate: {
    kind: 'saturate',
    label: '饱和度',
    min: 0,
    max: 2,
    step: 0.05,
    unit: '',
    neutral: 1,
    cssFn: 'saturate',
    ffmpeg: 'eq=saturation=v',
  },
  grayscale: {
    kind: 'grayscale',
    label: '灰度',
    min: 0,
    max: 1,
    step: 0.05,
    unit: '',
    neutral: 0,
    cssFn: 'grayscale',
    ffmpeg: 'eq=saturation=1-v',
  },
  sepia: {
    kind: 'sepia',
    label: '怀旧',
    min: 0,
    max: 1,
    step: 0.05,
    unit: '',
    neutral: 0,
    cssFn: 'sepia',
    ffmpeg: 'colorchannelmixer(怀旧色调)',
  },
  blur: {
    kind: 'blur',
    label: '模糊',
    min: 0,
    max: 20,
    step: 1,
    unit: 'px',
    neutral: 0,
    cssFn: 'blur',
    ffmpeg: 'gblur=sigma=v*0.5',
  },
  sharpen: {
    kind: 'sharpen',
    label: '锐化',
    min: 0,
    max: 2,
    step: 0.05,
    unit: '',
    neutral: 0,
    ffmpeg: 'unsharp=5:5:amount=v',
  },
}

/** 白名单有序表(管理端 / 单测共用)。 */
export const FILTER_WHITELIST: readonly FilterRule[] = FILTER_KINDS.map((k) => FILTER_RULES[k])

export type FilterParams = Partial<Record<FilterKind, number>>

/** 全部滤镜的中性值表:预览面板初始状态。 */
export const FILTER_DEFAULTS: Readonly<Record<FilterKind, number>> = Object.freeze(
  FILTER_KINDS.reduce(
    (acc, k) => {
      acc[k] = FILTER_RULES[k].neutral
      return acc
    },
    {} as Record<FilterKind, number>,
  ),
)

export function isFilterKind(value: unknown): value is FilterKind {
  return typeof value === 'string' && (FILTER_KINDS as readonly string[]).includes(value)
}

/** 把任意输入夹到白名单区间;非数字回落到中性值。 */
export function clampFilterValue(kind: FilterKind, value: unknown): number {
  const rule = FILTER_RULES[kind]
  if (!rule) return 0
  const n = typeof value === 'number' ? value : Number(value)
  if (!Number.isFinite(n)) return rule.neutral
  return Math.min(rule.max, Math.max(rule.min, n))
}

/** 归一化一组参数:未知 kind 丢弃,数值夹取;返回只包含白名单 kind 的对象。 */
export function clampFilterParams(params: FilterParams | null | undefined): Record<FilterKind, number> {
  const out = { ...FILTER_DEFAULTS }
  if (!params) return out
  for (const kind of Object.keys(params)) {
    if (!isFilterKind(kind)) continue
    out[kind] = clampFilterValue(kind, params[kind])
  }
  return out
}

/** 去掉无意义的小数尾零,最多保留 2 位(避免 style 里出现 0.30000000000000004)。 */
function fmt(n: number): string {
  return String(Number(n.toFixed(2)))
}

/**
 * 把预览参数映射为 CSS filter 字符串(§7.1 左列)。
 * 只输出白名单内、有 CSS 等价的项;中性值省略;sharpen 没有 CSS 等价,忽略。
 * 空字符串表示「不设置 filter」。
 */
export function paramsToCss(params: FilterParams | null | undefined): string {
  const p = clampFilterParams(params)
  const parts: string[] = []
  for (const rule of FILTER_WHITELIST) {
    if (!rule.cssFn) continue
    const v = p[rule.kind]
    if (v === rule.neutral) continue
    parts.push(rule.kind === 'blur' ? `blur(${fmt(v)}px)` : `${rule.cssFn}(${fmt(v)})`)
  }
  return parts.join(' ')
}

/** 把档位里保存的滤镜列表(FilterSpec[])映射为同一套 CSS 预览串。 */
export function filtersToPreview(filters: ReadonlyArray<{ kind: string; value: number }> | null | undefined): string {
  if (!filters || filters.length === 0) return ''
  const params: FilterParams = {}
  for (const f of filters) {
    if (!isFilterKind(f.kind)) continue
    params[f.kind] = f.value
  }
  return paramsToCss(params)
}

/**
 * 拼装视频流地址(与 §4.5 契约一致):
 *   - original 档(或未指定档位)保持老地址 `/api/stream?vpath=...` 不带 profile,零回退;
 *   - 非原画档追加 `&profile=<id>`;可选 `t=<正整数秒>`(切档从当前进度继续转码)。
 */
export function buildStreamSrc(
  vpath: string,
  profileId?: string | null,
  opts: { t?: number } = {},
): string {
  const parts = [`/api/stream?vpath=${encodeURIComponent(vpath)}`]
  const id = (profileId ?? '').trim()
  if (id && id !== 'original') parts.push(`profile=${encodeURIComponent(id)}`)
  const t = opts.t
  if (typeof t === 'number' && Number.isFinite(t) && t > 0) parts.push(`t=${Math.floor(t)}`)
  return parts.join('&')
}
