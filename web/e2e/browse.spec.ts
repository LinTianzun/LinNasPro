// E2E:我的文件（五区）——范围栏、库卡片、单击详情、双击进入、勾选多选、全选、上传目标。
// 全部 API 走 mock：鉴权/任务由 mock/server.ts，页面数据由 mock/data.ts。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { expectNoSeriousA11y, login } from './helpers'

test.describe('我的文件', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
    await page.goto('/#/browse')
    await expect(page.getByTestId('scope-all')).toBeVisible()
  })

  test('范围栏展示全部文件、存储库、按类型与二级入口', async ({ page }) => {
    await expect(page.getByTestId('scope-all')).toBeVisible()
    await expect(page.getByTestId('scope-lib-lib1')).toBeVisible()
    await expect(page.getByTestId('scope-kind-video')).toBeVisible()
    await expect(page.getByTestId('scope-favorites')).toBeVisible()
    await expect(page.getByTestId('scope-trash')).toBeVisible()
    // 全部文件 = 库卡片聚合入口
    await expect(page.getByTestId('lib-card-lib1')).toBeVisible()
    await expect(page.getByTestId('lib-card-lib2')).toBeVisible()
  })

  test('左栏库项与其它范围同一计数口径：文件数在右，容量进 title', async ({ page }) => {
    const lib1 = page.getByTestId('scope-lib-lib1')
    // 右侧数字是文件数（和「全部文件 / 按类型 / 收藏」一致），不再混进容量串。
    await expect(lib1.locator('.rail__count')).toHaveText('3')
    // 盘符独立成标，名称前不再拼「本地 · 」
    await expect(lib1.locator('.rail__drive')).toHaveText('D 盘')
    await expect(lib1).toContainText('家庭影音')
    // 容量没丢，只是挪进 title
    await expect(lib1).toHaveAttribute('title', /已用 .+ \/ 共 .+/)
    // 文件数为 0 时不占数字位；离线状态用文案标出
    const lib2 = page.getByTestId('scope-lib-lib2')
    await expect(lib2.locator('.rail__count')).toHaveCount(0)
    await expect(lib2).toContainText('离线')
  })

  test('库页状态标走统一语法：离线 warn，列表与网格同一组件', async ({ page }) => {
    const lib2 = page.getByTestId('lib-card-lib2')
    // 列表模式：状态标带 data-status，颜色/文案由 AggStatusTag 统一给
    await expect(lib2.locator('[data-status="warn"]')).toContainText('离线')
    // 网格模式：同一个组件，只是位置挪到封面右上角
    await page.getByTestId('view-grid').click()
    await expect(lib2.locator('[data-status="warn"]')).toContainText('离线')
    await expect(lib2.locator('[data-status]')).toHaveCount(1)
  })

  test('双击库卡片进入该库，面包屑与条目出现', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭影音')
    await expect(page.getByTestId('file-entry')).toHaveCount(3)
  })

  test('单击条目只看右侧详情，不进入下一层', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    const row = page.getByTestId('file-entry').filter({ hasText: '2024年春节.mp4' })
    await row.click()
    // 详情出现且是「条目详情」，url 未变化（仍停在当前目录）
    await expect(page.getByTestId('detail')).toContainText('2024年春节.mp4')
    await expect(page.getByTestId('breadcrumb')).not.toContainText('2024年春节')
  })

  test('勾选框多选 → 底部多选栏出现；全选 → 3 项', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    await expect(page.getByTestId('selbar')).toHaveCount(0)

    await page.getByTestId('file-entry').filter({ hasText: '2024年春节.mp4' }).getByTestId('entry-check').click()
    await expect(page.getByTestId('selbar')).toContainText('已选 1/3')

    await page.getByTestId('select-all').click()
    await expect(page.getByTestId('selbar')).toContainText('已选 3/3')
  })

  test('双击文件夹进入下一层', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    await page.getByTestId('file-entry').filter({ hasText: '家庭照片' }).dblclick()
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭照片')
  })

  test('上传按钮会拉起文件选择器', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    const chooser = page.waitForEvent('filechooser')
    await page.getByTestId('upload').click()
    await chooser
  })

  test('视图切换:列表 ⇄ 网格', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    await expect(page.getByTestId('file-list')).toBeVisible()
    await page.getByTestId('view-grid').click()
    await expect(page.getByTestId('file-grid')).toBeVisible()
    await expect(page.getByTestId('file-card')).toHaveCount(3)
    await page.getByTestId('view-list').click()
    await expect(page.getByTestId('file-entry')).toHaveCount(3)
  })

  test('详情面板:未选中是空态,选中后出现详情,关闭后回到空态', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    await expect(page.getByTestId('detail-empty')).toBeVisible()
    await page.getByTestId('file-entry').filter({ hasText: '2024年春节.mp4' }).click()
    await expect(page.getByTestId('detail')).toContainText('MP4 文件')
    await page.getByTestId('detail-close').click()
    await expect(page.getByTestId('detail-empty')).toBeVisible()
  })

  test('详情空态:展示当前目录的文件夹数、文件数与合计大小', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    const stats = page.getByTestId('detail-idle-stats')
    await expect(stats).toBeVisible()
    await expect(stats).toContainText('文件夹')
    await expect(stats).toContainText('文件')
    await expect(stats).toContainText('合计')
    // mock 目录是 1 个文件夹 + 2 个文件,合计里带视频的体积
    await expect(stats).toContainText('GB')
  })

  test('详情预览:图片/视频出真实缩略图,文档回退图标', async ({ page }) => {
    await page.route('**/api/thumb*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'image/svg+xml',
        body: '<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16"/>',
      }),
    )
    await page.getByTestId('lib-card-lib1').dblclick()
    await page.getByTestId('file-entry').filter({ hasText: '2024年春节.mp4' }).click()
    await expect(page.getByTestId('detail-preview')).toHaveAttribute('src', /\/api\/thumb/)
    // 文档不拼缩略图 URL,直接回退类型图标
    await page.getByTestId('file-entry').filter({ hasText: '个人文档.txt' }).click()
    await expect(page.getByTestId('detail-preview')).toHaveCount(0)
  })

  test('页面无 serious 级可访问性问题', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    await expectNoSeriousA11y(page)
  })

  test('多选栏浮在底部统计行之上,不遮挡统计', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    await page.getByTestId('file-entry').filter({ hasText: '2024年春节.mp4' }).getByTestId('entry-check').click()
    const bar = page.getByTestId('selbar')
    await expect(bar).toBeVisible()
    const stats = page.locator('.browse__stats').first()
    await expect(stats).toBeVisible()
    const b = await bar.boundingBox()
    const st = await stats.boundingBox()
    expect(b).not.toBeNull()
    expect(st).not.toBeNull()
    expect(b!.y + b!.height).toBeLessThanOrEqual(st!.y + 2)
  })

  test('类型筛选下没有条目时说明隐藏了几项,并可一键查看全部', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    await expect(page.getByTestId('file-entry')).toHaveCount(3)
    // mock 目录里没有音频:切到「音频」后列表为空
    await page.locator('.ftb__filters .ln-chip', { hasText: '音频' }).click()
    const empty = page.getByTestId('filter-empty')
    await expect(empty).toBeVisible()
    await expect(empty).toContainText('隐藏了 3 项')
    await page.getByTestId('clear-type-filter').click()
    await expect(page.getByTestId('file-entry')).toHaveCount(3)
  })

  test('工具条:排序下拉完整可见,窄屏类型筛选收进「筛选」按钮', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    const label = page.locator('.ftb__sort .ln-select__label')
    await expect(label).toHaveText('名称')
    const m = await label.evaluate((el) => ({ sw: el.scrollWidth, cw: el.clientWidth }))
    expect(m.sw).toBeLessThanOrEqual(m.cw + 1)
    // 宽屏:类型筛选是内联 chips
    await expect(page.locator('.ftb__filters .ln-chip')).toHaveCount(8)

    // 窄屏:chips 收进按钮,浮层里仍能筛选
    await page.setViewportSize({ width: 860, height: 720 })
    await expect(page.getByTestId('filter-btn')).toBeVisible()
    await expect(page.locator('.ftb__filters .ln-chip')).toHaveCount(0)
    await page.getByTestId('filter-btn').click()
    await expect(page.getByTestId('filter-pop')).toBeVisible()
    await page.getByTestId('filter-pop').locator('.ln-chip', { hasText: '视频' }).click()
    await expect(page.getByTestId('file-entry')).toHaveCount(1)
    await expect(page.getByTestId('filter-btn')).toContainText('视频')
  })

  test('列表底部统计:文件夹与文件分开计数', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    await expect(page.locator('.browse__stats')).toContainText('文件夹 1 · 文件 2')
  })

  test('主区撑满可用高度,底部不再留大片空白', async ({ page }) => {
    await page.getByTestId('lib-card-lib1').dblclick()
    const wrap = page.locator('.browse__wrap')
    await expect(wrap).toBeVisible()
    const box = await wrap.boundingBox()
    const vh = page.viewportSize()?.height ?? 0
    expect(box).not.toBeNull()
    expect(box!.y + box!.height).toBeGreaterThan(vh - 60)
  })
})

