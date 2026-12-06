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
    await expect(page.locator('.combo__sub')).toContainText('3 项')
    await expect(page.locator('.combo__sub')).toContainText('1 项已失效')
    await expect(page.getByTestId('combo-entry')).toHaveCount(3)

    await page.locator('[data-testid="combo-entry"]', { hasText: '家庭照片' }).click()
    await expect(page).toHaveURL(/[?&]path=(%2F|\/)lib1/)
  })

  test('收藏夹打开页:可直接看到收藏的文件', async ({ page }) => {
    await page.goto('/#/combo?kind=favfolder&id=ff1&name=旅行照片')
    await expect(page.getByTestId('combo-title')).toContainText('旅行照片')
    await expect(page.getByTestId('combo-entry')).toHaveCount(1)
    await expect(page.locator('[data-testid="combo-entry"]').first()).toContainText('2024年春节.mp4')
  })

  // Q1 决策:保持双击下钻(单击只选中)。触屏另有 favfolder-open 按钮兜底。
  test('我的收藏:双击收藏夹在原地展开内容,不跳转', async ({ page }) => {
    await page.route('**/api/favfolders', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: FOLDERS }) }),
    )
    await page.goto('/#/browse?scope=favorites')
    await expect(page.getByTestId('favfolder-ff1')).toContainText('旅行照片')
    await page.getByTestId('favfolder-ff1').dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()
    await expect(page.getByTestId('combo-title')).toContainText('旅行照片')
    await expect(page).toHaveURL(/#\/browse\?scope=favorites/)
    await page.getByTitle(/返回我的收藏/).click()
    await expect(page.getByTestId('agg-combo')).toHaveCount(0)
  })

  // Q1 决策:保持双击下钻(单击只选中)。
  test('我的合集:双击合集卡原地展开,不跳转', async ({ page }) => {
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
    await expect(page).toHaveURL(/#\/browse\?scope=collections/)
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
              { name: '子目录', size: 0, isDir: true, mtime: 1 },
              { name: '拜年.jpg', size: 100, isDir: false, mtime: 1 },
            ]
          : vpath === '/lib1/家庭照片/子目录'
            ? [{ name: '深层.txt', size: 10, isDir: false, mtime: 1 }]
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
    // 内嵌页只有一套列表/网格切换
    await expect(page.locator('[data-testid="agg-combo"] .combo__seg')).toHaveCount(0)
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
    // 视图段没有因为播放被禁用
    await expect(page.locator('.med__seg').nth(1).locator('button').first()).toBeEnabled()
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
})
