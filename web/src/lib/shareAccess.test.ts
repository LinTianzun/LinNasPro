import { describe, expect, it } from 'vitest'
import { normalizeDailySeries, shareAccessRows, shareAccessSection, shortUa } from './shareAccess'

describe('shareAccessRows', () => {
  it('没有记录时给占位行', () => {
    expect(shareAccessSection([])).toEqual([{ label: '最近访问明细', value: '暂无记录' }])
  })

  it('有记录时先给一条小标题再列明细', () => {
    const rows = shareAccessSection([{ at: 1765000000, ip: '1.1.1.1', action: 'visit', result: 'ok' }], 30)
    expect(rows).toHaveLength(2)
    expect(rows[0].value).toContain('最多 30 条')
  })

  it('把动作/结果翻成中文并带上 IP 与短 UA', () => {
    const rows = shareAccessRows([
      { at: 1765000000, ip: '192.168.1.5', ua: 'Mozilla/5.0 (Windows NT 10.0)', action: 'visit', result: 'ok' },
      { at: 1765000100, ip: '10.0.0.2', ua: '', action: 'download', result: 'blocked' },
    ])
    expect(rows).toHaveLength(2)
    expect(rows[0].label).toContain('浏览 · 成功')
    expect(rows[0].value).toBe('192.168.1.5 · Mozilla/5.0 (Windows NT 10.0)')
    expect(rows[1].label).toContain('下载 · 已拦截')
    expect(rows[1].value).toBe('10.0.0.2')
  })

  it('未知动作/结果原样显示，不吞掉信息', () => {
    const rows = shareAccessRows([{ at: 1765000000, action: 'probe', result: 'weird' }])
    expect(rows[0].label).toContain('probe · weird')
    expect(rows[0].value).toBe('—')
  })
})

describe('normalizeDailySeries', () => {
  it('补齐最近 N 天并缺日补 0，已有数据原样保留', () => {
    const now = new Date(2026, 11, 22, 10, 0, 0)
    const out = normalizeDailySeries([{ date: '2026-12-22', visits: 5, downloads: 2 }, { date: '2026-12-20', visits: 1, downloads: 0 }], 7, now)
    expect(out).toHaveLength(7)
    expect(out[0].date).toBe('2026-12-16')
    expect(out[6]).toEqual({ date: '2026-12-22', visits: 5, downloads: 2 })
    expect(out[4]).toEqual({ date: '2026-12-20', visits: 1, downloads: 0 })
    expect(out[5]).toEqual({ date: '2026-12-21', visits: 0, downloads: 0 })
  })
  it('旧后端没有 daily 时返回全 0 连续序列', () => {
    const out = normalizeDailySeries(undefined, 14, new Date(2026, 11, 22))
    expect(out).toHaveLength(14)
    expect(out.every((p) => p.visits === 0 && p.downloads === 0)).toBe(true)
  })
})

describe('shortUa', () => {
  it('空 UA 返回空串，长 UA 截断加省略号', () => {
    expect(shortUa('')).toBe('')
    expect(shortUa(undefined)).toBe('')
    const long = 'x'.repeat(80)
    expect(shortUa(long)).toHaveLength(49)
    expect(shortUa(long).endsWith('…')).toBe(true)
  })
})
