import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  LOW_DATA_PROFILE_IDS,
  isWeakNetworkConnection,
  pickLowProfile,
  type LowProfileCandidate,
} from './networkQuality'

describe('isWeakNetworkConnection', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('LOW_DATA_PROFILE_IDS 按契约顺序固定', () => {
    expect([...LOW_DATA_PROFILE_IDS]).toEqual(['mobile-data', '480p', 'mobile-lite'])
  })

  it('saveData 开启即弱网,无论 effectiveType/downlink', () => {
    expect(isWeakNetworkConnection({ saveData: true })).toBe(true)
    expect(isWeakNetworkConnection({ saveData: true, effectiveType: '4g', downlink: 10 })).toBe(true)
  })

  it('effectiveType 为 slow-2g / 2g / 3g 判为弱网;4g 且带宽正常不判弱网', () => {
    expect(isWeakNetworkConnection({ effectiveType: 'slow-2g' })).toBe(true)
    expect(isWeakNetworkConnection({ effectiveType: '2g' })).toBe(true)
    expect(isWeakNetworkConnection({ effectiveType: '3g' })).toBe(true)
    expect(isWeakNetworkConnection({ effectiveType: '4g', downlink: 5 })).toBe(false)
    expect(isWeakNetworkConnection({ effectiveType: '4g' })).toBe(false)
  })

  it('downlink < 1 Mbps 判弱网,边界 1 Mbps 不算弱网', () => {
    expect(isWeakNetworkConnection({ downlink: 0.4 })).toBe(true)
    expect(isWeakNetworkConnection({ downlink: 0.99 })).toBe(true)
    expect(isWeakNetworkConnection({ downlink: 1 })).toBe(false)
    expect(isWeakNetworkConnection({ downlink: 1.5 })).toBe(false)
  })

  it('字段缺失 / null / NaN 一律按非弱网处理', () => {
    expect(isWeakNetworkConnection({})).toBe(false)
    expect(isWeakNetworkConnection(null)).toBe(false)
    expect(isWeakNetworkConnection({ downlink: Number.NaN })).toBe(false)
    expect(isWeakNetworkConnection({ effectiveType: undefined })).toBe(false)
  })

  it('不传参数时安全读取 navigator.connection,缺失或 undefined 返回 false', () => {
    // Node 环境里没有 navigator.connection
    expect(isWeakNetworkConnection()).toBe(false)
    vi.stubGlobal('navigator', undefined)
    expect(isWeakNetworkConnection()).toBe(false)
    vi.stubGlobal('navigator', { connection: { effectiveType: '2g' } })
    expect(isWeakNetworkConnection()).toBe(true)
    vi.stubGlobal('navigator', { connection: { effectiveType: '4g', downlink: 8 } })
    expect(isWeakNetworkConnection()).toBe(false)
  })
})

describe('pickLowProfile', () => {
  const all: LowProfileCandidate[] = [
    { id: 'original', available: true },
    { id: 'mobile-data', available: true },
    { id: '480p', available: true },
    { id: 'mobile-lite', available: true },
  ]

  it('按 LOW_DATA_PROFILE_IDS 优先级建议第一个可用的低流量档', () => {
    expect(pickLowProfile(all, 'original')).toBe('mobile-data')
    expect(pickLowProfile(all, 'mobile-data')).toBe('480p')
    expect(pickLowProfile(all, '480p')).toBe('mobile-data')
    expect(pickLowProfile(all, 'mobile-lite')).toBe('mobile-data')
  })

  it('跳过不可用/不存在的档位;已处于唯一低流量档时返回空串', () => {
    expect(pickLowProfile([{ id: 'mobile-data', available: false }, { id: '480p', available: true }], 'original')).toBe('480p')
    expect(pickLowProfile([{ id: '480p', available: true }], 'original')).toBe('480p')
    expect(pickLowProfile([{ id: '480p', available: true }], '480p')).toBe('')
    expect(pickLowProfile([{ id: 'mobile-lite', available: true }], 'mobile-lite')).toBe('')
  })

  it('available 缺省视为可用;空列表 / null 返回空串;不会建议 original 等非低流量档', () => {
    expect(pickLowProfile([{ id: '480p' }, { id: 'original' }], 'original')).toBe('480p')
    expect(pickLowProfile([{ id: 'original', available: true }], 'original')).toBe('')
    expect(pickLowProfile([], 'original')).toBe('')
    expect(pickLowProfile(null, 'original')).toBe('')
    expect(pickLowProfile(undefined, 'original')).toBe('')
  })
})
