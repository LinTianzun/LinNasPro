// API 层的离线状态单一事实源。
//
// 由两路信号驱动:
//  1) 浏览器 `navigator.onLine` + window online/offline 事件(见 AppLayout);
//  2) `client.ts` 里每次请求的成功 / 失败上报(连续网络级失败 → degraded)。
// 纯判定逻辑在 `@/lib/offlineState`,这里只维护响应式快照与「已恢复」事件。
import { reactive } from 'vue'
import {
  computeOfflineState,
  isNetworkLevelFailure,
  OFFLINE_FAILURE_THRESHOLD,
  type OfflineState,
} from '@/lib/offlineState'

export interface ApiOfflineSnapshot {
  /** 浏览器/系统是否报告有网络 */
  online: boolean
  /** 连续网络级失败次数(成功一次清零) */
  consecutiveFailures: number
  /** 合成后的三态 */
  state: OfflineState
  /** 列表最近一次用缓存兜底的时间戳;横幅据此显示「数据来自 N 分钟前」 */
  cacheAt: number | null
}

export const apiOffline = reactive<ApiOfflineSnapshot>({
  online: typeof navigator !== 'undefined' ? navigator.onLine : true,
  consecutiveFailures: 0,
  state: 'online',
  cacheAt: null,
})

function recompute(): void {
  apiOffline.state = computeOfflineState({
    online: apiOffline.online,
    consecutiveFailures: apiOffline.consecutiveFailures,
    failureThreshold: OFFLINE_FAILURE_THRESHOLD,
  })
  // 一旦回到在线,缓存兜底标记也一并清掉,横幅自然消失。
  if (apiOffline.state === 'online') apiOffline.cacheAt = null
}

/** 浏览器 online/offline 事件 / 初始同步调用。 */
export function setOnline(online: boolean): void {
  apiOffline.online = online
  if (online) apiOffline.consecutiveFailures = 0
  recompute()
}

/** 任意一次请求拿到响应(不论 2xx/4xx/5xx)都说明网络可达。 */
export function recordRequestSuccess(): void {
  apiOffline.consecutiveFailures = 0
  recompute()
}

/** 请求失败上报:只有「网络级失败」才累计;带 HTTP 状态码说明服务器可达。 */
export function recordRequestFailure(error: unknown): void {
  if (isNetworkLevelFailure(error)) apiOffline.consecutiveFailures += 1
  else apiOffline.consecutiveFailures = 0
  recompute()
}

/** 文件/聚合列表用缓存兜底时登记时间,让横幅显示「数据来自 N 分钟前」。 */
export function markCacheServed(at: number): void {
  apiOffline.cacheAt = at
}

export function clearCacheServed(): void {
  apiOffline.cacheAt = null
}

export function isOffline(): boolean {
  return apiOffline.state !== 'online'
}

// ---- 「已恢复」事件:让当前页面静默刷新(而不是整页 reload) ----
type RecoverListener = () => void
const recoverListeners = new Set<RecoverListener>()

/** 订阅恢复事件,返回取消订阅函数。 */
export function onRecovered(fn: RecoverListener): () => void {
  recoverListeners.add(fn)
  return () => recoverListeners.delete(fn)
}

/** 由 AppLayout 在「online + 一次探测成功」后调用。 */
export function emitRecovered(): void {
  for (const fn of Array.from(recoverListeners)) {
    try {
      fn()
    } catch {
      /* 单个监听抛错不影响其它订阅者 */
    }
  }
}
