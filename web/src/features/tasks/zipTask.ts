// 解压 / 打包任务的纯逻辑(不依赖 Vue / API,便于 Vitest 单测)。
// - 解压失败重试:是否可重试、剩余次数、进度文案(对齐 server/zip_extract.go)。
// - 字节格式化与打包完整性字段提取(task.meta 来自 server/downloads.go)。
import { fmtSize } from '@/lib/format'

/** 服务端约定的解压重试上限(与 server/zip_extract.go 的 zipExtractMaxRetries 对齐)。 */
export const ZIP_EXTRACT_MAX_RETRIES = 3

/** 解压任务的重试相关状态片段(服务端失败态用 'error',兼容历史 'failed' 写法)。 */
export interface ExtractRetryState {
  state?: string
  retries?: number
  maxRetries?: number
}

function toNonNegativeInt(n: unknown): number {
  return typeof n === 'number' && Number.isFinite(n) && n > 0 ? Math.floor(n) : 0
}

/** 解压任务是否处于失败态(进行中 / 成功 / 取消都不可重试)。 */
export function isExtractFailed(s: ExtractRetryState | null | undefined): boolean {
  if (!s) return false
  return s.state === 'error' || s.state === 'failed'
}

/** 归一化重试上限:缺失 / 非法时回落到服务端默认 3。 */
export function maxRetriesOf(s: ExtractRetryState | null | undefined): number {
  const max = s?.maxRetries
  return typeof max === 'number' && Number.isFinite(max) && max >= 0
    ? Math.floor(max)
    : ZIP_EXTRACT_MAX_RETRIES
}

/** 已用重试次数(负数 / 非法 → 0)。 */
export function usedRetries(s: ExtractRetryState | null | undefined): number {
  return toNonNegativeInt(s?.retries)
}

/** 剩余可重试次数(不会为负)。 */
export function remainingRetries(s: ExtractRetryState | null | undefined): number {
  return Math.max(0, maxRetriesOf(s) - usedRetries(s))
}

/** 是否还能重试:必须是失败态且仍有剩余次数。 */
export function canRetryExtract(s: ExtractRetryState | null | undefined): boolean {
  return isExtractFailed(s) && remainingRetries(s) > 0
}

/** 重试次数已到上限(失败态且没有剩余次数)。 */
export function retryLimitReached(s: ExtractRetryState | null | undefined): boolean {
  return isExtractFailed(s) && remainingRetries(s) === 0
}

/** 重试进度文案:如「已重试 1/3 次」;尚未重试时回落到「可重试 3 次」。 */
export function retryProgressText(s: ExtractRetryState | null | undefined): string {
  const used = usedRetries(s)
  const max = maxRetriesOf(s)
  if (used <= 0) return `可重试 ${max} 次`
  return `已重试 ${used}/${max} 次`
}

/** 字节数格式化(委托通用 fmtSize;0 / 非法值统一为 '0 B')。 */
export function formatBytes(n: number | null | undefined): string {
  if (typeof n !== 'number' || !Number.isFinite(n)) return fmtSize(0)
  return fmtSize(n)
}

/** 打包任务的完整性字段:done 后由服务端写入 task.meta。 */
export interface PackDetails {
  /** zip 的 SHA-256(小写十六进制)。 */
  sha256: string
  /** 归档内条目数。 */
  entries: number
  /** 解压后总字节。 */
  bytes: number
  /** zip 文件本身字节。 */
  size: number
}

function toCountOrUndefined(v: unknown): number | undefined {
  return typeof v === 'number' && Number.isFinite(v) && v >= 0 ? v : undefined
}

/**
 * 从 task.meta 提取打包完整性字段。
 * 关键字段 sha256 缺失 / 非字符串时返回 null(说明不是打包任务或尚未完成)。
 */
export function packDetailsFrom(meta: unknown): PackDetails | null {
  if (!meta || typeof meta !== 'object') return null
  const m = meta as Record<string, unknown>
  const sha256 = typeof m.sha256 === 'string' ? m.sha256.trim() : ''
  if (!sha256) return null
  return {
    sha256,
    entries: toCountOrUndefined(m.entries) ?? 0,
    bytes: toCountOrUndefined(m.bytes) ?? 0,
    size: toCountOrUndefined(m.size) ?? 0,
  }
}

/** 错误文案是否表示「打包校验失败」。 */
export function isPackVerifyFailed(error: unknown): boolean {
  return typeof error === 'string' && error.includes('打包校验失败')
}
