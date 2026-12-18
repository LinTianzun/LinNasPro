// 本轮截图问题的回归门禁:
// 1a 视频画面不塌陷 / 1b 标题紧凑 / 1c 控制条合并为一行 / 1d 图片棋盘格只在图片上;
// 2a 合集行样式 / 2b 勾选框 hover / 2c 视图切换纯图标 / 2d 文件夹视图卡片尺寸与继续加载。
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

/** 1×1 透明 PNG:只用于让 <img> 进入 loaded 态,不关心真实像素。 */
const PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8/x8AAwMCAO+/l9wAAAABJRU5ErkJggg==',
  'base64',
)
/** 400×300 的内联 SVG:让 <img> 有真实 intrinsic 尺寸,便于断言画面尺寸。 */
const BIG_IMAGE =
  '<svg xmlns="http://www.w3.org/2000/svg" width="400" height="300"><rect width="400" height="300" fill="#94a3b8"/></svg>'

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
    const n = `${String(i + 1).padStart(3, '0')}`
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

async function mockMedia(page: Page, kind: 'video' | 'image', count: number): Promise<void> {
  await page.route(/\/api\/media\?/, (route) => {
    const u = new URL(route.request().url())
    const t = u.searchParams.get('type')
    const offset = Number(u.searchParams.get('offset') || 0)
    const limit = Number(u.searchParams.get('limit') || count)
    const body = t === kind ? hits(kind, count).slice(offset, offset + limit) : []
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
  await page.route('**/api/stream*', (route) =>
    route.fulfill({ status: 200, contentType: 'video/mp4', body: '' }),
  )
  await page.route('**/api/thumb*', (route) =>
    route.fulfill({ status: 200, contentType: 'image/png', body: PNG }),
  )
  await page.route('**/api/raw*', (route) =>
    route.fulfill({ status: 200, contentType: 'image/svg+xml', body: BIG_IMAGE }),
  )
}

test.describe('截图问题回归:查看器 / 合集 / 媒体库文件夹视图', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  // 1a + 1b + 1c
  test('视频:画面铺满舞台不塌陷,标题单行紧凑,所有操作在同一行', async ({ page }) => {
    await mockMedia(page, 'video', 4)
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()

    // 1a:<video> 用绝对定位铺满舞台,高度不能再塌陷成 0(整块灰底)。
    const stage = page.getByTestId('media-video-stage')
    await expect(stage).toBeVisible()
    const video = page.getByTestId('media-inline-video')
    const box = (await video.boundingBox())!
    expect(box.width).toBeGreaterThan(200)
    expect(box.height).toBeGreaterThan(120)

    // 1c:原「播放控制」+「音量/画中画/全屏」两行合并成一条。
    const bar = page.getByTestId('media-video-controls')
    await expect(bar).toBeVisible()
    // 9 = 循环/上一个/播放/下一个/倍速/字幕/静音/画中画/全屏(字幕入口为页内能力对齐新增)
    // 只数核心传输按钮(.med__ctl):画质/滤镜(LnBtn)不算入;菜单收起时正好 9 个。
    await expect(bar.locator('.med__ctl')).toHaveCount(9)
    await expect(page.locator('.med__controls')).toHaveCount(1)
    await expect(page.locator('.med__volume')).toHaveCount(0)
    await expect(bar.locator('input[type=range]')).toHaveCount(1)
    await expect(page.getByTestId('media-vid-mute')).toBeVisible()
    await expect(page.getByTestId('media-vid-pip')).toBeVisible()
    await expect(page.getByTestId('media-vid-full')).toBeVisible()
    const ys = await bar
      .locator('button')
      .evaluateAll((els) => els.map((e) => e.getBoundingClientRect().y))
    expect(Math.max(...ys) - Math.min(...ys)).toBeLessThan(40)

    // 1b:标题不再用大字号抢占画面高度。
    const titleSize = await page
      .locator('.med__play .med__name')
      .first()
      .evaluate((el) => parseFloat(getComputedStyle(el).fontSize))
    expect(titleSize).toBeLessThanOrEqual(20)
  })

  // 1d
  test('图片:棋盘格只贴在图片自身,舞台为纯色,图片完整显示', async ({ page }) => {
    await mockMedia(page, 'image', 4)
    await page.goto('/#/media?type=image')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()

    const stage = page.getByTestId('media-image-stage')
    const img = page.getByTestId('media-inline-image')
    await expect(img).toBeVisible()
    const style = await img.evaluate((el) => ({
      bg: getComputedStyle(el).backgroundImage,
      fit: getComputedStyle(el).objectFit,
    }))
    expect(style.bg).toContain('linear-gradient')
    expect(style.fit).toBe('contain')
    const stageBg = await stage.evaluate((el) => getComputedStyle(el).backgroundImage)
    expect(stageBg).toBe('none')
    const box = (await img.boundingBox())!
    expect(box.height).toBeGreaterThan(100)
  })

  // 2d:卡片尺寸
  test('文件夹视图:收起预览与网格视图卡片同宽,不再被 flex 拉伸', async ({ page }) => {
    await mockMedia(page, 'image', 80)
    await page.goto('/#/media?type=image')
    await page.getByRole('button', { name: '文件夹', exact: true }).click()

    const row = page.getByTestId('media-folder-row').first()
    await expect(row).toBeVisible()
    const cardBox = (await row.getByTestId('media-folder-card').first().boundingBox())!
    expect(cardBox.width).toBeLessThan(280)

    await page.getByRole('button', { name: '全部', exact: true }).click()
    const gridBox = (await page.locator('.media__grid .mcard').first().boundingBox())!
    expect(Math.abs(cardBox.width - gridBox.width)).toBeLessThan(40)
  })

  // 2d:收起必须保留完整一行——列数跟着网格实测,不再固定 5 张(宽屏只铺半行看着像没收起)
  test('文件夹视图:收起后一行的卡片数等于网格列数', async ({ page }) => {
    await mockMedia(page, 'image', 80)
    await page.goto('/#/media?type=image')
    await page.getByRole('button', { name: '文件夹', exact: true }).click()

    const toggle = page.locator('.mgroup__chip', { hasText: '展开全部' }).first()
    await expect(toggle).toBeVisible()
    await toggle.click()
    const grid = page.locator('.media__grid').first()
    await expect(grid).toBeVisible()
    const cols = await grid.evaluate(
      (el) => getComputedStyle(el).gridTemplateColumns.split(' ').filter(Boolean).length,
    )
    expect(cols).toBeGreaterThan(0)

    await page.locator('.mgroup__chip', { hasText: '收起' }).first().click()
    await expect(page.getByTestId('media-folder-row').first().getByTestId('media-folder-card')).toHaveCount(cols)
  })

  // 2d:继续加载
  test('文件夹视图:滚动到底继续加载,收起状态不被破坏,展开后能看到新内容', async ({ page }) => {
    await mockMedia(page, 'image', 120)
    await page.goto('/#/media?type=image')
    await page.getByRole('button', { name: '文件夹', exact: true }).click()

    const row = page.getByTestId('media-folder-row').first()
    await expect(row).toBeVisible()
    const rowCards = row.getByTestId('media-folder-card')
    const rowCount = await rowCards.count()
    expect(rowCount).toBeGreaterThan(0)
    // 滚到底继续加载(有些数据可能已自动补齐,这里主要验证状态不被破坏)
    await page.evaluate(() => window.scrollTo(0, document.body.scrollHeight))
    const more = page.getByRole('button', { name: '加载更多' })
    if (await more.count()) {
      await more.click()
      await page.waitForTimeout(800)
    }

    // 继续加载**不能**把用户眼前的收起预览重新铺开(之前正是它导致「收起失败」)。
    await expect(page.getByTestId('media-folder-row').first()).toBeVisible()
    await expect(page.getByTestId('media-folder-row').first().getByTestId('media-folder-card')).toHaveCount(rowCount)

    // 主动展开后,新加载的项要能看到。
    await page.locator('.mgroup__chip', { hasText: '展开全部' }).first().click()
    await expect
      .poll(async () => page.getByTestId('media-folder-card').count(), { timeout: 6000 })
      .toBeGreaterThan(rowCount)
  })

  // 2a + 2b + 2c
  test('合集:行勾选框 hover 才显示,视图切换是纯图标按钮', async ({ page }) => {
    await page.route('**/api/collections/entries*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          id: 'c1',
          name: '测试合集',
          entries: [
            {
              vpath: '/lib1/第01集.mp4',
              name: '第01集.mp4',
              isDir: false,
              size: 1024,
              modTime: 1707000000,
              kind: 'video',
              libId: 'lib1',
              missing: false,
            },
          ],
        }),
      }),
    )
    await page.route('**/api/collections/media*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: '[]' }),
    )
    await page.goto('/#/combo?kind=collection&id=c1&name=测试合集')

    const row = page.getByTestId('combo-entry').first()
    await expect(row).toBeVisible()
    const check = row.locator('.crow__check')
    await expect(check).toBeHidden()
    await row.hover()
    await expect(check).toBeVisible()

    const listBtn = page.getByTestId('combo-list')
    const gridBtn = page.getByTestId('combo-grid')
    await expect(listBtn).toBeVisible()
    expect((await listBtn.textContent())!.trim()).toBe('')
    expect(await listBtn.locator('svg').count()).toBe(1)
    expect(await listBtn.getAttribute('aria-label')).toBe('列表视图')
    expect(await gridBtn.locator('svg').count()).toBe(1)
    expect(await gridBtn.getAttribute('aria-label')).toBe('网格视图')
  })

  // 2d:封面自包含(截图6 文字撑破卡片的兜底)
  test('聚合卡片:封面 overflow hidden 且缩略图 object-fit cover', async ({ page }) => {
    await page.goto('/#/browse?scope=collections')
    const cover = page.getByTestId('agg-cover').first()
    await expect(cover).toBeVisible()
    const metrics = await cover.evaluate((el) => {
      const img = el.querySelector('img')
      return {
        overflow: getComputedStyle(el).overflow,
        fit: img ? getComputedStyle(img).objectFit : 'cover',
      }
    })
    expect(metrics.overflow).toBe('hidden')
    expect(metrics.fit).toBe('cover')
  })
})
