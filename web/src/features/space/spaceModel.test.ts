import { describe, expect, it } from 'vitest'
import type {
  SpaceAttachment,
  SpaceConversation,
  SpaceConversationMember,
  SpaceMessage,
  SpacePeerAccount,
} from '@/api/modules/space'
import {
  AV_TONES,
  attachmentUrl,
  avTone,
  canCopyImage,
  collectAttachments,
  collectSeqs,
  conversationSubtitle,
  conversationTitle,
  convTimeLabel,
  convTimeOf,
  defaultZipFilename,
  filterConversations,
  deviceMemberKey,
  downloadSummary,
  groupConversations,
  lastMessageSnippet,
  memberName,
  metaWhoFor,
  newConversationCandidates,
  parseZipFilename,
  pickDefaultConvId,
  platformKind,
  senderLabelFor,
  sumUnread,
  toggleSelected,
} from './spaceModel'

function member(key: string, name: string, isMe = false): SpaceConversationMember {
  return { key, name, isMe }
}

function conv(over: Partial<SpaceConversation>): SpaceConversation {
  return {
    id: 'c',
    kind: 'group',
    title: '',
    members: [],
    last: null,
    unread: 0,
    updated: 0,
    ...over,
  }
}

describe('groupConversations', () => {
  it('按 self / direct / group 分组，并在组内按 updated 降序', () => {
    const list = [
      conv({ id: 'g1', kind: 'group', updated: 10 }),
      conv({ id: 's1', kind: 'self', updated: 5 }),
      conv({ id: 'd1', kind: 'direct', updated: 30 }),
      conv({ id: 'g2', kind: 'group', updated: 50 }),
      conv({ id: 'd2', kind: 'direct', updated: 1 }),
    ]
    const g = groupConversations(list)
    expect(g.self.map((c) => c.id)).toEqual(['s1'])
    expect(g.direct.map((c) => c.id)).toEqual(['d1', 'd2'])
    expect(g.group.map((c) => c.id)).toEqual(['g2', 'g1'])
  })
})

describe('sumUnread', () => {
  it('累加正数未读，忽略 0 与负值', () => {
    expect(sumUnread([conv({ unread: 3 }), conv({ unread: 0 }), conv({ unread: -2 }), conv({ unread: 4 })])).toBe(7)
    expect(sumUnread([])).toBe(0)
  })
})

describe('conversationTitle', () => {
  it('self 恒为「我的设备」', () => {
    expect(conversationTitle(conv({ kind: 'self', title: '忽略' }))).toBe('我的设备')
  })

  it('direct 用对方名字，找不到时回落标题/单聊', () => {
    expect(
      conversationTitle(conv({ kind: 'direct', members: [member('me', '我', true), member('a', '张三')] })),
    ).toBe('张三')
    expect(conversationTitle(conv({ kind: 'direct', members: [], title: '老同学' }))).toBe('老同学')
    expect(conversationTitle(conv({ kind: 'direct', members: [] }))).toBe('单聊')
  })

  it('group 优先自定义标题，否则按成员自动生成', () => {
    const members = [member('me', '我', true), member('a', '张三'), member('b', '李四')]
    expect(conversationTitle(conv({ kind: 'group', title: '项目组', members }))).toBe('项目组')
    expect(conversationTitle(conv({ kind: 'group', members }))).toBe('张三、李四')
  })

  it('group 成员超过 3 人时折叠为「等 N 人」', () => {
    const members = [
      member('me', '我', true),
      member('a', 'A'),
      member('b', 'B'),
      member('c', 'C'),
      member('d', 'D'),
    ]
    expect(conversationTitle(conv({ kind: 'group', members }))).toBe('A、B、C 等4人')
  })
})

describe('conversationSubtitle', () => {
  it('self 描述互通，group 显示人数，direct 显示单聊', () => {
    expect(conversationSubtitle(conv({ kind: 'self' }))).toBe('与我的所有设备互通')
    expect(conversationSubtitle(conv({ kind: 'group', members: [member('me', '我', true), member('a', 'A')] }))).toBe('2 人')
    expect(conversationSubtitle(conv({ kind: 'direct', members: [member('a', 'A')] }))).toBe('单聊')
  })
})

describe('memberName', () => {
  it('命中返回姓名，未命中回落 key', () => {
    const members = [member('a', '张三')]
    expect(memberName(members, 'a')).toBe('张三')
    expect(memberName(members, 'x')).toBe('x')
  })
})

describe('toggleSelected', () => {
  it('未选中则追加，已选中则移除，返回新数组', () => {
    const a: number[] = [1, 2]
    const b = toggleSelected(a, 3)
    expect(b).toEqual([1, 2, 3])
    expect(a).toEqual([1, 2]) // 不可变
    expect(toggleSelected(b, 2)).toEqual([1, 3])
  })
})

