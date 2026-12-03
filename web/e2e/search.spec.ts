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

// 2026-12 视觉重做:页头 + 搜索卡分段控件 + 双栏结果卡(参考图)
test.describe('全局搜索:视觉与双栏', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('地址栏带关键词进入时显示「搜索「关键词」」页头,并默认双栏展示', async ({ page }) => {
    await page.goto('/#/search?q=mp4')
    await expect(page.getByTestId('search-title')).toHaveText('搜索「mp4」')
    // 默认范围「全部」:文件名与正文两类结果同时出现
    await expect(page.getByTestId('search-scope-all')).toHaveClass(/src-scope--on/)
    await expect(page.getByTestId('search-section-files')).toBeVisible()
    await expect(page.locator('.src-cols .search__sec')).toHaveCount(2)
  })

  test('命中关键词在结果里高亮,图标底板按类型着色', async ({ page }) => {
    await page.goto('/#/search?q=mp4')
    const mark = page.locator('mark.search__hit').first()
    await expect(mark).toBeVisible()
    await expect(mark).toHaveText('mp4')
    // 视频行的图标底板带 data-kind=video,用于区分类型配色
    await expect(page.locator('.srow__ic[data-kind="video"]').first()).toBeVisible()
  })
})
