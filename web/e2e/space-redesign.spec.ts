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
    await first.locator('.mrow__hover .mrow__emoji').first().click({ force: true })
    await expect(first.locator('.mrow__pill')).toHaveCount(1)
  })

  test('收藏可用', async ({ page }) => {
    const first = page.locator('.mrow').first()
    const bar = first.locator('.mrow__hover')
    await first.hover()
    await bar.locator('.mrow__act[title="收藏"]').click({ force: true })
    await expect(bar.locator('.mrow__act[title="取消收藏"]')).toHaveClass(/on/)
  })

  test('置顶可用', async ({ page }) => {
    const first = page.locator('.mrow').first()
    await first.hover()
    await first.locator('.mrow__act[title="置顶"]').click({ force: true })
    await expect(page.locator('.pinbar')).toBeVisible()
  })

  test('多选工具条含归档按钮', async ({ page }) => {
    const first = page.locator('.mrow').first()
    await first.hover()
    await first.locator('.mrow__hover .mrow__act[title="多选"]').click({ force: true })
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
    await first.locator('.mrow__hover .mrow__act').filter({ hasText: '收藏' }).click({ force: true })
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
    // 落盘路径 pill 可点击弹出编辑框
    await page.locator('.composer__path').click()
    await expect(page.locator('#drop-dir-input')).toBeVisible()
  })

  test('slash 命令菜单', async ({ page }) => {
    await page.locator('.composer__input').fill('/')
    await expect(page.locator('.slash--show')).toBeVisible()
    await expect(page.locator('.slash__item')).toHaveCount(3)
  })
})
