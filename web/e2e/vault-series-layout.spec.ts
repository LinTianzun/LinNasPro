// 保险箱「我的系列」回归:解锁即加载、网格/列表真的切换、文件夹可移出系列、删除后列表即时刷新、折叠侧栏仍能看到容量。
// 这些点以前都是「看着没反应」类问题,用状态化 mock 覆盖,避免只断言静态 DOM。
import { test, expect } from './fixtures'

type Row = { name: string; path: string; size: number; modTime: number; isDir: boolean }

let paths: string[] = []
let tree: Record<string, Row[]> = {}

function reset() {
  paths = ['/剧集A/', '/big1.bin']
  tree = {
    '': [
      { name: '剧集A', path: '剧集A', size: 0, modTime: 1735689600, isDir: true },
      { name: 'big1.bin', path: 'big1.bin', size: 400000, modTime: 1735689600, isDir: false },
    ],
    '/剧集A': [
      { name: 'a1.mp4', path: '剧集A/a1.mp4', size: 1000, modTime: 1735689600, isDir: false },
      { name: 'a2.mp4', path: '剧集A/a2.mp4', size: 2000, modTime: 1735689600, isDir: false },
    ],
  }
}

const seriesItem = () => ({
  id: 's1',
  name: '春节全家福',
  paths,
  createdAt: 1735689600,
  updatedAt: 1735689600,
  cover: '',
  color: '',
})

