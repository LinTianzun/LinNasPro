// E2E:大目录性能(#9 第一批)——虚拟滚动只渲染可视窗口、滚动到底能到末项。
// 全部 API 走 mock;这里把 /api/ls 覆盖成 400 条,验证窗口化渲染。
import { test, expect } from './fixtures'
import { setupDataMock, OVERVIEW } from './mock/data'
import { login } from './helpers'

/** 统一按仓库既有 mock 风格返回 JSON(fulfill 的 json 选项在当前 Playwright 版本下会抛错)。 */
const json = (route: any, body: unknown) =>
  route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })

const BIG_COUNT = 400
const BIG_ENTRIES = Array.from({ length: BIG_COUNT }, (_, i) => ({
  name: `测试文件-${String(i).padStart(3, '0')}.txt`,
  size: 1024 + i,
  isDir: false,
  mtime: 1_760_000_000_000,
}))

/** 覆盖 /api/ls:任何目录都返回 400 条,库信息按 vpath 推导(与 mock/data.ts 的写法一致)。 */
async function mockBigDir(page: any) {
  await page.route('**/api/ls*', async (route: any) => {
    const url = new URL(route.request().url())
    const vpath = url.searchParams.get('vpath') || '/lib1'
    const libId = vpath.split('/')[1] || 'lib1'
    const lib = OVERVIEW.libs.find((l) => l.id === libId) ?? OVERVIEW.libs[0]
    await json(route, {
      lib: { id: lib.id, name: lib.name, path: lib.path, readOnly: false },
      path: vpath,
      exists: true,
      entries: BIG_ENTRIES,
    })
  })
}

test('大目录:列表只渲染可视窗口,滚动到底能看到末项', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await mockBigDir(page)
  await login(page)
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('file-entry').first()).toBeVisible()

  // 窗口化:渲染条目远少于 400,但不至于只剩几条
  const rendered = await page.getByTestId('file-entry').count()
  expect(rendered).toBeLessThan(BIG_COUNT / 2)
  expect(rendered).toBeGreaterThan(8)
  // 不再有「加载更多」按钮(改由滚动驱动)
  await expect(page.getByText('加载更多')).toHaveCount(0)

  // 滚到底:末项进入 DOM 且可见
  await page.locator('.browse__main').evaluate((el) => {
    el.scrollTop = el.scrollHeight
  })
  await expect(page.getByTestId('file-entry').filter({ hasText: '测试文件-399.txt' })).toBeVisible()
  // 首项被移出 DOM(证明不是全量渲染)
  await expect(page.getByTestId('file-entry').filter({ hasText: '测试文件-000.txt' })).toHaveCount(0)

  // 键盘全选仍按全部条目算(窗口化不影响选择模型)
  await page.keyboard.press('Control+a')
  await expect(page.getByTestId('selbar')).toContainText('已选 400/400')
})

test('大目录:网格模式同样窗口化', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await mockBigDir(page)
  await login(page)
  await page.goto('/#/browse?lib=lib1')
  await page.getByTestId('view-grid').click()
  await expect(page.getByTestId('file-card').first()).toBeVisible()

  const rendered = await page.getByTestId('file-card').count()
  expect(rendered).toBeLessThan(BIG_COUNT / 2)
  expect(rendered).toBeGreaterThan(4)

  // 切视图后的 1.5s 内,「回到顶部」的恢复逻辑会把程序化改的 scrollTop 拉回去
  // (见 BrowseView 的 applyScrollRestore / onMainScroll)。真实用户滚轮会取消这次恢复,
  // 所以这里也用滚轮,既贴近真实操作,又不会和恢复逻辑打架。
  // 滚多远按真实可滚高度算:列数随视口变化,写死像素在窄屏(2 列)根本到不了底。
  const need = await page.locator('.browse__main').evaluate((el) => el.scrollHeight - el.clientHeight)
  await page.locator('.browse__main').hover()
  await page.mouse.wheel(0, need + 400)
  await expect(page.getByTestId('file-card').filter({ hasText: '测试文件-399.txt' })).toBeVisible()
})
test('滚动帧率:400 项列表连续滚动,平均帧耗时 < 40ms', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await mockBigDir(page)
  await login(page)
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('file-entry').first()).toBeVisible()

  // 真实 rAF 采样:连续滚动 800ms,统计平均与 p95 帧间隔(不是功能断言)。
  const stat = await page.evaluate(async () => {
    const host = document.querySelector('.browse__main') as HTMLElement | null
    if (!host) return { avg: 999, p95: 999, count: 0 }
    const frames: number[] = []
    let last = performance.now()
    const start = last
    await new Promise<void>((resolve) => {
      function step(now: number) {
        frames.push(now - last)
        last = now
        host!.scrollTop += 24
        if (now - start < 800) requestAnimationFrame(step)
        else resolve()
      }
      requestAnimationFrame(step)
    })
    const sorted = [...frames].sort((a, b) => a - b)
    return {
      avg: frames.reduce((a, b) => a + b, 0) / Math.max(1, frames.length),
      p95: sorted[Math.floor(sorted.length * 0.95)] ?? 999,
      count: frames.length,
    }
  })

  expect(stat.count).toBeGreaterThan(20)
  expect(stat.avg).toBeLessThan(40)
  expect(stat.p95).toBeLessThan(80)
})

