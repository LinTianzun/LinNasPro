import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import {
  FILTER_DEFAULTS,
  FILTER_KINDS,
  FILTER_PRESETS,
  FILTER_RULES,
  FILTER_WHITELIST,
  buildSubtitleSrc,
  buildStreamSrc,
  clampFilterParams,
  clampFilterValue,
  filtersToParams,
  filtersToPreview,
  isFilterKind,
  paramsToCss,
  paramsToFilterSpecs,
  paramsToVignette,
  presetsFromProfiles,
  streamBaseSeconds,
} from './qualityFilters'

describe('qualityFilters 白名单表(与 §7.1 一致)', () => {
  it('9 种滤镜按固定顺序、无重复、字段齐全', () => {
    expect([...FILTER_KINDS]).toEqual([
      'brightness',
      'contrast',
      'saturate',
      'grayscale',
      'sepia',
      'hue',
      'blur',
      'vignette',
      'sharpen',
    ])
    expect(new Set(FILTER_KINDS).size).toBe(9)
    expect(FILTER_WHITELIST.map((r) => r.kind)).toEqual([...FILTER_KINDS])
    for (const rule of FILTER_WHITELIST) {
      expect(rule.label.length).toBeGreaterThan(0)
      expect(rule.min).toBeLessThan(rule.max)
      expect(rule.neutral).toBeGreaterThanOrEqual(rule.min)
      expect(rule.neutral).toBeLessThanOrEqual(rule.max)
      expect(rule.ffmpeg.length).toBeGreaterThan(0)
    }
  })

  it('区间与文档 §7.1 完全一致', () => {
    const ranges: Record<string, [number, number, number]> = {
      brightness: [0, 2, 1],
      contrast: [0, 2, 1],
      saturate: [0, 2, 1],
      grayscale: [0, 1, 0],
      sepia: [0, 1, 0],
      hue: [-180, 180, 0],
      blur: [0, 20, 0],
      vignette: [0, 1, 0],
      sharpen: [0, 2, 0],
    }
    for (const rule of FILTER_WHITELIST) {
      expect([rule.min, rule.max, rule.neutral]).toEqual(ranges[rule.kind])
    }
  })

  it('CSS 映射表:hue 输出 hue-rotate;sharpen 与 vignette 无 CSS filter 映射', () => {
    expect(FILTER_RULES.brightness.cssFn).toBe('brightness')
    expect(FILTER_RULES.contrast.cssFn).toBe('contrast')
    expect(FILTER_RULES.saturate.cssFn).toBe('saturate')
    expect(FILTER_RULES.grayscale.cssFn).toBe('grayscale')
    expect(FILTER_RULES.sepia.cssFn).toBe('sepia')
    expect(FILTER_RULES.hue.cssFn).toBe('hue')
    expect(FILTER_RULES.blur.cssFn).toBe('blur')
    expect(FILTER_RULES.vignette.cssFn).toBeUndefined()
    expect(FILTER_RULES.sharpen.cssFn).toBeUndefined()
  })

  it('ffmpeg 映射表与 §7.1 右列一致(灰度/怀旧/模糊/锐化是近似公式)', () => {
    expect(FILTER_RULES.brightness.ffmpeg).toContain('eq=brightness=(v-1)*0.5')
    expect(FILTER_RULES.contrast.ffmpeg).toContain('eq=contrast=v')
    expect(FILTER_RULES.saturate.ffmpeg).toContain('eq=saturation=v')
    expect(FILTER_RULES.grayscale.ffmpeg).toContain('eq=saturation=1-v')
    expect(FILTER_RULES.sepia.ffmpeg).toContain('colorchannelmixer')
    expect(FILTER_RULES.hue.ffmpeg).toBe('hue=h=v')
    expect(FILTER_RULES.blur.ffmpeg).toContain('gblur=sigma=v*0.5')
    expect(FILTER_RULES.vignette.ffmpeg).toBe('vignette=angle=v*PI/2')
    expect(FILTER_RULES.sharpen.ffmpeg).toContain('unsharp=5:5:amount=v')
  })

  it('中性值表与规则一致', () => {
    for (const rule of FILTER_WHITELIST) {
      expect(FILTER_DEFAULTS[rule.kind]).toBe(rule.neutral)
    }
  })
})

