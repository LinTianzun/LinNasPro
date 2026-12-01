// E2E:保险箱密码门 → 解锁 → 浏览加密文件。
import { test, expect } from './fixtures'

test.describe('保险箱', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
  })

  test('解锁密码门 → 进入保险箱看到加密文件', async ({ page }) => {
    // 登录
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登 录' }).click()

    // 导航到保险箱
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await expect(page).toHaveURL(/#\/vault/)

    // 未解锁状态 → 看到密码输入框(label="保险箱密码", placeholder="输入密码")
    await expect(page.getByText('保险箱已上锁')).toBeVisible()
    await expect(page.getByLabel('保险箱密码')).toBeVisible()

    // 输入密码并解锁
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()

    // 解锁成功后调用 vaultLs,看到加密文件
    await expect(page.getByText('加密文档.txt')).toBeVisible({ timeout: 5_000 })
  })

  test('密码错误时显示错误提示', async ({ page, setupMock }) => {
    // 覆盖 /api/vault/unlock 返回错误
    await setupMock(page, {
      scenario: 'normal-user',
      extraRoutes: [
        async (p) => {
          await p.route('**/api/vault/unlock', async (r) => {
            const u = new URL(r.request().url())
            if (!u.pathname.startsWith('/api/')) { await r.continue(); return }
            await r.fulfill({
              status: 400,
              contentType: 'application/json',
              body: JSON.stringify({ error: '密码不正确' }),
            })
          })
        },
      ],
    })

    // 登录 → 进保险箱
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登 录' }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()

    // 错误密码
    await page.getByLabel('保险箱密码').fill('wrong-password')
    await page.getByRole('button', { name: '解锁' }).click()

    // 看到错误提示
    await expect(page.getByText('密码不正确')).toBeVisible({ timeout: 5_000 })
  })
})