describe('attachmentUrl', () => {
  const att = (over: Partial<SpaceAttachment>): SpaceAttachment => ({
    id: 'att1',
    name: 'a.png',
    size: 1,
    mime: 'image/png',
    created: 0,
    url: '',
    ...over,
  })

  it('优先使用服务端签名 URL', () => {
    expect(attachmentUrl(att({ url: '/api/space/attachment?id=att1&exp=1&sig=ab' }))).toBe(
      '/api/space/attachment?id=att1&exp=1&sig=ab',
    )
  })

  it('缺 url 时按 id 回落', () => {
    expect(attachmentUrl(att({ id: 'x y' }))).toBe('/api/space/attachment?id=x%20y')
  })

  it('download 追加 dl=1（有无 query 都正确）', () => {
    expect(attachmentUrl(att({ url: '/api/space/attachment?id=att1&sig=ab' }), true)).toBe(
      '/api/space/attachment?id=att1&sig=ab&dl=1',
    )
    expect(attachmentUrl(att({ id: 'a' }), true)).toBe('/api/space/attachment?id=a&dl=1')
  })
})

describe('collectAttachments', () => {
  it('按消息顺序扁平化并按 id 去重', () => {
    const a1 = { id: '1', name: 'a', size: 1, mime: 'image/png', created: 0, url: '' }
    const a2 = { id: '2', name: 'b', size: 1, mime: 'file', created: 0, url: '' }
    const messages = [
      { seq: 1, kind: 'image', text: '', sender: '', created: 0, attachments: [a1] },
      { seq: 2, kind: 'file', text: 'hi', sender: '', created: 0, attachments: [a2, a1] },
      { seq: 3, kind: 'text', text: 'no-att', sender: '', created: 0 },
    ] as SpaceMessage[]
    expect(collectAttachments(messages).map((x) => x.id)).toEqual(['1', '2'])
  })
})

describe('downloadSummary', () => {
  it('覆盖全部成功 / 部分失败 / 全部失败 / 空', () => {
    expect(downloadSummary(3, 0)).toBe('批量下载完成：成功 3 个')
    expect(downloadSummary(2, 1)).toBe('批量下载完成：成功 2 个，失败 1 个')
    expect(downloadSummary(0, 2)).toBe('批量下载失败：2 个文件都没能下载')
    expect(downloadSummary(0, 0)).toBe('没有可下载的附件')
  })
})

describe('canCopyImage', () => {
  const fakeClipboard = { write: async () => {} } as unknown as Pick<Clipboard, 'write'>
  const FakeClipboardItem = class {} as unknown as typeof ClipboardItem

  it('安全上下文 + write + ClipboardItem 才为 true', () => {
    expect(canCopyImage(fakeClipboard, true, FakeClipboardItem)).toBe(true)
  })

  it('非安全上下文 / 无 clipboard.write / 无 ClipboardItem 都为 false', () => {
    expect(canCopyImage(fakeClipboard, false, FakeClipboardItem)).toBe(false)
    expect(canCopyImage(undefined, true, FakeClipboardItem)).toBe(false)
    expect(canCopyImage(fakeClipboard, true, undefined)).toBe(false)
  })
})

describe('lastMessageSnippet', () => {
  it('正文优先，纯附件给类型占位，长文截断', () => {
    const last = (text: string, kind = 'text') => ({ seq: 1, text, kind, created: 0, sender: '' })
    expect(lastMessageSnippet(conv({ last: last('你好世界') }))).toBe('你好世界')
    expect(lastMessageSnippet(conv({ last: last('', 'image') }))).toBe('[图片]')
    expect(lastMessageSnippet(conv({ last: last('') }))).toBe('[附件]')
    expect(lastMessageSnippet(conv({ last: last('abcdefghij') }), 4)).toBe('abcd…')
    expect(lastMessageSnippet(conv({ last: null }))).toBe('')
  })
})

// ---------- 设备级会话 / 转发 / 批量下载（第五批） ----------

function peer(over: Partial<SpacePeerAccount> & { key: string }): SpacePeerAccount {
  return { name: '', self: false, devices: [], ...over }
}

describe('deviceMemberKey', () => {
  it('拼成 dev:<account>:<deviceID>，保留 account 里可能出现的冒号', () => {
    expect(deviceMemberKey('id:u1', 'd1')).toBe('dev:id:u1:d1')
    expect(deviceMemberKey('plain', 'dev-9')).toBe('dev:plain:dev-9')
  })
})

