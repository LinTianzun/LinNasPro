// E2E:存储空间——页头、7 个页签、概览 hero 与统计卡、页签切换。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { expectNoSeriousA11y, login } from './helpers'

const TABS = ['概览', '趋势', '磁盘健康', '大文件', '重复文件', '巡检', '自动整理']

test.describe('存储空间', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
    await page.goto('/#/storage')
  })

  test('默认停在概览，hero 与统计卡渲染', async ({ page }) => {
    await expect(page.getByRole('heading', { name: '存储空间' })).toBeVisible()
    await expect(page.getByTestId('storage-hero')).toBeVisible()
    await expect(page.getByTestId('storage-stat').first()).toBeVisible()
    await expect(page.getByTestId('storage-tab-概览')).toHaveClass(/\bon\b/)
  })

  test('七个页签齐全且可切换不报错', async ({ page }) => {
    for (const t of TABS) {
      await expect(page.getByTestId(`storage-tab-${t}`)).toBeVisible()
    }
    for (const t of ['趋势', '磁盘健康', '重复文件', '巡检', '自动整理', '概览']) {
      await page.getByTestId(`storage-tab-${t}`).click()
      await expect(page.getByTestId(`storage-tab-${t}`)).toHaveClass(/\bon\b/)
    }
  })

  test('采样不足时趋势图显示占位,而不是空白框', async ({ page }) => {
    await expect(page.getByTestId('storage-hero')).toBeVisible()
    const waits = page.locator('[data-testid^="chart-"]')
    await expect(waits).toHaveCount(3)
    await expect(waits.first()).toContainText('采样中')
  })

  test('概览汇总卡只放不重复的指标(容量明细留在 hero 面板)', async ({ page }) => {
    const stats = page.locator('.stv__stats .stv__stat')
    await expect(stats).toHaveCount(4)
    await expect(stats).toContainText(['存储库', '最近扫描', '分享链接', '已登记设备'])
    // 旧版把 总容量/已用/可用/文件数 又列了一遍,造成四份重复
    await expect(stats).not.toContainText(['总容量', '已用', '文件数'])
  })

  test('页面无 serious 级可访问性问题', async ({ page }) => {
    await expectNoSeriousA11y(page)
  })
})
