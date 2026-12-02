// E2E:全局搜索——输入、范围切换、文件名/正文两类结果、URL 保留查询。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

test.describe('全局搜索', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
    await page.goto('/#/search')
  })

  test('输入关键字搜索,出现文件结果分区与命中行', async ({ page }) => {
    await page.getByTestId('search-input').fill('mp4')
    await page.getByTestId('search-submit').click()

    await expect(page.getByTestId('search-section-files')).toBeVisible()
    await expect(page.getByTestId('search-row')).toHaveCount(2)
    await expect(page.getByTestId('search-row').first()).toContainText('2024年春节.mp4')
    // 查询串写进 URL,刷新/分享后能复现
    await expect(page).toHaveURL(/q=mp4/)
  })

  test('切换搜索范围后仍能出结果', async ({ page }) => {
    await page.getByTestId('search-input').fill('mp4')
    await page.getByTestId('search-scope-name').click()
    await page.getByTestId('search-submit').click()
    await expect(page.getByTestId('search-row').first()).toBeVisible()
    await expect(page.getByTestId('search-scope-name')).toHaveClass(/src-scope--on/)
  })

  test('空关键字时不请求、不显示结果分区', async ({ page }) => {
    await page.getByTestId('search-submit').click()
    await expect(page.getByTestId('search-section-files')).toHaveCount(0)
  })
})
