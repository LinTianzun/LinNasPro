/**
 * 弱网检测与低流量档建议(task-6 契约)。
 *
 * 只做「建议」:本模块不触发任何切换;由播放器/store 决定是否展示 NetworkSuggestBanner,
 * 最终切档仍由用户点击触发,绝不在弱网下静默改画质。
 */

/** 省流量档优先级从高到低(与任务契约一致)。 */
export const LOW_DATA_PROFILE_IDS: readonly string[] = ['mobile-data', '480p', 'mobile-lite'] as const

/** 浏览器 Network Information API 的最小结构(不是标准 API,缺失时按不弱网处理)。 */
export interface NetworkConnectionInfo {
  saveData?: boolean
  effectiveType?: string
  downlink?: number
}

/** 慢速网络有效类型(4g 不算弱网,除非 saveData 或 downlink 很低)。 */
const SLOW_EFFECTIVE_TYPES = new Set(['slow-2g', '2g', '3g'])

/** 低带宽阈值(Mbps)。 */
const LOW_DOWNLINK_MBPS = 1

/**
 * 判断当前连接是否属于弱网:
 * - 用户开启省流量模式(saveData) → 弱网;
 * - effectiveType 为 slow-2g / 2g / 3g → 弱网;
 * - downlink < 1 Mbps → 弱网。
 *
 * 可显式传入 connection 便于单测与复用;不传时安全读取 `navigator.connection`。
 * 任何字段缺失都按「非弱网」处理——误报提示比漏报更打扰。
 */
export function isWeakNetworkConnection(connection?: NetworkConnectionInfo | null): boolean {
  let info: NetworkConnectionInfo | null | undefined = connection
  if (info === undefined) {
    try {
      const nav = typeof navigator !== 'undefined' ? (navigator as Navigator & { connection?: NetworkConnectionInfo }) : undefined
      info = nav?.connection ?? null
    } catch {
      info = null
    }
  }
  if (!info) return false
  if (info.saveData === true) return true
  if (typeof info.effectiveType === 'string' && SLOW_EFFECTIVE_TYPES.has(info.effectiveType.toLowerCase())) return true
  if (typeof info.downlink === 'number' && Number.isFinite(info.downlink) && info.downlink < LOW_DOWNLINK_MBPS) return true
  return false
}

/** 与 pickLowProfile 配合的最小 profile 形状(只依赖 id / available)。 */
export interface LowProfileCandidate {
  id: string
  available?: boolean
}

/**
 * 从服务端下发的高/低档列表里挑一个建议切换的省流量档:
 * 按 LOW_DATA_PROFILE_IDS 的优先级,选出「可用、存在、且不是当前档」的第一个。
 * 没有可建议的档位时返回空字符串(调用方据此不展示提示)。
 */
export function pickLowProfile<T extends LowProfileCandidate>(
  profiles: readonly T[] | null | undefined,
  currentId: string,
): string {
  if (!profiles || !profiles.length) return ''
  for (const id of LOW_DATA_PROFILE_IDS) {
    if (id === currentId) continue
    const hit = profiles.find((p) => p.id === id)
    if (hit && hit.available !== false) return id
  }
  return ''
}
