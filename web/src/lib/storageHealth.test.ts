import { describe, expect, it } from 'vitest'
import { driveOfPath, formatAgo, libHealth } from './storageHealth'

describe('driveOfPath', () => {
  it('识别 Windows 盘符并转大写', () => {
    expect(driveOfPath('h:\\media')).toBe('H:')
    expect(driveOfPath('D:/data')).toBe('D:')
  })

  it('非盘符路径返回空串', () => {
    expect(driveOfPath('/mnt/data')).toBe('')
    expect(driveOfPath('\\\\nas\\share')).toBe('')
  })
})

describe('libHealth', () => {
  const base = { usedPct: 40, path: 'H:\\media' }

  it('默认良好', () => {
    const h = libHealth(base)
    expect(h.level).toBe('ok')
    expect(h.label).toBe('良好')
    expect(h.reasons).toEqual([])
  })

  it('使用率 ≥90% 为注意', () => {
    const h = libHealth({ ...base, usedPct: 92 })
    expect(h.level).toBe('warn')
    expect(h.label).toBe('注意')
    expect(h.reasons.some((r) => r.includes('92%'))).toBe(true)
  })

  it('错误告警升级为警告', () => {
    const h = libHealth({ ...base, alerts: [{ level: 'error' }] })
    expect(h.level).toBe('bad')
    expect(h.label).toBe('警告')
  })

  it('普通告警为注意', () => {
    const h = libHealth({ ...base, alerts: [{ level: 'warn' }] })
    expect(h.level).toBe('warn')
  })

  it('同盘磁盘异常升级为警告', () => {
    const h = libHealth({
      ...base,
      diskSupported: true,
      disks: [{ drive: 'H:', healthStatus: 'Warning' }],
    })
    expect(h.level).toBe('bad')
    expect(h.reasons).toContain('磁盘 H: 状态异常')
  })

  it('其他盘的磁盘异常不影响本库', () => {
    const h = libHealth({
      ...base,
      diskSupported: true,
      disks: [{ drive: 'G:', healthStatus: 'Unhealthy' }],
    })
    expect(h.level).toBe('ok')
  })

  it('磁盘健康不可用时忽略磁盘状态', () => {
    const h = libHealth({
      ...base,
      diskSupported: false,
      disks: [{ drive: 'H:', healthStatus: 'Unhealthy' }],
    })
    expect(h.level).toBe('ok')
  })

  it('离线库升级为警告', () => {
    const h = libHealth({ ...base, offline: true })
    expect(h.level).toBe('bad')
    expect(h.reasons).toContain('路径不可访问')
  })

  it('只读库只提示原因、不升级级别', () => {
    const h = libHealth({ ...base, readOnly: true })
    expect(h.level).toBe('ok')
    expect(h.reasons).toContain('只读')
  })

  it('重复原因去重', () => {
    const h = libHealth({ ...base, usedPct: 95, alerts: [{ level: 'warning' }, { level: 'warn' }] })
    expect(h.reasons.filter((r) => r === '存在告警')).toHaveLength(1)
  })
})

describe('formatAgo', () => {
  const now = 10_000_000

  it('非法时间显示破折号', () => {
    expect(formatAgo(0, now)).toBe('—')
    expect(formatAgo(Number.NaN, now)).toBe('—')
  })

  it('一分钟内为刚刚', () => {
    expect(formatAgo(now - 30, now)).toBe('刚刚')
  })

  it('分钟与小时', () => {
    expect(formatAgo(now - 5 * 60, now)).toBe('5 分钟前')
    expect(formatAgo(now - 3 * 3600, now)).toBe('3 小时前')
  })

  it('超过一天按天', () => {
    expect(formatAgo(now - 2 * 86400, now)).toBe('2 天前')
  })
})
