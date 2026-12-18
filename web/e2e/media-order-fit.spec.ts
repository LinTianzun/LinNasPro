// 本轮回归门禁:
// 1) 选集列表正序/反序切换(自然序,01/02/10 不跳号);
// 2) 图片查看区是固定大舞台:横图/竖图切换时舞台尺寸一致,高度吃满视口下方留白;
//    手动「适应宽度」仍让竖长图铺满舞台宽度并可纵向滚动;
// 3) 胶片条小图 object-fit:contain,完整显示不被裁;
// 4) 播放页不显示视图选项(只有类型段一处 .med__seg)。
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

const BIG_IMAGE =
  '<svg xmlns="http://www.w3.org/2000/svg" width="1264" height="2780"><rect width="1264" height="2780" fill="#94a3b8"/></svg>'
const WIDE_IMAGE =
  '<svg xmlns="http://www.w3.org/2000/svg" width="2780" height="1264"><rect width="2780" height="1264" fill="#7dd3fc"/></svg>'

type Hit = { libId: string; path: string; name: string; size: number; modTime: number; kind: string }

/** 故意乱序喂入 10/01/02,验证展示按自然序而非接口顺序。 */
function videoHits(): Hit[] {
  return [10, 1, 2].map((n) => {
    const name = `第${String(n).padStart(2, '0')}集.mp4`
    return { libId: 'lib1', path: `/lib1/backup/${name}`, name, size: 1024, modTime: 1707000000 + n, kind: 'video' }
  })
}
function imageHits(): Hit[] {
  return [10, 1, 2].map((n) => {
    const name = `Screenshot_${String(n).padStart(3, '0')}.jpg`
    return { libId: 'lib1', path: `/lib1/backup/${name}`, name, size: 1024, modTime: 1707000000 + n, kind: 'image' }
  })
}

