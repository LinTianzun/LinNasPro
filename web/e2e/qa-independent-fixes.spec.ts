// QA 独立复验(严过关):不复用工程师的 media-view-fixes.spec.ts。
// 目标:用真实可解码的媒体 + 几何断言,证明「画面出来了 / 卡片没变大 / 继续加载没断」,
// 而不是靠断言硬凑。每项都设计成源码回归后必然失败。
import { resolve } from 'node:path'
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

/** 1 帧 320×180 testsrc2 图案 MP4(ffmpeg 生成后 base64 内联,测试自包含、无外部资产依赖)。 */
const TINY_MP4 = Buffer.from(
  'AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAAAIZnJlZQAACoZtZGF0AAACrQYF//+p3EXpvebZSLeWLNgg2SPu73gyNjQgLSBjb3JlIDE2NCByMzE3MiBjMWM5OTMxIC0gSC4yNjQvTVBFRy00IEFWQyBjb2RlYyAtIENvcHlsZWZ0IDIwMDMtMjAyMyAtIGh0dHA6Ly93d3cudmlkZW9sYW4ub3JnL3gyNjQuaHRtbCAtIG9wdGlvbnM6IGNhYmFjPTEgcmVmPTMgZGVibG9jaz0xOjA6MCBhbmFseXNlPTB4MzoweDExMyBtZT1oZXggc3VibWU9NyBwc3k9MSBwc3lfcmQ9MS4wMDowLjAwIG1peGVkX3JlZj0xIG1lX3JhbmdlPTE2IGNocm9tYV9tZT0xIHRyZWxsaXM9MSA4eDhkY3Q9MSBjcW09MCBkZWFkem9uZT0yMSwxMSBmYXN0X3Bza2lwPTEgY2hyb21hX3FwX29mZnNldD0tMiB0aHJlYWRzPTYgbG9va2FoZWFkX3RocmVhZHM9MSBzbGljZWRfdGhyZWFkcz0wIG5yPTAgZGVjaW1hdGU9MSBpbnRlcmxhY2VkPTAgYmx1cmF5X2NvbXBhdD0wIGNvbnN0cmFpbmVkX2ludHJhPTAgYmZyYW1lcz0zIGJfcHlyYW1pZD0yIGJfYWRhcHQ9MSBiX2JpYXM9MCBkaXJlY3Q9MSB3ZWlnaHRiPTEgb3Blbl9nb3A9MCB3ZWlnaHRwPTIga2V5aW50PTI1MCBrZXlpbnRfbWluPTEgc2NlbmVjdXQ9NDAgaW50cmFfcmVmcmVzaD0wIHJjX2xvb2thaGVhZD00MCByYz1jcmYgbWJ0cmVlPTEgY3JmPTQwLjAgcWNvbXA9MC42MCBxcG1pbj0wIHFwbWF4PTY5IHFwc3RlcD00IGlwX3JhdGlvPTEuNDAgYXE9MToxLjAwAIAAAAfJZYiEA//TNNV11cVLRMxGwdwtaep6VOc/0MNmSE5O37/7D3oIDM2CebzT4KpgVEOWjn+BxH/DQL8rlVvBStjYGOwfDxE5k3377/5OIuZXyCgCVwS20xKQt1UepzLB0SB+0MxGAf1gVLdrwRJMnVVzGEEy17T0EFaSYNnSwNEW2MCOPWzX1ELN29QwKQdIB9Y4a4ec3DJ5S7FmOCEj2xvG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',
  'base64',
)
/** 1×1 透明 PNG:只用于让缩略图进入 loaded 态。 */
const PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8/x8AAwMCAO+/l9wAAAABJRU5ErkJggg==',
  'base64',
)
/** 400×300 原图,右下角留透明区:透明处应露出 <img> 棋盘格,其余被图片主体盖住。 */
const TRANSPARENT_SVG = `<svg xmlns="http://www.w3.org/2000/svg" width="400" height="300"><rect width="200" height="300" fill="#2563eb"/><rect x="200" width="200" height="150" fill="#f59e0b"/></svg>`

type Hit = {
  libId: string
  path: string
  name: string
  size: number
  modTime: number
  kind: string
}

