/**
 * 存储端纯 UI 助手：命中区尺寸计算 + 错误文案友好化。
 *
 * 1) hitSize：把「命中区尺寸」抽成纯函数，供组件按是否移动端取桌面 36 / 移动 44。
 *    审核要求（docs/WEB_UI_AUDIT_2026-12-18.md §三.6）：桌面 ≥36、移动 ≥44。
 * 2) friendlyError：把原始 JS 异常映射为简短中文友好文案，避免把英文堆栈直接上屏。
 */

/** 移动端断点（px）：≤900px 视为移动端触控场景，命中区放大到 44px。
 *  与 `web/src/styles/tokens.css` 的 `--icon-hit-sm` 媒体查询（max-width:900px）保持一致，
 *  并满足审核「移动 ≥44」的要求。 */
export const HIT_MOBILE_BREAKPOINT = 900

/** 桌面命中区（px）。 */
export const HIT_DESKTOP = 36

/** 移动端命中区（px）。 */
export const HIT_MOBILE = 44

/**
 * 命中区尺寸：移动端 44、桌面 36。
 * @param isMobile 是否处于移动端（≤HIT_MOBILE_BREAKPOINT）。
 */
export function hitSize(isMobile: boolean): number {
  return isMobile ? HIT_MOBILE : HIT_DESKTOP
}

/**
 * 把原始异常映射为简短中文友好文案。三种分支（网络 / HTTP / 未知）都返回非空中文，
 * 且不包含原始异常里的英文堆栈片段（原始细节由调用方放到 title 或 console.debug）。
 * @param e 原始异常。
 * @param fallback 未知异常时的默认文案。
 */
export function friendlyError(e: unknown, fallback = '操作失败，请稍后重试'): string {
  const msg = e instanceof Error ? e.message : String(e ?? '')
  const m = msg.toLowerCase()

  // 1) 网络类：fetch 失败 / 断网 / 超时 / 中止 / socket 等。
  if (
    /network|failed to fetch|load failed|net::|timeout|aborted|econn|socket|offline|fetch\b|connection/i.test(
      m
    )
  ) {
    return '网络连接失败，请检查网络后重试'
  }

  // 2) HTTP / 服务端返回类：带状态码或明确的请求失败语义。
  const status = extractStatus(e)
  if (status != null) {
    return `请求失败（${status}），请稍后重试`
  }
  if (/http|request failed|response|status code|api error|server error/i.test(m)) {
    return '请求失败，请稍后重试'
  }

  // 3) 未知异常：通用友好文案（不透露原始英文细节）。
  return fallback
}

/** 从异常对象提取 HTTP 状态码（若存在且为 100–599 的整数）。 */
function extractStatus(e: unknown): number | null {
  if (e === null || typeof e !== 'object') return null
  const obj = e as Record<string, unknown>
  const s = obj.status ?? obj.statusCode ?? obj.code
  if (typeof s === 'number' && Number.isInteger(s) && s >= 100 && s <= 599) return s
  return null
}