describe('clampFilterValue', () => {
  it('按白名单区间夹取', () => {
    expect(clampFilterValue('brightness', 3)).toBe(2)
    expect(clampFilterValue('brightness', -1)).toBe(0)
    expect(clampFilterValue('brightness', 1.2)).toBe(1.2)
    expect(clampFilterValue('grayscale', 2)).toBe(1)
    expect(clampFilterValue('soften' as never, 1)).toBe(0)
    expect(clampFilterValue('blur', 25)).toBe(20)
    expect(clampFilterValue('blur', -5)).toBe(0)
    expect(clampFilterValue('hue', 200)).toBe(180)
    expect(clampFilterValue('hue', -200)).toBe(-180)
    expect(clampFilterValue('vignette', 2)).toBe(1)
    expect(clampFilterValue('vignette', -1)).toBe(0)
    expect(clampFilterValue('sharpen', 9)).toBe(2)
  })

  it('非数字回落到中性值', () => {
    expect(clampFilterValue('brightness', Number.NaN)).toBe(1)
    expect(clampFilterValue('contrast', 'abc' as unknown as number)).toBe(1)
    expect(clampFilterValue('grayscale', undefined)).toBe(0)
    expect(clampFilterValue('blur', Infinity)).toBe(0)
  })
})

describe('clampFilterParams / isFilterKind', () => {
  it('只保留白名单 kind 并夹取数值,缺省补中性值', () => {
    const out = clampFilterParams({ brightness: 5, grayscale: -1, nope: 9 } as never)
    expect(out).toEqual({ ...FILTER_DEFAULTS, brightness: 2, grayscale: 0 })
    expect(isFilterKind('brightness')).toBe(true)
    expect(isFilterKind('sharpen')).toBe(true)
    expect(isFilterKind('invert')).toBe(false)
    expect(isFilterKind(null)).toBe(false)
  })

  it('null/undefined 返回完整中性值表', () => {
    expect(clampFilterParams(null)).toEqual(FILTER_DEFAULTS)
    expect(clampFilterParams(undefined)).toEqual(FILTER_DEFAULTS)
  })
})

describe('paramsToCss', () => {
  it('按白名单顺序输出 CSS filter,中性值省略', () => {
    expect(paramsToCss({ contrast: 1.1, brightness: 1.2 })).toBe('brightness(1.2) contrast(1.1)')
    expect(paramsToCss({ brightness: 1, contrast: 1, saturate: 1 })).toBe('')
    expect(paramsToCss({})).toBe('')
    expect(paramsToCss(null)).toBe('')
  })

  it('数值越界先 clamp、未知 kind 忽略、去掉浮点噪声', () => {
    expect(paramsToCss({ brightness: 5, grayscale: 0.3 })).toBe('brightness(2) grayscale(0.3)')
    expect(paramsToCss({ saturate: 0.1 + 0.2 })).toBe('saturate(0.3)')
    expect(paramsToCss({ sepia: 1, nope: 3 } as never)).toBe('sepia(1)')
  })

  it('blur 带 px 单位;sharpen 没有 CSS 等价,不输出', () => {
    expect(paramsToCss({ blur: 6 })).toBe('blur(6px)')
    expect(paramsToCss({ blur: 6.5, sharpen: 1.5 })).toBe('blur(6.5px)')
    expect(paramsToCss({ sharpen: 1 })).toBe('')
  })

  it('hue 输出 hue-rotate(vdeg) 并按白名单顺序排列;vignette 不进 CSS', () => {
    expect(paramsToCss({ hue: -90 })).toBe('hue-rotate(-90deg)')
    expect(paramsToCss({ hue: 30, sepia: 0.2, blur: 3 })).toBe('sepia(0.2) hue-rotate(30deg) blur(3px)')
    expect(paramsToCss({ hue: 0 })).toBe('')
    expect(paramsToCss({ hue: 999 })).toBe('hue-rotate(180deg)')
    expect(paramsToCss({ vignette: 0.5 })).toBe('')
    expect(paramsToCss({ vignette: 0.5, contrast: 1.2 })).toBe('contrast(1.2)')
  })
})

