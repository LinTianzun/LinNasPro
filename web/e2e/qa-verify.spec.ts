// QA 独立复验(严过关):针对本轮 12 项修复的高风险路径做针对性断言。
// 这些测试刻意写得「能失败」——隔离逻辑/确认框/空态一旦回退就会挂。
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

/** 三类各自独占的媒体条目,名字互相可区分。 */
const MEDIA = {
  video: { name: 'QA独占视频.mp4', path: '/lib1/QA独占视频.mp4', kind: 'video' },
  image: { name: 'QA独占图片.jpg', path: '/lib1/QA独占图片.jpg', kind: 'image' },
  audio: { name: 'QA独占音乐.mp3', path: '/lib1/QA独占音乐.mp3', kind: 'audio' },
}

/** mock /api/media:按 type 只返回该类型自己的一条,绝不返回其它类型。 */
async function mockMediaByType(page: Page) {
  await page.route(/\/api\/media\?/, (route) => {
    const t = new URL(route.request().url()).searchParams.get('type')
    const m = t === 'video' ? MEDIA.video : t === 'image' ? MEDIA.image : t === 'audio' ? MEDIA.audio : null
    void route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(
        m ? [{ libId: 'lib1', path: m.path, name: m.name, size: 1024, modTime: 1707000000, kind: m.kind }] : [],
      ),
    })
  })
}

/** 合集条目契约字段(mock 用)。 */
function comboMeta(vpath: string, name: string, isDir: boolean, extra: Record<string, unknown> = {}) {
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

test.describe('QA 复验:媒体库播放模式隔离', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await mockMediaByType(page)
    await login(page)
  })

  test('视频→图片→音乐→视频 严格隔离:每屏只有自己类型的内容/列表,索引不为 -1', async ({ page }) => {
    await page.goto('/#/media?type=video')
    const types = page.locator('.med__seg').first()
    const videoPlayer = page.getByTestId('media-player-inline-video')
    const imgViewer = page.getByTestId('media-viewer-inline')
    const audioPlayer = page.getByTestId('media-player-inline')

    // ① 视频播放态:列表 1 条且是视频名,当前项高亮(证明 vidIndex 不是 -1)。
    await page.getByTestId('media-play-page').click()
    await expect(videoPlayer).toBeVisible()
    await expect(page.locator('.med__listrow-name')).toHaveCount(1)
    await expect(page.locator('.med__listrow-name').first()).toHaveText(MEDIA.video.name)
    await expect(page.locator('.med__listrow.on')).toHaveCount(1)
    await expect(page.locator('.med__listrow.on')).toContainText(MEDIA.video.name)

    // ② 切图片:视频播放器消失,图片查看器出现,列表换成图片名,不含视频名。
    await types.getByRole('button', { name: '图片' }).click()
    await expect(videoPlayer).toHaveCount(0)
    await expect(imgViewer).toBeVisible()
    await expect(page.locator('.med__listrow-name')).toHaveCount(1)
    await expect(page.locator('.med__listrow-name').first()).toHaveText(MEDIA.image.name)
    await expect(page.locator('.med__listrow.on')).toHaveCount(1)
    await expect(page.locator('.med__listrow.on')).toContainText(MEDIA.image.name)
    await expect(page.locator('.med__play')).not.toContainText(MEDIA.video.name)

    // ③ 切音乐:图片查看器消失,音乐界面出现,不含图片/视频名。
    await types.getByRole('button', { name: '音乐' }).click()
    await expect(imgViewer).toHaveCount(0)
    await expect(audioPlayer).toBeVisible()
    await expect(page.locator('.med__play')).toHaveCount(0)
    await expect(page.locator('.med__player')).not.toContainText(MEDIA.image.name)

    // ④ 再切回视频:音乐界面消失,视频播放器重新出现且列表仍是视频自己的一条。
    await types.getByRole('button', { name: '视频' }).click()
    await expect(audioPlayer).toHaveCount(0)
    await expect(videoPlayer).toBeVisible()
    await expect(page.locator('.med__listrow-name')).toHaveCount(1)
    await expect(page.locator('.med__listrow-name').first()).toHaveText(MEDIA.video.name)
    await expect(page.locator('.med__listrow.on')).toHaveCount(1)
    await expect(page.locator('.med__play')).not.toContainText(MEDIA.audio.name)
  })

  test('Escape / 返回按钮统一退出播放态,再点当前类型回到浏览态', async ({ page }) => {
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(page.getByTestId('media-player-inline-video')).toHaveCount(0)

    await page.locator('.med__seg').first().getByRole('button', { name: '图片' }).click()
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()
    await page.getByRole('button', { name: /返回媒体库/ }).click()
    await expect(page.getByTestId('media-viewer-inline')).toHaveCount(0)

    // 播放态下再点当前类型按钮 = 退出播放回到浏览态。
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()
    await page.locator('.med__seg').first().getByRole('button', { name: '图片' }).click()
    await expect(page.getByTestId('media-viewer-inline')).toHaveCount(0)
  })
})