async function mockMedia(page: Page): Promise<void> {
  await page.route(/\/api\/media\?/, (route) => {
    const u = new URL(route.request().url())
    const t = u.searchParams.get('type')
    const body = t === 'video' ? videoHits() : t === 'image' ? imageHits() : []
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
  await page.route('**/api/stream*', (route) =>
    route.fulfill({ status: 200, contentType: 'video/mp4', body: '' }),
  )
  await page.route('**/api/thumb*', (route) =>
    route.fulfill({ status: 200, contentType: 'image/svg+xml', body: BIG_IMAGE }),
  )
  // 同一批里喂入竖图(001)与横图(002):查看区必须保持同一块固定舞台。
  await page.route('**/api/raw*', (route) => {
    const u = new URL(route.request().url())
    const vpath = u.searchParams.get('vpath') ?? ''
    const svg = vpath.includes('Screenshot_002') ? WIDE_IMAGE : BIG_IMAGE
    return route.fulfill({ status: 200, contentType: 'image/svg+xml', body: svg })
  })
}

test.describe('选集排序 / 图片适应宽度 / 播放页视图段', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('视频选集默认正序自然序,点按钮切反序,播单顺序随之翻转', async ({ page }) => {
    await mockMedia(page)
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()

    const order = page.getByTestId('media-list-order')
    await expect(order).toBeVisible()
    await expect(order).toContainText('正序')
    const names = () => page.getByTestId('media-playlist').locator('.med__listrow-name').allTextContents()
    expect(await names()).toEqual(['第01集.mp4', '第02集.mp4', '第10集.mp4'])

    await order.click()
    await expect(order).toContainText('反序')
    expect(await names()).toEqual(['第10集.mp4', '第02集.mp4', '第01集.mp4'])

    await order.click()
    await expect(order).toContainText('正序')
    expect(await names()).toEqual(['第01集.mp4', '第02集.mp4', '第10集.mp4'])
  })

  test('播放页不显示视图选项,只有类型段一处 .med__seg', async ({ page }) => {
    await mockMedia(page)
    await page.goto('/#/media?type=video')
    await expect(page.locator('.med__seg')).toHaveCount(2) // 播放前:类型 + 视图
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    await expect(page.locator('.med__seg')).toHaveCount(1) // 播放后:只剩类型
  })

  test('媒体库空列表显示占位引导,而不是空白', async ({ page }) => {
    // mock 无任何命中:媒体库显示「还没有媒体」占位
    await page.route(/\/api\/media\?/, (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify([]) }),
    )
    await page.goto('/#/media')
    await expect(page.getByTestId('media-empty')).toBeVisible()
    await expect(page.getByTestId('media-empty')).toContainText('还没有媒体')
  })

  test('图片列表像视频一样有「全部/文件夹」分类,胶片条滚动条不压住小图下缘', async ({ page }) => {
    await mockMedia(page)
    await page.goto('/#/media?type=image')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()

    // 同批图片列表有分类 chip(全部 + backup 文件夹),与视频播单一致。
    const side = page.locator('.med__side')
    await expect(side.locator('.med__chips .med__chip').first()).toHaveText('全部')
    const chips = await side.locator('.med__chips .med__chip').allTextContents()
    expect(chips).toContain('backup')
    // 点文件夹 chip 后列表收窄到该目录条目。
    await side.locator('.med__chips .med__chip', { hasText: 'backup' }).click()
    await expect(side.locator('.med__listrows .med__listrow')).toHaveCount(3)

    // 胶片条留出滚动条空间,不覆盖小图下缘。
    const strip = page.locator('.med__thumbstrip')
    const pb = await strip.evaluate((el) => parseFloat(getComputedStyle(el).paddingBottom))
    expect(pb).toBeGreaterThanOrEqual(8)
  })

  test('查看区固定大舞台:横图/竖图舞台尺寸一致且吃满下方留白,适应宽度仍可用', async ({ page }) => {
    await mockMedia(page)
    await page.goto('/#/media?type=image')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()

    const stage = page.getByTestId('media-image-stage')
    const img = page.getByTestId('media-inline-image')
    const thumb = (name: string) => page.locator(`.med__thumbstrip-item[title="${name}"]`)
    const select = async (name: string) => {
      await thumb(name).click()
      await expect(img).toHaveAttribute('src', new RegExp(name.replace('.', '\\.')))
      await expect(stage).toHaveClass(/med__stage--img/)
      await expect(stage).not.toHaveClass(/med__stage--imgwide/)
    }

    // 竖图:默认 contain,图片完整落在固定舞台内,不溢出。
    await select('Screenshot_001.jpg')
    const portraitStage = (await stage.boundingBox())!
    const portraitImg = (await img.boundingBox())!
    expect(portraitImg.width).toBeLessThanOrEqual(portraitStage.width + 1)
    expect(portraitImg.height).toBeLessThanOrEqual(portraitStage.height + 1)

    // 横图:切换后舞台 boundingBox 必须与竖图完全一致(用户推翻了按横竖图自动切换查看模式)。
    await select('Screenshot_002.jpg')
    const wideStage = (await stage.boundingBox())!
    expect(Math.abs(wideStage.width - portraitStage.width)).toBeLessThanOrEqual(1)
    expect(Math.abs(wideStage.height - portraitStage.height)).toBeLessThanOrEqual(1)

    // 舞台足够大,吃掉视口下方留白(而不是老版 62vh 的窄条)。
    const vh = await page.evaluate(() => window.innerHeight)
    expect(portraitStage.height).toBeGreaterThan(vh * 0.45)
    console.log(`[stage] vh=${vh} portrait=${portraitStage.width}x${portraitStage.height} wide=${wideStage.width}x${wideStage.height}`)

    // 回到竖长图:点「适应宽度」后图片铺满舞台宽度,舞台内部可纵向滚动。
    await select('Screenshot_001.jpg')
    const stageBox = (await stage.boundingBox())!
    const fit = page.getByTestId('media-img-fit')
    await expect(fit).toBeVisible()
    await fit.click()
    await expect(stage).toHaveClass(/med__stage--imgwide/)
    const after = (await img.boundingBox())!
    expect(after.width).toBeGreaterThan(stageBox.width * 0.8)
    const overflow = await stage.evaluate((el) => getComputedStyle(el).overflowY)
    expect(['auto', 'scroll']).toContain(overflow)

    // 胶片条小图完整显示(contain),不是裁成中间一条的 cover。
    const thumbFit = await page
      .locator('.med__thumbstrip-item img')
      .first()
      .evaluate((el) => getComputedStyle(el).objectFit)
    expect(thumbFit).toBe('contain')
  })
})