test('响应式:375 / 768 / 1440 下媒体库无横向溢出', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await page.route(/\/api\/media\?/, (route) =>
    json(route, Array.from({ length: 24 }, (_, i) => ({
      libId: 'lib1', path: `/lib1/folder00/第${String(i + 1).padStart(2, '0')}集.mp4`,
      name: `第${String(i + 1).padStart(2, '0')}集.mp4`, size: 1024, modTime: 1707000000 + i, kind: 'video',
    }))),
  )
  await page.route('**/api/thumb*', (route) =>
    route.fulfill({ status: 200, contentType: 'image/svg+xml', body: '<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/>' }),
  )
  await login(page)

  for (const width of [375, 768, 1440]) {
    await page.setViewportSize({ width, height: 900 })
    await page.goto('/#/media?type=video')
    await expect(page.getByTestId('media-play-page')).toBeVisible()
    const overflow = await page.evaluate(
      () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
    )
    expect(overflow, `viewport ${width}px`).toBeLessThanOrEqual(1)
  }
})

test('主题对比度:默认深色与浅色主题的正文/辅助文字都达标', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await login(page)
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('file-entry').first()).toBeVisible()

  const measure = (theme: string) => page.evaluate((name) => {
    if (name) document.documentElement.dataset.theme = name
    else delete document.documentElement.dataset.theme
    const s = getComputedStyle(document.documentElement)
    const rgb = (raw: string) => {
      let hex = raw.trim().replace('#', '')
      if (hex.length === 3) hex = hex.split('').map((c) => c + c).join('')
      return [0, 2, 4].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255)
    }
    const lum = (c: number[]) =>
      c.map((v) => (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4))
        .reduce((a, v, i) => a + v * [0.2126, 0.7152, 0.0722][i], 0)
    const ratio = (fg: string, bg: string) => {
      const a = lum(rgb(fg))
      const b = lum(rgb(bg))
      return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05)
    }
    const ink = s.getPropertyValue('--l-ink')
    return {
      text: ratio(s.getPropertyValue('--l-text'), ink),
      dim: ratio(s.getPropertyValue('--l-text-dim'), ink),
    }
  }, theme)

  const dark = await measure('')
  expect(dark.text).toBeGreaterThanOrEqual(4.5)
  expect(dark.dim).toBeGreaterThanOrEqual(3)
  const light = await measure('cloud')
  expect(light.text).toBeGreaterThanOrEqual(4.5)
  expect(light.dim).toBeGreaterThanOrEqual(3)
})

test('超大目录:先取一页,「继续加载」把剩余条目取回后提示消失', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  const TOTAL = 2600
  const all = Array.from({ length: TOTAL }, (_, i) => ({
    name: `大目录-${String(i).padStart(4, '0')}.txt`,
    size: 64,
    isDir: false,
    modTime: 1_760_000_000,
  }))
  const requests: string[] = []
  await page.route('**/api/ls*', async (route: any) => {
    const url = new URL(route.request().url())
    const offset = Number(url.searchParams.get('offset') ?? '0')
    const limit = Number(url.searchParams.get('limit') ?? '0')
    requests.push(`${offset}/${limit}`)
    const slice = limit > 0 ? all.slice(offset, offset + limit) : all
    await json(route, {
      lib: { id: 'lib1', name: '家庭影音', path: 'D:\\Media', readOnly: false },
      path: '/lib1',
      exists: true,
      entries: slice,
      total: TOTAL,
      offset,
      limit,
    })
  })
  await login(page)
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('load-more')).toBeVisible()
  await expect(page.getByTestId('load-more')).toContainText('已加载 2000 / 2600 项')
  expect(requests[0]).toBe('0/2000')

  await page.getByTestId('load-more').getByRole('button', { name: '继续加载' }).click()
  await expect(page.getByTestId('load-more')).toHaveCount(0)
  expect(requests[1]).toBe('2000/2000')
})
