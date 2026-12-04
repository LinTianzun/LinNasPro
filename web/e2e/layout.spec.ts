// E2E:全站布局基线 —— 内容最大宽度、页头标题尺度、媒体库两条轴、窄屏详情入口。
// 这些是 2026-12-04 设计评估里点出的结构性问题,改动容易回退,所以钉住断言。
import { test, expect } from './fixtures'
import { login } from './helpers'
import { setupDataMock } from './mock/data'

test.beforeEach(async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await login(page)
})

test('1920 下正文宽度受 --page-max 约束', async ({ page }) => {
  await page.setViewportSize({ width: 1920, height: 1000 })
  await page.goto('/#/overview')
  await expect(page.getByTestId('hero-title')).toBeVisible()
  const box = await page.locator('.shell__main > *').first().boundingBox()
  expect(box).not.toBeNull()
  // --page-max 是 1280px,允许 1px 取整误差
  expect(box!.width).toBeLessThanOrEqual(1281)
  // 且没有贴着左边:居中后左右都应留白
  expect(box!.x).toBeGreaterThan(200)
})

test('页头主标题统一为 24px / 700', async ({ page }) => {
  const cases: Array<[string, string]> = [
    ['/#/overview', '.ov__h1'],
    ['/#/media', '.med__h1'],
    ['/#/tasks', '.tk__h1'],
    ['/#/storage', '.stv__h1'],
  ]
  for (const [route, sel] of cases) {
    await page.goto(route)
    const h1 = page.locator(sel)
    await expect(h1).toBeVisible()
    const style = await h1.evaluate((el) => {
      const c = getComputedStyle(el)
      return { size: c.fontSize, weight: c.fontWeight }
    })
    expect(style.size, `${route} 标题字号`).toBe('24px')
    expect(style.weight, `${route} 标题字重`).toBe('700')
  }
})

test('媒体库的类型与视图两条轴有标签,窄屏可横向滚动', async ({ page }) => {
  await page.goto('/#/media')
  const axes = page.locator('.med__axis')
  await expect(axes).toHaveCount(2)
  await expect(axes.nth(0)).toHaveText('类型')
  await expect(axes.nth(1)).toHaveText('视图')

  await page.setViewportSize({ width: 430, height: 860 })
  const bar = page.locator('.med__bar')
  const overflow = await bar.evaluate((el) => getComputedStyle(el).overflowX)
  expect(overflow).toBe('auto')
})

test('窄屏「我的文件」有显式详情入口,未选中时显示空态而不是 0 值统计', async ({ page }) => {
  await page.setViewportSize({ width: 1100, height: 900 })
  await page.goto('/#/browse')
  await page.getByTestId('lib-card-lib1').dblclick()
  await expect(page.getByTestId('file-entry').first()).toBeVisible()

  await page.getByTestId('detail-open').click()
  const detail = page.locator('.browse__detail')
  await expect(detail).toBeVisible()
  await expect(detail).toContainText('未选择文件')
  // 不再展示容易自相矛盾的 0 值统计
  await expect(detail).not.toContainText('文件夹')
})

test('对话空间不再显示任务悬浮球(之前压住发送按钮)', async ({ page }) => {
  await page.goto('/#/space')
  await expect(page.locator('.composer')).toBeVisible()
  await expect(page.locator('.tcfab')).toHaveCount(0)
})
