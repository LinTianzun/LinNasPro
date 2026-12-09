// 整个「我的文件」第一批:目录深链门禁。
// 聚合范围早有 ?scope=&id=,但文件浏览此前只认 ?lib=,进入子目录不写 URL——
// 刷新与分享链接都只能回到库根。这里钉死 URL 与目录双向同步。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

function pathParam(page: { url: () => string }): string | null {
  // Vue Router 用的是 hash 模式,查询串在 # 后面,不在 location.search。
  const hash = new URL(page.url()).hash
  const query = hash.includes('?') ? hash.slice(hash.indexOf('?') + 1) : ''
  return new URLSearchParams(query).get('path')
}

test.describe('我的文件目录深链', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('?lib=&path= 直达子目录,刷新后仍停在同一层', async ({ page }) => {
    await page.goto('/#/browse?lib=lib1&path=/lib1/家庭照片')
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭照片')
    await expect(page.getByTestId('file-entry')).toHaveCount(3)
    expect(pathParam(page)).toBe('/lib1/家庭照片')

    await page.reload()
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭照片')
  })

  test('双击进入子目录写回 URL,面包屑回库根清掉 path', async ({ page }) => {
    await page.goto('/#/browse?lib=lib1')
    await page.getByTestId('file-entry').filter({ hasText: '家庭照片' }).dblclick()
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭照片')
    await expect.poll(() => pathParam(page)).toBe('/lib1/家庭照片')

    await page.getByTestId('breadcrumb').getByRole('button', { name: '家庭影音', exact: true }).click()
    await expect.poll(() => pathParam(page)).toBeNull()
    await expect(page.getByTestId('breadcrumb')).not.toContainText('家庭照片')
  })

  test('浏览器后退把目录带回上一级', async ({ page }) => {
    await page.goto('/#/browse?lib=lib1')
    await page.getByTestId('file-entry').filter({ hasText: '家庭照片' }).dblclick()
    await expect.poll(() => pathParam(page)).toBe('/lib1/家庭照片')

    await page.goBack()
    await expect.poll(() => pathParam(page)).toBeNull()
    await expect(page.getByTestId('breadcrumb')).not.toContainText('家庭照片')
    await expect(page.getByTestId('file-entry')).toHaveCount(3)
  })
})
