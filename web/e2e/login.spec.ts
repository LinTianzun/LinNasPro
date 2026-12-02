// E2E 核心链路:登录 → 首次启动向导 → 概览页。
// 全部 API 被 mock,不依赖 Go 后端,不触碰真实数据。
import { test, expect } from './fixtures'

test.describe('登录链路', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'fresh-install' })
  })

  test('首次启动显示默认 admin/admin 提示', async ({ page }) => {
    await page.goto('/')
    // 默认密码提示:LoginView 里 defaultAdmin=true 显示
    await expect(page.getByText('首次使用')).toBeVisible()
    // admin 在提示里出现两次(<b>admin</b>,密码 <b>admin</b>),用 .first() 消歧义
    await expect(page.getByText('admin').first()).toBeVisible()
  })

  test('正常登录 → 首次启动向导', async ({ page }) => {
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登 录' }).click()
    // mock scenario=fresh-install → setupNeeded=true → 路由守卫踢去 /setup
    await expect(page).toHaveURL(/#\/setup/)
  })
})

test.describe('正常状态登录', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
  })

  test('登录后直接进概览页', async ({ page }) => {
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登 录' }).click()
    await expect(page).toHaveURL(/#\/overview/)
    // 概览页标题(h1.ov__title),用 heading role 消除侧栏同名文本歧义
    await expect(page.getByRole('heading', { name: '总览' })).toBeVisible()
  })

  test('菜单里能看到核心功能入口', async ({ page }) => {
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登 录' }).click()
    // 侧边栏:分组标题(div)和菜单项(link)
    await expect(page.getByRole('link', { name: '总览' })).toBeVisible()
    await expect(page.getByRole('link', { name: '对话空间' })).toBeVisible()
    await expect(page.getByRole('link', { name: '隐私保险箱' })).toBeVisible()
    // 改版后侧栏只有二级入口,库清单在「我的文件」左栏
    await page.getByRole('link', { name: '我的文件' }).click()
    await expect(page.getByText('全部文件').first()).toBeVisible()
    await expect(page.getByTestId('scope-all')).toBeVisible()
  })
})

test.describe('登录失败', () => {
  test('错误密码显示错误提示', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'login-fail' })
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('wrong-pass')
    await page.getByRole('button', { name: '登 录' }).click()
    // LoginView 里 err 显示 class=login__err
    await expect(page.locator('.login__err')).toBeVisible()
    await expect(page.locator('.login__err')).toContainText('账号或密码不正确')
    // 还在登录页,没跳转
    await expect(page).toHaveURL(/#\/login/)
  })
})
