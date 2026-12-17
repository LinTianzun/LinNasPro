import { describe, expect, it } from 'vitest'
import {
  FILTER_DEFAULTS,
  FILTER_KINDS,
  FILTER_RULES,
  FILTER_WHITELIST,
  buildStreamSrc,
  clampFilterParams,
  clampFilterValue,
  filtersToPreview,
  isFilterKind,
  paramsToCss,
} from './qualityFilters'

describe('qualityFilters 白名单表(与 §7.1 一致)', () => {
  it('7 种滤镜按固定顺序、无重复、字段齐全', () => {
    expect([...FILTER_KINDS]).toEqual([
      'brightness',
      'contrast',
      'saturate',
      'grayscale',
      'sepia',
      'blur',
      'sharpen',
    ])
    expect(new Set(FILTER_KINDS).size).toBe(7)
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
      blur: [0, 20, 0],
      sharpen: [0, 2, 0],
    }
    for (const rule of FILTER_WHITELIST) {
      expect([rule.min, rule.max, rule.neutral]).toEqual(ranges[rule.kind])
    }
  })

  it('CSS 映射表:除 sharpen 外都有 CSS 等价函数,sharpen 明确无 CSS 等价', () => {
    expect(FILTER_RULES.brightness.cssFn).toBe('brightness')
    expect(FILTER_RULES.contrast.cssFn).toBe('contrast')
    expect(FILTER_RULES.saturate.cssFn).toBe('saturate')
    expect(FILTER_RULES.grayscale.cssFn).toBe('grayscale')
    expect(FILTER_RULES.sepia.cssFn).toBe('sepia')
    expect(FILTER_RULES.blur.cssFn).toBe('blur')
    expect(FILTER_RULES.sharpen.cssFn).toBeUndefined()
  })

  it('ffmpeg 映射表与 §7.1 右列一致(灰度/怀旧/模糊/锐化是近似公式)', () => {
    expect(FILTER_RULES.brightness.ffmpeg).toContain('eq=brightness=(v-1)*0.5')
    expect(FILTER_RULES.contrast.ffmpeg).toContain('eq=contrast=v')
    expect(FILTER_RULES.saturate.ffmpeg).toContain('eq=saturation=v')
    expect(FILTER_RULES.grayscale.ffmpeg).toContain('eq=saturation=1-v')
    expect(FILTER_RULES.sepia.ffmpeg).toContain('colorchannelmixer')
    expect(FILTER_RULES.blur.ffmpeg).toContain('gblur=sigma=v*0.5')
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
