// 「视频画质增强」纯逻辑:滤镜白名单 / clamp / CSS 预览映射 / 流地址拼装。
//
// 与 docs/VIDEO_QUALITY_ARCHITECTURE.md §7.1 同源:
//   - Web 滤镜面板只在浏览器里做 CSS filter 实时预览(零请求、零落盘);
//   - 真正烧录由服务端 ffmpeg 按同一张白名单 + clamp 执行,视觉近似但非像素级相同;
//   - 白名单之外的 kind 一律忽略,数值一律夹到区间内,绝不让任意 CSS / 任意值进 style。
/** 服务端白名单内的滤镜种类(§7.1)。 */
export type FilterKind =
  | 'brightness'
  | 'contrast'
  | 'saturate'
  | 'grayscale'
  | 'sepia'
  | 'hue'
  | 'blur'
  | 'vignette'
  | 'sharpen'

/** 白名单有序列表(预览 CSS 的输出顺序也按它)。 */
export const FILTER_KINDS: readonly FilterKind[] = [
  'brightness',
  'contrast',
  'saturate',
  'grayscale',
  'sepia',
  'hue',
  'blur',
  'vignette',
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
  /** CSS filter 函数名;sharpen 没有 CSS 等价函数,只在服务端烧录生效;vignette 预览用遮罩层。 */
  cssFn?: 'brightness' | 'contrast' | 'saturate' | 'grayscale' | 'sepia' | 'hue' | 'blur'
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
  hue: {
    kind: 'hue',
    label: '色相',
    min: -180,
    max: 180,
    step: 5,
    unit: '°',
    neutral: 0,
    cssFn: 'hue',
    ffmpeg: 'hue=h=v',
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
  vignette: {
    kind: 'vignette',
    label: '暗角',
    min: 0,
    max: 1,
    step: 0.05,
    unit: '',
    neutral: 0,
    ffmpeg: 'vignette=angle=v*PI/2',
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

/** 滤镜预设(全部由白名单 kind 与白名单区间内的值组合而成,FilterPanel 一键套用)。 */
export interface FilterPreset {
  id: string
  label: string
  desc: string
  params: FilterParams
}

/**
 * 通用滤镜预设:供滤镜面板一键套用与单测核对。
 * 值必须落在 FILTER_RULES 的 [min, max] 内;「原图」为无滤镜(空 params)。
 */
export const FILTER_PRESETS: readonly FilterPreset[] = [
  { id: 'original', label: '原图', desc: '不套用滤镜', params: {} },
  {
    id: 'vivid',
    label: '鲜艳',
    desc: '提高饱和度与对比,轻微锐化',
    params: { saturate: 1.3, contrast: 1.08, sharpen: 0.3 },
  },
  {
    id: 'warm',
    label: '暖阳',
    desc: '略提亮度与饱和,叠加暖色怀旧色调',
    params: { brightness: 1.08, saturate: 1.12, sepia: 0.15, sharpen: 0.2 },
  },
  {
    id: 'film',
    label: '胶片',
    desc: '高对比低饱和,复古胶片感',
    params: { contrast: 1.12, saturate: 0.85, sepia: 0.25, sharpen: 0.2 },
  },
  {
    id: 'mono',
    label: '黑白',
    desc: '去色并提高对比,轻微锐化',
    params: { grayscale: 1, contrast: 1.15, sharpen: 0.3 },
  },
  {
    id: 'soft',
    label: '柔光',
    desc: '略提亮度并柔化,低对比人像感',
    params: { brightness: 1.04, contrast: 0.96, saturate: 1.05, blur: 0.6 },
  },
  {
    id: 'sharp',
    label: '清晰',
    desc: '加强锐化与对比,画面更通透',
    params: { sharpen: 0.8, contrast: 1.08, saturate: 1.05 },
  },
  {
    id: 'cool',
    label: '冷调',
    desc: '色相偏冷,清爽通透',
    params: { hue: -10, brightness: 1.03, contrast: 1.06, saturate: 1.1 },
  },
  {
    id: 'sunset',
    label: '落日',
    desc: '暖橙色调、高饱和并压暗四角',
    params: { brightness: 1.04, contrast: 1.1, saturate: 1.22, hue: -8, sepia: 0.12, vignette: 0.25 },
  },
  {
    id: 'dream',
    label: '梦幻',
    desc: '柔焦微光与淡雅暗角',
    params: { brightness: 1.06, saturate: 1.15, blur: 0.5, hue: 6, vignette: 0.15 },
  },
  {
    id: 'noir',
    label: '暗夜',
    desc: '低明度高对比与明显暗角',
    params: { brightness: 0.95, contrast: 1.2, saturate: 0.9, sharpen: 0.3, vignette: 0.5 },
  },
  {
    id: 'vintage',
    label: '复古',
    desc: '怀旧色调、低饱和与暗角',
    params: { sepia: 0.35, saturate: 0.85, contrast: 1.05, hue: -5, vignette: 0.3 },
  },
]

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
    if (rule.cssFn === 'hue') parts.push(`hue-rotate(${fmt(v)}deg)`)
    else parts.push(rule.kind === 'blur' ? `blur(${fmt(v)}px)` : `${rule.cssFn}(${fmt(v)})`)
  }
  return parts.join(' ')
}

/**
 * 取预览参数里的暗角强度(已 clamp 到 [0, 1])。
 * 暗角没有 CSS filter 等价函数,由播放器叠加径向渐变遮罩层,opacity 用这个值。
 */
export function paramsToVignette(params: FilterParams | null | undefined): number {
  return clampFilterParams(params).vignette
}

/**
 * 把当前预览参数转为服务端烧录用的 FilterSpec[]:
 * 只输出非中性值、按白名单顺序、数值 clamp;未知 kind 丢弃。
 */
export function paramsToFilterSpecs(
  params: FilterParams | null | undefined,
): Array<{ kind: FilterKind; value: number }> {
  const p = clampFilterParams(params)
  const out: Array<{ kind: FilterKind; value: number }> = []
  for (const rule of FILTER_WHITELIST) {
    const v = p[rule.kind]
    if (v === rule.neutral) continue
    out.push({ kind: rule.kind, value: v })
  }
  return out
}

/** 把 FilterSpec[] 转回完整参数表(缺省补中性值);未知 kind 忽略、后值覆盖、数值 clamp。 */
export function filtersToParams(
  filters: ReadonlyArray<{ kind: string; value: number }> | null | undefined,
): Record<FilterKind, number> {
  const params: FilterParams = {}
  if (filters) {
    for (const f of filters) {
      if (!isFilterKind(f.kind)) continue
      params[f.kind] = f.value
    }
  }
  return clampFilterParams(params)
}

/** 把档位里保存的滤镜列表(FilterSpec[])映射为同一套 CSS 预览串。 */
export function filtersToPreview(filters: ReadonlyArray<{ kind: string; value: number }> | null | undefined): string {
  return paramsToCss(filtersToParams(filters))
}

/**
 * 拼装视频流地址(与 §4.5 契约一致):
 *   - original 档(或未指定档位)保持老地址 `/api/stream?vpath=...` 不带 profile,零回退;
 *   - 非原画档追加 `&profile=<id>`;可选 `t=<正整数秒>`(切档从当前进度继续转码)。
 */
/**
 * 是否是「纯滤镜档」:保留源分辨率、只烧录滤镜的转码档(服务端 preset-* 预设与用户
 * filter-* 自定义滤镜)。这类档位只能出现在滤镜面板,不能列进清晰度菜单。
 * 优先用服务端下发的 kind;旧服务端没有该字段时按「无分辨率上限 + 带滤镜」兜底。
 */
export function isFilterOnlyProfile(p: {
  kind?: string
  preset?: boolean
  clarity?: { mode?: string; maxWidth?: number; maxHeight?: number }
  filters?: unknown[]
}): boolean {
  if (p.kind === 'filter') return true
  if (p.kind === 'clarity') return false
  const c = p.clarity
  const noCap = !c || (!(Number(c.maxWidth) > 0) && !(Number(c.maxHeight) > 0))
  return noCap && Array.isArray(p.filters) && p.filters.length > 0
}

/**
 * 把服务端下发的滤镜预设档位转成滤镜面板可直接套用的预设列表:
 *   - 只取带 preset 标记、可用、确实是纯滤镜档且有滤镜的档位(用户烧录的 filter-* 不带 preset);
 *   - 内置预设 id 去掉 `preset-` 前缀,与本地预设 id(如 vivid)保持一致,便于选中态匹配与既有测试;
 *   - 参数经 filtersToParams 归一化,label/desc 直接取服务端 label/note。
 * 服务端未下发预设(旧服务端 / 请求失败)时返回空数组,由面板回退到本地内置预设。
 */
export function presetsFromProfiles(
  profiles: ReadonlyArray<{
    id: string
    label?: string
    note?: string
    preset?: boolean
    kind?: string
    available?: boolean
    clarity?: { mode?: string; maxWidth?: number; maxHeight?: number }
    filters?: ReadonlyArray<{ kind: string; value: number }>
  }> | null | undefined,
): FilterPreset[] {
  if (!Array.isArray(profiles)) return []
  const out: FilterPreset[] = []
  for (const p of profiles) {
    if (!p || p.available === false || !p.preset || !isFilterOnlyProfile(p)) continue
    const filters = Array.isArray(p.filters) ? p.filters : []
    if (filters.length === 0) continue
    const id = p.id.startsWith('preset-') ? p.id.slice('preset-'.length) : p.id
    if (!id || id === 'original') continue
    out.push({
      id,
      label: (p.label ?? '').trim() || id,
      desc: (p.note ?? '').trim(),
      params: filtersToParams(filters),
    })
  }
  return out
}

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

/** 从流地址里取转码起点秒数(`t=` 参数)，无/非法返回 0。 */
export function streamBaseSeconds(src: string): number {
  const m = /[?&]t=(\d+(?:\.\d+)?)/.exec(src || '')
  if (!m) return 0
  const v = Number(m[1])
  return Number.isFinite(v) && v > 0 ? v : 0
}

/**
 * 字幕地址跟随流的转码起点:转码流带 `t=<秒>` 时播放器时间轴从 0 开始，
 * 字幕仍是整片绝对时间，需追加 `shift=<秒>` 让服务端整体前移 cue。
 */
export function buildSubtitleSrc(url: string, streamSrc: string): string {
  const shift = streamBaseSeconds(streamSrc)
  if (!shift) return url
  if (/[?&]shift=/.test(url)) return url
  return url + (url.includes('?') ? '&' : '?') + `shift=${shift}`
}