function hits(kind: 'video' | 'image', count: number, folders = 1): Hit[] {
  return Array.from({ length: count }, (_, i) => {
    const folder = `folder${String(i % folders).padStart(2, '0')}`
    const name =
      kind === 'video'
        ? `第${String(i + 1).padStart(3, '0')}集.mp4`
        : `Screenshot_${String(i + 1).padStart(3, '0')}.png`
    return {
      libId: 'lib1',
      path: `/lib1/${folder}/${name}`,
      name,
      size: 1024 * 1024,
      modTime: 1707000000 + i,
      kind,
    }
  })
}

async function mockMedia(page: Page, kind: 'video' | 'image', count: number, folders = 1): Promise<void> {
  await page.route(/\/api\/media\?/, (route) => {
    const u = new URL(route.request().url())
    const t = u.searchParams.get('type')
    const offset = Number(u.searchParams.get('offset') || 0)
    const limit = Number(u.searchParams.get('limit') || count)
    const body = t === kind ? hits(kind, count, folders).slice(offset, offset + limit) : []
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
  await page.route('**/api/stream*', (route) =>
    route.fulfill({ status: 200, contentType: 'video/mp4', body: TINY_MP4 }),
  )
  await page.route('**/api/thumb*', (route) =>
    route.fulfill({ status: 200, contentType: 'image/png', body: PNG }),
  )
  await page.route('**/api/raw*', (route) =>
    route.fulfill({ status: 200, contentType: 'image/svg+xml', body: TRANSPARENT_SVG }),
  )
}

function comboEntryRoute(page: Page): Promise<void> {
  return page.route('**/api/collections/entries*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        id: 'c1',
        name: 'QA合集',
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
}

/** 按钮内不能有文本节点(纯 LnIcon),且保留无障碍名称与 title。 */
async function expectPureIconButton(page: Page, id: string, label: string): Promise<void> {
  const btn = page.getByTestId(id)
  await expect(btn).toBeVisible()
  const text = await btn.evaluate((el) =>
    Array.from(el.childNodes)
      .filter((n) => n.nodeType === Node.TEXT_NODE)
      .map((n) => (n.textContent || '').trim())
      .filter(Boolean),
  )
  expect(text, `${id} 不应有文字节点`).toEqual([])
  expect(await btn.evaluate((el) => el.querySelectorAll('svg').length)).toBe(1)
  expect(await btn.getAttribute('aria-label')).toBe(label)
  expect(await btn.getAttribute('title')).toBe(label)
}

test.describe('QA 独立复验:四个高风险点', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('视频:真实帧解码 + 舞台/画面几何重合 + 悬停控件不遮挡 + 标题紧凑单行', async ({ page }) => {
    await mockMedia(page, 'video', 4)
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()

    const stage = page.getByTestId('media-video-stage')
    const video = page.getByTestId('media-inline-video')
    await expect(stage).toBeVisible()
    await expect(video).toBeVisible()
    // 真解码:videoWidth 来自 MP4 头,证明浏览器拿到了可播放画面而非空壳。
    await expect.poll(() => video.evaluate((el) => (el as HTMLVideoElement).videoWidth)).toBe(320)
    const sBox = (await stage.boundingBox())!
    const vBox = (await video.boundingBox())!
    expect(sBox.width).toBeGreaterThan(200)
    expect(sBox.height).toBeGreaterThan(200)
    expect(vBox.width).toBeGreaterThan(200)
    expect(vBox.height).toBeGreaterThan(120)
    // 画面必须铺满舞台:视频盒子与舞台盒子四边重合(容差 24px)。
    expect(Math.abs(vBox.x - sBox.x)).toBeLessThan(24)
    expect(Math.abs(vBox.y - sBox.y)).toBeLessThan(24)
    expect(Math.abs(vBox.width - sBox.width)).toBeLessThan(24)
    expect(Math.abs(vBox.height - sBox.height)).toBeLessThan(24)
    const vCss = await video.evaluate((el) => {
      const c = getComputedStyle(el)
      return { position: c.position, fit: c.objectFit, w: c.width, h: c.height }
    })
    expect(vCss.position).toBe('absolute')
    expect(vCss.fit).toBe('contain')
    const stageCss = await stage.evaluate((el) => {
      const c = getComputedStyle(el)
      return { position: c.position, display: c.display }
    })
    expect(stageCss.position).toBe('relative')
    expect(stageCss.display).toBe('block')

    // 悬停控件是底部小胶囊,不是铺满舞台的遮罩。
    await stage.hover()
    const hover = page.getByTestId('media-hover-controls')
    await expect(hover).toBeVisible()
    const hBox = (await hover.boundingBox())!
    expect(hBox.width).toBeLessThan(sBox.width * 0.6)
    expect(hBox.height).toBeLessThan(80)
    expect((hBox.width * hBox.height) / (sBox.width * sBox.height)).toBeLessThan(0.2)

    // 标题 ≤20px 且单行;控制条单行 9 按钮(含新增字幕入口);旧 .med__volume 已移除。
    const titleSize = await page
      .locator('.med__play .med__name')
      .first()
      .evaluate((el) => parseFloat(getComputedStyle(el).fontSize))
    expect(titleSize).toBeLessThanOrEqual(20)
    const bar = page.getByTestId('media-video-controls')
    await expect(bar).toBeVisible()
    // 只数核心传输按钮(.med__ctl):画质/滤镜(LnBtn)不算入;菜单收起时正好 9 个。
    await expect(bar.locator('.med__ctl')).toHaveCount(9)
    await expect(page.locator('.med__controls')).toHaveCount(1)
    await expect(page.locator('.med__volume')).toHaveCount(0)
    const ys = await bar.locator('button').evaluateAll((els) => els.map((e) => e.getBoundingClientRect().y))
    expect(Math.max(...ys) - Math.min(...ys)).toBeLessThan(40)

    await page.screenshot({ path: resolve(process.cwd(), '../.probe/qa/video-stage.png') })
  })

  test('图片:舞台纯色 / 棋盘格只在 img / 原图完整且缩放旋转适应可用', async ({ page }) => {
    await mockMedia(page, 'image', 4)
    await page.goto('/#/media?type=image')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()

    const stage = page.getByTestId('media-image-stage')
    const img = page.getByTestId('media-inline-image')
    await expect(img).toBeVisible()
    await expect.poll(() => img.evaluate((el) => (el as HTMLImageElement).naturalWidth)).toBe(400)
    const stageBg = await stage.evaluate((el) => getComputedStyle(el).backgroundImage)
    expect(stageBg).toBe('none')
    const imgStyle = await img.evaluate((el) => {
      const c = getComputedStyle(el)
      return { bg: c.backgroundImage, fit: c.objectFit }
    })
    expect(imgStyle.bg).toContain('linear-gradient')
    expect(imgStyle.fit).toBe('contain')

    const sBox = (await stage.boundingBox())!
    const iBox = (await img.boundingBox())!
    expect(iBox.width).toBeGreaterThan(200)
    expect(iBox.height).toBeGreaterThan(100)
    // 400×300 原图未被裁切:显示比例保持 4:3,且完整落在舞台内。
    expect(iBox.width / iBox.height).toBeCloseTo(400 / 300, 1)
    expect(iBox.width).toBeLessThanOrEqual(sBox.width + 4)
    expect(iBox.height).toBeLessThanOrEqual(sBox.height + 4)

    await page.keyboard.press('+')
    expect(await img.getAttribute('style')).toContain('scale(1.2)')
    await page.keyboard.press('r')
    expect(await img.getAttribute('style')).toContain('rotate(90deg)')
    await page.keyboard.press('0')
    // transform 现含 translate 平移分量;复位后 scale/rotate/translate 都归位。
    const resetStyle = await img.getAttribute('style')
    expect(resetStyle).toContain('scale(1)')
    expect(resetStyle).toContain('rotate(0deg)')
    expect(resetStyle).toContain('translate(0px, 0px)')

    await page.screenshot({ path: resolve(process.cwd(), '../.probe/qa/image-stage.png') })
  })

  test('文件夹视图:收起预览卡片与全部网格卡片同宽,不是大卡', async ({ page }) => {
    // 宽屏是 flex:1 1 0 拉伸最明显的场景:宽屏下旧实现会把 5 张预览卡拉成 ~300px 大卡。
    await page.setViewportSize({ width: 1600, height: 900 })
    await mockMedia(page, 'image', 100, 3)
    await page.goto('/#/media?type=image')
    await expect(page.getByTestId('media-folder-group').first()).toBeVisible()
    const row = page.getByTestId('media-folder-row').first()
    await expect(row).toBeVisible()
    const card = row.getByTestId('media-folder-card').first()
    const folderBox = (await card.boundingBox())!
    expect(folderBox.width).toBeLessThan(280)

    await page.getByRole('button', { name: '全部', exact: true }).click()
    const gridCard = page.locator('.media__grid .mcard').first()
    await expect(gridCard).toBeVisible()
    const gridBox = (await gridCard.boundingBox())!
    expect(Math.abs(folderBox.width - gridBox.width)).toBeLessThan(40)
    expect(gridBox.width).toBeLessThan(280)
  })

  test('文件夹视图:继续加载后分组保持收起,展开可见新增项', async ({ page }) => {
    await mockMedia(page, 'image', 120, 2)
    await page.goto('/#/media?type=image')
    const groups = page.getByTestId('media-folder-group')
    const group = groups.first()
    await expect(page.getByTestId('media-folder-row').first()).toBeVisible()
    const before = await page.getByTestId('media-folder-card').count()
    const countBefore = await group.locator('.mgroup__count').innerText()
    expect(before).toBeGreaterThan(0)

    await page.getByRole('button', { name: '加载更多' }).click()
    // 数据确实追加进来了(分组计数变化),但用户看到的收起预览不会被自动撑开。
    await expect(group.locator('.mgroup__count')).not.toHaveText(countBefore)
    await expect(page.getByTestId('media-folder-row').first()).toBeVisible()
    expect(await page.getByTestId('media-folder-card').count()).toBe(before)

    // 手动展开后最后一张必须真的出现在 DOM 里(证明 slice 没有继续截掉新项)。
    for (const g of await groups.all()) {
      const expand = g.getByRole('button', { name: '展开全部' })
      if (await expand.count()) await expand.click()
    }
    await expect(page.getByText('Screenshot_120.png', { exact: true }).first()).toBeVisible()
  })

  test('合集:勾选框默认隐藏 / hover 显示 / 选中常显', async ({ page }) => {
    await comboEntryRoute(page)
    await page.goto('/#/combo?kind=collection&id=c1&name=QA合集')
    const row = page.getByTestId('combo-entry').first()
    await expect(row).toBeVisible()
    const check = row.locator('.crow__check')
    await expect(check).toBeHidden()
    await row.hover()
    await expect(check).toBeVisible()
    await row.locator('input[type=checkbox]').check()
    await page.mouse.move(2, 2)
    await expect(row).toHaveClass(/crow--sel/)
    await expect(check).toBeVisible()
  })

  test('回收站:勾选框未受合集 hover 改动影响,列表/网格都常显', async ({ page }) => {
    await page.goto('/#/browse?scope=trash')
    const check = page.getByTestId('trash-check').first()
    await expect(check).toBeVisible()
    expect(await check.evaluate((el) => getComputedStyle(el).visibility)).toBe('visible')
    await page.getByTestId('view-grid').click()
    await expect(page.locator('.trash__row').first()).toHaveAttribute('data-mode', 'grid')
    await expect(check).toBeVisible()
    expect(await check.evaluate((el) => getComputedStyle(el).visibility)).toBe('visible')
  })

  test('视图切换:合集页与 embedded 下钻均为纯图标,契约 id 保留', async ({ page }) => {
    await comboEntryRoute(page)
    await page.goto('/#/combo?kind=collection&id=c1&name=QA合集')
    await expect(page.getByTestId('combo-entry').first()).toBeVisible()
    await expectPureIconButton(page, 'combo-list', '列表视图')
    await expectPureIconButton(page, 'combo-grid', '网格视图')

    await page.route('**/api/favfolders*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          items: [{ id: 'ff9', name: 'QA收藏夹', createdAt: 1, updatedAt: 1, count: 1 }],
        }),
      }),
    )
    await page.route('**/api/favfolders/entries*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          id: 'ff9',
          name: 'QA收藏夹',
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
    await page.goto('/#/browse?scope=favorites')
    await page.getByTestId('favfolder-ff9').dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()
    await expectPureIconButton(page, 'view-list', '列表视图')
    await expectPureIconButton(page, 'view-grid', '网格视图')
  })
})