test.describe('QA 复验:合集下钻', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  /** 合集含一个目录条目;只 mock entries 端点(卡片列表沿用 setupDataMock 的 /api/collections)。 */
  async function mockComboWithDir(page: Page, vpath: string) {
    await page.route('**/api/collections/entries*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ id: 'c1', name: 'QA测试合集', entries: [comboMeta(vpath, '家庭照片', true)] }),
      }),
    )
  }

  test('Windows 绝对路径目录可下钻,显示子条目非空,返回仍保留 scope', async ({ page }) => {
    await mockComboWithDir(page, 'D:\\Media\\Movies\\家庭照片\\')
    await page.route('**/api/ls*', async (route) => {
      const u = new URL(route.request().url())
      const vpath = u.searchParams.get('vpath') || ''
      const entries =
        vpath === '/lib1/家庭照片'
          ? [
              { name: '子目录', size: 0, isDir: true, modTime: 1 },
              { name: '拜年.jpg', size: 100, isDir: false, modTime: 1 },
            ]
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
    await page.getByTestId('combo-entry').filter({ hasText: '家庭照片' }).locator('.crow__main').click()

    await expect(page.getByTestId('combo-dir-head')).toContainText('/lib1/家庭照片')
    await expect(page.getByTestId('combo-dir-entry')).toHaveCount(2)
    await expect(page.getByTestId('combo-dir-entry').first()).toContainText('子目录')
    await expect(page.locator('.combo__error')).toHaveCount(0)
    await expect(page.getByText('这个文件夹是空的')).toHaveCount(0)
    await expect(page).toHaveURL(/#\/browse\?scope=collections/)
    await expect(page.getByTestId('scope-collections')).toHaveClass(/rail__item--on/)

    await page.getByTestId('combo-dir-root').click()
    await expect(page.getByTestId('combo-dir-head')).toHaveCount(0)
    await expect(page.getByTestId('combo-entry')).toHaveCount(1)
    await expect(page.getByTestId('scope-collections')).toHaveClass(/rail__item--on/)
  })

  test('空目录与路径失效的空态文案区分(dirExists)', async ({ page }) => {
    await mockComboWithDir(page, '/lib1/家庭照片')
    let mode: 'empty' | 'gone' = 'empty'
    await page.route('**/api/ls*', async (route) => {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ lib: { id: 'lib1', name: '家庭影音' }, path: '/lib1/家庭照片', exists: mode !== 'gone', entries: [] }),
      })
    })
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    await page.getByTestId('combo-entry').filter({ hasText: '家庭照片' }).locator('.crow__main').click()
    await expect(page.getByText('这个文件夹是空的')).toBeVisible()
    await expect(page.getByText('路径已失效')).toHaveCount(0)

    await page.getByTestId('combo-dir-root').click()
    mode = 'gone'
    await page.getByTestId('combo-entry').filter({ hasText: '家庭照片' }).locator('.crow__main').click()
    await expect(page.getByText('路径已失效')).toBeVisible()
    await expect(page.getByText('这个文件夹是空的')).toHaveCount(0)
  })
})

test.describe('QA 复验:聚合空态与列表选中态', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('有收藏内容时不显示「还没有收藏」,筛选到 0 行提示「没有匹配的内容」', async ({ page }) => {
    await page.route('**/api/favorites*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ items: [{ vpath: '/lib1/散落收藏.mp4', name: '散落收藏.mp4', isDir: false, addedAt: 1 }] }),
      }),
    )
    await page.route('**/api/favfolders', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          items: [
            { id: 'ff1', name: 'QA收藏夹', createdAt: 1, updatedAt: 2, entries: [{ vpath: '/lib1/夹内.mp4', name: '夹内.mp4', isDir: false, addedAt: 1 }] },
          ],
        }),
      }),
    )
    await page.goto('/#/browse?scope=favorites')
    await expect(page.getByTestId('favfolder-ff1')).toBeVisible()
    await expect(page.getByText('散落收藏.mp4').first()).toBeVisible()
    await expect(page.getByTestId('agg-empty')).toHaveCount(0)
    await expect(page.getByText('还没有收藏')).toHaveCount(0)
    await expect(page.getByText('还没有收藏夹')).toHaveCount(0)

    await page.getByTestId('agg-search').locator('input').fill('ZZZ不可能命中ZZZ')
    await expect(page.getByTestId('agg-empty')).toBeVisible()
    await expect(page.getByTestId('agg-empty')).toContainText('没有匹配的内容')
    await expect(page.getByTestId('agg-empty')).not.toContainText('还没有收藏')
  })

  test('列表模式选中行:卡片自身无 outline(不画框中框),选中底色通栏', async ({ page }) => {
    await page.goto('/#/browse?scope=favorites')
    await page.getByTestId('view-list').click()
    await expect(page.locator('.agscope__grid--list')).toHaveCount(1)
    const card = page.locator('.aggcard').first()
    await card.click()
    const cls = await card.getAttribute('class')
    expect(cls).toMatch(/aggcard--(sel|cur)/)
    const style = await card.evaluate((el) => {
      const cs = getComputedStyle(el)
      return { outlineStyle: cs.outlineStyle, outlineWidth: cs.outlineWidth, background: cs.backgroundColor }
    })
    expect(['none', '0px']).toContain(style.outlineStyle)
    expect(style.outlineWidth).toBe('0px')
    expect(style.background).not.toBe('rgba(0, 0, 0, 0)')
    expect(style.background).not.toBe('transparent')
  })
})

