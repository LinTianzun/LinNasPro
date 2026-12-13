import { describe, expect, it } from 'vitest'
import {
  OFFLINE_FAILURE_THRESHOLD,
  cacheAgeText,
  computeOfflineState,
  isNetworkLevelFailure,
  shouldUseCache,
} from './offlineState'

/** 构造一个带 status 的伪 ApiError(不 import client,避免拉入浏览器依赖)。 */
function apiError(status: number): Error & { status: number } {
  const e = new Error(`http ${status}`) as Error & { status: number }
  e.status = status
  return e
}

describe('computeOfflineState', () => {
  it('无网络时无论失败次数都是 offline', () => {
    expect(computeOfflineState({ online: false, consecutiveFailures: 0 })).toBe('offline')
    expect(computeOfflineState({ online: false, consecutiveFailures: 99 })).toBe('offline')
  })

  it('有网络且失败次数低于阈值是 online', () => {
    expect(computeOfflineState({ online: true, consecutiveFailures: 0 })).toBe('online')
    expect(
      computeOfflineState({ online: true, consecutiveFailures: OFFLINE_FAILURE_THRESHOLD - 1 }),
    ).toBe('online')
  })

  it('有网络但连续失败达到阈值降级为 degraded', () => {
    expect(
      computeOfflineState({ online: true, consecutiveFailures: OFFLINE_FAILURE_THRESHOLD }),
    ).toBe('degraded')
  })

  it('阈值可覆盖,非法阈值回退默认值', () => {
    expect(computeOfflineState({ online: true, consecutiveFailures: 3, failureThreshold: 3 })).toBe(
      'degraded',
    )
    expect(computeOfflineState({ online: true, consecutiveFailures: 1, failureThreshold: 0 })).toBe(
      'online',
    )
  })
})

describe('shouldUseCache / isNetworkLevelFailure', () => {
  it('没有 HTTP 状态(连接失败/超时)属于网络级失败,可用缓存', () => {
    expect(shouldUseCache(new TypeError('Failed to fetch'))).toBe(true)
    expect(shouldUseCache(new Error('timeout'))).toBe(true)
    expect(shouldUseCache(apiError(0))).toBe(true)
    expect(isNetworkLevelFailure(new TypeError('Failed to fetch'))).toBe(true)
  })

  it('带 HTTP 状态码的错误(403/404/500)不得用缓存掩盖', () => {
    for (const s of [401, 403, 404, 500, 502]) {
      expect(shouldUseCache(apiError(s))).toBe(false)
      expect(isNetworkLevelFailure(apiError(s))).toBe(false)
    }
  })

  it('非对象错误按网络级处理(保守退化到缓存)', () => {
    expect(shouldUseCache('boom')).toBe(true)
    expect(shouldUseCache(null)).toBe(true)
  })
})

describe('cacheAgeText', () => {
  const base = 1_700_000_000_000
  it('小于 1 分钟显示刚刚', () => {
    expect(cacheAgeText(base, base + 30_000)).toBe('刚刚')
  })
  it('分钟 / 小时 / 天分级', () => {
    expect(cacheAgeText(base, base + 5 * 60_000)).toBe('5 分钟前')
    expect(cacheAgeText(base, base + 3 * 3_600_000)).toBe('3 小时前')
    expect(cacheAgeText(base, base + 2 * 86_400_000)).toBe('2 天前')
  })
  it('未来时间戳(时钟回拨)按刚刚处理', () => {
    expect(cacheAgeText(base + 10_000, base)).toBe('刚刚')
  })
  it('非法时间戳按刚刚处理', () => {
    expect(cacheAgeText(Number.NaN, base)).toBe('刚刚')
  })
})
