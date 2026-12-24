// E2E:全局搜索 v2(自动搜索 / 类型筛选 / 键盘导航 / 清空)与快速反复切页稳定性。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

test.describe('全局搜索 v2', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
    await page.goto('/#/search')
  })

  test('停顿自动搜索,类型/PDF 筛选可叠加并可一键清除', async ({ page }) => {
    const input = page.getByTestId('search-input')
    await input.fill('mp4')
    // 不点搜索按钮,停顿后自动出结果
    await expect(page.getByTestId('search-section-files')).toBeVisible({ timeout: 5000 })
    await expect(page.getByTestId('search-row')).toHaveCount(2)

    await page.getByTestId('search-kind-video').click()
    await expect(page.getByTestId('search-row')).toHaveCount(1)
    await expect(page.getByTestId('search-row').first()).toContainText('2024年春节.mp4')

    // 筛选后无结果时给出可恢复的空态
    await page.getByTestId('search-kind-dir').click()
    await expect(page.getByTestId('search-empty-clear')).toBeVisible()
    await page.getByTestId('search-empty-clear').click()
    await expect(page.getByTestId('search-row')).toHaveCount(2)

    await page.getByTestId('search-pdf-only').click()
    await expect(page.getByTestId('search-empty-clear')).toBeVisible()
    await page.getByTestId('search-clear-filters').click()
    await expect(page.getByTestId('search-row')).toHaveCount(2)
  })

  test('清空按钮同时清掉结果并恢复最近搜索', async ({ page }) => {
    await page.getByTestId('search-input').fill('mp4')
    await expect(page.getByTestId('search-section-files')).toBeVisible({ timeout: 5000 })
    await page.locator('.src-bar__clear').click()
    await expect(page.getByTestId('search-input')).toHaveValue('')
    await expect(page.getByTestId('search-section-files')).toHaveCount(0)
    await expect(page.getByTestId('search-recent')).toBeVisible()
  })

  test('键盘 ↑↓ 选择结果,/ 聚焦搜索框', async ({ page }) => {
    await page.getByTestId('search-input').fill('mp4')
    await page.getByTestId('search-input').press('Enter')
    await expect(page.getByTestId('search-row')).toHaveCount(2)

    await page.getByTestId('search-input').press('ArrowDown')
    await expect(page.locator('.srow--active')).toHaveCount(1)
    await expect(page.locator('.srow--active')).toContainText('2024年春节.mp4')

    await page.getByTestId('search-input').press('ArrowUp')
    await expect(page.locator('.srow--active')).toContainText('个人文档.txt')

    await page.getByTestId('search-input').blur()
    await page.keyboard.press('/')
    await expect(page.getByTestId('search-input')).toBeFocused()
  })
})

test.describe('反复切页稳定性', () => {
  test('快速在搜索 / 文件 / 总览间往返后页面仍正常渲染', async ({ page, setupMock }) => {
    const errors: string[] = []
    page.on('pageerror', (e) => errors.push(e.message))
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
    await page.goto('/#/search?q=mp4')
    await expect(page.getByTestId('search-section-files')).toBeVisible()

    for (let i = 0; i < 6; i++) {
      await page.evaluate(() => { location.hash = '#/browse' })
      await page.waitForTimeout(20)
      await page.evaluate(() => { location.hash = '#/overview' })
      await page.waitForTimeout(20)
      await page.evaluate(() => { location.hash = '#/search?q=mp4' })
      await page.waitForTimeout(20)
    }
    await page.evaluate(() => { location.hash = '#/search?q=mp4' })
    await expect(page.getByTestId('search-input')).toBeVisible()
    await expect(page.getByTestId('search-section-files')).toBeVisible()
    expect(errors).toEqual([])
  })
})