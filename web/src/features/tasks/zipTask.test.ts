// 解压 / 打包任务纯逻辑单测(Vitest)。
import { describe, expect, it } from 'vitest'
import {
  ZIP_EXTRACT_MAX_RETRIES,
  canRetryExtract,
  formatBytes,
  isExtractFailed,
  isPackVerifyFailed,
  maxRetriesOf,
  packDetailsFrom,
  remainingRetries,
  retryLimitReached,
  retryProgressText,
  usedRetries,
} from './zipTask'

describe('isExtractFailed', () => {
  it('只把 error / failed 视为失败', () => {
    expect(isExtractFailed({ state: 'error' })).toBe(true)
    expect(isExtractFailed({ state: 'failed' })).toBe(true)
    expect(isExtractFailed({ state: 'running' })).toBe(false)
    expect(isExtractFailed({ state: 'done' })).toBe(false)
    expect(isExtractFailed({ state: 'canceled' })).toBe(false)
  })
  it('空值不算失败', () => {
    expect(isExtractFailed(null)).toBe(false)
    expect(isExtractFailed(undefined)).toBe(false)
    expect(isExtractFailed({})).toBe(false)
  })
})

describe('maxRetriesOf / usedRetries', () => {
  it('缺失或非法上限回落到默认 3', () => {
    expect(maxRetriesOf(null)).toBe(ZIP_EXTRACT_MAX_RETRIES)
    expect(maxRetriesOf({})).toBe(3)
    expect(maxRetriesOf({ maxRetries: Number.NaN })).toBe(3)
    expect(maxRetriesOf({ maxRetries: -1 })).toBe(3)
    expect(maxRetriesOf({ maxRetries: 5 })).toBe(5)
    expect(maxRetriesOf({ maxRetries: 0 })).toBe(0)
  })
  it('已用次数归一化:负数 / 小数 / 缺省', () => {
    expect(usedRetries({ retries: 2 })).toBe(2)
    expect(usedRetries({ retries: -3 })).toBe(0)
    expect(usedRetries({ retries: 1.9 })).toBe(1)
    expect(usedRetries({})).toBe(0)
    expect(usedRetries(null)).toBe(0)
  })
})

describe('remainingRetries', () => {
  it('剩余次数 = 上限 - 已用,且不为负', () => {
    expect(remainingRetries({ retries: 0, maxRetries: 3 })).toBe(3)
    expect(remainingRetries({ retries: 1, maxRetries: 3 })).toBe(2)
    expect(remainingRetries({ retries: 3, maxRetries: 3 })).toBe(0)
    expect(remainingRetries({ retries: 9, maxRetries: 3 })).toBe(0)
  })
  it('上限缺失时按默认 3 计算', () => {
    expect(remainingRetries({ retries: 1 })).toBe(2)
  })
})

describe('canRetryExtract / retryLimitReached', () => {
  it('失败且仍有剩余次数 → 可重试', () => {
    expect(canRetryExtract({ state: 'error', retries: 0, maxRetries: 3 })).toBe(true)
    expect(canRetryExtract({ state: 'error', retries: 2, maxRetries: 3 })).toBe(true)
  })
  it('成功 / 进行中 / 取消 → 不可重试', () => {
    expect(canRetryExtract({ state: 'done', retries: 0, maxRetries: 3 })).toBe(false)
    expect(canRetryExtract({ state: 'running', retries: 0, maxRetries: 3 })).toBe(false)
    expect(canRetryExtract({ state: 'canceled', retries: 0, maxRetries: 3 })).toBe(false)
    expect(canRetryExtract(null)).toBe(false)
  })
  it('失败且用尽次数 → 不可重试且已达上限', () => {
    expect(canRetryExtract({ state: 'error', retries: 3, maxRetries: 3 })).toBe(false)
    expect(retryLimitReached({ state: 'error', retries: 3, maxRetries: 3 })).toBe(true)
    expect(retryLimitReached({ state: 'error', retries: 2, maxRetries: 3 })).toBe(false)
    expect(retryLimitReached({ state: 'done', retries: 3, maxRetries: 3 })).toBe(false)
  })
})

describe('retryProgressText', () => {
  it('未重试时提示可重试次数', () => {
    expect(retryProgressText({ state: 'error', retries: 0, maxRetries: 3 })).toBe('可重试 3 次')
    expect(retryProgressText({ state: 'error' })).toBe('可重试 3 次')
  })
  it('已重试时给出 x/y 进度', () => {
    expect(retryProgressText({ state: 'error', retries: 1, maxRetries: 3 })).toBe('已重试 1/3 次')
    expect(retryProgressText({ state: 'error', retries: 3, maxRetries: 3 })).toBe('已重试 3/3 次')
  })
})

describe('formatBytes', () => {
  it('委托 fmtSize,0 / 非法值为 0 B', () => {
    expect(formatBytes(0)).toBe('0 B')
    expect(formatBytes(-1)).toBe('0 B')
    expect(formatBytes(Number.NaN)).toBe('0 B')
    expect(formatBytes(null)).toBe('0 B')
    expect(formatBytes(undefined)).toBe('0 B')
  })
  it('常见单位换算', () => {
    expect(formatBytes(1024)).toBe('1.0 KB')
    expect(formatBytes(5 * 1024 * 1024)).toBe('5.0 MB')
    expect(formatBytes(3.5 * 1024 * 1024 * 1024)).toBe('3.5 GB')
  })
})

describe('packDetailsFrom', () => {
  it('提取 sha256 / entries / bytes / size', () => {
    expect(
      packDetailsFrom({ kind: 'zip', sha256: 'abc123', entries: 12, bytes: 2048, size: 1024 }),
    ).toEqual({ sha256: 'abc123', entries: 12, bytes: 2048, size: 1024 })
  })
  it('缺少 sha256 视为非打包任务', () => {
    expect(packDetailsFrom({})).toBeNull()
    expect(packDetailsFrom({ sha256: '   ' })).toBeNull()
    expect(packDetailsFrom({ entries: 1, bytes: 2, size: 3 })).toBeNull()
    expect(packDetailsFrom(null)).toBeNull()
    expect(packDetailsFrom('nope')).toBeNull()
  })
  it('缺失 / 非法数字字段回落到 0', () => {
    expect(packDetailsFrom({ sha256: 'deadbeef' })).toEqual({
      sha256: 'deadbeef',
      entries: 0,
      bytes: 0,
      size: 0,
    })
    expect(packDetailsFrom({ sha256: 'deadbeef', entries: -1, bytes: Number.NaN, size: '3' })).toEqual({
      sha256: 'deadbeef',
      entries: 0,
      bytes: 0,
      size: 0,
    })
  })
})

describe('isPackVerifyFailed', () => {
  it('识别打包校验失败文案', () => {
    expect(isPackVerifyFailed('打包校验失败: sha256 mismatch')).toBe(true)
    expect(isPackVerifyFailed('计算 sha256 失败: boom')).toBe(false)
    expect(isPackVerifyFailed('')).toBe(false)
    expect(isPackVerifyFailed(undefined)).toBe(false)
  })
})
