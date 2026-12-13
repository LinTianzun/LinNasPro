// 离线状态纯逻辑:三态判定、缓存时间文案、是否允许退化到缓存。
//
// 这里不依赖 Vue / Pinia / fetch,方便直接单测。响应式的 api 层状态放在
// `src/api/offline.ts`,它复用本文件的纯函数。

/** 连接三态:
 *  - online   在线,一切正常
 *  - offline  明确断网(navigator.onLine === false 或系统网络回调报告无网)
 *  - degraded 有网但连续请求失败(弱网 / 服务端暂时不可达),也应显示缓存与提示
 */
export type OfflineState = 'online' | 'offline' | 'degraded'

/** 连续网络级失败达到这个次数即视为 degraded。 */
export const OFFLINE_FAILURE_THRESHOLD = 2

export interface OfflineSignals {
  /** navigator.onLine / 系统网络回调 */
  online: boolean
  /** 连续的网络级失败次数(成功一次即清零) */
  consecutiveFailures: number
  /** 阈值,默认 OFFLINE_FAILURE_THRESHOLD */
  failureThreshold?: number
}

/** 把「网络可用性 + 连续失败次数」合成三态。 */
export function computeOfflineState(s: OfflineSignals): OfflineState {
  if (!s.online) return 'offline'
  const threshold = s.failureThreshold && s.failureThreshold > 0
    ? s.failureThreshold
    : OFFLINE_FAILURE_THRESHOLD
  if (s.consecutiveFailures >= threshold) return 'degraded'
  return 'online'
}

/**
 * 取异常的 HTTP 状态码;没有拿到响应(连接失败 / 超时 / DNS)返回 null。
 * 只认 `status` 字段:前端 `ApiError` 带 status,普通 TypeError 没有。
 */
function httpStatusOf(error: unknown): number | null {
  if (error && typeof error === 'object' && 'status' in error) {
    const v = (error as { status?: unknown }).status
    if (typeof v === 'number') return v
  }
  return null
}

/**
 * 是否允许退化到缓存:只有「网络级失败」(没拿到 HTTP 响应)才用缓存。
 * 权限 / 404 / 5xx 等带状态码的错误必须如实报错,不能被缓存掩盖。
 */
export function shouldUseCache(error: unknown): boolean {
  const status = httpStatusOf(error)
  return status === null || status <= 0
}

/** 该错误是否属于「网络级失败」(用于统计连续失败次数)。 */
export function isNetworkLevelFailure(error: unknown): boolean {
  return shouldUseCache(error)
}

/**
 * 把缓存时间戳换算成「刚刚 / N 分钟前 / N 小时前 / N 天前」。
 * 未来时间戳(时钟回拨)按「刚刚」处理,避免出现负数。
 */
export function cacheAgeText(cachedAt: number, now: number = Date.now()): string {
  const diff = now - cachedAt
  if (!Number.isFinite(diff) || diff <= 0) return '刚刚'
  const minutes = Math.floor(diff / 60_000)
  if (minutes < 1) return '刚刚'
  if (minutes < 60) return `${minutes} 分钟前`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours} 小时前`
  const days = Math.floor(hours / 24)
  return `${days} 天前`
}
