// E2E:对话空间新设计(视觉 + 交互态持久化到服务端)。
// 用 page.route 覆盖 space 端点，注入多条消息，验证三栏布局与新增交互。
// 交互 API(mock)会更新可变消息数组，模拟服务端持久化后的返回。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

const now = Math.floor(Date.now() / 1000)

const conv = {
  id: 'self',
  kind: 'self',
  title: '',
  members: [],
  last: { seq: 3, text: '最近一条', kind: 'text', created: now, sender: '我' },
  unread: 0,
  updated: now,
}

const messages = [
  { seq: 1, kind: 'text', text: '第一条消息：设备互传截图', sender: 'linlin', deviceName: '真我 GT7 Pro', platform: 'android', created: now - 90000, replyTo: 0 },
  { seq: 2, kind: 'text', text: '收到，我这边也同步一下', sender: 'linlin', deviceName: 'Web 端 Chrome', platform: 'web', created: now - 100, replyTo: 1, replySender: 'linlin', replyText: '第一条消息：设备互传截图' },
  { seq: 3, kind: 'text', text: '链接放这里了 https://github.com/example/repo', sender: 'linlin', deviceName: '真我 GT7 Pro', platform: 'android', created: now - 50, replyTo: 0 },
]

test.describe('对话空间新设计', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    // 可变消息数组：交互 API mock 更新它，模拟服务端持久化。
    const rows = messages.map((m) => ({ ...m, starred: false, pinned: false, reactions: [] as Array<{ emoji: string; devices: string[] }> }))
    const bySeq = (seq: number) => rows.find((m) => m.seq === seq)
    const device = 'e2e-device'

    // 覆盖 space 端点（后注册优先）
    await page.route('**/api/space/conversations*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: [conv], total: 1 }) }),
    )
    await page.route('**/api/space/message?*', (route) => {
      const seq = Number(new URL(route.request().url()).searchParams.get('seq'))
      const m = bySeq(seq)
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(m ?? rows[0]) })
    })
    await page.route('**/api/space/messages*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ messages: rows, latest: 3, serverTime: now }) }),
    )
    const action = (field: 'star' | 'pin' | 'reaction' | 'recall' | 'soft-delete' | 'restore') =>
      page.route(`**/api/space/messages/${field}`, async (route) => {
        const body = route.request().postDataJSON() as { seq: number; starred?: boolean; pinned?: boolean; emoji?: string; add?: boolean }
        const m = bySeq(body.seq)
        if (field === 'star' && m) m.starred = !!body.starred
        if (field === 'pin' && m) {
          rows.forEach((r) => { r.pinned = false })
          m.pinned = !!body.pinned
        }
        if (field === 'reaction' && m && body.emoji) {
          const found = m.reactions.find((r) => r.emoji === body.emoji)
          if (body.add) {
            if (found) { if (!found.devices.includes(device)) found.devices.push(device) }
            else m.reactions.push({ emoji: body.emoji, devices: [device] })
          } else if (found) {
            found.devices = found.devices.filter((d) => d !== device)
            m.reactions = m.reactions.filter((r) => r.devices.length > 0)
          }
        }
        return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(m ?? { ok: true }) })
      })
    for (const f of ['star', 'pin', 'reaction', 'recall', 'soft-delete', 'restore'] as const) await action(f)
    await page.route('**/api/space/conversations/flags', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true }) }),
    )
    await page.route('**/api/space/drop-dir', (route) => {
      if (route.request().method() === 'POST') {
        return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true, dir: 'Chat/e2e' }) })
      }
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ dir: 'Chat/my_device', default: 'Chat/my_device' }) })
    })
    // 目录选择器：列出落盘根下的子目录 / 新建子目录
    await page.route('**/api/space/drop-dir/list*', (route) => {
      const path = new URL(route.request().url()).searchParams.get('path') ?? ''
      const dirs = path === ''
        ? [{ name: 'Chat', path: 'Chat' }, { name: 'Photos', path: 'Photos' }]
        : path === 'Chat'
          ? [{ name: 'my_device', path: 'Chat/my_device' }, { name: 'e2e', path: 'Chat/e2e' }]
          : []
      return route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          path,
          parent: path.includes('/') ? path.slice(0, path.lastIndexOf('/')) : '',
          root: path === '',
          base: 'space/drop/id_e2e',
          dirs,
          current: 'Chat/my_device',
        }),
      })
    })
    await page.route('**/api/space/drop-dir/mkdir', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true, dir: 'Chat/newdir' }) }),
    )
    // 本账号设备（在线状态 / 规范设备名）
    await page.route('**/api/space/peers', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          accounts: [
            {
              key: 'id:u1',
              name: 'linlin',
              self: true,
              devices: [
                { id: 'e2e-device', name: 'Web 端 Chrome', platform: 'PC', lastSeen: now, online: true },
                { id: 'dev-phone', name: '真我 GT7 Pro', platform: 'Android', lastSeen: now, online: true },
              ],
            },
            {
              key: 'id:u2',
              name: 'admin',
              self: false,
              devices: [{ id: 'dev-admin', name: 'admin 的手机', platform: 'Android', lastSeen: now, online: true }],
            },
          ],
        }),
      }),
    )

    await login(page)
    await page.goto('/#/space')
    await expect(page.locator('.space')).toBeVisible()
  })

  test('三栏骨架与消息行渲染', async ({ page }) => {
    await expect(page.locator('.mrow')).toHaveCount(3)
    await expect(page.locator('.mrow--other').first()).toBeVisible()
    // 设备标签
    await expect(page.locator('.mrow__device').first()).toBeVisible()
    // 新悬浮操作条（hover 才显示，但 DOM 存在）
    await expect(page.locator('.mrow__hover').first()).toHaveCount(1)
    // 引用块
    await expect(page.locator('.mrow__quote')).toHaveCount(1)
    // link-card
    await expect(page.locator('.mrow__link')).toHaveCount(1)
    // 三栏骨架：会话列表 + 聊天 + 抽屉容器
    await expect(page.locator('.spc')).toBeVisible()
    await expect(page.locator('.drawer')).toHaveCount(1)
  })

  test('表情回应可用', async ({ page }) => {
    const first = page.locator('.mrow').first()
    await first.hover()
    await first.locator('.mrow__hover .mrow__emoji').first().click()
    await expect(first.locator('.mrow__pill')).toHaveCount(1)
  })

  test('收藏可用', async ({ page }) => {
    const first = page.locator('.mrow').first()
    const bar = first.locator('.mrow__hover')
    await first.hover()
    await bar.locator('.mrow__act[title="收藏"]').click()
    await expect(bar.locator('.mrow__act[title="取消收藏"]')).toHaveClass(/on/)
  })

  test('置顶可用', async ({ page }) => {
    const first = page.locator('.mrow').first()
    await first.hover()
    await first.locator('.mrow__act[title="置顶"]').click()
    await expect(page.locator('.pinbar')).toBeVisible()
  })

  test('多选工具条含归档按钮', async ({ page }) => {
    const first = page.locator('.mrow').first()
    await first.hover()
    await first.locator('.mrow__hover .mrow__act[title="多选"]').click()
    await expect(page.locator('.mtool')).toBeVisible()
    await expect(page.locator('.mtool [title="归档"]')).toBeVisible()
    await expect(page.locator('.mtool [title="导出 MD"]')).toBeVisible()
  })

  test('右侧抽屉可展开', async ({ page }) => {
    await page.getByTitle('空间信息').click({ force: true })
    await expect(page.locator('.drawer--open')).toBeVisible()
    await expect(page.locator('.drawer__sec').first()).toBeVisible()
  })

  test('只看收藏筛选生效', async ({ page }) => {
    const first = page.locator('.mrow').first()
    await first.hover()
    await first.locator('.mrow__hover .mrow__act').filter({ hasText: '收藏' }).click()
    await page.getByTitle('只看收藏').click({ force: true })
    await expect(page.locator('.mrow')).toHaveCount(1)
  })

  test('合并记录查看器双 Tab', async ({ page }) => {
    await page.getByTitle('合并记录').click({ force: true })
    await expect(page.locator('.viewer')).toBeVisible()
    await expect(page.locator('.viewer__card').first()).toBeVisible()
    await page.locator('.viewer__tab').filter({ hasText: '消息引用树' }).click({ force: true })
    await expect(page.locator('.viewer__tree')).toBeVisible()
  })

  test('会话筛选框与落盘路径入口', async ({ page }) => {
    // 会话筛选:输入关键词过滤会话列表
    await expect(page.locator('.spc__filter-in')).toBeVisible()
    await page.locator('.spc__filter-in').fill('不存在的会话')
    await expect(page.getByText('没有匹配的会话')).toBeVisible()
    await page.locator('.spc__filter-x').click()
    await expect(page.locator('.spc__row').first()).toBeVisible()
    // 日期分隔条:跨天消息显示日期 pill
    await expect(page.locator('.msg-day').first()).toBeVisible()
    // 落盘路径 pill 可点击打开「目录选择器」（浏览 / 新建 / 选择，不再手输）
    await page.locator('.composer__path').click()
    await expect(page.locator('.drop-pick')).toBeVisible()
    await expect(page.locator('.drop-pick__row').first()).toBeVisible()
    await page.locator('.drop-pick__row').first().locator('.drop-pick__row-go').click()
    await expect(page.locator('.drop-pick__row').filter({ hasText: 'e2e' })).toBeVisible()
    await page.locator('.drop-pick__row').filter({ hasText: 'e2e' }).click()
    await expect(page.locator('.drop-pick__bar')).toContainText('/Chat/e2e')
    await page.locator('.drop-pick__new input').fill('newdir')
    await expect(page.locator('.drop-pick__new')).toContainText('新建')
  })

  test('侧栏：新建按钮有背景、分组头计数、在线绿点、更多菜单点外部关闭', async ({ page }) => {
    // 新建按钮是主色按钮（有背景色），带图标
    const newBtn = page.locator('.spc__new')
    await expect(newBtn).toBeVisible()
    await expect(newBtn).toHaveClass(/ln-btn--primary/)
    // 分组头与计数
    await expect(page.locator('.spc__list-hd')).toContainText('我的设备 / 群聊')
    await expect(page.locator('.spc__list-hd')).toContainText('个会话')
    // 设备在线绿点
    await expect(page.locator('.spc__online').first()).toBeVisible()
    // 更多菜单：带图标项 + 点外部关闭（无需再点一次「更多」）
    const row = page.locator('.spc__row').first()
    await row.hover()
    await row.locator('.spc__more').click()
    await expect(row.locator('.spc__menu')).toBeVisible()
    await expect(row.locator('.spc__menu-item')).toContainText(['置顶会话', '标为未读', '导出聊天记录', '清空当前消息'])
    await page.locator('.space__title').click()
    await expect(page.locator('.spc__menu')).toHaveCount(0)
  })

  test('聊天头：在线台数、带文字操作按钮、发送按钮带图标', async ({ page }) => {
    await expect(page.locator('.sp2__online')).toContainText('台在线')
    // 操作按钮既有图标也有文字（大屏 1280 宽以上）
    await expect(page.locator('.sp2__act').filter({ hasText: '只看收藏' })).toBeVisible()
    await expect(page.locator('.sp2__act').filter({ hasText: '多选' })).toBeVisible()
    await expect(page.locator('.sp2__act').filter({ hasText: '文件' })).toBeVisible()
    // 发送按钮带图标（纸飞机）
    await expect(page.locator('.composer__send svg')).toHaveCount(1)
    await expect(page.locator('.composer__send')).toContainText('发送')
    // 页面常驻拖拽/粘贴提示
    await expect(page.locator('.space__hint')).toContainText('拖拽 / 粘贴图片直传落盘')
    // 提示条位于「重置本机设置」正下方，右对齐同一列
    const reset = page.locator('.space__reset')
    const hint = page.locator('.space__hint')
    const r = await reset.boundingBox()
    const h = await hint.boundingBox()
    expect(r && h).toBeTruthy()
    if (r && h) {
      expect(h.y).toBeGreaterThan(r.y + r.height - 2)
      expect(Math.abs((h.x + h.width) - (r.x + r.width))).toBeLessThan(3)
    }
  })

  test('本机消息靠右、对端消息靠左（左右分栏）', async ({ page }) => {
    // 注入一条本机设备发出的消息：应按 .mrow--mine 靠右，且不再被容器压回左侧
    await page.addInitScript(() => localStorage.setItem('linnas_device_id', 'e2e-device'))
    await page.route('**/api/space/messages*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          messages: [
            { seq: 1, kind: 'text', text: '对端消息', sender: 'linlin', deviceId: 'dev-phone', deviceName: '真我 GT7 Pro', platform: 'Android', created: now - 100, replyTo: 0 },
            { seq: 2, kind: 'text', text: '本机消息', sender: 'linlin', deviceId: 'e2e-device', deviceName: 'Web 端 Chrome', platform: 'PC', created: now - 50, replyTo: 0 },
          ],
          latest: 2,
          serverTime: now,
        }),
      }),
    )
    await page.reload()
    await expect(page.locator('.mrow--mine')).toHaveCount(1)
    const list = await page.locator('.space__list').boundingBox()
    const mine = await page.locator('.mrow--mine').boundingBox()
    const other = await page.locator('.mrow--other').first().boundingBox()
    expect(list && mine && other).toBeTruthy()
    if (list && mine && other) {
      // 本机气泡右边缘贴近列表右侧，对端气泡左边缘贴近列表左侧
      expect(list.x + list.width - (mine.x + mine.width)).toBeLessThan(120)
      expect(other.x - list.x).toBeLessThan(120)
    }
  })

  test('清空当前消息后聊天区立即刷新（不依赖 SSE）', async ({ page }) => {
    let cleared = false
    await page.route('**/api/space/messages/delete', (route) => {
      cleared = true
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true }) })
    })
    await page.route('**/api/space/messages*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ messages: cleared ? [] : messages, latest: 3, serverTime: now }),
      }),
    )
    const row = page.locator('.spc__row').first()
    await row.hover()
    await row.locator('.spc__more').click()
    await row.locator('[data-testid="spc-clear-item"]').click()
    await page.locator('.ln-modal__panel').getByRole('button', { name: '清空' }).click()
    await expect(page.locator('.mrow')).toHaveCount(0)
    await expect(page.locator('.space__list')).toContainText('还没有消息')
  })

  test('@提及联想：输入 @ 后选择成员并回填草稿', async ({ page }) => {
    const input = page.locator('.composer__input')
    await input.fill('请 @')
    await expect(page.locator('.mention')).toBeVisible()
    await expect(page.locator('.mention__item').first()).toContainText('所有人')
    await expect(page.locator('.mention__item')).toContainText(['admin'])
    await input.fill('请 @ad')
    await expect(page.locator('.mention__item')).toHaveCount(1)
    await input.press('Enter')
    await expect(input).toHaveValue('请 @admin ')
    await expect(page.locator('.mention')).toHaveCount(0)
  })

  test('提及通知语义：正文 @我 显示提及标记', async ({ page }) => {
    await page.route('**/api/space/messages*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          messages: [
            ...messages,
            { seq: 4, kind: 'text', text: '@linlin 看这里', sender: 'admin', deviceName: 'admin 的手机', platform: 'Android', created: now - 10, replyTo: 0 },
          ],
          latest: 4,
          serverTime: now,
        }),
      }),
    )
    await page.reload()
    await expect(page.locator('.mrow__mention-me')).toHaveCount(1)
    await expect(page.locator('.mrow__mention-me').first()).toHaveText('提及了我')
  })

  test('成员弹窗展示其他账号设备真实在线状态', async ({ page }) => {
    await page.locator('.sp2__act[title="会话成员与在线设备"]').click()
    await expect(page.locator('.mem')).toContainText('admin')
    const adminRow = page.locator('.mem__row').filter({ hasText: 'admin' }).first()
    await expect(adminRow).toContainText('在线')
  })

  test('删除消息后侧栏会话预览立即刷新', async ({ page }) => {
    let convCalls = 0
    await page.route('**/api/space/conversations*', (route) => {
      convCalls += 1
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: [conv], total: 1 }) })
    })
    const before = convCalls
    const first = page.locator('.mrow').first()
    await first.hover()
    await first.locator('.mrow__act[title="删除"]').click()
    await page.locator('.ln-modal__panel').getByRole('button', { name: '删除' }).click()
    await expect.poll(() => convCalls).toBeGreaterThan(before)
    await expect(page.locator('.mrow')).toHaveCount(2)
  })

  test('图片卡片删除落盘文件调用服务端精确映射接口', async ({ page }) => {
    let deletedId = ''
    await page.route('**/api/space/drop-files/delete', async (route) => {
      deletedId = (route.request().postDataJSON() as { attachmentId: string }).attachmentId
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true, attachmentId: deletedId }) })
    })
    await page.route('**/api/space/messages*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          messages: [
            { seq: 9, kind: 'image', text: '', sender: 'admin', deviceName: 'admin 的手机', platform: 'Android', created: now - 10, replyTo: 0,
              attachments: [{ id: 'att-9', name: '白板.png', size: 1024, mime: 'image/png', created: now - 10, url: '/api/space/attachment?id=att-9' }] },
          ],
          latest: 9,
          serverTime: now,
        }),
      }),
    )
    await page.reload()
    await expect(page.locator('.mrow__img')).toHaveCount(1)
    await page.locator('.mrow__img-del').click()
    await expect.poll(() => deletedId).toBe('att-9')
    await expect(page.locator('.mrow__img')).toHaveCount(0)
  })

  test('slash 命令菜单', async ({ page }) => {
    await page.locator('.composer__input').fill('/')
    await expect(page.locator('.slash--show')).toBeVisible()
    await expect(page.locator('.slash__item')).toHaveCount(3)
  })

  test('搜索筛选：类型筛选、高亮、上下跳转与无结果空态', async ({ page }) => {
    await page.locator('.sp2__search-in').fill('github')
    await expect(page.locator('.spfilter__chip')).toHaveCount(5)
    await expect(page.locator('.space__search-head')).toContainText('1/1')
    await expect(page.locator('.sh')).toHaveCount(1)
    await expect(page.locator('.sh mark.hit').first()).toContainText('github')
    // 切到「链接」筛选：仍只剩含 URL 的那条
    await page.locator('.spfilter__chip', { hasText: '链接' }).click()
    await expect(page.locator('.sh')).toHaveCount(1)
    // 清空关键词但保留筛选：列出本会话所有链接消息
    await page.locator('.sp2__search-in').fill('')
    await expect(page.locator('.sh').first()).toContainText('github.com')
    // 无结果空态
    await page.locator('.sp2__search-in').fill('zzz-no-such')
    await expect(page.locator('.space__search-empty')).toBeVisible()
  })

  test('成员按钮打开成员与在线设备弹窗', async ({ page }) => {
    await page.locator('.sp2__act[title="会话成员与在线设备"]').click()
    await expect(page.locator('.mem')).toBeVisible()
    await expect(page.locator('.mem')).toContainText('在线互通设备')
    await expect(page.locator('.mem')).toContainText('Web 端 Chrome')
    await expect(page.locator('.mem')).toContainText('落盘目录')
  })

  test('更多按钮仅 hover 出现，清空当前消息为危险色', async ({ page }) => {
    const row = page.locator('.spc__row').first()
    const more = row.locator('.spc__more')
    await expect(more).toHaveCSS('opacity', '0')
    await row.hover()
    await expect(more).toHaveCSS('opacity', '1')
    await more.click()
    const clearItem = row.locator('[data-testid="spc-clear-item"]')
    await expect(clearItem).toHaveClass(/spc__menu-item--danger/)
    await expect(clearItem).toHaveCSS('color', 'rgb(198, 40, 40)')
  })

  test('多选归档写入侧栏归档面板，收藏面板可取消收藏', async ({ page }) => {
    // 先收藏第一条
    const first = page.locator('.mrow').first()
    await first.hover()
    await first.locator('.mrow__act[title="收藏"]').click()
    const starBox = page.locator('.sap__box').first()
    await expect(starBox.locator('.sap__title')).toContainText('收藏 1')
    // 多选并归档
    await first.hover()
    await first.locator('.mrow__hover .mrow__act[title="多选"]').click()
    await page.locator('.mtool [title="归档"]').click()
    const arcBox = page.locator('.sap__box').nth(1)
    await expect(arcBox.locator('.sap__title')).toContainText('归档 1')
    await expect(arcBox).toContainText('归档合集')
    // 取消收藏
    await starBox.locator('.sap__row').hover()
    await starBox.locator('.sap__row-act[title="取消收藏"]').click()
    await expect(starBox.locator('.sap__title')).toContainText('收藏 0')
  })

  test('进入会话默认定位到最新消息（长列表贴底）', async ({ page }) => {
    const many = Array.from({ length: 60 }, (_, i) => ({
      seq: i + 1,
      kind: 'text',
      text: `第 ${i + 1} 条消息 · 用于验证长列表进入时滚动到底部`,
      sender: 'linlin',
      deviceName: 'Web 端 Chrome',
      platform: 'web',
      created: now - (60 - i) * 10,
      replyTo: 0,
    }))
    await page.route('**/api/space/messages*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ messages: many, latest: 60, serverTime: now }),
      }),
    )
    await page.reload()
    await expect(page.locator('.mrow')).toHaveCount(60)
    await expect
      .poll(async () =>
        page.locator('.space__list').evaluate((el) => el.scrollHeight - el.scrollTop - el.clientHeight),
      )
      .toBeLessThan(24)
  })
})
