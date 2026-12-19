// E2E:对话空间新设计(一期视觉 + 纯前端功能)。
// 用 page.route 覆盖 space 端点，注入多条消息，验证三栏布局与新增交互。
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
  { seq: 1, kind: 'text', text: '第一条消息：设备互传截图', sender: 'linlin', deviceName: '真我 GT7 Pro', platform: 'android', created: now - 200, replyTo: 0 },
  { seq: 2, kind: 'text', text: '收到，我这边也同步一下', sender: 'linlin', deviceName: 'Web 端 Chrome', platform: 'web', created: now - 100, replyTo: 1, replySender: 'linlin', replyText: '第一条消息：设备互传截图' },
  { seq: 3, kind: 'text', text: '链接放这里了 https://github.com/example/repo', sender: 'linlin', deviceName: '真我 GT7 Pro', platform: 'android', created: now - 50, replyTo: 0 },
]

test.describe('对话空间新设计', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    // 覆盖 space 端点（后注册优先）
    await page.route('**/api/space/conversations*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: [conv], total: 1 }) }),
    )
    await page.route('**/api/space/messages*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ messages, latest: 3, serverTime: now }) }),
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

  test('slash 命令菜单', async ({ page }) => {
    await page.locator('.composer__input').fill('/')
    await expect(page.locator('.slash--show')).toBeVisible()
    await expect(page.locator('.slash__item')).toHaveCount(3)
  })
})