describe('paramsToVignette', () => {
  it('返回 clamp 后的暗角强度,缺省/非法回落中性值 0', () => {
    expect(paramsToVignette({ vignette: 0.3 })).toBe(0.3)
    expect(paramsToVignette({ vignette: 2 })).toBe(1)
    expect(paramsToVignette({ vignette: -1 })).toBe(0)
    expect(paramsToVignette({ brightness: 1.2 })).toBe(0)
    expect(paramsToVignette({})).toBe(0)
    expect(paramsToVignette(null)).toBe(0)
    expect(paramsToVignette(undefined)).toBe(0)
  })
})

describe('filtersToPreview', () => {
  it('把档位滤镜列表映射为 CSS 预览串', () => {
    expect(
      filtersToPreview([
        { kind: 'grayscale', value: 1 },
        { kind: 'contrast', value: 1.4 },
      ]),
    ).toBe('contrast(1.4) grayscale(1)')
    expect(filtersToPreview([])).toBe('')
    expect(filtersToPreview(undefined)).toBe('')
  })

  it('未知 kind 忽略、重复 kind 后者覆盖、越界 clamp', () => {
    expect(filtersToPreview([{ kind: 'invert', value: 1 }])).toBe('')
    expect(
      filtersToPreview([
        { kind: 'brightness', value: 0.5 },
        { kind: 'brightness', value: 1.5 },
      ]),
    ).toBe('brightness(1.5)')
    expect(
      filtersToPreview([
        { kind: 'saturate', value: 9 },
        { kind: 'sharpen', value: 2 },
      ]),
    ).toBe('saturate(2)')
  })
})

describe('buildStreamSrc', () => {
  it('原画档不带 profile,保持老地址', () => {
    expect(buildStreamSrc('/lib1/电影/测试 1.mp4')).toBe(
      '/api/stream?vpath=%2Flib1%2F%E7%94%B5%E5%BD%B1%2F%E6%B5%8B%E8%AF%95%201.mp4',
    )
    expect(buildStreamSrc('/lib1/a.mp4', 'original')).toBe('/api/stream?vpath=%2Flib1%2Fa.mp4')
    expect(buildStreamSrc('/lib1/a.mp4', '')).toBe('/api/stream?vpath=%2Flib1%2Fa.mp4')
    expect(buildStreamSrc('/lib1/a.mp4', null)).toBe('/api/stream?vpath=%2Flib1%2Fa.mp4')
  })

  it('非原画档追加 profile 参数并转义', () => {
    expect(buildStreamSrc('/lib1/a.mp4', '720p')).toBe('/api/stream?vpath=%2Flib1%2Fa.mp4&profile=720p')
    expect(buildStreamSrc('/lib1/a.mp4', 'mobile lite')).toBe(
      '/api/stream?vpath=%2Flib1%2Fa.mp4&profile=mobile%20lite',
    )
  })

  it('可选 t 参数(正整数秒,向下取整;非法/非正忽略),顺序为 profile → t', () => {
    expect(buildStreamSrc('/lib1/a.mp4', '480p', { t: 42.9 })).toBe(
      '/api/stream?vpath=%2Flib1%2Fa.mp4&profile=480p&t=42',
    )
    expect(buildStreamSrc('/lib1/a.mp4', 'original', { t: 10 })).toBe('/api/stream?vpath=%2Flib1%2Fa.mp4&t=10')
    expect(buildStreamSrc('/lib1/a.mp4', '720p', { t: 0 })).toBe('/api/stream?vpath=%2Flib1%2Fa.mp4&profile=720p')
    expect(buildStreamSrc('/lib1/a.mp4', '720p', { t: -3 })).toBe('/api/stream?vpath=%2Flib1%2Fa.mp4&profile=720p')
    expect(buildStreamSrc('/lib1/a.mp4', '720p', { t: Number.NaN })).toBe(
      '/api/stream?vpath=%2Flib1%2Fa.mp4&profile=720p',
    )
  })
})

