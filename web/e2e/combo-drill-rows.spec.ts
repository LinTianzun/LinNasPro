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

/** 第 2 行:严格单行 + 控件顺序与上级页一致 + 首屏可见的关键控件都在可视区内。 */
async function expectToolsOnRowTwo(page: Page) {
  const l2 = page.locator('#browse-combo-slot .combo__bar-l2')
  const l2Box = (await l2.boundingBox())!
  // 单行:nowrap + 高度不因折行而增长(scrollWidth 可以大于 clientWidth,横向滚动是预期)。
  const metrics = await l2.evaluate((el) => ({
    flexWrap: getComputedStyle(el).flexWrap,
    scrollHeight: el.scrollHeight,
    clientHeight: el.clientHeight,
    scrollWidth: el.scrollWidth,
    clientWidth: el.clientWidth,
  }))
  expect(metrics.flexWrap).toBe('nowrap')
  expect(metrics.scrollHeight).toBeLessThanOrEqual(metrics.clientHeight + 1)

  const cats = (await page.locator('#browse-combo-slot .combo__cats').boundingBox())!
  const search = (await page.locator('#browse-combo-slot .combo__filter').boundingBox())!
  const view = (await page.locator('#browse-combo-slot .combo__seg').boundingBox())!
  const all = (await page.getByTestId('combo-select-all-label').boundingBox())!
  const recent = (await page.getByTestId('recent-btn').boundingBox())!
  const more = (await page.getByTestId('combo-more').boundingBox())!

  // 顺序:胶囊组 → 搜索 → 视图 → 全选 → 最近 → 更多(x 递增)
  expect(cats.x).toBeLessThan(search.x)
  expect(search.x).toBeLessThan(view.x)
  expect(view.x).toBeLessThan(all.x)
  expect(all.x).toBeLessThan(recent.x)
  expect(recent.x).toBeLessThan(more.x)
  // 同一条横线:各控件纵向中心都落在第 2 行内。
  for (const box of [cats, search, view, all, recent, more]) {
    const center = box.y + box.height / 2
    expect(center).toBeGreaterThan(l2Box.y - 2)
    expect(center).toBeLessThan(l2Box.y + l2Box.height + 2)
    expect(box.height).toBeLessThan(40)
  }

  // 胶囊组 / 搜索 / 最近 / ⋯ 必须在初始可视区内就能点到。
  for (const [name, box] of [['胶囊组', cats], ['搜索', search], ['最近', recent], ['更多', more]] as const) {
    expect(box.x, name).toBeGreaterThanOrEqual(l2Box.x - 1)
    expect(box.x + box.width, name).toBeLessThanOrEqual(l2Box.x + l2Box.width + 1)
  }

  // 左右锚定:分类胶囊贴第 2 行左边缘,操作组(以 ⋯ 为末位)贴右边缘,两组之间有可见间隙。
  // 用户参考截图:分类(全部/文件夹)在最左,搜索/视图/全选/最近/更多整体靠右贴边。
  expect(cats.x - l2Box.x, '分类贴左').toBeLessThanOrEqual(8)
  expect(l2Box.x + l2Box.width - (more.x + more.width), '操作贴右').toBeLessThanOrEqual(8)
  expect(more.x - (cats.x + cats.width), '两组间隙').toBeGreaterThan(8)
}

/** 「最近」与「⋯ 菜单」的交互:按钮可用,菜单项按需挂载。 */
async function expectRecentAndMore(page: Page, deleteLabel: string) {
  const recent = page.getByTestId('recent-btn')
  await expect(recent).toBeVisible()
  await expect(recent).toContainText('最近')
  await recent.click()
  await expect(page.getByTestId('recent-pop')).toBeVisible()
  // 关掉最近弹层,避免遮住后面的 ⋯ 菜单。
  await page.locator('.recentmask').click({ position: { x: 4, y: 4 } })
  await expect(page.getByTestId('recent-pop')).toHaveCount(0)

  // 菜单收起时两个操作都不在 DOM 里。
  await expect(page.getByTestId('combo-add')).toHaveCount(0)
  await expect(page.getByTestId('combo-refresh')).toHaveCount(0)
  await page.getByTestId('combo-more').click()
  await expect(page.getByTestId('combo-more-menu')).toBeVisible()
  await expect(page.getByTestId('combo-add')).toBeVisible()
  await expect(page.getByTestId('combo-refresh')).toBeVisible()
  await expect(page.getByTestId('combo-more-menu')).toContainText('重命名')
  await expect(page.getByTestId('combo-more-menu')).toContainText('删除' + deleteLabel)
  // Esc 关闭,确认 v-if 真的卸载了菜单项。
  await page.keyboard.press('Escape')
  await expect(page.getByTestId('combo-more-menu')).toHaveCount(0)
  await expect(page.getByTestId('combo-add')).toHaveCount(0)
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
    await expectRecentAndMore(page, '收藏夹')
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
    await expectRecentAndMore(page, '合集')
    await expect(page.getByTestId('agg-scope-title')).toHaveText('我的合集')
  })

  test('下钻子目录:面包屑末段补目录名,仍在第 1 行', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await mockCollection(page)
    await page.route('**/api/ls*', async (route) => {
      const vpath = new URL(route.request().url()).searchParams.get('vpath') || ''
      const entries = vpath === '/lib1/家庭照片' ? [{ name: '拜年.jpg', size: 100, isDir: false, modTime: 1 }] : []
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