describe('newConversationCandidates', () => {
  it('账号组取 Self=false 项；「我的设备」组取 Self=true 项的 devices', () => {
    const peers: SpacePeerAccount[] = [
      peer({ key: 'id:u1', name: '小张', self: false, devices: [{ id: 'x', name: '被忽略', platform: 'android', lastSeen: 0 }] }),
      peer({
        key: 'id:me',
        name: '我',
        self: true,
        devices: [
          { id: 'd1', name: '客厅电脑', platform: 'windows', lastSeen: 1 },
          { id: 'd2', name: '我的手机', platform: 'android', lastSeen: 2 },
        ],
      }),
    ]
    const c = newConversationCandidates(peers)
    expect(c.accounts).toEqual([{ key: 'id:u1', name: '小张' }])
    expect(c.devices.map((d) => d.key)).toEqual(['dev:id:me:d1', 'dev:id:me:d2'])
    expect(c.devices[0]).toMatchObject({ name: '客厅电脑', platform: 'windows', accountKey: 'id:me', deviceId: 'd1' })
  })

  it('Self=true 无设备时不产生设备项；空 peers 返回两个空组', () => {
    expect(newConversationCandidates([peer({ key: 'id:me', self: true, devices: [] })])).toEqual({
      accounts: [],
      devices: [],
    })
    expect(newConversationCandidates([])).toEqual({ accounts: [], devices: [] })
  })
})

describe('collectSeqs', () => {
  const msg = (seq: number): SpaceMessage => ({ seq, text: '', kind: 'text', created: 0, sender: '' })

  it('按列表顺序收集、去重、只保留仍存在的选中项，并升序返回', () => {
    const messages = [msg(5), msg(2), msg(9), msg(1)]
    expect(collectSeqs(messages, [5, 2, 2, 9])).toEqual([2, 5, 9])
    // 选中但已不在列表里的 seq 被忽略
    expect(collectSeqs(messages, [1, 3, 4])).toEqual([1])
    expect(collectSeqs([], [1, 2])).toEqual([])
    expect(collectSeqs(messages, [])).toEqual([])
  })
})

describe('defaultZipFilename', () => {
  it('生成 space-<conv>-<yyyymmdd-hhmmss>.zip，并清理非法字符', () => {
    const at = new Date(2026, 0, 2, 3, 4, 5).getTime()
    expect(defaultZipFilename('c', at)).toBe('space-c-20260102-030405.zip')
    expect(defaultZipFilename('a/b c', at)).toBe('space-a_b_c-20260102-030405.zip')
    expect(defaultZipFilename('', at)).toBe('space-space-20260102-030405.zip')
  })
})

describe('parseZipFilename', () => {
  const at = new Date(2026, 0, 2, 3, 4, 5).getTime()

  it('优先 RFC 5987 filename*，其次普通 filename，取不到回落缺省', () => {
    expect(parseZipFilename("attachment; filename*=UTF-8''%E6%89%93%E5%8C%85.zip", { conv: 'c', at })).toBe('打包.zip')
    expect(parseZipFilename('attachment; filename="打包.zip"', { conv: 'c', at })).toBe('打包.zip')
    expect(parseZipFilename('attachment', { conv: 'c', at })).toBe('space-c-20260102-030405.zip')
    expect(parseZipFilename(null, { conv: 'c', at })).toBe('space-c-20260102-030405.zip')
  })
})


describe('pickDefaultConvId', () => {
  it('空列表返回空串', () => {
    expect(pickDefaultConvId([])).toBe('')
  })

  it('取 updated 最大的会话，而不是 self / 第一项', () => {
    const list = [
      conv({ id: 'self', kind: 'self', updated: 100 }),
      conv({ id: 'g1', kind: 'group', updated: 300 }),
      conv({ id: 'd1', kind: 'direct', updated: 200 }),
    ]
    expect(pickDefaultConvId(list)).toBe('g1')
  })

  it('updated 相同时按最后消息时间兜底', () => {
    const list = [
      conv({ id: 'a', updated: 100, last: { seq: 1, text: '', kind: 'text', created: 50, sender: '' } }),
      conv({ id: 'b', updated: 100, last: { seq: 2, text: '', kind: 'text', created: 80, sender: '' } }),
    ]
    expect(pickDefaultConvId(list)).toBe('b')
  })

  it('updated 与 last 都缺失时保持第一项', () => {
    expect(pickDefaultConvId([conv({ id: 'first' }), conv({ id: 'second' })])).toBe('first')
  })

describe('filterConversations', () => {
  const list = [
    conv({ id: 'a', kind: 'group', title: '家庭群', members: [member('u1', '小明')], last: { seq: 1, text: '今晚吃饭', kind: 'text', created: 1, sender: 'u1' } }),
    conv({ id: 'b', kind: 'direct', title: '', members: [member('u2', '小红')], last: { seq: 2, text: '文件收到了', kind: 'text', created: 2, sender: 'u2' } }),
  ]

  it('空关键词原样返回', () => {
    expect(filterConversations(list, '  ')).toBe(list)
  })

  it('按标题 / 成员 / 最近消息匹配且大小写不敏感', () => {
    expect(filterConversations(list, '家庭').map((c) => c.id)).toEqual(['a'])
    expect(filterConversations(list, '小红').map((c) => c.id)).toEqual(['b'])
    expect(filterConversations(list, '吃饭').map((c) => c.id)).toEqual(['a'])
    expect(filterConversations(list, 'no-match')).toEqual([])
  })
})

})

