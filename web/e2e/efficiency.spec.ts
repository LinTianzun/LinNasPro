// E2E:效率增强(#10 第一批)——删除撤销、批量进度。
// 全部 API 走 mock:鉴权/任务由 mock/server.ts,页面数据由 mock/data.ts。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

/** 统一按仓库既有 mock 风格返回 JSON(fulfill 的 json 选项在当前 Playwright 版本下会抛错)。 */
const json = (route: any, body: unknown) =>
  route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })

/** 回收站夹具:被删掉的「2024年春节.mp4」,用于撤销删除时找回。 */
const TRASHED = [
  {
    id: 't9',
    name: '2024年春节.mp4',
    origPath: '/lib1/2024年春节.mp4',
    libId: 'lib1',
    size: 1_258_291_200,
    modTime: 1_700_000_000,
    isDir: false,
    trashedAt: 1_700_000_000,
  },
]

test.describe('效率增强', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('删除后可以从提示里撤销,按原路径回到原位', async ({ page }) => {
    const deletes: string[] = []
    const restores: { id: string; lib: string }[] = []
    await page.route('**/api/delete', async (r) => {
      deletes.push(JSON.stringify(r.request().postDataJSON()))
      await json(r, { ok: true })
    })
    await page.route('**/api/trash**', async (r) => {
      if (r.request().url().includes('/restore')) {
        restores.push(r.request().postDataJSON())
        await json(r, { restored: '/lib1/2024年春节.mp4' })
        return
      }
      await json(r, TRASHED)
    })

    await page.goto('/#/browse?lib=lib1')
    await expect(page.getByTestId('file-entry')).toHaveCount(3)

    // 行菜单 → 删除 → 确认
    const row = page.getByTestId('file-entry').filter({ hasText: '2024年春节.mp4' })
    await row.getByTestId('entry-more').click()
    await page.locator('.rowmenu__item', { hasText: '删除' }).click()
    await page.getByTestId('delete-confirm').click()

    await expect(page.locator('.ln-toast').filter({ hasText: '已删除 1 项' })).toBeVisible()
    expect(deletes).toHaveLength(1)

    // 撤销:提示上的动作按钮,点了才真的恢复
    await page.getByTestId('toast-action').click()
    await expect(page.locator('.ln-toast').filter({ hasText: '已撤销删除' })).toBeVisible()
    expect(restores).toEqual([{ id: 't9', lib: 'lib1' }])
  })

  test('多选删除时显示批量进度,完成后收起', async ({ page }) => {
    await page.route('**/api/delete', async (r) => {
      // 放慢一点,让进度条有可见的时间
      await new Promise((res) => setTimeout(res, 220))
      await json(r, { ok: true })
    })

    await page.goto('/#/browse?lib=lib1')
    await page.getByTestId('select-all').click()
    await expect(page.getByTestId('selbar')).toContainText('已选 3/3')
    await page.getByTestId('selbar').getByRole('button', { name: '删除' }).click()
    await page.getByTestId('delete-confirm').click()

    const bar = page.getByTestId('batch-progress')
    await expect(bar).toBeVisible()
    await expect(bar).toContainText('删除')
    await expect(bar).toContainText('/3')
    // 全部完成后进度条收起,并给出可撤销的提示
    await expect(bar).toBeHidden({ timeout: 5000 })
    await expect(page.locator('.ln-toast').filter({ hasText: '已删除 3 项' })).toBeVisible()
  })
})
