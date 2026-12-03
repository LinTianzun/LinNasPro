// E2E:顶栏主题选择器(自绘弹层)与主题切换生效。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

test.describe('顶栏主题', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('展开为自绘面板,选项带预览与勾选,切换后主题生效', async ({ page }) => {
    await page.evaluate(() => window.scrollTo(0, 0))
    await page.getByTestId('theme-btn').click()
    const menu = page.getByTestId('theme-menu')
    await expect(menu).toBeVisible()

    // 10 个配色 + 「跟随系统」
    await expect(page.locator('[data-testid^="theme-opt-"]')).toHaveCount(11)

    await page.getByTestId('theme-opt-celadon').click()
    await expect(menu).toHaveCount(0)
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'celadon')

    // 重新展开:当前项应该被勾选
    await page.getByTestId('theme-btn').click()
    await expect(page.getByTestId('theme-opt-celadon')).toHaveAttribute('aria-checked', 'true')
    await page.keyboard.press('Escape')
    await expect(menu).toHaveCount(0)
  })

  test('点面板外部关闭,不改变当前主题', async ({ page }) => {
    await page.evaluate(() => window.scrollTo(0, 0))
    const before = await page.locator('html').getAttribute('data-theme')
    await page.getByTestId('theme-btn').click()
    await expect(page.getByTestId('theme-menu')).toBeVisible()
    await page.locator('.ov__head').click({ position: { x: 10, y: 10 } })
    await expect(page.getByTestId('theme-menu')).toHaveCount(0)
    await expect(page.locator('html')).toHaveAttribute('data-theme', before ?? 'blue')
  })
})
