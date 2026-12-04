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

  test('媒体库「播放」进入独立音乐页,列表可点播放', async ({ page }) => {
    await page.goto('/#/media?type=audio')
    await page.getByTestId('media-play-page').click()
    await expect(page).toHaveURL(/#\/music/)
    await expect(page.locator('.music-head')).toBeVisible()
    // 播放列表至少一行且点击后出现播放态(暂停按钮)
    const rows = page.locator('.trow')
    await expect(rows.first()).toBeVisible()
    await rows.first().click()
    await expect(page.locator('.player-card__playing, .trow__bars').first()).toBeVisible()
  })
})
