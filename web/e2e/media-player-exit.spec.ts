// 媒体库播放态「互斥 + 可退出」的回归门禁:
// 1) 三类播放/查看界面(音乐内联 / 视频 / 图片)彼此互斥,切类型时旧界面必须消失,
//    不能像以前那样把音乐播放界面留在新界面下方(界面叠加);
// 2) 播放态下「返回媒体库」真正生效(根因:closePlayers 漏重置 playInline);
// 3) 播放态下再点类型旁的「播放」按钮 = 退出播放界面,回到浏览列表。
// 全部通过 page.route 拦截,不依赖真实转码/解码。
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

const SVG = '<svg xmlns="http://www.w3.org/2000/svg" width="400" height="300"><rect width="400" height="300" fill="#7dd3fc"/></svg>'

type Hit = { libId: string; path: string; name: string; size: number; modTime: number; kind: string }

/** 生成某一类型的媒体条目(路径统一放在 /lib1/music 与 /lib1/folder00 下,便于分组视图成组)。 */
function hits(kind: 'video' | 'image' | 'audio', count = 3): Hit[] {
  return Array.from({ length: count }, (_, i) => {
    const idx = String(i + 1).padStart(2, '0')
    if (kind === 'audio') {
      return {
        libId: 'lib1', path: `/lib1/music/track${idx}.mp3`, name: `track${idx}.mp3`,
        size: 3.5e6, modTime: 1707000000 + i, kind,
      }
    }
    const name = kind === 'video' ? `第${idx}集.mp4` : `Screenshot_${idx}.jpg`
    return { libId: 'lib1', path: `/lib1/folder00/${name}`, name, size: 1024, modTime: 1707000000 + i, kind }
  })
}

/**
 * 一次性 mock 三类媒体:任何类型都能加载到数据,便于在同一条用例里连续切类型。
 * 分页按 offset/limit 真实切片,避免「加载更多」重复追加。
 */
async function mockAllMedia(page: Page): Promise<void> {
  await page.route(/\/api\/media\?/, (route) => {
    const u = new URL(route.request().url())
    const t = u.searchParams.get('type')
    const offset = Number(u.searchParams.get('offset') || 0)
    const limit = Number(u.searchParams.get('limit') || 100)
    const kind = t === 'audio' || t === 'image' || t === 'video' ? t : null
    const body = kind ? hits(kind, 3).slice(offset, offset + limit) : []
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
  // 流式接口按片源后缀给内容类型:音频 / 视频 / 图片各有各的消费方。
  await page.route('**/api/stream*', (route) => {
    const vpath = new URL(route.request().url()).searchParams.get('vpath') || ''
    const type = vpath.endsWith('.mp3') ? 'audio/mpeg' : vpath.endsWith('.mp4') ? 'video/mp4' : 'image/svg+xml'
    return route.fulfill({ status: 200, contentType: type, body: type === 'image/svg+xml' ? SVG : '' })
  })
  await page.route('**/api/thumb*', (route) =>
    route.fulfill({ status: 200, contentType: 'image/svg+xml', body: SVG }),
  )
  await page.route('**/api/raw*', (route) =>
    route.fulfill({ status: 200, contentType: 'image/svg+xml', body: SVG }),
  )
  await page.route('**/api/info*', (route) =>
    route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ width: 400, height: 300, size: 1024 }) }),
  )
  await page.route('**/api/playback*', (route) =>
    route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ found: false }) }),
  )
  await page.route('**/api/subtitle*', (route) =>
    route.fulfill({ status: 200, contentType: 'application/json', body: '[]' }),
  )
}

/** 类型切换按钮(类型 seg 里除「播放」以外的按钮)。 */
function typeBtn(page: Page, label: '音乐' | '图片' | '视频') {
  return page.locator('.med__seg').first().getByRole('button', { name: label, exact: true })
}

test.describe('媒体库播放界面:互斥与退出', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('音乐:再点「播放」退出播放界面,回到浏览列表', async ({ page }) => {
    await mockAllMedia(page)
    await page.goto('/#/media?type=audio')

    const playBtn = page.getByTestId('media-play-page')
    await playBtn.click()
    await expect(page.getByTestId('media-player-inline')).toBeVisible()
    // 播放态:按钮进入选中态,提示文案变成「退出播放」。
    await expect(playBtn).toHaveAttribute('aria-pressed', 'true')
    await expect(playBtn).toHaveAttribute('title', /退出播放/)

    await playBtn.click()
    // 退出:音乐播放界面卸载,浏览态的控件回来(视图 seg + 播放全部)。
    await expect(page.getByTestId('media-player-inline')).toHaveCount(0)
    await expect(playBtn).toHaveAttribute('aria-pressed', 'false')
    await expect(page.locator('.med__seg')).toHaveCount(2)
    await expect(page.getByRole('button', { name: /播放全部/ })).toBeVisible()
  })

  test('音乐播放中切到图片:只剩图片查看器,音乐界面不叠加', async ({ page }) => {
    await mockAllMedia(page)
    await page.goto('/#/media?type=audio')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline')).toBeVisible()

    await typeBtn(page, '图片').click()
    // 图片查看器出现,且音乐播放界面必须已经卸载(否则会叠在下方)。
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()
    await expect(page.getByTestId('media-player-inline')).toHaveCount(0)
    await expect(page.getByTestId('media-player-inline-video')).toHaveCount(0)
  })

  test('音乐播放中切到视频:只剩视频播放器,音乐界面不叠加', async ({ page }) => {
    await mockAllMedia(page)
    await page.goto('/#/media?type=audio')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline')).toBeVisible()

    await typeBtn(page, '视频').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    await expect(page.getByTestId('media-player-inline')).toHaveCount(0)
    await expect(page.getByTestId('media-viewer-inline')).toHaveCount(0)
  })

  test('音乐播放中点「返回媒体库」生效', async ({ page }) => {
    await mockAllMedia(page)
    await page.goto('/#/media?type=audio')
    await page.getByTestId('media-play-page').click()
    const player = page.getByTestId('media-player-inline')
    await expect(player).toBeVisible()

    await player.getByRole('button', { name: /返回媒体库/ }).click()
    await expect(page.getByTestId('media-player-inline')).toHaveCount(0)
    // 浏览列表回来了(音乐类型下「播放全部」只在非播放态出现)。
    await expect(page.getByRole('button', { name: /播放全部/ })).toBeVisible()
    await expect(page.getByTestId('media-play-page')).toBeVisible()
  })

  test('图片播放中切到音乐:只剩音乐播放界面,图片查看器不叠加', async ({ page }) => {
    await mockAllMedia(page)
    await page.goto('/#/media?type=image')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()

    await typeBtn(page, '音乐').click()
    await expect(page.getByTestId('media-player-inline')).toBeVisible()
    await expect(page.getByTestId('media-viewer-inline')).toHaveCount(0)
  })
})