describe('FILTER_PRESETS 滤镜预设', () => {
  it('包含约定的通用预设且 id 唯一', () => {
    const ids = FILTER_PRESETS.map((p) => p.id)
    expect(ids).toEqual([
      'original',
      'vivid',
      'warm',
      'film',
      'mono',
      'soft',
      'sharp',
      'cool',
      'sunset',
      'dream',
      'noir',
      'vintage',
    ])
    expect(new Set(ids).size).toBe(ids.length)
    for (const p of FILTER_PRESETS) {
      expect(p.label.length).toBeGreaterThan(0)
      expect(p.desc.length).toBeGreaterThan(0)
    }
    expect(FILTER_PRESETS.find((p) => p.id === 'original')?.params).toEqual({})
  })

  it('预设值都在白名单区间内,且只使用白名单 kind', () => {
    for (const preset of FILTER_PRESETS) {
      for (const [kind, value] of Object.entries(preset.params)) {
        expect(isFilterKind(kind)).toBe(true)
        const rule = FILTER_RULES[kind as keyof typeof FILTER_RULES]
        expect(typeof value).toBe('number')
        expect(value as number).toBeGreaterThanOrEqual(rule.min)
        expect(value as number).toBeLessThanOrEqual(rule.max)
      }
    }
  })

  it('预设与任务约定的参数一致', () => {
    const byId = Object.fromEntries(FILTER_PRESETS.map((p) => [p.id, p.params]))
    expect(byId.vivid).toEqual({ saturate: 1.3, contrast: 1.08, sharpen: 0.3 })
    expect(byId.warm).toEqual({ brightness: 1.08, saturate: 1.12, sepia: 0.15, sharpen: 0.2 })
    expect(byId.film).toEqual({ contrast: 1.12, saturate: 0.85, sepia: 0.25, sharpen: 0.2 })
    expect(byId.mono).toEqual({ grayscale: 1, contrast: 1.15, sharpen: 0.3 })
    expect(byId.soft).toEqual({ brightness: 1.04, contrast: 0.96, saturate: 1.05, blur: 0.6 })
    expect(byId.sharp).toEqual({ sharpen: 0.8, contrast: 1.08, saturate: 1.05 })
    expect(byId.cool).toEqual({ hue: -10, brightness: 1.03, contrast: 1.06, saturate: 1.1 })
    expect(byId.sunset).toEqual({
      brightness: 1.04,
      contrast: 1.1,
      saturate: 1.22,
      hue: -8,
      sepia: 0.12,
      vignette: 0.25,
    })
    expect(byId.dream).toEqual({ brightness: 1.06, saturate: 1.15, blur: 0.5, hue: 6, vignette: 0.15 })
    expect(byId.noir).toEqual({ brightness: 0.95, contrast: 1.2, saturate: 0.9, sharpen: 0.3, vignette: 0.5 })
    expect(byId.vintage).toEqual({ sepia: 0.35, saturate: 0.85, contrast: 1.05, hue: -5, vignette: 0.3 })
  })
})

