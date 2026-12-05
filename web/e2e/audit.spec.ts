// E2E:操作日志——「目标」列要有具体内容;写操作的参数在 body 里,
// 由 api client 统一带 X-Audit-Target 头给服务端(否则目标列永远是空的)。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

const AUDIT_ROWS = [
  {
    time: Math.floor(Date.now() / 1000) - 60,
    user: 'admin',
    ip: '192.168.1.10',
    action: '删除',
    method: 'POST',
    path: '/api/delete',
    target: '/lib1/家庭影音/2024年春节.mp4',
    status: 200,
  },
  {
    time: Math.floor(Date.now() / 1000) - 120,
    user: 'admin',
    ip: '192.168.1.10',
    action: '登录',
    method: 'POST',
    path: '/api/auth/login',
    target: '',
    status: 200,
  },
]

test.describe('操作日志', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await page.route('**/api/audit*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(AUDIT_ROWS) }),
    )
    await login(page)
  })

  test('目标列显示具体路径,空目标用「—」占位并可看请求详情', async ({ page }) => {
    await page.goto('/#/audit')
    await expect(page.locator('.au__tr:not(.au__tr--head)')).toHaveCount(2)

    const withTarget = page.locator('.au__target', { hasText: '2024年春节.mp4' })
    await expect(withTarget).toBeVisible()
    await expect(withTarget).toHaveAttribute('title', '/lib1/家庭影音/2024年春节.mp4')

    // 登录这类没有目标的记录:显示占位,title 里给出「方法 + 路径」便于排查
    await expect(page.locator('.au__target', { hasText: '—' })).toHaveAttribute('title', 'POST /api/auth/login')
  })

  test('写请求带上 X-Audit-Target 头(中文路径百分号编码)', async ({ page }) => {
    await page.goto('/#/browse?lib=lib1')
    await expect(page.getByTestId('file-entry').first()).toBeVisible()

    let header = ''
    await page.route('**/api/delete', async (route) => {
      header = route.request().headers()['x-audit-target'] ?? ''
      await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true, count: 1 }) })
    })

    await page.getByTestId('entry-check').first().click()
    await page.getByTestId('selbar').getByRole('button', { name: '删除' }).click()
    await page.getByTestId('delete-confirm').click()

    await expect.poll(() => header).not.toBe('')
    expect(decodeURIComponent(header)).toContain('/lib1/')
    expect(header).not.toContain('/lib1/') // 头里是编码后的值,避免非 ASCII 头
  })
})
