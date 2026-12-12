// E2E:合集空态可进入 + 回收站筛选改为主题化下拉。
// 锁住两条回归:①空的合集不能只弹「这个合集还没有内容」而不进去(用户实测进不去);
// ②回收站的库/时间筛选必须是 LnSelect(自定义浮层),不能退回原生 <select>。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

const EMPTY_COLLECTIONS = {
  items: [{ id: 'c-empty', name: '空合集', entries: [], createdAt: 0, updatedAt: 0 }],
}

test.describe('合集空态与回收站筛选', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    // 覆盖成「只有一个空合集」:这正是用户报的场景。
    await page.route('**/api/collections*', (r) => r.fulfill({ json: EMPTY_COLLECTIONS }))
    await login(page)
  })

  test('空合集也能进入,展示空态 CTA 而不是一句提示', async ({ page }) => {
    await page.goto('/#/browse?scope=collections')
    const card = page.locator('.aggcard').first()
    await expect(card).toBeVisible()
    await card.click()
    await page.getByRole('button', { name: '合集管理' }).first().click()
    // 关键:进入(面包屑出现合集名),而不是原地弹一句「这个合集还没有内容」
    await expect(page.locator('body')).toContainText(/我的合集\s*›\s*空合集/)
    await expect(page.locator('body')).not.toContainText('这个合集还没有内容')
  })

  test('「加入合集」弹窗打开时立刻拉取已有合集', async ({ page }) => {
    await page.goto('/#/browse?lib=lib1&path=%2Fdocs')
    const entries = page.locator('[data-testid="file-entry"]')
    await expect(entries.first()).toBeVisible()
    await entries.first().locator('[data-testid="entry-check"]').click()
    await page.getByRole('button', { name: '加入合集' }).first().click()
    // 关键:弹窗一打开就要列出现有合集(此前 watch 未 immediate,mount 即 open 时永不加载)
    await expect(page.locator('.pick__item').first()).toBeVisible()
    await expect(page.locator('.pick__item')).toContainText('空合集')
  })

  test('回收站筛选是可主题化的自定义下拉', async ({ page }) => {
    await page.goto('/#/browse?scope=trash')
    const bar = page.getByTestId('trash-filters')
    await expect(bar).toBeVisible()
    await expect(bar.locator('.ln-select')).toHaveCount(2)
    await expect(bar.locator('select')).toHaveCount(0)
    await page.getByTestId('trash-lib-filter').click()
    await expect(page.locator('.ln-select__pop').first()).toBeVisible()
  })
})
