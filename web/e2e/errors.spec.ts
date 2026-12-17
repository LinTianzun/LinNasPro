import { test, expect } from './fixtures'
import { OVERVIEW, setupDataMock } from './mock/data'
import { login } from './helpers'

test.beforeEach(async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
})

test('总览取数失败时显示错误块,重试后恢复', async ({ page }) => {
  // 后注册的 handler 优先:第一次失败,之后放行(模拟"服务恢复后点重试")
  let calls = 0
  await page.route('**/api/overview', (route) => {
    calls += 1
    if (calls === 1) {
      return route.fulfill({
        status: 500,
        contentType: 'application/json',
        body: JSON.stringify({ error: '服务器内部错误:db is locked' }),
      })
    }
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(OVERVIEW) })
  })
  await login(page)
  const retry = page.getByRole('button', { name: '重试' })
  await expect(retry).toBeVisible()
  // 报错文案应已被 humanizeError 处理(不带冒号后的技术细节)
  await expect(page.getByText('服务器内部错误', { exact: false })).toBeVisible()
  await retry.click()
  await expect(page.getByText('文件索引', { exact: false })).toBeVisible()
})

test('断网时顶部出现提示条,恢复后消失', async ({ page, context }) => {
  await login(page)
  await context.setOffline(true)
  // 横幅文案是「当前离线,正在显示缓存内容…」(离线缓存特性),不是旧的「网络已断开」
  await expect(page.getByText('当前离线', { exact: false })).toBeVisible()
  await context.setOffline(false)
  await expect(page.getByText('当前离线', { exact: false })).toBeHidden()
})