test.describe('窄屏详情抽屉(≤1180px)', () => {
  test.use({ viewport: { width: 1100, height: 720 } })

  test('单击不自动弹抽屉,双击仍能进目录;行菜单「详情」才拉起抽屉', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
    await page.goto('/#/browse')
    await page.getByTestId('lib-card-lib1').dblclick()
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭影音')
    // 常驻右栏在窄屏下不存在,避免空面板盖住左栏
    await expect(page.locator('.browse__detail')).toHaveCount(0)

    // 单击只选中,不弹抽屉(否则会挡住双击的第二次点击)
    await page.getByTestId('file-entry').filter({ hasText: '2024年春节.mp4' }).click()
    await expect(page.locator('.browse__detail')).toHaveCount(0)

    // 双击文件夹依旧能进下一层
    await page.getByTestId('file-entry').filter({ hasText: '家庭照片' }).dblclick()
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭照片')

    // 行菜单「详情」显式拉起抽屉,关闭后回到无抽屉
    await page.getByTestId('entry-more').first().click()
    await page.locator('.rowmenu__item').filter({ hasText: '详情' }).click()
    await expect(page.getByTestId('detail')).toBeVisible()
    await expect(page.locator('.browse__sheetmask')).toBeVisible()
    await page.getByTestId('detail-close').click()
    await expect(page.locator('.browse__detail')).toHaveCount(0)
  })
})

