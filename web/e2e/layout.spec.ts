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

test('1920 下正文宽度随视口放宽且左右居中', async ({ page }) => {
  await page.setViewportSize({ width: 1920, height: 1000 })
  await page.goto('/#/overview')
  await expect(page.getByTestId('hero-title')).toBeVisible()
  const box = (await page.locator('.shell__main > *').first().boundingBox())!
  expect(box).not.toBeNull()
  // 内容宽度 = clamp(1280px, 96vw, 2560px):1920 视口下几乎铺满可用区,
  // 不再因为 1600px 固定上限在两侧留出大片空白。
  expect(box.width).toBeGreaterThan(1280)
  expect(box.width).toBeLessThanOrEqual(1921)
  // 在内容区(侧栏右侧)里居中:左右留白基本相等(允许 3px 误差)
  const host = (await page.locator('.shell__main').boundingBox())!
  const leftGap = box.x - host.x
  const rightGap = host.x + host.width - (box.x + box.width)
  expect(Math.abs(leftGap - rightGap)).toBeLessThanOrEqual(3)
})

test('2560 超宽屏下正文两侧留白不超过 40px(不再留出大片空白)', async ({ page }) => {
  await page.setViewportSize({ width: 2560, height: 1200 })
  await page.goto('/#/overview')
  await expect(page.getByTestId('hero-title')).toBeVisible()
  const box = (await page.locator('.shell__main > *').first().boundingBox())!
  const host = (await page.locator('.shell__main').boundingBox())!
  const leftGap = box.x - host.x
  const rightGap = host.x + host.width - (box.x + box.width)
  // clamp 上限 2560px,主区自身内边距(左右各 clamp(sp-4, 2.2vw, sp-8))是主要留白来源,
  // 不允许再出现「几百像素」级别的空带。
  expect(Math.max(leftGap, rightGap), '超宽屏两侧留白').toBeLessThanOrEqual(40)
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
  // 不再展示容易自相矛盾的 0 值统计:有内容时展示真实统计,全为 0 时整块不渲染。
  const stats = page.getByTestId('detail-idle-stats')
  await expect(stats).toContainText('1')
  await expect(stats).not.toContainText('0 个')
})

test('对话空间不再显示任务悬浮球(之前压住发送按钮)', async ({ page }) => {
  await page.goto('/#/space')
  await expect(page.locator('.composer')).toBeVisible()
  await expect(page.locator('.tcfab')).toHaveCount(0)
})

test('无会话时消息区显示引导态,而非孤立转圈', async ({ page }) => {
  // 夹具默认 conversations 为空,消息区应出现「还没有会话」引导(替代 spinner)
  await page.goto('/#/space')
  await expect(page.getByTestId('space-no-conv')).toBeVisible()
  await expect(page.getByTestId('space-no-conv')).toContainText('还没有会话')
})
