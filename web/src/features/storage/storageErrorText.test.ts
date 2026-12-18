import { describe, expect, it } from 'vitest'
import { friendlyError } from './storageUiHelpers'

/**
 * 错误文案友好化(审核 docs/WEB_UI_AUDIT_2026-12-18.md):
 * 原始 JS 异常 → 简短中文友好文案,不把英文堆栈片段直接上屏。
 */
describe('friendlyError', () => {
  it('网络异常返回非空中文友好文案', () => {
    const cases = [
      new TypeError('Failed to fetch'),
      new Error('NetworkError: Failed to fetch'),
      new Error('network error'),
      new Error('net::ERR_INTERNET_DISCONNECTED'),
      new Error('The operation was aborted.'),
      new Error('Connection refused (ECONNREFUSED)'),
      new Error('Load failed: request timed out'),
    ]
    for (const e of cases) {
      const text = friendlyError(e)
      expect(text.length).toBeGreaterThan(0)
      expect(/[\u4e00-\u9fff]/.test(text)).toBe(true)
    }
  })

  it('HTTP 错误返回非空中文友好文案', () => {
    const cases = [
      { status: 404 },
      { statusCode: 500 },
      new Error('HTTP 500 Internal Server Error'),
      new Error('Request failed with status code 403'),
    ]
    for (const e of cases) {
      const text = friendlyError(e)
      expect(text.length).toBeGreaterThan(0)
      expect(/[\u4e00-\u9fff]/.test(text)).toBe(true)
    }
    // 带状态码时文案应包含该状态码。
    expect(friendlyError({ status: 404 })).toContain('404')
    expect(friendlyError({ statusCode: 500 })).toContain('500')
  })

  it('未知异常返回非空中文友好文案', () => {
    const cases = [new Error('Something exploded'), 'weird', 42, null, undefined]
    for (const e of cases) {
      const text = friendlyError(e)
      expect(text.length).toBeGreaterThan(0)
      expect(/[\u4e00-\u9fff]/.test(text)).toBe(true)
    }
    // 默认兜底文案。
    expect(friendlyError(new Error('boom'))).toBe('操作失败，请稍后重试')
    // 自定义兜底。
    expect(friendlyError(new Error('boom'), '数据加载失败，请稍后重试')).toBe(
      '数据加载失败，请稍后重试'
    )
  })

  it('不包含原始异常里的英文堆栈片段', () => {
    const raw = new Error(
      'TypeError: Cannot read properties of undefined (reading "libs") at StorageOverviewTab.vue:280'
    )
    const text = friendlyError(raw)
    expect(text).not.toContain('TypeError')
    expect(text).not.toContain('Cannot read properties')
    expect(text).not.toContain('StorageOverviewTab')
  })

  it('网络类异常不含原始英文细节', () => {
    const raw = new TypeError('Failed to fetch: net::ERR_CONNECTION_REFUSED at http://10.0.0.1')
    const text = friendlyError(raw)
    expect(text).not.toContain('Failed to fetch')
    expect(text).not.toContain('ERR_CONNECTION_REFUSED')
    expect(text).not.toContain('10.0.0.1')
  })
})
