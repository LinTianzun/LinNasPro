// 「稍后再说」的行为逻辑:成功才跳转概览页,失败留在向导页并给出可读提示。
// 这里不依赖 Vue / 路由 / store,方便直接单测(组件只负责接线与渲染)。

import { isNetworkLevelFailure } from '@/lib/offlineState'

/** 网络 / 服务异常的兜底文案:没拿到服务端响应(断网、超时、服务没起)。 */
export const SETUP_SKIP_NETWORK_MESSAGE = '无法连接服务端,请检查网络或服务是否在运行'
/** 普通失败的兜底文案:服务端返回了错误但没给出可读原因。 */
export const SETUP_SKIP_FALLBACK_MESSAGE = '跳过向导失败,请稍后重试'

export interface SetupSkipDeps {
  /** 标记初始化完成(对应 auth.completeSetup)。 */
  completeSetup: () => Promise<unknown>
  /** 成功后的动作(通常是跳转概览页)。 */
  onSuccess: () => void
  /** 失败后的提示(通常是 toast + 页内错误条)。 */
  onError: (message: string) => void
}

/** 取出异常里可读的文字(没有就当空)。 */
function readableMessage(error: unknown): string {
  if (error && typeof error === 'object' && 'message' in error) {
    const m = (error as { message?: unknown }).message
    if (typeof m === 'string') return m.trim()
  }
  return ''
}

/**
 * 把失败原因翻成用户能看懂、能知道下一步做什么的句子。
 * 网络 / 服务异常(status ≤ 0 或没有 status,即没拿到 HTTP 响应)与服务端
 * 返回的普通错误分开说;有可读原因就带上原因,没有就用兜底文案。
 */
export function setupSkipErrorMessage(error: unknown): string {
  const detail = readableMessage(error)
  if (isNetworkLevelFailure(error)) {
    return detail ? `无法连接服务端:${detail}` : SETUP_SKIP_NETWORK_MESSAGE
  }
  return detail ? `跳过向导失败:${detail}` : SETUP_SKIP_FALLBACK_MESSAGE
}

/**
 * 执行一次「稍后再说」;返回 true 表示已成功完成(调用方据此跳转)。
 * 失败时只回调 onError,不跳转 —— 页面留在向导,用户能看到提示。
 */
export async function skipSetup(deps: SetupSkipDeps): Promise<boolean> {
  try {
    await deps.completeSetup()
  } catch (e) {
    deps.onError(setupSkipErrorMessage(e))
    return false
  }
  deps.onSuccess()
  return true
}
