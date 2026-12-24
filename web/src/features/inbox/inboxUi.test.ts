import { describe, expect, it } from 'vitest'
import { buildReviewRows, expiryText, extOf, isExpiredAt, kindOfExt, reviewTimeText } from './inboxUi'
import type { InboxItem } from '@/api/modules/inbox'

function item(partial: Partial<InboxItem>): InboxItem {
  return {
    id: 'i1',
    name: '收件箱',
    targetVpath: '/lib1',
    targetName: '测试库',
    createdBy: 'u',
    createdAt: 0,
    expiresAt: 0,
    maxFiles: 10,
    maxFileMb: 5,
    allowedExts: [],
    hasPassword: false,
    received: 0,
    lastUploadAt: 0,
    pending: [],
    pendingBytes: 0,
    ...partial,
  } as InboxItem
}

describe('inboxUi', () => {
  it('extOf / kindOfExt 归类扩展名', () => {
    expect(extOf('a.MP4')).toBe('mp4')
    expect(extOf('noext')).toBe('')
    expect(kindOfExt('jpg')).toBe('image')
    expect(kindOfExt('mp4')).toBe('video')
    expect(kindOfExt('mp3')).toBe('audio')
    expect(kindOfExt('pdf')).toBe('doc')
    expect(kindOfExt('zip')).toBe('archive')
    expect(kindOfExt('bin')).toBe('other')
  })

  it('有效期文案与过期判断', () => {
    const now = 1_700_000_000_000
    expect(expiryText(0, now)).toBe('长期有效')
    expect(expiryText(now / 1000 + 2 * 86400, now)).toContain('2')
    expect(isExpiredAt(now / 1000 - 1, now)).toBe(true)
    expect(isExpiredAt(0, now)).toBe(false)
  })

  it('收件时间:今天 / 昨天 / 更早', () => {
    const now = new Date(2026, 11, 23, 15, 0, 0).getTime()
    const today = new Date(2026, 11, 23, 9, 5, 0).getTime() / 1000
    const yesterday = new Date(2026, 11, 22, 20, 0, 0).getTime() / 1000
    const older = new Date(2026, 11, 20, 8, 0, 0).getTime() / 1000
    expect(reviewTimeText(today, now)).toContain('09:05')
    expect(reviewTimeText(yesterday, now)).toContain('20:00')
    expect(reviewTimeText(older, now)).toContain('12-20')
  })

  it('buildReviewRows:待审核优先、历史按时间倒序并带来源', () => {
    const rows = buildReviewRows([
      item({
        id: 'i1',
        name: '家庭收集箱',
        pending: [
          { name: 'a.txt', size: 10, modTime: 100 },
          { name: 'b.jpg', size: 20, modTime: 200 },
        ],
        pendingBytes: 30,
        records: [
          { id: 'r1', name: 'old.txt', size: 5, ext: 'txt', uploader: '', message: '', status: 'archived', modTime: 50, reviewedAt: 60, reviewedBy: 'admin', storedVpath: '/lib1/old.txt', storedName: 'old.txt' },
          { id: 'r2', name: 'rej.txt', size: 6, ext: 'txt', uploader: '', message: '', status: 'rejected', modTime: 70, reviewedAt: 80, reviewedBy: 'admin', storedVpath: '', storedName: '' },
        ],
      }),
    ])
    expect(rows.map((r) => r.status)).toEqual(['pending', 'pending', 'rejected', 'archived'])
    expect(rows[0].name).toBe('b.jpg')
    expect(rows[3].inboxName).toBe('家庭收集箱')
    expect(rows[3].recordId).toBe('r1')
  })
})