// E2E:二级聚合范围(我的收藏 / 合集 / 分享 / 回收站)的闭环动作。
// 覆盖:定位到所在库、回收站恢复与彻底删除、清空回收站、分享复制·统计·撤销、合集统计·撤销。
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

/** 打开某一行(第 n 行)的「⋯」菜单并点某个动作。 */
async function aggAction(page: Page, label: string, index = 0) {
  await page.getByTestId('agg-more').nth(index).click()
  await page.locator('.rowmenu__item', { hasText: label }).click()
}

test.describe('聚合范围', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('聚合范围保留工具栏:范围标题 + 排序可用(浮层不被裁)', async ({ page }) => {
    await page.goto('/#/browse?scope=favorites')
    await expect(page.getByTestId('agg-scope-title')).toContainText('我的收藏')
    const tb = page.locator('.ftb')
    await expect(tb).toBeVisible()
    // 聚合视图:类型筛选/搜索/全选/排序/视图全部收进顶部同一条工具条
    await expect(page.locator('.ftb__sort')).toBeVisible()
    await expect(page.getByTestId('view-grid')).toBeVisible()
    await expect(page.locator('.ftb__filters')).toBeVisible()
    await expect(page.getByTestId('agg-search')).toBeVisible()
    await expect(page.getByTestId('select-all')).toHaveCount(1)
    // 第二行(工具条)内部保持单行:窄屏只横向滚动,不再折成两行。
    const wrap = await page.locator('.browse__head-l2--agg').evaluate((el) => getComputedStyle(el).flexWrap)
    expect(wrap).toBe('nowrap')

    // 与「我的文件」统一两行:第一行范围路径 + 最近/视图/全选/刷新,第二行类型胶囊/搜索/排序。
    const pathRow = page.locator('.browse__head-l1--agg')
    await expect(pathRow).toBeVisible()
    await expect(pathRow).toContainText('全部存储库')
    await expect(pathRow).toContainText('我的收藏')

    // 第一行右侧有「最近」与视图组,二者与路径处于同一行。
    const recentAgg = page.getByTestId('recent-btn')
    await expect(recentAgg).toBeVisible()
    const pathBox = await pathRow.boundingBox()
    const recentBox = await recentAgg.boundingBox()
    expect(pathBox).not.toBeNull()
    expect(recentBox).not.toBeNull()
    expect(Math.abs(recentBox!.y - pathBox!.y)).toBeLessThan(16)
    expect(recentBox!.x).toBeGreaterThan(pathBox!.x)

    // 两行结构:路径行的 y 必须明显小于工具条行的 y(否则又并回一行了)。
    const l2Box = await page.locator('.browse__head-l2--agg').boundingBox()
    expect(l2Box).not.toBeNull()
    expect(pathBox!.y).toBeLessThan(l2Box!.y - 20)
    expect(pathBox!.y + pathBox!.height).toBeLessThanOrEqual(l2Box!.y + 1)

    // 排序下拉:浮层要真正可见(此前被工具条的 overflow 裁掉),选项可点
    await page.locator('.ftb__sort .ln-select__btn').click()
    const opt = page.locator('.ln-select__opt', { hasText: '时间' })
    await expect(opt).toBeVisible()
    const box = await opt.boundingBox()
    expect(box).not.toBeNull()
    expect(box!.width).toBeGreaterThan(10)
    await opt.click()
    await expect(page.getByTestId('agg-more')).toHaveCount(1)
  })

  test('收藏「定位到所在库」:打开原目录并高亮条目', async ({ page }) => {
    await page.goto('/#/browse?scope=favorites')
    await expect(page.getByTestId('agg-more')).toHaveCount(1)
    await aggAction(page, '定位到所在库')
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭影音')
    await expect(page.getByTestId('detail')).toContainText('个人文档.txt')
  })

  test('收藏详情面板提供定位与取消收藏', async ({ page }) => {
    await page.goto('/#/browse?scope=favorites')
    await page.getByText('个人文档.txt').first().click()
    await expect(page.getByTestId('detail-agg')).toBeVisible()
    await expect(page.getByTestId('agg-act-locate')).toBeVisible()
    await expect(page.getByTestId('agg-act-unfav')).toBeVisible()
  })

  test('回收站:恢复会调用 /api/trash/restore 并提示', async ({ page }) => {
    const posted: string[] = []
    page.on('request', (req) => {
      if (req.url().includes('/api/trash/restore')) posted.push(req.postData() || '')
    })
    await page.route('**/api/trash/restore', (r) => r.fulfill({ json: { restored: '/个人文档' } }))
    await page.goto('/#/browse?scope=trash')
    await page.getByTestId('trash-restore').first().click()
    // 恢复前先选位置(回原位置 / 指定目录)
    await page.getByTestId('restore-original').click()
    await expect(page.locator('.ln-toast').filter({ hasText: '已恢复' }).first()).toBeVisible()
    expect(posted.length).toBe(1)
    expect(posted[0]).toContain('t1')
  })

  test('回收站:彻底删除需二次确认后才发请求', async ({ page }) => {
    let deleted = 0
    page.on('request', (req) => {
      if (req.url().includes('/api/trash/delete')) deleted += 1
    })
    await page.route('**/api/trash/delete', (r) => r.fulfill({ json: { ok: true } }))
    await page.goto('/#/browse?scope=trash')
    await page.getByTestId('trash-purge').first().click()
    await expect(page.getByTestId('confirm-ok')).toBeVisible()
    expect(deleted).toBe(0)
    await page.getByTestId('confirm-ok').click()
    await expect.poll(() => deleted).toBe(1)
  })

  test('回收站:清空回收站走确认框并调用 /api/trash/empty', async ({ page }) => {
    let emptied = 0
    page.on('request', (req) => {
      if (req.url().includes('/api/trash/empty')) emptied += 1
    })
    await page.route('**/api/trash/empty', (r) => r.fulfill({ json: { count: 1 } }))
    await page.goto('/#/browse?scope=trash')
    await page.getByTestId('trash-empty').click()
    await page.getByTestId('confirm-ok').click()
    await expect.poll(() => emptied).toBe(1)
  })

  test('分享:复制链接、查看访问统计、撤销分享', async ({ page }) => {
    await page.context().grantPermissions(['clipboard-read', 'clipboard-write'])
    let revoked = 0
    page.on('request', (req) => {
      if (req.url().includes('/api/shares') && req.method() === 'DELETE') revoked += 1
    })
    await page.route('**/api/shares?id=*', (r) => r.fulfill({ json: { ok: true } }))
    await page.route('**/api/shares/access*', (r) =>
      r.fulfill({
        json: {
          cap: 50,
          items: [{ at: 1_760_000_000, ip: '192.168.1.20', ua: 'Mozilla/5.0 (iPhone)', action: 'visit', result: 'ok' }],
        },
      }),
    )
    await page.goto('/#/browse?scope=shares')
    await expect(page.getByTestId('share-card-copy')).toHaveCount(1)
    await expect(page.getByTestId('share-card-edit').first()).toBeVisible()

    await page.getByTestId('share-card-copy').first().click()
    const clip = await page.evaluate(() => navigator.clipboard.readText())
    expect(clip).toContain('/s/abc123')

    await page.getByTestId('share-card-stats').first().click()
    const stats = page.getByTestId('agg-stats')
    await expect(stats).toContainText('访问次数')
    await expect(stats).toContainText('3 次')
    await expect(stats).toContainText('192.168.1.20')
    await expect(stats).toContainText('最近访问明细')
    await expect(stats).toContainText('浏览 · 成功')
    await page.locator('.ln-modal__foot').getByRole('button', { name: '关闭' }).click()

    await page.getByTestId('share-card-revoke').first().click()
    await page.getByTestId('confirm-ok').click()
    await expect.poll(() => revoked).toBe(1)
  })

  test('分享页:标题切为「文件分享」,页头可直接新建分享', async ({ page }) => {
    let created: Record<string, unknown> | null = null
    await page.route(/\/api\/shares(?:\?|$)/, (route) => {
      if (route.request().method() !== 'POST') return route.fallback()
      created = route.request().postDataJSON() as Record<string, unknown>
      return route.fulfill({
        json: { id: 's9', url: '/s/ref-2024', name: '根目录', isDir: true, expiresAt: 0, hasPassword: false },
      })
    })
    await page.goto('/#/browse?scope=shares')
    await expect(page.locator('.browse__h1')).toHaveText('文件分享')

    await page.getByTestId('share-create').click()
    await page.getByTestId('fp-lib-lib1').click()
    await page.getByTestId('fp-confirm').click()

    // 选完目录直接进「新建分享链接」,目标是库根(显示库名)
    await expect(page.locator('.scm__target')).toContainText('家庭影音')
    await page.locator('.ln-modal__foot').getByRole('button', { name: '创建' }).click()
    await expect(page.locator('.scm__url')).toContainText('/s/ref-2024')
    expect(created).toMatchObject({ vpath: '/lib1' })
  })

  test('分享链接可改分享码(自定义 /s/<code>)', async ({ page }) => {
    let body: Record<string, unknown> | null = null
    await page.route('**/api/shares/update', (route) => {
      body = route.request().postDataJSON() as Record<string, unknown>
      return route.fulfill({ json: { id: 's1', code: 'spring-2024', url: '/s/spring-2024' } })
    })
    await page.goto('/#/browse?scope=shares')
    await page.getByTestId('share-card-edit').first().click()
    await page.getByTestId('share-code-input').fill('spring-2024')
    await page.getByTestId('share-code-ok').click()
    await expect(page.locator('.ln-toast').filter({ hasText: 'spring-2024' })).toBeVisible()
    expect(body).toMatchObject({ id: 's1', code: 'spring-2024' })
  })

  test('分享可编辑有效期 / 公开或密码 / 下载与单次链接', async ({ page }) => {
    let body: Record<string, unknown> | null = null
    await page.route('**/api/shares/update', (route) => {
      body = route.request().postDataJSON() as Record<string, unknown>
      return route.fulfill({
        json: {
          id: 's1', code: '', url: '/s/abc123', hasPassword: true, expiresAt: 0,
          allowDownload: true, maxDownloads: 0, oneTime: true, disabled: false,
        },
      })
    })
    await page.goto('/#/browse?scope=shares')
    await page.getByTestId('share-card-fulledit').first().click()
    await expect(page.getByTestId('share-edit-modal')).toBeVisible()
    // 关闭公开访问后必须填写访问密码
    await page.getByTestId('share-edit-public').click()
    await expect(page.getByTestId('share-edit-save')).toBeDisabled()
    await page.getByTestId('share-edit-pw').locator('input').fill('pw-2026')
    await page.getByText('单次链接').click()
    await expect(page.getByTestId('share-edit-save')).toBeEnabled()
    await page.getByTestId('share-edit-save').click()
    await expect(page.locator('.ln-toast').filter({ hasText: '分享设置已保存' })).toBeVisible()
    expect(body).toMatchObject({
      id: 's1', expiresHours: 0, password: 'pw-2026', allowDownload: true, maxDownloads: 0, oneTime: true,
    })
  })

  test('聚合范围不显示「继续加载」分页条', async ({ page }) => {
    for (const scope of ['favorites', 'collections', 'shares', 'trash']) {
      await page.goto(`/#/browse?scope=${scope}`)
      await expect(page.locator('.browse__h1')).toBeVisible()
      await expect(page.getByTestId('load-more')).toHaveCount(0)
      await expect(page.getByTestId('agg-load-more')).toHaveCount(0)
    }
  })

  test('收藏变更后左栏计数即时刷新(重新请求 /api/counts)', async ({ page }) => {
    let counts = 0
    page.on('request', (req) => {
      if (req.url().includes('/api/counts')) counts += 1
    })
    await page.route('**/api/favorites*', (route) => {
      if (route.request().method() !== 'DELETE') return route.fallback()
      return route.fulfill({ json: [] })
    })
    await page.goto('/#/browse?scope=favorites')
    await expect(page.getByTestId('agg-more')).toHaveCount(1)
    const before = counts
    await aggAction(page, '取消收藏')
    await expect.poll(() => counts, { timeout: 5000 }).toBeGreaterThan(before)
  })

  test('合集:统计显示条目数,撤销合集走确认框', async ({ page }) => {
    let deleted = 0
    page.on('request', (req) => {
      if (req.url().includes('/api/collections/delete')) deleted += 1
    })
    await page.route('**/api/collections/delete', (r) => r.fulfill({ json: { ok: true } }))
    await page.goto('/#/browse?scope=collections')

    await aggAction(page, '统计')
    await expect(page.getByTestId('agg-stats')).toContainText('2 项')
    await page.locator('.ln-modal__foot').getByRole('button', { name: '关闭' }).click()

    await aggAction(page, '撤销合集')
    await page.getByTestId('confirm-ok').click()
    await expect.poll(() => deleted).toBe(1)
  })

  // 用户反馈:收藏里的内容应当在当前页直接观看,不跳回所在库。
  test('收藏里的视频双击就地播放,不跳转', async ({ page }) => {
    await page.route('**/api/favorites*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          items: [
            { vpath: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', isDir: false, addedAt: 1 },
            { vpath: '/lib1/家庭照片/a.jpg', name: 'a.jpg', isDir: false, addedAt: 2 },
          ],
        }),
      }),
    )
    await page.goto('/#/browse?scope=favorites')
    await expect(page.locator('.aggcard').first()).toBeVisible()
    await page.locator('.aggcard__main', { hasText: '2024年春节.mp4' }).dblclick()
    await expect(page.locator('.pl__wrap')).toBeVisible()
    // 仍然停在收藏范围,没有跳到 /lib1 目录
    await expect(page).toHaveURL(/#\/browse\?scope=favorites/)
    await expect(page.getByTestId('agg-scope-title')).toContainText('我的收藏')
  })

  test('收藏里的图片双击就地打开查看器,不跳转', async ({ page }) => {
    await page.route('**/api/favorites*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          items: [{ vpath: '/lib1/家庭照片/a.jpg', name: 'a.jpg', isDir: false, addedAt: 2 }],
        }),
      }),
    )
    await page.goto('/#/browse?scope=favorites')
    await page.locator('.aggcard__main', { hasText: 'a.jpg' }).dblclick()
    await expect(page.locator('.iv').first()).toBeVisible()
    await expect(page).toHaveURL(/#\/browse\?scope=favorites/)
  })

  test('窄屏也能打开聚合卡片菜单', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto('/#/browse?scope=favorites')
    await aggAction(page, '定位到所在库')
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭影音')
  })
})

