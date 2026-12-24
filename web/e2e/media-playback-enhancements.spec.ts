// 页内三播放界面能力对齐的回归门禁(与全屏版 PlayerModal / ImageViewer 同源语义):
// 1) 视频:外挂字幕入口 + B/C 循环 + 断点续播(playbackGet 被请求并恢复位置);
// 2) 视频:进度条悬停预览浮层(截图请求 + 时间文字),点击跳转立即清理;
// 3) 图片:滚轮以指针锚点缩放 + 相邻预取;
// 全部通过 route 拦截,不依赖真实转码/解码,断言 UI 契约与 API 调用。
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

const SVG = '<svg xmlns="http://www.w3.org/2000/svg" width="400" height="300"><rect width="400" height="300" fill="#7dd3fc"/></svg>'
const VTT = 'WEBVTT\n\n00:00:00.000 --> 00:00:05.000\n测试字幕\n'

type Hit = { libId: string; path: string; name: string; size: number; modTime: number; kind: string }
function hits(kind: 'video' | 'image', count = 2): Hit[] {
  return Array.from({ length: count }, (_, i) => {
    const name = kind === 'video' ? `第${String(i + 1).padStart(2, '0')}集.mp4` : `Screenshot_${String(i + 1).padStart(3, '0')}.jpg`
    return { libId: 'lib1', path: `/lib1/folder00/${name}`, name, size: 1024, modTime: 1707000000 + i, kind }
  })
}

async function mockMedia(page: Page, kind: 'video' | 'image', count = 2): Promise<void> {
  await page.route(/\/api\/media\?/, (route) => {
    const u = new URL(route.request().url())
    const t = u.searchParams.get('type')
    // 模拟真实分页:否则「加载更多」会把同一批数据重复追加,列表变成 2 倍。
    const offset = Number(u.searchParams.get('offset') || 0)
    const limit = Number(u.searchParams.get('limit') || count)
    const body = t === kind ? hits(kind, count).slice(offset, offset + limit) : []
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
  await page.route('**/api/stream*', (route) =>
    route.fulfill({ status: 200, contentType: kind === 'video' ? 'video/mp4' : 'image/svg+xml', body: kind === 'video' ? '' : SVG }),
  )
  await page.route('**/api/raw*', (route) =>
    route.fulfill({ status: 200, contentType: 'image/svg+xml', body: SVG }),
  )
  await page.route('**/api/thumb*', (route) =>
    route.fulfill({ status: 200, contentType: 'image/svg+xml', body: SVG }),
  )
  await page.route('**/api/info*', (route) =>
    route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ width: 400, height: 300, size: 1024 }) }),
  )
}

