// E2E:下钻到收藏夹 / 合集后的容器工具条必须是两行。
// 用户反馈:聚合范围顶部已经是「面包屑行 + 工具行」两行,但点进具体收藏夹 / 合集后
// 容器工具条又并回一行,和上面不一致。这里用几何断言锁住两行结构与第二行的控件。
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

/** 合集/收藏夹条目契约:pathEntryMeta。 */
function meta(vpath: string, name: string, isDir: boolean, extra: Record<string, unknown> = {}) {
  return {
    vpath,
    name,
    isDir,
    size: isDir ? 0 : 3.6 * 1024 * 1024,
    modTime: 1707000000,
    kind: isDir ? 'dir' : 'video',
    libId: 'lib1',
    missing: false,
    ...extra,
  }
}

const FOLDERS = [
  {
    id: 'ff1',
    name: '旅行照片',
    createdAt: 1,
    updatedAt: 2,
    entries: [{ vpath: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', isDir: false, addedAt: 1 }],
  },
]

/** 收藏夹下钻所需的两个接口:分组列表 + 分组内条目。 */
async function mockFavFolder(page: Page) {
  await page.route('**/api/favfolders/entries*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        id: 'ff1',
        name: '旅行照片',
        entries: [meta('/lib1/2024年春节.mp4', '2024年春节.mp4', false)],
      }),
    }),
  )
  await page.route('**/api/favfolders', (route) =>
    route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: FOLDERS }) }),
  )
}

/** 合集下钻所需的两个接口:合集列表 + 合集内条目。 */
async function mockCollection(page: Page) {
  await page.route('**/api/collections/entries*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        id: 'c1',
        name: '春节合集',
        entries: [meta('/lib1/2024年春节.mp4', '2024年春节.mp4', false), meta('/lib1/家庭照片', '家庭照片', true)],
      }),
    }),
  )
  await page.route('**/api/collections', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ items: [{ id: 'c1', name: '春节合集', entries: ['/lib1/2024年春节.mp4'] }] }),
    }),
  )
}

/** 两行结构的统一断言:第 1 行在上、第 2 行在下、两行不重叠。 */
async function expectTwoRows(page: Page) {
  const l1 = page.locator('#browse-combo-slot .combo__bar-l1')
  const l2 = page.locator('#browse-combo-slot .combo__bar-l2')
  await expect(l1).toBeVisible()
  await expect(l2).toBeVisible()
  const l1Box = await l1.boundingBox()
  const l2Box = await l2.boundingBox()
  expect(l1Box).not.toBeNull()
  expect(l2Box).not.toBeNull()
  expect(l1Box!.y).toBeLessThan(l2Box!.y - 20)
  expect(l1Box!.y + l1Box!.height).toBeLessThanOrEqual(l2Box!.y + 1)
}

/** 第 2 行必须承载全部操作控件,而不是散到路径行里。 */
async function expectToolsOnRowTwo(page: Page) {
  const l2 = page.locator('#browse-combo-slot .combo__bar-l2')
  const l2Box = (await l2.boundingBox())!
  for (const id of ['combo-select-all', 'combo-add', 'combo-refresh', 'view-grid']) {
    const el = page.getByTestId(id)
    await expect(el).toBeVisible()
    const box = (await el.boundingBox())!
    // 控件纵向中心必须落在第 2 行的范围内。
    const center = box.y + box.height / 2
    expect(center).toBeGreaterThan(l2Box.y - 2)
    expect(center).toBeLessThan(l2Box.y + l2Box.height + 2)
  }
}

test.describe('下钻容器工具条两行', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('我的收藏 › 收藏夹:第 1 行面包屑,第 2 行工具条', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await mockFavFolder(page)
    await page.goto('/#/browse?scope=favorites')
    await page.getByTestId('favfolder-ff1').dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()

    // 第 1 行 = 面包屑「我的收藏 › 旅行照片」,容器名仍挂在 combo-title 上
    const l1 = page.locator('#browse-combo-slot .combo__bar-l1')
    await expect(l1).toContainText('我的收藏')
    await expect(l1).toContainText('旅行照片')
    await expect(page.locator('#browse-combo-slot').getByTestId('combo-title')).toContainText('旅行照片')
    // 返回键仍在第 1 行
    const backBox = (await page.getByTestId('combo-back').boundingBox())!
    const l1Box = (await l1.boundingBox())!
    expect(backBox.y).toBeGreaterThanOrEqual(l1Box.y - 1)
    expect(backBox.y + backBox.height).toBeLessThanOrEqual(l1Box.y + l1Box.height + 1)

    await expectTwoRows(page)
    await expectToolsOnRowTwo(page)
    // 页头标题仍是范围名,不被容器名顶掉
    await expect(page.getByTestId('agg-scope-title')).toHaveText('我的收藏')
  })

  test('我的合集 › 合集:第 1 行面包屑,第 2 行工具条', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await mockCollection(page)
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()

    const l1 = page.locator('#browse-combo-slot .combo__bar-l1')
    await expect(l1).toContainText('我的合集')
    await expect(l1).toContainText('春节合集')

    await expectTwoRows(page)
    await expectToolsOnRowTwo(page)
    await expect(page.getByTestId('agg-scope-title')).toHaveText('我的合集')
  })

  test('下钻子目录:面包屑末段补目录名,仍在第 1 行', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await mockCollection(page)
    await page.route('**/api/ls*', async (route) => {
      const vpath = new URL(route.request().url()).searchParams.get('vpath') || ''
      const entries = vpath === '/lib1/家庭照片' ? [{ name: '拜年.jpg', size: 100, isDir: false, mtime: 1 }] : []
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ lib: { id: 'lib1', name: '家庭影音' }, path: vpath, exists: true, entries }),
      })
    })
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()

    await page.getByTestId('combo-entry').filter({ hasText: '家庭照片' }).locator('.crow__main').click()
    await expect(page.getByTestId('combo-dir-head')).toBeVisible()
    // 面包屑变成 我的合集 › 春节合集 › 家庭照片
    const l1 = page.locator('#browse-combo-slot .combo__bar-l1')
    await expect(l1).toContainText('我的合集')
    await expect(l1).toContainText('春节合集')
    await expect(page.getByTestId('combo-title-dir')).toHaveText('家庭照片')
    await expectTwoRows(page)
    // 返回上级 / 返回合集 在第 2 行(目录工具条),不挤进面包屑行
    const l2 = page.locator('#browse-combo-slot .combo__bar-l2')
    await expect(l2.getByTestId('combo-dir-up')).toBeVisible()
    await expect(l2.getByTestId('combo-dir-root')).toBeVisible()
  })
})