test.describe('窄屏', () => {
  test.use({ viewport: { width: 390, height: 844 } })

  test('范围栏默认收起,点「范围」以抽屉展开,选中后自动收起', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
    await page.goto('/#/browse?lib=lib1')
    const rail = page.locator('.browse__rail')
    await expect(rail).toBeHidden()
    await page.getByTestId('scope-toggle').click()
    await expect(rail).toBeVisible()
    await page.getByTestId('scope-all').click()
    await expect(rail).toBeHidden()
  })
})

test.describe('左栏计数', () => {
  test('只发一次聚合请求,不再逐个 by-kind', async ({ page, setupMock }) => {
    const calls: string[] = []
    page.on('request', (r) => {
      const u = new URL(r.url())
      if (u.pathname === '/api/counts' || u.pathname === '/api/files/by-kind') calls.push(u.pathname)
    })
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
    calls.length = 0
    await page.goto('/#/browse')
    await expect(page.getByTestId('scope-all')).toBeVisible()
    await expect(page.getByTestId('scope-trash')).toContainText('1')
    // 开页只应有 1 次 /api/counts,且完全没有 by-kind 的 5 连请求
    await expect.poll(() => calls.filter((c) => c === '/api/counts').length).toBe(1)
    expect(calls.filter((c) => c === '/api/files/by-kind')).toHaveLength(0)
  })
})
