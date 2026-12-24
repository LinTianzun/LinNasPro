// E2E:回收站改版(概览卡/可排序表头/库筛选记忆/筛选空态/按库清空)。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'
import type { Page } from '@playwright/test'

async function pickSelect(page: Page, testId: string, label: string) {
  await page.getByTestId(testId).locator('.ln-select__btn').click()
  await page.locator('.ln-select__opt', { hasText: label }).first().click()
}

test.describe('回收站改版', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  async function mockTrash(page: Page, withExpiring = false) {
    const now = Date.now()
    const d = (days: number) => Math.floor((now - days * 86_400_000) / 1000)
    // 「今天」按本地零点计算，固定戳若用 now-5h 在凌晨会落到昨天导致跨午夜偶发失败。
    const todayAt = Math.max(
      Math.floor(new Date(new Date(now).setHours(0, 0, 0, 0)).getTime() / 1000),
      Math.floor(now / 1000) - 3600,
    )
    const rows = withExpiring
      ? [
          { id: 'a', name: '今天的Z.txt', origPath: '/lib1/Z.txt', libId: 'lib1', size: 1024, isDir: false, trashedAt: d(10) },
          { id: 'b', name: '三天前A.txt', origPath: '/lib2/A.txt', libId: 'lib2', size: 2048, isDir: false, trashedAt: d(28) },
          { id: 'c', name: '十天前M.mp4', origPath: '/lib1/M.mp4', libId: 'lib1', size: 4096, isDir: false, trashedAt: d(31) },
        ]
      : [
          { id: 'a', name: '今天的Z.txt', origPath: '/lib1/Z.txt', libId: 'lib1', size: 1024, isDir: false, trashedAt: todayAt },
          { id: 'b', name: '三天前A.txt', origPath: '/lib2/A.txt', libId: 'lib2', size: 2048, isDir: false, trashedAt: d(3) },
          { id: 'c', name: '十天前M.mp4', origPath: '/lib1/M.mp4', libId: 'lib1', size: 4096, isDir: false, trashedAt: d(10) },
        ]
    await page.route('**/api/trash*', (route) => {
      const u = new URL(route.request().url())
      const lib = u.searchParams.get('lib') || ''
      const from = Number(u.searchParams.get('from') || 0)
      const q = (u.searchParams.get('q') || '').toLowerCase()
      const items = rows.filter((r) =>
        (!lib || r.libId === lib) &&
        (!from || r.trashedAt >= from) &&
        (!q || r.name.toLowerCase().includes(q)),
      )
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items, total: items.length }) })
    })
  }

  test('概览统计 + 到期提醒 + 表头点击排序', async ({ page }) => {
    await mockTrash(page, true)
    await page.goto('/#/browse?scope=trash')
    await expect(page.getByTestId('trash-policy')).toContainText('保留 30 天')
    const hero = page.locator('.trash__hero')
    await expect(hero.locator('.trash__stat').filter({ hasText: '3 项' })).toBeVisible()
    await expect(hero).toContainText('占用')
    await expect(hero).toContainText('已到期 1 项')
    await expect(hero).toContainText('3 天内到期 1 项')
    await expect(hero.locator('.trash__meter-seg')).toHaveCount(3)

    const keys = () => page.locator('[data-agg-key]').evaluateAll((els) => els.map((el) => el.getAttribute('data-agg-key')))
    // 默认视口下右侧详情面板占位,回收站内容区较窄:表头收成两列,排序改由筛选条的排序下拉承载。
    await expect(page.getByTestId('trash-sort-select')).toBeVisible()
    await pickSelect(page, 'trash-sort-select', '删除时间（新在前）')
    await expect.poll(keys).toEqual(['a', 'b', 'c'])
    await pickSelect(page, 'trash-sort-select', '删除时间（旧在前）')
    await expect.poll(keys).toEqual(['c', 'b', 'a'])
    // 两行窄布局仍保留大小与删除时间(不再被藏掉)。
    const firstRow = page.locator('.trash__row--list').first()
    await expect(firstRow.locator('.trash__size')).toBeVisible()
    await expect(firstRow.locator('.trash__time')).toBeVisible()
  })

  test('宽容器下表头点击排序仍可用(名称/大小/删除时间)', async ({ page }) => {
    await page.setViewportSize({ width: 1700, height: 900 })
    await mockTrash(page, true)
    await page.goto('/#/browse?scope=trash')
    const keys = () => page.locator('[data-agg-key]').evaluateAll((els) => els.map((el) => el.getAttribute('data-agg-key')))
    await expect(page.getByTestId('trash-sort-select')).toBeHidden()
    await page.locator('.trash__head').getByText('删除时间', { exact: true }).click()
    await expect.poll(keys).toEqual(['a', 'b', 'c'])
    await page.locator('.trash__head').getByText('删除时间', { exact: true }).click()
    await expect.poll(keys).toEqual(['c', 'b', 'a'])
    await page.locator('.trash__head').getByText('大小', { exact: true }).click()
    await expect.poll(keys).toEqual(['c', 'b', 'a'])
  })

  test('按库筛选后下拉仍保留其它库;时间筛到 0 行给「清除筛选」出口', async ({ page }) => {
    await mockTrash(page)
    await page.goto('/#/browse?scope=trash')
    await expect(page.locator('[data-agg-key]')).toHaveCount(3)

    await pickSelect(page, 'trash-lib-filter', '家庭影音')
    await expect(page.locator('[data-agg-key]')).toHaveCount(2)

    // 选中 lib1 后服务端只回 lib1 行,下拉不能塌成只剩 lib1
    await page.getByTestId('trash-lib-filter').locator('.ln-select__btn').click()
    await expect(page.locator('.ln-select__opt', { hasText: '照片归档' })).toBeVisible()
    await page.keyboard.press('Escape')

    // lib1 + 今天 → 只有一条(a);再切到 lib2 + 今天 → 0 条,走筛选空态
    await pickSelect(page, 'trash-time-filter', '今天')
    await expect(page.locator('[data-agg-key]')).toHaveCount(1)
    await pickSelect(page, 'trash-lib-filter', '照片归档')
    await expect(page.getByTestId('agg-empty')).toContainText('没有匹配的内容')
    await expect(page.getByTestId('agg-empty-cta')).toHaveText('清除筛选')
    await page.getByTestId('agg-empty-cta').click()
    await expect(page.locator('[data-agg-key]')).toHaveCount(3)
  })

  test('选了库再清空只清该库,请求体带 lib', async ({ page }) => {
    await mockTrash(page)
    const posted: string[] = []
    await page.route('**/api/trash/empty', (route) => {
      posted.push(route.request().postData() || '')
      return route.fulfill({ json: { count: 2 } })
    })
    await page.goto('/#/browse?scope=trash')
    await pickSelect(page, 'trash-lib-filter', '家庭影音')
    await expect(page.getByTestId('trash-empty')).toContainText('清空该库回收站')
    await page.getByTestId('trash-empty').click()
    await expect(page.getByTestId('confirm-ok')).toBeVisible()
    await page.getByTestId('confirm-ok').click()
    await expect.poll(() => posted.length).toBe(1)
    expect(posted[0]).toContain('"lib":"lib1"')
  })

  test('网格卡片含类型图标砖与结构化信息格,不请求封面', async ({ page }) => {
    await mockTrash(page)
    const covers: string[] = []
    page.on('request', (r) => {
      if (r.url().includes('/api/thumb') || r.url().includes('/api/video/frame') || r.url().includes('/api/trash/thumb')) covers.push(r.url())
    })
    await page.goto('/#/browse?scope=trash')
    await page.getByTestId('view-grid').click()
    await expect(page.locator('.trash__row[data-mode="grid"]').first()).toBeVisible()
    await expect(page.locator('.trash__row--grid .trash__ic').first()).toBeVisible()
    await expect(page.locator('.trash__row--grid .trash__remain').first()).toBeVisible()
    expect(covers).toHaveLength(0)
  })
})