describe('paramsToFilterSpecs / filtersToParams', () => {
  it('只输出非中性值、按白名单顺序排列', () => {
    expect(
      paramsToFilterSpecs({ sharpen: 0.8, brightness: 1.08, contrast: 1, saturate: 1, blur: 0, sepia: 0 }),
    ).toEqual([
      { kind: 'brightness', value: 1.08 },
      { kind: 'sharpen', value: 0.8 },
    ])
    expect(paramsToFilterSpecs(FILTER_DEFAULTS)).toEqual([])
    expect(paramsToFilterSpecs({})).toEqual([])
    expect(paramsToFilterSpecs(null)).toEqual([])
  })

  it('数值 clamp、未知 kind 丢弃、非数字回落到中性值', () => {
    expect(paramsToFilterSpecs({ brightness: 9, saturate: -3, grayscale: 1 })).toEqual([
      { kind: 'brightness', value: 2 },
      { kind: 'saturate', value: 0 },
      { kind: 'grayscale', value: 1 },
    ])
    expect(paramsToFilterSpecs({ invert: 1, contrast: Number.NaN } as never)).toEqual([])
    expect(paramsToFilterSpecs({ blur: 99 })).toEqual([{ kind: 'blur', value: 20 }])
  })

  it('filtersToParams 补全中性值、忽略未知 kind、后者覆盖并 clamp', () => {
    expect(
      filtersToParams([
        { kind: 'grayscale', value: 1 },
        { kind: 'invert', value: 1 },
        { kind: 'contrast', value: 9 },
      ]),
    ).toEqual({ ...FILTER_DEFAULTS, grayscale: 1, contrast: 2 })
    expect(filtersToParams([])).toEqual(FILTER_DEFAULTS)
    expect(filtersToParams(undefined)).toEqual(FILTER_DEFAULTS)
  })

  it('filtersToPreview 同样映射 hue/vignette(暗角不进 CSS)', () => {
    expect(
      filtersToPreview([
        { kind: 'hue', value: -10 },
        { kind: 'vignette', value: 0.25 },
      ]),
    ).toBe('hue-rotate(-10deg)')
  })

  it('预设参数转 FilterSpec 后保留全部非中性项(与 clamp 后参数一致)', () => {
    for (const preset of FILTER_PRESETS) {
      const specs = paramsToFilterSpecs(preset.params)
      for (const spec of specs) {
        expect(spec.value).toBe(preset.params[spec.kind])
      }
      const expectedCount = Object.entries(preset.params).filter(
        ([kind, v]) => v !== FILTER_RULES[kind as keyof typeof FILTER_RULES].neutral,
      ).length
      expect(specs.length).toBe(expectedCount)
    }
  })
})

describe('streamBaseSeconds / buildSubtitleSrc', () => {
  it('从流地址解析转码起点 t=', () => {
    expect(streamBaseSeconds('/api/stream?vpath=%2Flib1%2Fa.mp4&profile=480p&t=42')).toBe(42)
    expect(streamBaseSeconds('/api/stream?vpath=%2Flib1%2Fa.mp4&t=7.5')).toBe(7.5)
    expect(streamBaseSeconds('/api/stream?vpath=%2Flib1%2Fa.mp4')).toBe(0)
    expect(streamBaseSeconds('/api/stream?vpath=%2Ftmp%2Fa.mp4')).toBe(0)
    expect(streamBaseSeconds('')).toBe(0)
  })

  it('转码流带 t= 时给字幕追加 shift,原画/已带 shift 不改', () => {
    const sub = '/api/subtitle/content?vpath=%2Flib1%2Fa.srt'
    expect(buildSubtitleSrc(sub, '/api/stream?vpath=%2Flib1%2Fa.mp4&profile=480p&t=42')).toBe(
      `${sub}&shift=42`,
    )
    expect(buildSubtitleSrc(sub, '/api/stream?vpath=%2Flib1%2Fa.mp4')).toBe(sub)
    expect(buildSubtitleSrc(`${sub}&shift=5`, '/api/stream?vpath=%2Flib1%2Fa.mp4&t=42')).toBe(
      `${sub}&shift=5`,
    )
  })
})

