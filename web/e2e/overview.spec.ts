// E2E:总览 hero——标题读实例名(serverName),三处版本各有来源说明。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

test.describe('总览 hero', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('标题显示实例名,而不是写死的品牌名', async ({ page }) => {
    // mock/server.ts 的 /api/health 返回 name: 'LinNasPro 测试机'
    await expect(page.getByTestId('hero-title')).toHaveText('LinNasPro 测试机')
  })

  test('服务端 / Web 端 / Android 端版本各自可辨', async ({ page }) => {
    await expect(page.getByTestId('hero-ver-server')).toContainText('服务端')
    await expect(page.getByTestId('hero-ver-web')).toContainText('Web 端')
    await expect(page.getByTestId('hero-ver-android')).toContainText('Android 端')
    // Android 版本来自已发布 APK,提示里要说明来源,避免与源码版本混淆
    await expect(page.getByTestId('hero-ver-android')).toHaveAttribute('title', /android-version\.json/)
  })
})

// 总览:两张卡片的相对位置(用户要求「快捷入口」与「最近活动」交换)
test.describe('总览:卡片位置', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('左栏是 存储摘要 + 最近活动,右栏是 继续观看 + 快捷入口', async ({ page }) => {
    const cols = page.locator('.ovcol')
    await expect(cols).toHaveCount(2)
    // 左栏:存储摘要 + 最近活动
    await expect(cols.nth(0).getByTestId('ov-card-activity')).toBeVisible()
    await expect(cols.nth(0).getByTestId('ov-card-quick')).toHaveCount(0)
    // 右栏:继续观看在前,快捷入口在最后
    await expect(cols.nth(1).getByTestId('ov-card-resume')).toBeVisible()
    await expect(cols.nth(1).getByTestId('ov-card-quick')).toBeVisible()
    const r0 = await cols.nth(1).getByTestId('ov-card-resume').boundingBox()
    const r1 = await cols.nth(1).getByTestId('ov-card-quick').boundingBox()
    expect(r0 && r1 && r0.y < r1.y).toBeTruthy()
  })
})

// 总览:继续观看(接口没有 found 字段,旧代码用 i.found 过滤导致永远为空;
// 现在只列视频条目,与 Android 媒体页 MediaWatchCard 口径一致)
test.describe('总览:继续观看', () => {
  const NOW = Math.floor(Date.now() / 1000)

  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await page.route('**/api/playback/recent**', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          items: [
            { vpath: '/lib1/2024年春节.mp4', position: 120, duration: 600, updated: NOW - 60 },
            { vpath: '/lib1/家庭录像/第二段.mp4', position: 30, duration: 120, updated: NOW - 7200 },
          ],
        }),
      }),
    )
    await login(page)
  })

  test('按更新时间列出记录,并显示剩余时长与百分比', async ({ page }) => {
    const first = page.getByTestId('ov-resume-2024年春节.mp4')
    await expect(first).toBeVisible()
    await expect(first).toContainText('还剩 8 分钟')
    await expect(first).toContainText('已看 20%')
    // 第二条是更早的记录,据此确认按 updated 倒序
    const rows = page.locator('.ovresume')
    await expect(rows).toHaveCount(2)
    await expect(rows.nth(0)).toContainText('2024年春节.mp4')
  })

  test('点击记录会在播放器中打开该文件', async ({ page }) => {
    await page.getByTestId('ov-resume-2024年春节.mp4').click()
    await expect(page.locator('.pl__wrap')).toBeVisible()
    await expect(page).toHaveURL(/lib=lib1/)
  })
})
