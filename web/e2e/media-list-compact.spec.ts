// 播放列表紧凑化回归:60 项只在固定高度内滚动;图片列表不再留 180px 空壳。
import { test, expect } from './fixtures'
import type { Page } from '@playwright/test'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

type Hit = {
  libId: string
  path: string
  name: string
  size: number
  modTime: number
  kind: string
}

function hits(kind: 'video' | 'image', count: number): Hit[] {
  return Array.from({ length: count }, (_, i) => {
    const n = `${String(i + 1).padStart(2, '0')}`
    const name = kind === 'video' ? `第${n}集.mp4` : `Screenshot_${n}.jpg`
    return {
      libId: 'lib1',
      path: `/lib1/backup/${name}`,
      name,
      size: 1024 * 1024,
      modTime: 1707000000 + i,
      kind,
    }
  })
}

async function mockMediaList(page: Page, kind: 'video' | 'image', count: number) {
  await page.route(/\/api\/media\?/, (route) => {
    const u = new URL(route.request().url())
    const t = u.searchParams.get('type')
    const offset = Number(u.searchParams.get('offset') || 0)
    const limit = Number(u.searchParams.get('limit') || count)
    // 尊重分页参数:否则无限滚动哨兵会把同一页重复追加,列表变成 120 项。
    const body = t === kind ? hits(kind, count).slice(offset, offset + limit) : []
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
  await page.route('**/api/stream*', (route) =>
    route.fulfill({ status: 200, contentType: 'video/mp4', body: '' }),
  )
}

test.describe('播放列表紧凑化', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('60 项视频:每项单行且高度 ≤36px,容器固定高度内滚动,当前项高亮', async ({ page }) => {
    await mockMediaList(page, 'video', 60)
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()

    const list = page.getByTestId('media-playlist')
    const rows = list.locator('.med__listrow')
    await expect(rows).toHaveCount(60)

    const rowBox = (await rows.first().boundingBox())!
    expect(rowBox.height).toBeLessThanOrEqual(36)
    expect(rowBox.height).toBeGreaterThanOrEqual(28)

    // 文件夹名与文件名同一行(不再两行撑高列表)
    const nameBox = (await rows.first().locator('.med__listrow-name').boundingBox())!
    const folderBox = (await rows.first().locator('.med__listrow-folder').boundingBox())!
    expect(Math.abs(nameBox.y - folderBox.y)).toBeLessThan(8)
    await expect(rows.first()).toContainText('backup')

    // 容器内部滚动,且自身高度有明确上限(整页不被 60 项拉长)
    const metrics = await list.evaluate((el) => ({
      client: el.clientHeight,
      scroll: el.scrollHeight,
      overflow: getComputedStyle(el).overflowY,
    }))
    expect(metrics.overflow).toBe('auto')
    expect(metrics.scroll).toBeGreaterThan(metrics.client)
    expect(metrics.client).toBeLessThanOrEqual(620)

    // 点最后一项:高亮唯一且自动进入视野
    await rows.nth(59).click()
    await expect(rows.nth(59)).toHaveClass(/on/)
    await expect(list.locator('.med__listrow.on')).toHaveCount(1)
    await expect(rows.nth(59)).toHaveAttribute('aria-current', 'true')
  })

  test('图片查看器:同批图片列表填满侧卡剩余空间,底部不留空壳', async ({ page }) => {
    await mockMediaList(page, 'image', 60)
    await page.goto('/#/media?type=image')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()

    const list = page.getByTestId('media-image-list')
    await expect(list).not.toHaveClass(/med__listrows--short/)
    await expect(list.locator('.med__listrow')).toHaveCount(60)

    const rowBox = (await list.locator('.med__listrow').first().boundingBox())!
    expect(rowBox.height).toBeLessThanOrEqual(36)

    // 列表底边应贴近侧卡底边(只剩卡片内边距),而不是悬在半空。
    const gap = await list.evaluate((el) => {
      const side = el.closest('.med__side') as HTMLElement | null
      if (!side) return Number.POSITIVE_INFINITY
      return side.getBoundingClientRect().bottom - el.getBoundingClientRect().bottom
    })
    expect(gap).toBeGreaterThanOrEqual(0)
    expect(gap).toBeLessThan(40)

    const metrics = await list.evaluate((el) => ({
      client: el.clientHeight,
      scroll: el.scrollHeight,
    }))
    expect(metrics.scroll).toBeGreaterThan(metrics.client)
  })
})
