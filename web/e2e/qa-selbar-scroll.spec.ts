// 回归:多选操作栏永远一行;我的文件浏览时滚动位置不被静默同步 / 目录重建冲掉。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

const many = Array.from({ length: 60 }, (_, i) => ({
  name: i === 0 ? '相册目录' : `图片_${String(i).padStart(3, '0')}.jpg`,
  size: i === 0 ? 0 : 1024 * 100,
  isDir: i === 0,
  vpath: `/lib1/${i === 0 ? '相册目录' : `图片_${String(i).padStart(3, '0')}.jpg`}`,
  modTime: 1735689600,
}))

test.beforeEach(async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await page.route('**/api/ls*', (r) => {
    const vp = new URL(r.request().url()).searchParams.get('vpath') || ''
    const list = vp.includes('相册目录') ? many.slice(1) : many
    return r.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ entries: list, total: list.length, exists: true, lib: { id: 'lib1', name: '家庭影音', readOnly: false } }),
    })
  })
  await login(page)
  await page.goto('/#/browse?lib=lib1&path=/lib1')
  await page.waitForSelector('[data-testid="file-list"] .fe')
})

test('多选操作栏:六个操作保持一行,不被挤到第二行', async ({ page }) => {
  const checks = page.locator('[data-testid="file-list"] [data-testid="entry-check"]')
  await checks.nth(1).click({ force: true })
  await checks.nth(2).click({ force: true })
  const acts = page.locator('.selbar__actions')
  await expect(acts).toBeVisible()

  const tops = await acts.evaluate((el) => Array.from(el.children).map((c) => Math.round(c.getBoundingClientRect().top)))
  expect(new Set(tops).size).toBe(1) // 全部按钮同一行
  const barH = await page.locator('.selbar').evaluate((el) => Math.round(el.getBoundingClientRect().height))
  expect(barH).toBeLessThan(70) // 折成两行会是 90+
  const clipped = await acts.evaluate((el) => el.scrollWidth - el.clientWidth)
  expect(clipped).toBeLessThanOrEqual(1) // 宽屏下不该有横向裁切
})

test('我的文件:静默同步刷新条数不把滚动位置冲回顶部', async ({ page }) => {
  const main = page.locator('.browse__main')
  await main.hover()
  await page.mouse.wheel(0, 700) // 真实滚轮,不会被 1.5s 恢复窗口当成程序化改动
  await page.waitForTimeout(250)
  expect(await main.evaluate((el) => el.scrollTop)).toBeGreaterThan(100)

  // 模拟「静默同步 / 删除 / 合并分页」:条数变化但目录没变
  await page.route('**/api/ls*', (r) => r.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ entries: many.slice(0, 55), total: 55, exists: true, lib: { id: 'lib1', name: '家庭影音', readOnly: false } }),
  }))
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await page.waitForTimeout(2500)

  const after = await main.evaluate((el) => el.scrollTop)
  expect(after).toBeGreaterThan(100) // 关键:不能被冲回 0
})
