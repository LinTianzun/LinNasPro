// E2E:音乐独立播放页、合集/收藏夹打开页、收藏夹分组条。
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

/** 合集/收藏夹的条目契约:pathEntryMeta。 */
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
  { id: 'ff1', name: '旅行照片', createdAt: 1, updatedAt: 2, entries: [{ vpath: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', isDir: false, addedAt: 1 }] },
]

const SEASON1 = '/lib1/我心里危险的东西 第一季'
const SEASON2 = '/lib1/我心里危险的东西 第二季'
const dirMeta = (vpath: string, name: string) => ({
  vpath,
  name,
  isDir: true,
  size: 0,
  modTime: 1707000000,
  kind: 'dir',
  libId: 'lib1',
  missing: false,
})
const mediaHit = (vpath: string, name: string) => ({
  libId: 'lib1',
  path: vpath,
  name,
  size: 4096,
  modTime: 1707000000,
  kind: 'video',
})

/** 两个季文件夹、合计 4 集乱序喂入,验证根视图展平 + 自然序。 */
async function mockFlatCombo(page: Page) {
  await page.route('**/api/collections/entries*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        id: 'c1',
        name: '我心里危险的东西',
        entries: [dirMeta(SEASON2, '第二季'), dirMeta(SEASON1, '第一季')],
      }),
    }),
  )
  await page.route('**/api/collections/media*', (route) => {
    const type = new URL(route.request().url()).searchParams.get('type')
    const hits =
      type === 'video'
        ? [
            mediaHit(`${SEASON2}/第11集.mp4`, '第11集.mp4'),
            mediaHit(`${SEASON1}/第01集.mp4`, '第01集.mp4'),
            mediaHit(`${SEASON2}/第12集.mp4`, '第12集.mp4'),
            mediaHit(`${SEASON1}/第02集.mp4`, '第02集.mp4'),
          ]
        : []
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(hits) })
  })
  await page.route(/\/api\/media\?/, (route) =>
    route.fulfill({ status: 200, contentType: 'application/json', body: '[]' }),
  )
  await page.route('**/api/stream*', (route) =>
    route.fulfill({ status: 200, contentType: 'video/mp4', body: '' }),
  )
}

async function mockCombo(page: Page) {
  await page.route('**/api/collections/entries*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        id: 'c1',
        name: '春节合集',
        entries: [meta('/lib1/2024年春节.mp4', '2024年春节.mp4', false), meta('/lib1/家庭照片', '家庭照片', true, { kind: 'dir' }), meta('/lib1/丢失.mp4', '丢失.mp4', false, { missing: true })],
      }),
    }),
  )
  await page.route('**/api/favfolders/entries*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ id: 'ff1', name: '旅行照片', entries: [meta('/lib1/2024年春节.mp4', '2024年春节.mp4', false)] }),
    }),
  )
}

