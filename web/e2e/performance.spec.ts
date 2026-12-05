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

  await page.locator('.browse__main').evaluate((el) => {
    el.scrollTop = el.scrollHeight
  })
  await expect(page.getByTestId('file-card').filter({ hasText: '测试文件-399.txt' })).toBeVisible()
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