async function boot(page: import('@playwright/test').Page, setupMock: (p: any, o?: any) => Promise<void>) {
  reset()
  await setupMock(page, { scenario: 'normal-user' })
  await page.route('**/api/vault/ls*', async (r) => {
    const u = new URL(r.request().url())
    const p = u.searchParams.get('path') ?? ''
    await r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(tree[p] ?? tree[`/${p}`] ?? []) })
  })
  await page.route('**/api/vault/series/entries/remove', async (r) => {
    const body = r.request().postDataJSON() as { paths: string[] }
    paths = paths.filter((p) => !body.paths.includes(p))
    await r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(seriesItem()) })
  })
  await page.route('**/api/vault/delete', async (r) => {
    const body = r.request().postDataJSON() as { path: string }
    const rel = body.path.replace(/^\/+/, '')
    tree[''] = tree[''].filter((e) => e.name !== rel)
    await r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true }) })
  })
  await page.route('**/api/vault/series', async (r) => {
    const body = r.request().method() === 'GET' ? { items: [seriesItem()] } : seriesItem()
    await r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
  await page.goto('/')
  await page.getByPlaceholder('输入用户名').fill('admin')
  await page.getByPlaceholder('输入密码').fill('admin')
  await page.getByRole('button', { name: /登\s*录/ }).click()
  await page.goto('/#/vault')
  await page.getByLabel('保险箱密码').fill('test-password-123')
  await page.getByRole('button', { name: '解锁' }).click()
  await expect(page.locator('.vrow').first()).toBeVisible()
}

test.describe('保险箱:我的系列', () => {
  test('解锁后系列列表直接可见,网格/列表列数确实不同', async ({ page, setupMock }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await boot(page, setupMock)

    // 底部统计行要贴在内容区底部,不能紧贴最后一个卡片(用户反馈线条压着卡片)。
    // 内容少时留白由 flex 列 + margin-top:auto 撑开,所以与卡片底部应有明显距离。
    await page.locator('[data-testid="vault-view-grid"]').click()
    await expect(page.locator('.vcard').first()).toBeVisible()
    const lastCard = await page.locator('.vcard').last().boundingBox()
    const statsBox = await page.locator('.vault__stats').boundingBox()
    expect(lastCard).not.toBeNull()
    expect(statsBox).not.toBeNull()
    expect(statsBox!.y - (lastCard!.y + lastCard!.height)).toBeGreaterThan(120)
    await page.locator('[data-testid="vault-view-list"]').click()

    // 侧栏「我的系列」与「我的合集」同层级:只留一个入口,不把系列名摊在侧栏里。
    await expect(page.locator('.vsr')).not.toContainText('春节全家福')
    await expect(page.locator('[data-testid="vault-scope-series"]')).toHaveCount(1)

    await page.locator('[data-testid="vault-scope-series"]').click()
    // 以前 loadSeries 只在 onMounted 调,解锁后系列永远是空的 —— 切网格/列表看着就是「点了没反应」
    await expect(page.locator('[data-testid="series-item"]')).toHaveCount(1)
    await expect(page.getByTestId('series-item')).toContainText('春节全家福')

    const cols = () => page.locator('[data-testid="series-list"]').evaluate((el) => getComputedStyle(el).gridTemplateColumns.split(' ').length)
    await page.locator('[data-testid="vault-view-grid"]').click()
    await page.waitForTimeout(200)
    const grid = await cols()
    await page.locator('[data-testid="vault-view-list"]').click()
    await page.waitForTimeout(200)
    const list = await cols()
    expect(grid).toBeGreaterThan(1)
    expect(list).toBe(1)

    // 系列内分类改为分段胶囊 + 数量徽标,且 CSS 必须真的落进 scoped style。
    await page.locator('[data-testid="series-item"]').first().click()
    const allChip = page.getByTestId('series-kind-all')
    await expect(allChip.locator('.vkind__n')).toBeVisible()
    const chipBg = await allChip.evaluate((el) => getComputedStyle(el).backgroundColor)
    expect(chipBg).not.toBe('rgba(0, 0, 0, 0)')
  })

  test('系列内的文件夹可以移出系列,其余条目保留', async ({ page, setupMock }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await boot(page, setupMock)
    await page.locator('[data-testid="vault-scope-series"]').click()
    await page.locator('[data-testid="vault-view-list"]').click()
    await page.locator('[data-testid="series-item"]').first().click()
    await expect(page.locator('.vrow', { hasText: '剧集A' })).toBeVisible()

    await page.locator('.vrow', { hasText: '剧集A' }).locator('.vrow__more').click()
    await page.locator('[data-testid="series-menu-remove"]').click()
    await expect(page.locator('.vrow', { hasText: '剧集A' })).toHaveCount(0)
    await expect(page.locator('.vrow', { hasText: 'big1.bin' })).toBeVisible()
    expect(paths).toEqual(['/big1.bin'])
  })

  test('删除文件后列表立即刷新,同一条系列记录一起摘掉', async ({ page, setupMock }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await boot(page, setupMock)
    await page.locator('[data-testid="vault-scope-series"]').click()
    await page.locator('[data-testid="vault-view-list"]').click()
    await page.locator('[data-testid="series-item"]').first().click()
    await page.locator('.vrow', { hasText: '剧集A' }).locator('.vrow__more').click()
    await page.locator('[data-testid="series-menu-remove"]').click()
    await expect(page.locator('.vrow', { hasText: 'big1.bin' })).toBeVisible()

    await page.locator('.vrow').first().locator('.vrow__more').click()
    await page.locator('.vault__menu-item--danger').click()
    await page.getByRole('button', { name: '删除', exact: true }).last().click()
    // 不刷新页面:行应当消失(以前会留在原地,只有整页重载才变化)
    await expect(page.locator('.vrow')).toHaveCount(0)
    await expect(page.getByText('这个系列还是空的')).toBeVisible()
  })

  test('系列卡片有勾选框:勾选才出现系列批量条,点卡片本体仍进入系列;面包屑能退回目录浏览', async ({ page, setupMock }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await boot(page, setupMock)
    await page.locator('[data-testid="vault-scope-series"]').click()
    await expect(page.locator('[data-testid="series-item"]')).toHaveCount(1)

    // 勾选框存在;点它只切换选择,不进入系列
    const toggle = page.getByTestId('series-toggle-select')
    await expect(toggle).toHaveCount(1)
    await toggle.click()
    await expect(page.getByTestId('selbar')).toContainText('已选 1/1')
    await expect(page.getByTestId('series-head')).toHaveCount(0)

    // 系列批量条同样是悬浮胶囊、浮在统计行上方(同一时刻只有一条 .selbar)
    await expect(page.locator('[data-testid="selbar"]')).toHaveCount(1)
    expect(await page.getByTestId('selbar').evaluate((el) => getComputedStyle(el).position)).toBe('fixed')
    const barBox = (await page.getByTestId('selbar').boundingBox())!
    const statsBox = (await page.locator('.vault__stats').boundingBox())!
    const gap = statsBox.y - (barBox.y + barBox.height)
    expect(gap).toBeGreaterThanOrEqual(6)
    expect(gap).toBeLessThanOrEqual(12)

    // 取消后批量条消失
    await page.getByTestId('selbar-clear').click()
    await expect(page.getByTestId('selbar')).toHaveCount(0)

    // 点卡片本体仍然进入系列(勾选框不能把进入系列的行为吃掉)
    await page.locator('[data-testid="series-item"]').first().click()
    await expect(page.getByTestId('series-head')).toBeVisible()

    // 系列内点面包屑「保险箱」= 回到目录浏览。以前只改 path 不退出 scope,视图毫无变化。
    await page.getByTestId('breadcrumb').getByRole('button', { name: '保险箱' }).click()
    await expect(page.getByTestId('dir-back')).toBeVisible()
    await expect(page.getByTestId('series-head')).toHaveCount(0)
    await expect(page.locator('.vrow', { hasText: 'big1.bin' })).toBeVisible()
  })

  test('侧栏折叠后仍可见存储占用,悬浮有完整提示', async ({ page, setupMock }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await boot(page, setupMock)
    await page.locator('.topbar__collapse').click()
    await expect(page.locator('.shell--nav-collapsed')).toHaveCount(1)
    await expect(page.locator('.sidenav__mini-pct')).toBeVisible()
    await expect(page.locator('.sidenav__mini-pct')).toHaveText(/%/)

    await page.locator('.sidenav__item').nth(1).hover()
    await expect(page.locator('.sidenav__tip')).toBeVisible()
  })
})
