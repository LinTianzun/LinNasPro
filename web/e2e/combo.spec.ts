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

  test('我的收藏:点收藏夹在原地展开内容,不跳转', async ({ page }) => {
    await page.route('**/api/favfolders', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: FOLDERS }) }),
    )
    await page.goto('/#/browse?scope=favorites')
    await expect(page.getByTestId('favfolder-ff1')).toContainText('旅行照片')
    await page.getByTestId('favfolder-ff1').click()
    await expect(page.getByTestId('agg-combo')).toBeVisible()
    await expect(page.getByTestId('combo-title')).toContainText('旅行照片')
    await expect(page).toHaveURL(/#\/browse\?scope=favorites/)
    await page.getByTitle(/返回我的收藏/).click()
    await expect(page.getByTestId('agg-combo')).toHaveCount(0)
  })

  test('我的合集:单击合集卡原地展开,不跳转', async ({ page }) => {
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
    await card.click()
    await expect(page.getByTestId('agg-combo')).toBeVisible()
    await expect(page.getByTestId('combo-title')).toContainText('春节合集')
    await expect(page).toHaveURL(/#\/browse\?scope=collections/)
  })

  test('文件分享:切到列表模式行内排布(不再是高卡片)', async ({ page }) => {
    await page.goto('/#/browse?scope=shares')
    await page.getByTestId('view-list').click()
    await expect(page.locator('.agg__grid--list')).toHaveCount(1)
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
    await expect(page.getByTestId('favfolders-bar')).toBeVisible()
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

  // 用户反馈:「播放」是一个选项,选了它以后左边其它选项就不该再是选中态。
  test('媒体库「播放」是互斥选项:选中后类型与视图都不高亮', async ({ page }) => {
    await page.goto('/#/media?type=audio')
    const play = page.getByTestId('media-play-page')
    await expect(play).not.toHaveClass(/\bon\b/)
    await play.click()
    await expect(play).toHaveClass(/\bon\b/)
    // 类型段与视图段的按钮都不再是选中态
    const typeOn = page.locator('.med__seg').first().locator('button.on:not(.med__seg-go)')
    await expect(typeOn).toHaveCount(0)
    const viewOn = page.locator('.med__seg').nth(1).locator('button.on')
    await expect(viewOn).toHaveCount(0)
    await expect(page.locator('.med__seg').nth(1).locator('button').first()).toBeDisabled()
  })
})