test.describe('合集与收藏夹', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await mockCombo(page)
    await login(page)
  })

  test('合集打开页:标题、计数、失效标记,点目录回到所在库', async ({ page }) => {
    await page.goto('/#/combo?kind=collection&id=c1&name=春节合集')
    await expect(page.getByTestId('combo-title')).toContainText('春节合集')
    // 副标题口径已改为「文件夹/文件」计数(与文件浏览一致),不再用笼统的「N 项」。
    await expect(page.locator('.combo__sub')).toContainText('1 个文件夹')
    await expect(page.locator('.combo__sub')).toContainText('1 个文件')
    await expect(page.locator('.combo__sub')).toContainText('1 项已失效')
    await expect(page.getByTestId('combo-entry')).toHaveCount(3)

    await page.locator('[data-testid="combo-entry"]', { hasText: '家庭照片' }).click()
    await expect(page).toHaveURL(/[?&]path=(%2F|\/)lib1/)
    // 接口失败/没有可展平文件时不能渲染空壳。
    await expect(page.getByTestId('combo-flat-files')).toHaveCount(0)
  })

  test('合集根视图:文件夹下方展平全部剧集,自然序、分类/搜索/视图切换都生效', async ({ page }) => {
    await mockFlatCombo(page)
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()

    // 上层仍是两个文件夹卡片
    await expect(page.getByTestId('combo-entry')).toHaveCount(2)
    await expect(page.getByTestId('combo-entry-body')).toContainText('第一季')
    await expect(page.getByTestId('combo-entry-body')).toContainText('第二季')
    // 下层展平文件夹内的 4 集(含两个不同文件夹),乱序输入后自然序展示
    await expect(page.getByTestId('combo-flat-files')).toBeVisible()
    const flat = page.getByTestId('combo-flat-file')
    await expect(flat).toHaveCount(4)
    // 合集内顺序跟随用户手动排序(entries 顺序),不再强制自然序:
    // 这里 mock 的合集条目顺序是 第二季(11/12)在前、第一季(01/02)在后。
    expect(await flat.locator('.crow__nm').allTextContents()).toEqual([
      '第11集.mp4',
      '第12集.mp4',
      '第01集.mp4',
      '第02集.mp4',
    ])
    // 视觉顺序:文件夹区在上,展平区在下
    const dirBox = (await page.getByTestId('combo-entry-body').boundingBox())!
    const flatBox = (await page.getByTestId('combo-flat-body').boundingBox())!
    expect(flatBox.y).toBeGreaterThan(dirBox.y)

    // 「文件夹」分类只留上层,其余分类作用于两层
    await page.getByTestId('combo-kind-dir').click()
    await expect(page.getByTestId('combo-entry')).toHaveCount(2)
    await expect(page.getByTestId('combo-flat-files')).toHaveCount(0)
    await page.getByTestId('combo-kind-video').click()
    await expect(page.getByTestId('combo-entry')).toHaveCount(0)
    await expect(flat).toHaveCount(4)
    await page.getByTestId('combo-kind-image').click()
    await expect(flat).toHaveCount(0)
    await page.getByTestId('combo-kind-all').click()

    // 搜索同时过滤展平区
    await page.locator('#browse-combo-slot .combo__filter .ln-input__el').fill('第02')
    await expect(flat).toHaveCount(1)
    await page.locator('#browse-combo-slot .combo__filter .ln-input__el').fill('')

    // 网格切换对展平区同样生效
    await page.getByTestId('view-grid').click()
    await expect(page.getByTestId('combo-flat-body')).toHaveClass(/combo__body--grid/)
    await page.getByTestId('view-list').click()
    await expect(page.getByTestId('combo-flat-body')).not.toHaveClass(/combo__body--grid/)
  })

  test('合集根视图:展平剧集单击选中,双击直达播放器且播单含全部 4 集', async ({ page }) => {
    await mockFlatCombo(page)
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    const row = page.getByTestId('combo-flat-file').filter({ hasText: '第01集.mp4' })

    // 单击正文只「定位/看详情」,不勾选也不切页;勾选走行首复选框(悬停才显现)。
    const check = row.locator('input[type=checkbox]')
    await expect(check).toHaveCSS('visibility', 'hidden')
    await row.hover()
    await expect(check).toHaveCSS('visibility', 'visible')
    await check.check()
    await expect(row).toHaveClass(/crow--sel/)
    await expect(check).toBeChecked()
    await expect(page).toHaveURL(/#\/browse\?scope=collections/)

    // 双击直接在当前页弹出全屏播放器,不再跳转媒体库(返回收藏/合集时样式不丢)
    await row.locator('.crow__main').dblclick({ delay: 20 })
    await expect(page).toHaveURL(/#\/browse\?scope=collections/)
    await expect(page.locator('.pl__wrap')).toBeVisible()
    await expect(page.locator('.pl__title')).toContainText('第01集.mp4')
    // 播单顺序同样跟随合集手动顺序(第二季在前),共 4 集。
    await expect(page.locator('.pl__count')).toHaveText('3/4')
  })

  test('收藏夹打开页:可直接看到收藏的文件', async ({ page }) => {
    await page.goto('/#/combo?kind=favfolder&id=ff1&name=旅行照片')
    await expect(page.getByTestId('combo-title')).toContainText('旅行照片')
    await expect(page.getByTestId('combo-entry')).toHaveCount(1)
    await expect(page.locator('[data-testid="combo-entry"]').first()).toContainText('2024年春节.mp4')
    // 收藏夹不做文件夹展平。
    await expect(page.getByTestId('combo-flat-files')).toHaveCount(0)
  })

  // Q1 决策:保持双击下钻(单击只选中)。触屏另有 favfolder-open 按钮兜底。
  // 批 3:下钻写入 ?drill=kind:id —— 刷新回到同一层、浏览器后退能退出,但仍不换 path。
  test('我的收藏:双击收藏夹页内展开,下钻进地址栏且可后退退出', async ({ page }) => {
    await page.route('**/api/favfolders', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: FOLDERS }) }),
    )
    await page.goto('/#/browse?scope=favorites')
    await expect(page.getByTestId('favfolder-ff1')).toContainText('旅行照片')
    await page.getByTestId('favfolder-ff1').dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()
    await expect(page.getByTestId('combo-title')).toContainText('旅行照片')
    // 页头仍是范围名,容器名只出现在工具条里(不能冒充页面标题)
    await expect(page.getByTestId('agg-scope-title')).toHaveText('我的收藏')
    await expect(page.locator('#browse-combo-slot').getByTestId('combo-title')).toContainText('旅行照片')
    await expect(page.getByTestId('combo-title')).toHaveJSProperty('tagName', 'H2')
    await expect(page.locator('h1')).toHaveCount(1)
    await expect(page).toHaveURL(/scope=favorites/)
    await expect(page).toHaveURL(/drill=favfolder%3Aff1|drill=favfolder:ff1/)
    // 刷新仍停在下钻层(深链回填)
    await page.reload()
    await expect(page.getByTestId('agg-combo')).toBeVisible()
    await expect(page.getByTestId('combo-title')).toContainText('旅行照片')
    // 返回按钮退出下钻并摘掉 drill
    await page.getByTitle(/返回我的收藏/).first().click()
    await expect(page.getByTestId('agg-combo')).toHaveCount(0)
    await expect(page).not.toHaveURL(/drill=/)
    await expect(page).toHaveURL(/scope=favorites/)
  })

  // Q1 决策:保持双击下钻(单击只选中)。
  test('我的合集:双击合集卡页内展开,下钻进地址栏', async ({ page }) => {
    await page.route('**/api/collections*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ items: [{ id: 'c1', name: '春节合集', entries: ['/lib1/2024年春节.mp4'] }] }),
      }),
    )
    await page.goto('/#/browse?scope=collections')
    const card = page.locator('.aggcard').first()
    await expect(card).toBeVisible()
    await card.dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()
    await expect(page.getByTestId('combo-title')).toContainText('春节合集')
    await expect(page.getByTestId('agg-scope-title')).toHaveText('我的合集')
    await expect(page.locator('#browse-combo-slot').getByTestId('combo-title')).toContainText('春节合集')
    await expect(page).toHaveURL(/scope=collections/)
    await expect(page).toHaveURL(/drill=collection%3Ac1|drill=collection:c1/)
    // 浏览器后退直接退出下钻(不残留半展开态)
    await page.goBack()
    await expect(page.getByTestId('agg-combo')).toHaveCount(0)
    await expect(page).toHaveURL(/scope=collections/)
    await expect(page).not.toHaveURL(/drill=/)
  })

  // P2 回归(批 0):embedded 下钻点目录必须页内展开,不 push 路由、不丢 scope 上下文与双高亮。
  test('合集下钻点目录:页内展开 + 逐级进出 + scope/高亮保持', async ({ page }) => {
    // 覆盖 /api/ls 为确定的两级目录,验证目录栈 push/pop/clear
    await page.route('**/api/ls*', async (route) => {
      const u = new URL(route.request().url())
      const vpath = u.searchParams.get('vpath') || ''
      const entries =
        vpath === '/lib1/家庭照片'
          ? [
              { name: '子目录', size: 0, isDir: true, modTime: 1 },
              { name: '拜年.jpg', size: 100, isDir: false, modTime: 1 },
            ]
          : vpath === '/lib1/家庭照片/子目录'
            ? [{ name: '深层.txt', size: 10, isDir: false, modTime: 1 }]
            : []
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ lib: { id: 'lib1', name: '家庭影音' }, path: vpath, exists: true, entries }),
      })
    })
    await page.goto('/#/browse?scope=collections')
    await expect(page.getByTestId('scope-collections')).toHaveClass(/rail__item--on/)
    await page.locator('.aggcard').first().dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()

    // 点目录 → 页内展开(不是 router.push),URL 与左栏高亮都不变
    await page.getByTestId('combo-entry').filter({ hasText: '家庭照片' }).locator('.crow__main').click()
    await expect(page.getByTestId('combo-dir-head')).toBeVisible()
    await expect(page.getByTestId('combo-dir-entry')).toHaveCount(2)
    await expect(page).toHaveURL(/#\/browse\?scope=collections/)
    await expect(page.getByTestId('scope-collections')).toHaveClass(/rail__item--on/)
    await expect(page.getByTestId('combo-back')).toHaveAttribute('title', '返回上级目录')

    // 子目录继续下钻 → 栈深 2
    await page.getByTestId('combo-dir-entry').filter({ hasText: '子目录' }).locator('.crow__main').click()
    await expect(page.getByTestId('combo-dir-entry')).toHaveCount(1)
    await expect(page.getByTestId('combo-dir-entry').first()).toContainText('深层.txt')

    // dirUp 出一级 → 回到 /lib1/家庭照片
    await page.getByTestId('combo-dir-up').click()
    await expect(page.getByTestId('combo-dir-entry')).toHaveCount(2)
    await expect(page.getByTestId('combo-dir-head')).toContainText('/lib1/家庭照片')

    // dirRoot 清栈 → 回到合集根
    await page.getByTestId('combo-dir-root').click()
    await expect(page.getByTestId('combo-dir-head')).toHaveCount(0)
    await expect(page.getByTestId('combo-entry')).toHaveCount(3)

    // 根再点 combo-back → 退出 drill,仍在 scope 列表
    await page.getByTestId('combo-back').click()
    await expect(page.getByTestId('agg-combo')).toHaveCount(0)
    await expect(page).toHaveURL(/#\/browse\?scope=collections/)
  })

  test('合集内可直接「添加内容」:浏览存储库勾选后加入', async ({ page }) => {
    let posted: unknown = null
    await page.route('**/api/collections/entries', async (route) => {
      if (route.request().method() === 'POST') {
        posted = JSON.parse(route.request().postData() || '{}')
        await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true }) })
        return
      }
      await route.fallback()
    })
    await page.route('**/api/collections*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ items: [{ id: 'c1', name: '春节合集', entries: ['/lib1/2024年春节.mp4'] }] }),
      }),
    )
    await page.goto('/#/browse?scope=collections')
    // Q1 决策:双击下钻进入合集(单击只选中)。
    await page.locator('.aggcard').first().dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()
    // 内嵌工具栏 Teleport 到 browse__head:沿用 view-* 控件,且全局只有一套
    await expect(page.locator('.combo__seg')).toHaveCount(1)
    await expect(page.getByTestId('view-list')).toHaveCount(1)
    await expect(page.getByTestId('view-grid')).toHaveCount(1)
    // 「添加内容」已收进工具条右端 ⋯ 菜单,先展开再点(业务断言不变)。
    await page.getByTestId('combo-more').click()
    await expect(page.getByTestId('combo-add')).toBeVisible()
    await page.getByTestId('combo-add').click()
    await expect(page.locator('.cadd')).toBeVisible()
    const box = page.locator('.cadd__row input[type=checkbox]:not([disabled])').first()
    await expect(box).toBeVisible()
    await box.check()
    await page.getByTestId('combo-add-ok').click()
    await expect.poll(() => posted).not.toBeNull()
    expect((posted as { entries: Array<{ vpath: string }> }).entries.length).toBe(1)
  })

  test('收藏夹像文件夹:能把收藏的文件拖进去', async ({ page }) => {
    let posted: unknown = null
    await page.route('**/api/favorites*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          items: [
            { vpath: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', isDir: false, addedAt: 1707000000 },
            { vpath: '/lib1/家庭照片', name: '家庭照片', isDir: true, addedAt: 1707001000 },
          ],
        }),
      }),
    )
    await page.route('**/api/favfolders/entries', async (route) => {
      posted = JSON.parse(route.request().postData() || '{}')
      await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true }) })
    })
    await page.route('**/api/favfolders', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: FOLDERS }) }),
    )
    await page.goto('/#/browse?scope=favorites')
    const tile = page.getByTestId('favfolder-ff1')
    await expect(tile).toBeVisible()
    // 收藏夹卡片:有封面内容时走 2×2 拼贴,没封面才回落到文件夹图标
    await expect(tile.locator('.favfoldercard__thumb')).toBeVisible()
    const card = page.locator('.aggcard').first()
    await card.dragTo(tile)
    await expect.poll(() => posted).not.toBeNull()
    expect((posted as { vpaths: string[] }).vpaths.length).toBeGreaterThan(0)
  })

  test('合集工具条:取消选择是文字按钮,单条移除必须确认', async ({ page }) => {
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    await expect(page.getByTestId('combo-remove')).toHaveCount(0)
    await page.getByTestId('combo-select-all').check()
    await expect(page.getByTestId('combo-remove')).toHaveText('从合集移除')
    await page.getByTestId('combo-clear-selection').click()
    await expect(page.getByTestId('combo-remove')).toHaveCount(0)

    // hover 出现的「移除」是文字按钮且要走确认框,不能点一下就丢数据。
    await page.route('**/api/collections/entries/remove', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true }) }),
    )
    const row = page.getByTestId('combo-entry').filter({ hasText: '2024年春节.mp4' })
    await row.locator('.crow__rm').click()
    await expect(page.getByTestId('confirm-ok')).toBeVisible()
    await page.getByTestId('confirm-ok').click()
    await expect(page.getByTestId('combo-entry')).toHaveCount(2)
  })

  test('合集下钻:历史 Windows 绝对路径的文件夹也能进入查看', async ({ page }) => {
    // lib1 的根目录在 mock 里是 D:\Media\Movies;历史数据可能带尾斜杠。
    await page.route('**/api/collections/entries*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          id: 'c1',
          name: '春节合集',
          entries: [meta('D:\\Media\\Movies\\家庭照片\\', '家庭照片', true, { kind: 'dir' })],
        }),
      }),
    )
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    await page.getByTestId('combo-entry').filter({ hasText: '家庭照片' }).locator('.crow__main').click()
    await expect(page.getByTestId('combo-dir-head')).toContainText('/lib1/家庭照片')
    await expect(page.getByTestId('combo-dir-entry').first()).toBeVisible()
    await expect(page).toHaveURL(/#\/browse\?scope=collections/)
  })

  test('文件分享:切到列表模式行内排布(不再是高卡片)', async ({ page }) => {
    await page.goto('/#/browse?scope=shares')
    await page.getByTestId('view-list').click()
    await expect(page.locator('.agscope__grid--list')).toHaveCount(1)
    await expect(page.getByTestId('share-card-copy')).toBeVisible()
  })

  test('我的收藏:收藏夹分组条可见,新建后出现在列表', async ({ page }) => {
    await page.route('**/api/favfolders', (route) => {
      if (route.request().method() === 'POST') {
        route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ id: 'ff2', name: '新分组', entries: [] }) })
        return
      }
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: FOLDERS }) })
    })
    await page.goto('/#/browse?scope=favorites')
    await expect(page.locator('.favmain__grid')).toBeVisible()
    await expect(page.getByTestId('favfolder-ff1')).toContainText('旅行照片')
    await page.getByTestId('favfolder-create').click()
    await page.getByTestId('favfolder-new-input').fill('新分组')
    await page.getByTestId('favfolder-new-submit').click()
    await expect(page.locator('.ln-toast').first()).toContainText('新分组', { timeout: 4000 })
  })