// 用户反馈:按类型 / 收藏 / 合集 / 分享 / 回收站 里切列表/网格没反应
test.describe('聚合范围的列表与网格切换', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    // 按类型范围的数据源
    await page.route('**/api/files/by-kind**', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          items: [
            { vpath: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', size: 1_258_291_200, modTime: 1_760_000_000, libId: 'lib1', libName: '家庭影音', dir: '/lib1' },
            { vpath: '/lib1/家庭照片/拜年.mp4', name: '拜年.mp4', size: 2_000_000, modTime: 1_760_000_000, libId: 'lib1', libName: '家庭影音', dir: '/lib1/家庭照片' },
          ],
          total: 2,
        }),
      }),
    )
    await login(page)
  })

  test('收藏范围:切换按钮改变聚合列表的布局', async ({ page }) => {
    await page.goto('/#/browse?scope=favorites')
    // 批 0 起聚合栅格容器由 AggScopeView 渲染,类名 .agg__grid → .agscope__grid。
    const grid = page.locator('.agscope__grid')
    await expect(grid).toBeVisible()
    // 默认列表模式:卡片按行排列
    await expect(grid).toHaveClass(/agscope__grid--list/)
    await expect(page.locator('.aggcard').first()).toBeVisible()

    await page.getByTestId('view-grid').click()
    await expect(grid).not.toHaveClass(/agscope__grid--list/)
    expect(await grid.evaluate((el) => getComputedStyle(el).display)).toBe('grid')

    await page.getByTestId('view-list').click()
    await expect(grid).toHaveClass(/agscope__grid--list/)
    expect(await grid.evaluate((el) => getComputedStyle(el).display)).toBe('flex')
  })

  test('回收站范围:以表格渲染,可多选与全选', async ({ page }) => {
    await page.goto('/#/browse?scope=trash')
    const table = page.locator('.trash')
    await expect(table).toBeVisible()
    // 表头 + 一行数据;全选在顶部工具条里,内容区只有列名
    await expect(page.locator('.trash__head')).toBeVisible()
    await expect(page.getByTestId('select-all')).toHaveCount(1)
    await expect(page.getByTestId('trash-restore')).toHaveCount(1)
    await expect(page.getByTestId('trash-purge')).toHaveCount(1)
    // 全选后底部多选条出现,恢复/永久删除都在浮条里(页头只留「清空回收站」)
    const restoreSel = page.getByTestId('trash-restore-selected')
    await expect(restoreSel).toHaveCount(0)
    await page.getByTestId('select-all').click()
    await expect(page.getByTestId('selbar')).toBeVisible()
    await expect(restoreSel).toBeEnabled()
    await expect(page.getByTestId('agg-batch-purge')).toBeVisible()
  })

  test('回收站范围:列表/网格切换真的改变 DOM 与排布', async ({ page }) => {
    await page.goto('/#/browse?scope=trash')
    await page.getByTestId('view-list').click()
    await expect(page.locator('.trash__head')).toBeVisible()
    await expect(page.locator('.trash__row[data-mode="list"]')).toHaveCount(1)
    await expect(page.locator('.agscope__grid')).toHaveClass(/agscope__grid--list/)

    await page.getByTestId('view-grid').click()
    await expect(page.locator('.trash__head')).toHaveCount(0)
    await expect(page.locator('.trash__row[data-mode="grid"]')).toHaveCount(1)
    await expect(page.locator('.agscope__grid')).not.toHaveClass(/agscope__grid--list/)
    // 网格仍是紧凑卡片:表头消失、恢复/删除按钮仍在
    await expect(page.getByTestId('trash-restore')).toHaveCount(1)
    await expect(page.getByTestId('trash-purge')).toHaveCount(1)
  })

  test('按类型范围:网格模式渲染成卡片', async ({ page }) => {
    await page.goto('/#/browse?scope=type:video')
    const list = page.locator('.tv__list')
    await expect(list).toBeVisible()
    await expect(list).not.toHaveClass(/tv__list--grid/)

    await page.getByTestId('view-grid').click()
    await expect(list).toHaveClass(/tv__list--grid/)
    expect(await list.evaluate((el) => getComputedStyle(el).display)).toBe('grid')

    await page.getByTestId('view-list').click()
    await expect(list).not.toHaveClass(/tv__list--grid/)
    expect(await list.evaluate((el) => getComputedStyle(el).display)).toBe('flex')
  })

  test('按类型页:页头一行显示面包屑+最近+视图组,工具条行紧随其后', async ({ page }) => {
    await page.goto('/#/browse?scope=type:video')
    await expect(page.locator('.browse__l2title')).toContainText('视频 · 全部存储库')
    await expect(page.locator('.tv__head')).toHaveCount(0)
    await expect(page.locator('.browse__sub')).not.toContainText('已隐藏')
    const l1 = await page.locator('.browse__head-l1').boundingBox()
    const l2 = await page.locator('.browse__head-l2').boundingBox()
    expect(l1).not.toBeNull()
    expect(l2).not.toBeNull()
    expect(l1!.y).toBeLessThan(l2!.y)
    await expect(page.locator('.browse__head-l1')).toContainText('视频')
    const recent = page.getByTestId('recent-btn')
    await expect(recent).toBeVisible()
    const box = await recent.boundingBox()
    expect(box).not.toBeNull()
    expect(box!.x).toBeGreaterThan(700)
    // 视图组在「最近」右侧,与参考图一致,且同处第一行工具区。
    const list = await page.getByTestId('view-list').boundingBox()
    const grid = await page.getByTestId('view-grid').boundingBox()
    expect(list).not.toBeNull()
    expect(grid).not.toBeNull()
    expect(list!.x).toBeGreaterThan(box!.x)
    expect(grid!.x).toBeGreaterThan(box!.x)
    expect(Math.abs(list!.y - box!.y)).toBeLessThan(8)
  })

  test('按类型页:滚动到底自动追加下一页,不必点「加载更多」', async ({ page }) => {
    const offsets: number[] = []
    await page.route('**/api/files/by-kind**', async (route) => {
      const u = new URL(route.request().url())
      const offset = Number(u.searchParams.get('offset') ?? 0) || 0
      const limit = Number(u.searchParams.get('limit') ?? 80) || 80
      offsets.push(offset)
      const items = Array.from({ length: Math.max(0, Math.min(limit, 160 - offset)) }, (_, i) => ({
        vpath: `/lib1/type-${offset + i}.mp4`,
        name: `type-${offset + i}.mp4`,
        size: 1000 + i,
        modTime: 1_760_000_000,
        libId: 'lib1',
        libName: '家庭影音',
        dir: '/lib1',
      }))
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ items, total: 160 }),
      })
    })

    await page.goto('/#/browse?scope=type:video')
    await expect(page.getByTestId('type-load-more')).toBeVisible()
    await expect(page.getByTestId('type-load-more')).toContainText('还有 80 项')
    expect(offsets).toContain(0)

    const main = page.locator('.browse__main')
    await main.evaluate((el) => el.scrollTo(0, el.scrollHeight))
    await expect.poll(() => offsets).toContain(80)
    await expect(page.getByTestId('type-load-more')).toHaveCount(0)
    await expect(page.locator('.browse__stats')).toContainText('160 / 160 项')
  })

  test('我的收藏:有收藏内容时不会再显示「还没有收藏」', async ({ page }) => {
    await page.goto('/#/browse?scope=favorites')
    await expect(page.getByTestId('agg-empty')).toHaveCount(0)
    await expect(page.getByTestId('agg-more').first()).toBeVisible()
  })
})