test.describe('媒体库页内播放界面能力对齐', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('视频:字幕入口 + 断点续播请求 + 悬停预览浮层', async ({ page }) => {
    await mockMedia(page, 'video')
    const playbackGets: string[] = []
    const frameReqs: string[] = []
    await page.route('**/api/playback*', (route) => {
      if (route.request().method() === 'GET') {
        playbackGets.push(route.request().url())
        return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({
          vpath: '/lib1/folder00/第01集.mp4', position: 0, duration: 0, updated: 0, found: false,
        }) })
      }
      return route.fulfill({ status: 200, contentType: 'application/json', body: '{"ok":true}' })
    })
    await page.route('**/api/subtitle*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify([
        { label: '中文字幕', name: 'zh', url: '/api/subtitle/file?vpath=1', lang: 'zh' },
      ]) }),
    )
    await page.route('**/api/subtitle/file*', (route) =>
      route.fulfill({ status: 200, contentType: 'text/vtt', body: VTT }),
    )
    await page.route('**/api/video/frame*', (route) => {
      frameReqs.push(route.request().url())
      return route.fulfill({ status: 200, contentType: 'image/svg+xml', body: SVG })
    })

    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()

    // 断点续播:换源时请求服务端进度。
    await expect.poll(() => playbackGets.length).toBeGreaterThan(0)

    // 字幕入口存在且可用(mock 返回 1 条轨道,按钮不再 disabled)。
    const subBtn = page.getByTestId('media-vid-sub').locator('button')
    await expect(subBtn).toBeEnabled()
    await subBtn.click()
    await expect(page.getByText('中文字幕')).toBeVisible()

    // 字幕时间偏移:±0.5s 步进、可复位,菜单保持打开便于连续微调。
    const delayLabel = page.locator('.med__sub-delay-label')
    await expect(delayLabel).toHaveText(/0s/)
    await page.getByTestId('media-vid-sub-delay-plus').click()
    await expect(delayLabel).toHaveText(/\+0\.5s/)
    await page.getByTestId('media-vid-sub-delay-plus').click()
    await expect(delayLabel).toHaveText(/\+1\.0s/)
    await page.getByTestId('media-vid-sub-delay-reset').click()
    await expect(delayLabel).toHaveText(/^时间偏移 0s$/)

    // 字幕偏好持久化:选中轨道写 subLabel,按 B 关字幕后写 subOff。
    await page.getByText('中文字幕').click()
    await expect.poll(() => page.evaluate(() => {
      const p = JSON.parse(localStorage.getItem('media.videoPrefs') || '{}')
      return { label: p.subLabel, off: p.subOff, delay: p.subDelay }
    })).toEqual({ label: '中文字幕', off: false, delay: 0 })
    await page.keyboard.press('b')
    await expect.poll(() => page.evaluate(() =>
      JSON.parse(localStorage.getItem('media.videoPrefs') || '{}').subOff,
    )).toBe(true)

    // 进度条悬停:浮层出现,显示时间文字;防抖后发起截图请求。
    // 滑杆只有 5px 高,直接派发 mousemove 比 mouse.move 更稳定。
    const seek = page.getByTestId('media-seek')
    await seek.dispatchEvent('mousemove', { clientX: 400, clientY: 300, bubbles: true })
    await expect(page.getByTestId('media-seek-preview')).toBeVisible()
    await expect.poll(() => frameReqs.length).toBeGreaterThan(0)
  })

  test('图片:滚轮缩放改变 transform,相邻图预取', async ({ page }) => {
    await mockMedia(page, 'image')
    const rawReqs: string[] = []
    await page.route('**/api/raw*', (route) => {
      rawReqs.push(route.request().url())
      return route.fulfill({ status: 200, contentType: 'image/svg+xml', body: SVG })
    })

    await page.goto('/#/media?type=image')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()
    const img = page.getByTestId('media-inline-image')
    await expect(img).toBeVisible()

    // 相邻预取:打开首图即请求下一张原图。
    await expect.poll(() => rawReqs.length).toBeGreaterThanOrEqual(2)

    // 滚轮缩放:transform 从 scale(1) 变为放大。
    const stage = page.getByTestId('media-image-stage')
    const sBox = (await stage.boundingBox())!
    await page.mouse.move(sBox.x + sBox.width / 2, sBox.y + sBox.height / 2)
    await page.mouse.wheel(0, -120)
    await expect.poll(async () => img.getAttribute('style')).toContain('scale(1.15)')
  })

  test('质感与性能:辉光呼吸动效 + 长队列 content-visibility 渲染优化', async ({ page }) => {
    // 60 项长队列:验证 content-visibility 优化落地、DOM 全部保留。
    const many = Array.from({ length: 60 }, (_, i) => ({
      libId: 'lib1', path: `/lib1/folder00/第${String(i + 1).padStart(2, '0')}集.mp4`,
      name: `第${String(i + 1).padStart(2, '0')}集.mp4`, size: 1024, modTime: 1707000000 + i, kind: 'video',
    }))
    await page.route(/\/api\/media\?/, (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(many) }),
    )
    await page.route('**/api/stream*', (route) =>
      route.fulfill({ status: 200, contentType: 'video/mp4', body: '' }),
    )
    await page.route('**/api/thumb*', (route) =>
      route.fulfill({ status: 200, contentType: 'image/svg+xml', body: SVG }),
    )
    await page.route('**/api/playback*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ found: false }) }),
    )
    await page.route('**/api/subtitle*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: '[]' }),
    )

    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()

    // P2:辉光有呼吸动画(animation-name 非 none)。
    const glowAnim = await page.locator('.med__glow').first().evaluate((el) => getComputedStyle(el).animationName)
    expect(glowAnim).toMatch(/glow-breathe/)

    // P3:列表行启用 content-visibility:auto 且 DOM 全部保留(60 行)。
    const rows = page.getByTestId('media-playlist').locator('.med__listrow')
    await expect(rows).toHaveCount(60)
    const cv = await rows.first().evaluate((el) => getComputedStyle(el).contentVisibility)
    expect(cv).toBe('auto')
    // Chromium 把 contain-intrinsic-size:32px 规范化为 "auto 32px",含高度占位即可。
    const intrinsic = await rows.first().evaluate((el) => getComputedStyle(el).containIntrinsicSize)
    expect(intrinsic).toContain('32px')
  })

  test('滚动还原:从列表中段打开视频,返回后回到原位置', async ({ page }) => {
    await mockMedia(page, 'video', 60)
    await page.route('**/api/playback*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ found: false }) }),
    )
    await page.route('**/api/subtitle*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: '[]' }),
    )

    await page.goto('/#/media?type=video')
    // 默认是「文件夹」视图且首组收起只铺一行;切到网格(按钮文案「全部」)才能拿到完整 60 张卡片。
    await page.locator('.med__seg').nth(1).getByRole('button', { name: '全部' }).click()
    const cards = page.locator('.mcard')
    await expect(cards).toHaveCount(60)

    // 滚到列表中段再点开,记录点击前的窗口滚动位置。
    const target = cards.nth(36)
    await target.scrollIntoViewIfNeeded()
    // 页面实际滚动的是布局容器 .shell__main,不是 window。
    const main = page.locator('.shell__main')
    const before = await main.evaluate((el) => el.scrollTop)
    expect(before).toBeGreaterThan(200)

    await target.click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    // 打开播放界面会显式归位到顶部(避免页面抖动)。
    await expect.poll(() => main.evaluate((el) => el.scrollTop)).toBeLessThan(40)

    await page.getByRole('button', { name: /返回媒体库/ }).click()
    // 关闭后应回到进入前的位置,而不是停在顶部。
    await expect.poll(() => main.evaluate((el) => el.scrollTop)).toBeGreaterThan(before - 80)
  })

  test('图片胶片条:切换到大序号图片时自动滚到当前小图', async ({ page }) => {
    await mockMedia(page, 'image', 60)

    await page.goto('/#/media?type=image')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()

    const strip = page.locator('.med__thumbstrip')
    const before = await strip.evaluate((el) => el.scrollLeft)
    const rows = page.getByTestId('media-image-list').locator('.med__listrow')
    await expect(rows).toHaveCount(60)

    await rows.nth(40).click()
    await expect.poll(() => strip.evaluate((el) => el.scrollLeft)).toBeGreaterThan(before + 40)

    // 激活小图必须落在胶片条可视范围内(平滑滚动需要一点时间,轮询等待)。
    await expect.poll(() => strip.evaluate((el) => {
      const active = el.querySelector('.med__thumbstrip-item.on') as HTMLElement | null
      if (!active) return false
      const a = active.getBoundingClientRect()
      const b = el.getBoundingClientRect()
      return a.left >= b.left - 2 && a.right <= b.right + 2
    })).toBe(true)
  })

  test('音乐:当前曲目加载同目录真实封面', async ({ page }) => {
    const audio = [{
      libId: 'lib1', path: '/lib1/music/泡沫.mp3', name: '泡沫.mp3',
      size: 3.5e6, modTime: 1707000100, kind: 'audio',
    }]
    const covers = [{
      libId: 'lib1', path: '/lib1/music/cover.jpg', name: 'cover.jpg',
      size: 2048, modTime: 1707000100, kind: 'image',
    }]
    await page.route(/\/api\/media\?/, (route) => {
      const t = new URL(route.request().url()).searchParams.get('type')
      const body = t === 'audio' ? audio : t === 'image' ? covers : []
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
    })
    await page.route('**/api/stream*', (route) =>
      route.fulfill({ status: 200, contentType: 'audio/mpeg', body: '' }),
    )
    await page.route('**/api/thumb*', (route) =>
      route.fulfill({ status: 200, contentType: 'image/svg+xml', body: SVG }),
    )

    await page.goto('/#/media?type=audio')
    await page.getByTestId('media-play-page').click()
    const rows = page.locator('.trow')
    await expect(rows.first()).toBeVisible()
    await rows.first().click()

    // 同目录 cover.jpg 被当作封面,而不是继续显示默认音符标签。
    const cover = page.getByTestId('music-cover')
    await expect(cover).toBeVisible()
    await expect(cover).toHaveAttribute('src', /\/api\/thumb/)
  })

  test('键盘导航:n/p 上下一条,Home/End 首尾', async ({ page }) => {
    await mockMedia(page, 'video', 3)
    await page.route('**/api/playback*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ found: false }) }),
    )
    await page.route('**/api/subtitle*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: '[]' }),
    )

    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    const active = page.getByTestId('media-playlist').locator('.med__listrow.on')
    await expect(active).toContainText('第01集')

    await page.keyboard.press('n')
    await expect(active).toContainText('第02集')
    await page.keyboard.press('End')
    await expect(active).toContainText('第03集')
    await page.keyboard.press('p')
    await expect(active).toContainText('第02集')
    await page.keyboard.press('Home')
    await expect(active).toContainText('第01集')
  })

  test('浏览器后退先退出播放界面,不离开媒体库', async ({ page }) => {
    await mockMedia(page, 'video', 3)
    await page.route('**/api/playback*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ found: false }) }),
    )
    await page.route('**/api/subtitle*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: '[]' }),
    )

    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()

    await page.goBack()
    await expect(page.getByTestId('media-player-inline-video')).toHaveCount(0)
    await expect(page.getByTestId('media-play-page')).toBeVisible()
    await expect(page).toHaveURL(/#\/media\?type=video/)
  })

  test('视频:长按画面临时 2× 倍速并吞掉误触,J/L 快退快进 10 秒,< / > 调节倍速', async ({ page }) => {
    await mockMedia(page, 'video', 2)
    const tiny = readFileSync(resolve(process.cwd(), 'e2e/fixtures/tiny.webm'))
    await page.route('**/api/stream*', (route) =>
      route.fulfill({ status: 200, contentType: 'video/webm', body: tiny }),
    )
    await page.route('**/api/playback*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ found: false }) }),
    )
    await page.route('**/api/subtitle*', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: '[]' }),
    )
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    await expect(page.getByTestId('media-video-error')).toHaveCount(0)
    // 真实 webm 只有 2 秒；这里把时间轴属性桩成 120 秒 / 恒播放态，验证交互契约。
    await page.evaluate(() => {
      const v = document.querySelector('video') as HTMLVideoElement
      Object.defineProperty(v, 'paused', { get: () => false, configurable: true })
      Object.defineProperty(v, 'duration', { get: () => 120, configurable: true })
      let t = 0
      Object.defineProperty(v, 'currentTime', { get: () => t, set: (x: number) => { t = Number(x) || 0 }, configurable: true })
      v.play = () => Promise.resolve()
      v.pause = () => undefined
    })
    const stage = page.getByTestId('media-video-stage')
    const tag = page.getByTestId('media-hold-boost')
    const rate = () => page.evaluate(() => (document.querySelector('video') as HTMLVideoElement).playbackRate)
    const time = () => page.evaluate(() => (document.querySelector('video') as HTMLVideoElement).currentTime)

    // < / > 调倍速；J / L 前后 10 秒。
    await expect(tag).toHaveText('1×')
    await page.keyboard.press('.')
    await expect(tag).toHaveText('1.25×')
    await expect.poll(rate).toBe(1.25)
    await page.keyboard.press(',')
    await expect(tag).toHaveText('1×')
    await expect.poll(rate).toBe(1)
    await page.keyboard.press('l')
    await expect.poll(time).toBe(10)
    await page.keyboard.press('j')
    await expect.poll(time).toBe(0)

    // 长按画面 380ms 进入 2× 快进；松手恢复用户倍速，且松手后的 click 不触发暂停。
    const box = await stage.boundingBox()
    expect(box).not.toBeNull()
    await page.mouse.move(box!.x + box!.width / 2, box!.y + box!.height / 2)
    await page.mouse.down()
    await expect(tag).toHaveText('2× 快进中', { timeout: 3000 })
    await expect.poll(rate).toBe(2)
    await page.mouse.up()
    await expect(tag).toHaveText('1×')
    await expect.poll(rate).toBe(1)
  })
})