test('收藏夹内可把条目移入另一个收藏夹', async ({ page }) => {
    const folders = [...FOLDERS, { id: 'ff2', name: '家庭影集', createdAt: 1, updatedAt: 2, entries: [] }]
    let body: Record<string, unknown> | null = null
    await page.route('**/api/favfolders', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: folders }) }),
    )
    await page.route('**/api/favfolders/entries/move', (route) => {
      body = route.request().postDataJSON() as Record<string, unknown>
      return route.fulfill({
        json: {
          from: { ...folders[0], entries: [] },
          to: { ...folders[1], entries: [{ vpath: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', isDir: false, addedAt: 3 }] },
        },
      })
    })
    await page.goto('/#/browse?scope=favorites')
    await page.getByTestId('favfolder-ff1').dblclick()
    await page.getByTestId('combo-entry-move').first().click()
    await expect(page.getByTestId('favfolder-pick-ff1')).toHaveCount(0)
    await page.getByTestId('favfolder-pick-ff2').click()
    await expect(page.locator('.ln-toast').filter({ hasText: '已移入' })).toBeVisible()
    expect(body).toMatchObject({ fromId: 'ff1', toId: 'ff2', vpaths: ['/lib1/2024年春节.mp4'] })
  })
})

test.describe('音乐播放页', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await page.route(/\/api\/media\?/, (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify([
          { libId: 'lib1', path: '/lib1/music/江南烟雨色.mp3', name: '江南烟雨色.mp3', size: 3.6e6, modTime: 1707000000, kind: 'audio' },
          { libId: 'lib1', path: '/lib1/music/泡沫.mp3', name: '泡沫.mp3', size: 3.5e6, modTime: 1707000100, kind: 'audio' },
        ]),
      }),
    )
    await login(page)
  })

  test('媒体库「播放」在当前页展开播放界面(不跳转),列表可点播放', async ({ page }) => {
    await page.goto('/#/media?type=audio')
    await page.getByTestId('media-play-page').click()
    // 不再跳转到 /music,而是在当前页展开
    await expect(page).toHaveURL(/#\/media\?type=audio/)
    await expect(page.getByTestId('media-player-inline')).toBeVisible()
    await expect(page.locator('#app .music-head')).toHaveCount(0)
    const rows = page.locator('.trow')
    await expect(rows.first()).toBeVisible()
    await rows.first().click()
    await expect(page.locator('.player-card__playing, .trow__bars').first()).toBeVisible()
    // 返回媒体库恢复列表
    await page.getByRole('button', { name: /返回媒体库/ }).click()
    await expect(page.getByTestId('media-player-inline')).toHaveCount(0)
  })

  // 用户反馈(第 18 轮修正):「播放」是类型段里的一个选项,但**不与类型互斥**——
  // 视频/图片/音乐任一类型点「播放」,都按当前类型进入对应播放界面,左侧选项保持选中。
  test('媒体库「播放」按当前类型进入对应界面,类型与视图仍保持选中', async ({ page }) => {
    await page.goto('/#/media?type=audio')
    const play = page.getByTestId('media-play-page')
    await expect(play).not.toHaveClass(/\bon\b/)
    await play.click()
    await expect(play).toHaveClass(/\bon\b/)
    await expect(page.getByTestId('media-player-inline')).toBeVisible()
    // 类型段里「音乐」仍是选中态(不再被播放按钮顶掉)
    await expect(page.locator('.med__seg').first().locator('button.on:not(.med__seg-go)')).toHaveCount(1)
    // 播放页不需要视图选项:进入播放态后视图段不渲染,只剩类型段一处
    await expect(page.locator('.med__seg')).toHaveCount(1)
  })

  test('视频类型点「播放」打开播放器弹窗', async ({ page }) => {
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
  })

  test('图片类型点「播放」打开图片查看器', async ({ page }) => {
    await page.goto('/#/media?type=image')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()
  })

  test('播放态切换类型:视频/图片/音乐列表严格隔离,不串台', async ({ page }) => {
    await page.route(/\/api\/media\?/, (route) => {
      const u = new URL(route.request().url())
      const t = u.searchParams.get('type')
      const hit = (name: string, kind: string) => ({
        libId: 'lib1',
        path: `/lib1/${name}`,
        name,
        size: 1024,
        modTime: 1707000000,
        kind,
      })
      const rows =
        t === 'video'
          ? [hit('独占视频.mp4', 'video')]
          : t === 'image'
            ? [hit('独占图片.jpg', 'image')]
            : [hit('独占音乐.mp3', 'audio')]
      void route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify(rows),
      })
    })
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    await expect(page.locator('.med__listrow-name').first()).toHaveText('独占视频.mp4')

    const types = page.locator('.med__seg').first()
    await types.getByRole('button', { name: '图片' }).click()
    await expect(page.getByTestId('media-player-inline-video')).toHaveCount(0)
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()
    await expect(page.locator('.med__listrow-name').first()).toHaveText('独占图片.jpg')

    await types.getByRole('button', { name: '音乐' }).click()
    await expect(page.getByTestId('media-viewer-inline')).toHaveCount(0)
    await expect(page.getByTestId('media-player-inline')).toBeVisible()
  })

  test('合集双击文件夹只进一级,分类筛选后双击剧集直达媒体库播放器', async ({ page }) => {
    await page.route('**/api/collections/entries*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          id: 'c2',
          name: '动漫系列',
          entries: [meta('/lib1/动漫系列', '动漫系列', true, { kind: 'dir' })],
        }),
      }),
    )
    await page.route('**/api/ls*', (route) => {
      const u = new URL(route.request().url())
      const vpath = u.searchParams.get('vpath') || ''
      const entries = vpath === '/lib1/动漫系列'
        ? [
            { name: '第02集.mp4', size: 2048, isDir: false, modTime: 1 },
            { name: '封面.jpg', size: 100, isDir: false, modTime: 1 },
            { name: '第01集.mp4', size: 2048, isDir: false, modTime: 1 },
          ]
        : []
      void route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ lib: { id: 'lib1', name: '家庭影音' }, path: vpath, exists: true, entries }),
      })
    })
    await page.route(/\/api\/media\?/, (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: '[]' }),
    )
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    await expect(page.getByTestId('combo-entry')).toHaveCount(1)

    // 双击目录:只 push 一级(若单击抢先打开,路径会变成 /lib1/动漫系列/动漫系列)
    await page.getByTestId('combo-entry').first().locator('.crow__main').dblclick()
    await expect(page.getByTestId('combo-dir-head')).toContainText('/lib1/动漫系列')
    await expect(page.getByTestId('combo-dir-head')).not.toContainText('/lib1/动漫系列/动漫系列')
    await expect(page.getByTestId('combo-dir-entry')).toHaveCount(3)

    // 分类 chip:视频 2 集 / 图片 1 张,返回全部后顺序为文件夹在上、选集按自然序
    await page.getByTestId('combo-kind-video').click()
    await expect(page.getByTestId('combo-dir-entry')).toHaveCount(2)
    await page.getByTestId('combo-kind-image').click()
    await expect(page.getByTestId('combo-dir-entry')).toHaveCount(1)
    await page.getByTestId('combo-kind-all').click()
    await expect(page.getByTestId('combo-dir-entry').first()).toContainText('第01集.mp4')

    // 双击剧集:原地弹出全屏播放器,不跳媒体库;播单只带同目录的两集,目录路径保持不丢
    await page.getByTestId('combo-dir-entry').first().locator('.crow__main').dblclick()
    await page.waitForTimeout(0)
    await expect(page).toHaveURL(/#\/browse\?scope=collections/)
    await expect(page.locator('.pl__wrap')).toBeVisible()
    await expect(page.locator('.pl__title')).toContainText('第01集.mp4')
    await expect(page.locator('.pl__count')).toContainText('/2')
  })

  test('收藏夹下钻:列表/网格切换作用于内部条目', async ({ page }) => {
    await page.route('**/api/favfolders', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: FOLDERS }) }),
    )
    await page.route('**/api/favfolders/entries*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ id: 'ff1', name: '旅行照片', entries: [meta('/lib1/2024年春节.mp4', '2024年春节.mp4', false)] }),
      }),
    )
    await page.goto('/#/browse?scope=favorites')
    await page.getByTestId('favfolder-ff1').dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()
    const body = page.getByTestId('combo-entry-body')
    await expect(body).toBeVisible()
    await page.getByTestId('view-grid').click()
    await expect(body).toHaveClass(/combo__body--grid/)
    await page.getByTestId('view-list').click()
    await expect(body).not.toHaveClass(/combo__body--grid/)
  })
})
