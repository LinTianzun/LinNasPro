import { describe, expect, it } from 'vitest'
import type { SpaceAttachment, SpaceMessage } from '@/api/modules/space'
import {
  clientIdForDevice,
  isAudioAttachment,
  isImageAttachment,
  isMine,
  isVideoAttachment,
  joinCopiedMessages,
  maxSeq,
  mergeMessages,
  messageCopyText,
  messageSnippet,
  newClientId,
  sourceLabel,
  unreadBadge,
} from './space'

function msg(seq: number, text = ''): SpaceMessage {
  return { seq, kind: 'text', text, sender: '', created: seq }
}

describe('mergeMessages', () => {
  it('按 seq 去重并升序排列', () => {
    const merged = mergeMessages([msg(2), msg(1)], [msg(3), msg(2, '新')])
    expect(merged.map((m) => m.seq)).toEqual([1, 2, 3])
    expect(merged[1].text).toBe('新')
  })

  it('空增量直接返回原数组引用', () => {
    const prev = [msg(1)]
    expect(mergeMessages(prev, [])).toBe(prev)
  })

  it('支持向前补历史', () => {
    const merged = mergeMessages([msg(10), msg(11)], [msg(8), msg(9)])
    expect(merged.map((m) => m.seq)).toEqual([8, 9, 10, 11])
  })
})

describe('消息复制文本', () => {
  it('正文优先,纯附件消息回退为附件名', () => {
    expect(messageCopyText(msg(1, ' 你好 '))).toBe('你好')
    const att = {
      seq: 2,
      kind: 'file',
      text: '',
      sender: '',
      created: 2,
      attachments: [
        { id: 'a', name: '报告.pdf', size: 1, mime: 'application/pdf', created: 1, url: '' },
        { id: 'b', name: '照片.jpg', size: 2, mime: 'image/jpeg', created: 2, url: '' },
      ],
    } as SpaceMessage
    expect(messageCopyText(att)).toBe('报告.pdf、照片.jpg')
  })

  it('多选按顺序拼接,跳过空文本并空一行分隔', () => {
    const list = [msg(1, '第一行'), msg(2, '  '), msg(3, '第二行')]
    expect(joinCopiedMessages(list)).toBe('第一行\n\n第二行')
    expect(joinCopiedMessages([])).toBe('')
  })
})

describe('maxSeq', () => {
  it('返回最大序号,空列表为 0', () => {
    expect(maxSeq([])).toBe(0)
    expect(maxSeq([msg(3), msg(9), msg(5)])).toBe(9)
  })
})

describe('unreadBadge', () => {
  it('限制两位以上角标并隐藏空值', () => {
    expect(unreadBadge(0)).toBe('')
    expect(unreadBadge(8)).toBe('8')
    expect(unreadBadge(99)).toBe('99')
    expect(unreadBadge(100)).toBe('99+')
    expect(unreadBadge(Number.NaN)).toBe('')
  })
})

describe('isImageAttachment', () => {
  it('按 MIME 判断图片', () => {
    expect(isImageAttachment({ mime: 'image/png' } as SpaceAttachment)).toBe(true)
    expect(isImageAttachment({ mime: 'application/pdf' } as SpaceAttachment)).toBe(false)
  })
})

describe('音视频附件判断', () => {
  it('音频与视频按 MIME 前缀识别', () => {
    expect(isAudioAttachment({ mime: 'audio/mpeg' } as SpaceAttachment)).toBe(true)
    expect(isAudioAttachment({ mime: 'video/mp4' } as SpaceAttachment)).toBe(false)
    expect(isVideoAttachment({ mime: 'video/mp4' } as SpaceAttachment)).toBe(true)
    expect(isVideoAttachment({ mime: 'image/png' } as SpaceAttachment)).toBe(false)
  })
})

describe('messageSnippet', () => {
  it('优先正文,合并空白并截断', () => {
    expect(messageSnippet({ ...msg(1), text: ' 你好\n世界 ' })).toBe('你好 世界')
    expect(messageSnippet({ ...msg(1), text: '一二三四五' }, 3)).toBe('一二三…')
  })

  it('无正文时用附件名', () => {
    const att = { id: 'a', name: '报告.pdf' } as SpaceAttachment
    expect(messageSnippet({ ...msg(1), attachments: [att] })).toBe('报告.pdf')
    expect(messageSnippet(msg(1))).toBe('[附件]')
  })
})

describe('newClientId', () => {
  it('连续两次生成不同值', () => {
    expect(newClientId()).not.toBe(newClientId())
  })
})

describe('isMine', () => {
  it('按发送端设备 ID 判断左右分栏', () => {
    const mine = { ...msg(1), deviceId: 'did-a' }
    const other = { ...msg(2), deviceId: 'did-b' }
    expect(isMine(mine, 'did-a')).toBe(true)
    expect(isMine(other, 'did-a')).toBe(false)
  })

  it('没有设备标识的旧消息按对端处理', () => {
    expect(isMine(msg(1), 'did-a')).toBe(false)
  })

  it('deviceId 变化后用 clientId 里的设备前缀兜底认出本机消息', () => {
    const cid = clientIdForDevice('did-a-abcdef0123456789')
    const stale = { ...msg(3), deviceId: 'old-device', clientId: cid }
    expect(isMine(stale, 'did-a-abcdef0123456789')).toBe(true)
    expect(isMine(stale, 'did-b-9999999999999999')).toBe(false)
  })

  it('旧格式 clientId 不误判为本机', () => {
    expect(isMine({ ...msg(4), clientId: 'plain-uuid' }, 'did-a')).toBe(false)
  })

  it('没有 deviceId 的旧消息按设备名宽松兜底（前缀包含）', () => {
    const oldMine = { ...msg(5), deviceName: 'Chrome · Windows 10/11' }
    expect(isMine(oldMine, 'did-a', 'Chrome · Windows')).toBe(true)
    const oldOther = { ...msg(6), deviceName: '真我 GT7 Pro' }
    expect(isMine(oldOther, 'did-a', 'Chrome · Windows')).toBe(false)
  })

  it('带 deviceId 的异设备消息不因同名被误判', () => {
    const other = { ...msg(7), deviceId: 'did-b', deviceName: 'Chrome · Windows 10/11' }
    expect(isMine(other, 'did-a', 'Chrome · Windows')).toBe(false)
  })
})

describe('sourceLabel', () => {
  it('平台与设备名组合展示', () => {
    expect(sourceLabel({ ...msg(1), platform: 'Android', deviceName: 'Pixel 7' })).toBe('Android · Pixel 7')
    expect(sourceLabel({ ...msg(1), platform: 'PC' })).toBe('PC')
    expect(sourceLabel(msg(1))).toBe('其他')
  })
})