describe('convTimeLabel / convTimeOf（会话行时间标签）', () => {
  // 固定「现在」：2026-12-20 15:30（本地时间）
  const now = Math.floor(new Date(2026, 11, 20, 15, 30, 0).getTime() / 1000)
  const at = (y: number, m: number, d: number, hh = 9, mm = 5) =>
    Math.floor(new Date(y, m - 1, d, hh, mm, 0).getTime() / 1000)

  it('今天显示 HH:MM', () => {
    expect(convTimeLabel(at(2026, 12, 20, 1, 36), now)).toBe('01:36')
    expect(convTimeLabel(at(2026, 12, 20, 15, 29), now)).toBe('15:29')
  })

  it('昨天显示「昨天」', () => {
    expect(convTimeLabel(at(2026, 12, 19, 23, 59), now)).toBe('昨天')
  })

  it('今年更早显示 M-D，跨年显示 YYYY-M-D', () => {
    expect(convTimeLabel(at(2026, 12, 12), now)).toBe('12-12')
    expect(convTimeLabel(at(2026, 3, 5), now)).toBe('3-05')
    expect(convTimeLabel(at(2025, 12, 31), now)).toBe('2025-12-31')
  })

  it('无效时间返回空串', () => {
    expect(convTimeLabel(0, now)).toBe('')
    expect(convTimeLabel(-1, now)).toBe('')
    expect(convTimeLabel(Number.NaN, now)).toBe('')
  })

  it('convTimeOf 优先最后消息时间，其次 updated', () => {
    expect(convTimeOf(conv({ updated: 500, last: { seq: 1, text: '', kind: 'text', created: 900, sender: '' } }))).toBe(900)
    expect(convTimeOf(conv({ updated: 500, last: null }))).toBe(500)
    expect(convTimeOf(conv({ updated: 0, last: null }))).toBe(0)
  })
})

describe('spaceModel 视图纯逻辑（P3 从 SpaceView 抽出）', () => {
  it('avTone 对同名稳定、结果总是合法色板项', () => {
    expect(avTone('我的手机')).toBe(avTone('我的手机'))
    expect(AV_TONES).toContain(avTone('我的手机'))
    expect(AV_TONES).toContain(avTone(''))
    expect(AV_TONES).toContain(avTone('a'.repeat(300)))
  })

  it('platformKind 按 platform 优先、名称兜底', () => {
    expect(platformKind('Android 14', 'Pixel')).toBe('android')
    expect(platformKind('iOS', 'iPhone')).toBe('android')
    expect(platformKind('web', 'Chrome')).toBe('pc')
    expect(platformKind('Windows 11', '')).toBe('pc')
    expect(platformKind('', '真我GT')).toBe('android')
    expect(platformKind('', '台式机')).toBe('pc')
  })

  it('senderLabelFor 区分我的设备会话与单聊/群聊', () => {
    const self = { kind: 'self', members: [] } as unknown as Parameters<typeof senderLabelFor>[0]
    expect(senderLabelFor(self, '我的电脑')).toBe('我的电脑')
    expect(senderLabelFor(self, '')).toBe('我')
    const direct = {
      kind: 'direct',
      members: [{ key: 'u1', name: '张三', isMe: false }],
    } as unknown as Parameters<typeof senderLabelFor>[0]
    expect(senderLabelFor(direct, 'u1')).toBe('张三')
    expect(senderLabelFor(direct, 'ghost')).toBe('ghost')
    expect(senderLabelFor(null, '')).toBe('我')
  })

  it('metaWhoFor 群聊/单聊拼设备名，我的设备只保留发送者', () => {
    const group = {
      kind: 'group',
      members: [{ key: 'u1', name: '张三', isMe: false }],
    } as unknown as Parameters<typeof metaWhoFor>[0]
    expect(metaWhoFor(group, { sender: 'u1', deviceName: 'Pixel 8' })).toBe('张三 · Pixel 8')
    expect(metaWhoFor(group, { sender: 'u1', deviceName: '  ' })).toBe('张三')
    const self = { kind: 'self', members: [] } as unknown as Parameters<typeof metaWhoFor>[0]
    expect(metaWhoFor(self, { sender: '我的电脑', deviceName: '我的电脑' })).toBe('我的电脑')
  })
})