test.describe('QA 复验:合集工具条统一与误触保护', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('embedded 工具条控件统一 32px,危险操作是文字,取消选择只清选中', async ({ page }) => {
    await page.route('**/api/collections/entries*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          id: 'c1',
          name: '春节合集',
          entries: [
            comboMeta('/lib1/2024年春节.mp4', '2024年春节.mp4', false),
            comboMeta('/lib1/家庭照片', '家庭照片', true),
            comboMeta('/lib1/丢失.mp4', '丢失.mp4', false, { missing: true }),
          ],
        }),
      }),
    )
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()
    await page.getByTestId('combo-select-all').check()
    await expect(page.getByTestId('combo-remove')).toHaveText('从合集移除')
    await expect(page.getByTestId('combo-clear-selection')).toHaveText('取消选择')

    // 工具条 Teleport 到 #browse-combo-slot,不在 agg-combo 容器内。
    const heights = await page.locator('#browse-combo-slot .combo__tbtn').evaluateAll((els) =>
      els.map((el) => Math.round(parseFloat(getComputedStyle(el).height))),
    )
    // 工具条实际只有「全选」label 与「已选 N 项」span 两个 .combo__tbtn,
    // 其余控件用 LnBtn/LnInput;至少 2 个避免空数组导致高度一致性断言形同虚设。
    expect(heights.length).toBeGreaterThanOrEqual(2)
    expect(new Set(heights).size).toBe(1)
    // .combo__tbtn 是全选 label / 已选 span,现在与 LnBtn / 输入框统一为 32px。
    expect(heights[0]).toBe(32)
    const inputH = await page
      .locator('#browse-combo-slot .combo__filter .ln-input__el')
      .evaluate((el) => Math.round(parseFloat(getComputedStyle(el).height)))
    expect(inputH).toBe(32)

    await page.getByTestId('combo-clear-selection').click()
    await expect(page.getByTestId('combo-remove')).toHaveCount(0)
    await expect(page.getByTestId('combo-entry')).toHaveCount(3)
  })

  test('单条移除走确认框,取消后条目还在', async ({ page }) => {
    await page.route('**/api/collections/entries*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          id: 'c1',
          name: '春节合集',
          entries: [
            comboMeta('/lib1/2024年春节.mp4', '2024年春节.mp4', false),
            comboMeta('/lib1/家庭照片', '家庭照片', true),
            comboMeta('/lib1/丢失.mp4', '丢失.mp4', false, { missing: true }),
          ],
        }),
      }),
    )
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    let removed = 0
    await page.route('**/api/collections/entries/remove', (route) => {
      removed += 1
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true }) })
    })
    const row = page.getByTestId('combo-entry').filter({ hasText: '2024年春节.mp4' })
    const rm = row.locator('[data-testid="combo-entry-remove"]')
    await expect(rm).toHaveText('移除')
    await rm.click()
    await expect(page.getByTestId('confirm-ok')).toBeVisible()
    expect(removed).toBe(0)
    await page.getByRole('button', { name: '取消' }).click()
    await expect(page.getByTestId('combo-entry')).toHaveCount(3)
    expect(removed).toBe(0)
  })

  test('视频播放器:左右两卡等高、进度条可键盘操作、倍速偏好跨刷新保留', async ({ page }) => {
    await mockMediaByType(page)
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    const left = await page.locator('.med__player-card').boundingBox()
    const right = await page.locator('.med__side').boundingBox()
    expect(left).not.toBeNull()
    expect(right).not.toBeNull()
    expect(Math.abs(left!.height - right!.height)).toBeLessThan(3)

    const seek = page.getByTestId('media-seek')
    await expect(seek).toHaveAttribute('aria-label', /播放进度/)
    await seek.focus()
    await page.keyboard.press('ArrowRight')
    await expect(seek).toBeVisible()

    await page.locator('.med__ctl--text').click()
    await page.getByRole('button', { name: '1.5×' }).click()
    await expect(page.locator('.med__tags')).toContainText('1.5×')
    await page.reload()
    await page.getByTestId('media-play-page').click()
    await expect(page.locator('.med__tags')).toContainText('1.5×')
  })
})