// 画质档位展示文案的服务端唯一来源:前端只渲染 label/note,缺省回退 id,不拼中文译名。
// 读源码做棘轮,防止「原画 / 转码 ≤1080p / 当前不可用」这类硬编码档位文案回抄进发布链路。
describe('画质档位文案只来自服务端', () => {
  const read = (rel: string): string => readFileSync(new URL(rel, import.meta.url), 'utf8')
  const PUBLISH_PATH = [
    '../features/player/QualityMenu.vue',
    '../features/player/NetworkSuggestBanner.vue',
    '../features/media/MediaQualityControl.vue',
  ]

  it('播放器清晰度菜单 / 弱网建议条 / 媒体库画质入口不硬编码档位译名', () => {
    const banned = ['原画', '流畅', '增强', '省流', '极速', '超清', '转码 ≤', '当前不可用', '该清晰度']
    for (const rel of PUBLISH_PATH) {
      const src = read(rel)
      for (const word of banned) {
        expect(src.includes(word), `${rel} 不应硬编码档位文案「${word}」`).toBe(false)
      }
    }
  })

  it('QualityMenu 不再自建兜底 original 条目,label 回退档位 id', () => {
    const src = read('../features/player/QualityMenu.vue')
    expect(src.includes('FALLBACK_ORIGINAL')).toBe(false)
    expect(src).toMatch(/\(p\.label \?\? ''\)\.trim\(\) \|\| p\.id/)
  })
})

describe('presetsFromProfiles 服务端滤镜预设', () => {
  const base = {
    clarity: { mode: 'transcode', maxWidth: 0, maxHeight: 0, videoBps: 8000000, audioBps: 160000 },
    available: true,
    label: '鲜艳',
    note: '提高饱和度',
    filters: [
      { kind: 'saturate', value: 1.3 },
      { kind: 'contrast', value: 1.08 },
      { kind: 'sharpen', value: 0.3 },
    ],
  }

  it('内置 preset 标记档位转为本地 id 相同时的预设(去掉 preset- 前缀、参数归一化)', () => {
    const out = presetsFromProfiles([
      { ...base, id: 'preset-vivid', kind: 'filter', preset: true },
      {
        id: 'look-custom',
        kind: 'filter',
        preset: true,
        label: '自定义预设',
        note: '管理端新建',
        available: true,
        clarity: base.clarity,
        filters: [{ kind: 'sepia', value: 0.5 }],
      },
    ])
    expect(out.map((p) => p.id)).toEqual(['vivid', 'look-custom'])
    expect(out[0].label).toBe('鲜艳')
    expect(out[0].desc).toBe('提高饱和度')
    expect(out[0].params.saturate).toBe(1.3)
    expect(out[0].params.brightness).toBe(1)
    expect(out[1].label).toBe('自定义预设')
    expect(out[1].params.sepia).toBe(0.5)
  })

  it('用户烧录滤镜(无 preset)、不可用项、非滤镜档与缺 id 均被排除', () => {
    const out = presetsFromProfiles([
      { ...base, id: 'filter-abc123', kind: 'filter' },
      { ...base, id: 'preset-off', kind: 'filter', preset: true, available: false },
      { ...base, id: 'preset-clarity', kind: 'clarity', preset: true },
      { ...base, id: 'preset-empty', kind: 'filter', preset: true, filters: [] },
      { ...base, id: 'preset-vintage', kind: 'filter', preset: true },
    ])
    expect(out.map((p) => p.id)).toEqual(['vintage'])
  })

  it('旧服务端无 preset 字段 / 空输入返回空数组(面板回退本地预设)', () => {
    expect(
      presetsFromProfiles([{ ...base, id: 'preset-vivid', kind: 'filter' }]),
    ).toEqual([])
    expect(presetsFromProfiles([])).toEqual([])
    expect(presetsFromProfiles(null)).toEqual([])
  })
})
