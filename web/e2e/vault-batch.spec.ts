// 保险箱 P2 回归:服务端 flat 分页/筛选接入 + 多选批量工具条。
import { test, expect } from './fixtures'

const FLAT = [
  { name: 'a.mp4', path: 'a.mp4', size: 1000, modTime: 1735689600, isDir: false },
  { name: 'b.txt', path: 'b.txt', size: 20, modTime: 1735689600, isDir: false },
  { name: 'c.jpg', path: 'c.jpg', size: 30, modTime: 1735689600, isDir: false },
]

function kindOf(name: string): string {
  if (name.endsWith('.mp4')) return 'video'
  if (name.endsWith('.jpg')) return 'image'
  if (name.endsWith('.txt')) return 'doc'
  return 'other'
}

async function mockFlat(page: import('@playwright/test').Page) {
  await page.route('**/api/vault/flat*', async (r) => {
    const u = new URL(r.request().url())
    if (!u.pathname.startsWith('/api/')) {
      await r.continue()
      return
    }
    const kind = u.searchParams.get('kind') ?? ''
    const q = (u.searchParams.get('q') ?? '').toLowerCase()
    const offset = Number(u.searchParams.get('offset') ?? 0) || 0
    const limit = Number(u.searchParams.get('limit') ?? 0) || 0
    const rows = FLAT.filter((e) => (!kind || kindOf(e.name) === kind) && (!q || e.name.includes(q)))
    await r.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        items: limit ? rows.slice(offset, offset + limit) : [],
        total: rows.length,
        offset,
        limit,
        counts: {
          dirs: 0,
          files: FLAT.length,
          bytes: FLAT.reduce((n, e) => n + e.size, 0),
          kinds: { video: 1, image: 1, doc: 1 },
        },
      }),
    })
  })
}

test.describe('保险箱:全量清单与批量操作', () => {
  test('flat 接口驱动类型筛选,Ctrl 多选后出现批量工具条', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await mockFlat(page)

    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.goto('/#/vault')
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()
    await expect(page.locator('.vrow').first()).toBeVisible()

    await page.getByTestId('vault-scope-all').click()
    await expect(page.locator('.vrow')).toHaveCount(3)
    await expect(page.getByTestId('vault-scope-all')).toContainText('3')

    // 服务端按 kind 过滤:视频只剩 1 行
    await page.getByTestId('vault-scope-all').click()
    await page.locator('.vsr__item', { hasText: '视频' }).click()
    await expect(page.locator('.vrow')).toHaveCount(1)
    await expect(page.locator('.vrow')).toContainText('a.mp4')

    // 回到全量,Ctrl 点选两行 → 批量条出现;动作按钮用 LnBtn 而非裸 button
    await page.getByTestId('vault-scope-all').click()
    await expect(page.locator('.vrow')).toHaveCount(3)
    const rows = page.locator('.vrow')
    await rows.nth(0).click()
    await rows.nth(1).click({ modifiers: ['Control'] })
    await expect(page.getByTestId('vault-batch-bar')).toContainText('已选 2 项')
    await expect(page.locator('.vrow--sel')).toHaveCount(2)

    await page.getByTestId('vault-batch-bar').getByRole('button', { name: '复制' }).click()
    await expect(page.getByText('复制到…')).toBeVisible()
    await page.getByRole('button', { name: '取消' }).last().click()

    await page.keyboard.press('Escape')
    await expect(page.getByTestId('vault-batch-bar')).toHaveCount(0)
  })
})
