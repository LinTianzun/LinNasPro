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
