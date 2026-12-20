import { describe, expect, it } from 'vitest'
import type { SpaceMessage } from '@/api/modules/space'
import {
  buildArchive,
  convKey,
  filterArchives,
  matchSearch,
  matchSearchFilter,
  mentionTargets,
  mentionsMe,
  messageHaystack,
  richTextParts,
} from './spaceLocalState'

function msg(patch: Partial<SpaceMessage> = {}): SpaceMessage {
  return {
    seq: 1,
    kind: 'text',
    text: '',
    sender: '我',
    created: 1700000000,
    ...patch,
  }
}

describe('spaceLocalState', () => {
  it('会话键把空值归到 self', () => {
    expect(convKey('')).toBe('self')
    expect(convKey('c-1')).toBe('c-1')
  })

  it('搜索文本覆盖正文、引用、附件名和类型', () => {
    const m = msg({ text: '见链接 https://example.com/a', replyText: '季度报告', attachments: [{ id: 'a1', name: '白板.png', size: 1, mime: 'image/png', created: 1, url: '' }] })
    const hay = messageHaystack(m)
    expect(hay).toContain('https://example.com/a')
    expect(hay).toContain('季度报告')
    expect(hay).toContain('白板.png')
  })

  it('筛选按类型区分文本 / 文件 / 链接 / 收藏', () => {
    const text = msg({ text: 'hello' })
    const file = msg({ text: '', attachments: [{ id: 'a', name: 'a.pdf', size: 1, mime: 'application/pdf', created: 1, url: '' }] })
    const link = msg({ text: '打开 https://a.cn/x' })
    const star = msg({ text: 'x', starred: true })
    expect(matchSearchFilter(text, 'text')).toBe(true)
    expect(matchSearchFilter(file, 'image')).toBe(true)
    expect(matchSearchFilter(link, 'link')).toBe(true)
    expect(matchSearchFilter(star, 'starred')).toBe(true)
    expect(matchSearchFilter(text, 'link')).toBe(false)
    expect(matchSearch(text, 'HELLO', 'all')).toBe(true)
    expect(matchSearch(text, 'nope', 'all')).toBe(false)
  })

  it('归档快照深拷贝,且按标题与条目内容过滤', () => {
    const rows = [msg({ text: '原始内容' })]
    const arc = buildArchive(' 项目归档 ', '我的设备', rows)
    rows[0].text = '已改动'
    expect(arc.items[0].text).toBe('原始内容')
    expect(filterArchives([arc], '项目')).toHaveLength(1)
    expect(filterArchives([arc], '原始内容')).toHaveLength(1)
    expect(filterArchives([arc], '不存在')).toHaveLength(0)
  })

  it('@提及通知语义识别当前用户名与所有人', () => {
    expect(mentionTargets('请 @张三 和 @李四 看下')).toEqual(['张三', '李四'])
    expect(mentionsMe('请 @张三 看下', '张三')).toBe(true)
    expect(mentionsMe('@所有人 集合', '张三')).toBe(true)
    expect(mentionsMe('请 @李四 看下', '张三')).toBe(false)
  })

  it('富文本切片同时标记 @提及 与搜索命中', () => {
    const parts = richTextParts('请 @张三 看下 report', 'report')
    expect(parts.some((p) => p.mention && p.text === '@张三')).toBe(true)
    expect(parts.some((p) => p.hit && p.text === 'report')).toBe(true)
    expect(parts.map((p) => p.text).join('')).toBe('请 @张三 看下 report')
  })
})
