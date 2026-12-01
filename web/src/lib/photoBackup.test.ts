import { describe, expect, it } from 'vitest'
import { photoBackupHealth, photoBackupHealthLabel, photoBackupSummary } from './photoBackup'

const now = 1_700_000_000

describe('photoBackupHealth', () => {
  it('关闭备份优先显示为已关闭', () => {
    expect(photoBackupHealth({ enabled: false, failed: 3, ranAt: now - 60 }, now)).toBe('disabled')
  })

  it('已开启但没有运行记录时待运行', () => {
    expect(photoBackupHealth({ enabled: true, failed: 0, ranAt: 0 }, now)).toBe('idle')
  })

  it('最近一次有失败项时标记失败', () => {
    expect(photoBackupHealth({ enabled: true, failed: 2, ranAt: now - 60 }, now)).toBe('failed')
  })

  it('超过 48 小时未运行标记停滞', () => {
    expect(photoBackupHealth({ enabled: true, failed: 0, ranAt: now - 49 * 3600 }, now)).toBe('stale')
    expect(photoBackupHealth({ enabled: true, failed: 0, ranAt: now - 47 * 3600 }, now)).toBe('ok')
  })

  it('夜间运行时间在未来时仍视为正常', () => {
    expect(photoBackupHealth({ enabled: true, failed: 0, ranAt: now + 60 }, now)).toBe('ok')
  })
})

describe('photoBackupSummary', () => {
  it('汇总上传 / 跳过 / 失败 / 已记录数量', () => {
    expect(photoBackupSummary({ uploaded: 3, skipped: 1, failed: 0, keys: 12 })).toBe(
      '上传 3 · 跳过 1 · 失败 0 · 已记录 12',
    )
  })
})

describe('photoBackupHealthLabel', () => {
  it('每个健康度都有中文标签', () => {
    expect(photoBackupHealthLabel.ok).toBe('正常')
    expect(photoBackupHealthLabel.disabled).toBe('已关闭')
  })
})
