// 保险箱 P2 回归:服务端 flat 分页/筛选接入 + 多选批量工具条。
import { test, expect } from './fixtures'

const FLAT = [
  { name: 'a.mp4', path: 'a.mp4', size: 1000, modTime: 1735689600, isDir: false },
  { name: 'b.txt', path: 'b.txt', size: 20, modTime: 1735689600, isDir: false },
  { name: 'c.jpg', path: 'c.jpg', size: 30, modTime: 1735689600, isDir: false },
]

function kindOf(name: string): string {
  if (name.endsWith('.mp4')) return 'video'
  if (name.endsWith('.jpg')) return 'image'
  if (name.endsWith('.txt')) return 'doc'
  return 'other'
}

async function mockFlat(page: import('@playwright/test').Page) {
  await page.route('**/api/vault/flat*', async (r) => {
    const u = new URL(r.request().url())
    if (!u.pathname.startsWith('/api/')) {
      await r.continue()
      return
    }
    const kind = u.searchParams.get('kind') ?? ''
    const q = (u.searchParams.get('q') ?? '').toLowerCase()
    const offset = Number(u.searchParams.get('offset') ?? 0) || 0
    const limit = Number(u.searchParams.get('limit') ?? 0) || 0
    const rows = FLAT.filter((e) => (!kind || kindOf(e.name) === kind) && (!q || e.name.includes(q)))
    await r.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        items: limit ? rows.slice(offset, offset + limit) : [],
        total: rows.length,
        offset,
        limit,
        counts: {
          dirs: 0,
          files: FLAT.length,
          bytes: FLAT.reduce((n, e) => n + e.size, 0),
          kinds: { video: 1, image: 1, doc: 1 },
        },
      }),
    })
  })
}

test.describe('保险箱:全量清单与批量操作', () => {
  test('flat 接口驱动类型筛选,Ctrl 多选后出现批量工具条', async ({ page, setupMock }) => {
    // 1440×900 是主用分辨率,批量条的单行高度/不裁切都按这个尺寸验收。
    await page.setViewportSize({ width: 1440, height: 900 })
    await setupMock(page, { scenario: 'normal-user' })
    await mockFlat(page)

    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.goto('/#/vault')
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()
    await expect(page.locator('.vrow').first()).toBeVisible()

    await page.getByTestId('vault-scope-all').click()
    await expect(page.locator('.vrow')).toHaveCount(3)
    await expect(page.getByTestId('vault-scope-all')).toContainText('3')

    // 服务端按 kind 过滤:视频只剩 1 行
    await page.getByTestId('vault-scope-all').click()
    await page.locator('.vsr__item', { hasText: '视频' }).click()
    await expect(page.locator('.vrow')).toHaveCount(1)
    await expect(page.locator('.vrow')).toContainText('a.mp4')

    // 回到全量:勾选框直接点选两行(与「我的文件」一致,不必按 Ctrl)→ 底部批量条出现
    await page.getByTestId('vault-scope-all').click()
    await expect(page.locator('.vrow')).toHaveCount(3)

    // 用户反馈:普通单击只该定位(右侧详情 + 行高亮),不该顺手把该行塞进多选集、弹出批量条。
    await page.locator('.vrow', { hasText: 'b.txt' }).click()
    await expect(page.locator('.vrow--on')).toHaveCount(1)
    await expect(page.getByTestId('selbar')).toHaveCount(0)

    const checks = page.getByTestId('vault-toggle-select')
    await checks.nth(0).click()
    await checks.nth(1).click()
    await expect(page.getByTestId('selbar')).toContainText('已选 2/3')
    await expect(page.locator('.vrow--sel')).toHaveCount(2)

    // 批量条改回「我的文件」同款悬浮胶囊:fixed、右下不占内容、带拖动把手,
    // 精确浮在统计行上方(二者是视口/内容区两套坐标,必须量差值而不是凭感觉)。
    await expect(page.locator('[data-testid="selbar"]')).toHaveCount(1)
    expect(await page.getByTestId('selbar').evaluate((el) => getComputedStyle(el).position)).toBe('fixed')
    await expect(page.getByTestId('selbar-grip')).toBeVisible()
    const barBox = (await page.getByTestId('selbar').boundingBox())!
    const statsBox = (await page.locator('.vault__stats').boundingBox())!
    const footBox = (await page.locator('.vault__foot').boundingBox())!
    expect(barBox.y + barBox.height).toBeLessThanOrEqual(statsBox.y + 1)
    // 胶囊底边 ↔ 统计行上边框:6~12px
    const gap = statsBox.y - (barBox.y + barBox.height)
    expect(gap).toBeGreaterThanOrEqual(6)
    expect(gap).toBeLessThanOrEqual(12)

    // 胶囊而非全宽平条:width:max-content + 圆角 + 投影,宽度远小于视口。
    // 注意 1440 下内容列只有 ~570px,而七个带文字按钮的胶囊约 714px,
    // 所以这里跟「视口宽度」比,不能跟内容列宽度比(那在几何上做不到)。
    expect(barBox.width).toBeLessThan(page.viewportSize()!.width * 0.75)
    expect(await page.getByTestId('selbar').evaluate((el) => {
      const cs = getComputedStyle(el)
      return parseFloat(cs.borderTopLeftRadius) >= 8 && cs.boxShadow !== 'none'
    })).toBe(true)
    expect(footBox.height).toBeLessThan(30)

    // 7 个动作(6 个批量动作 + 取消)全在同一行,且都没被裁出视口
    const btns = page.locator('.selbar__actions .ln-btn')
    await expect(btns).toHaveCount(7)
    const vw = page.viewportSize()!.width
    const rects = await btns.evaluateAll((els) => els.map((el) => el.getBoundingClientRect()))
    for (const r of rects) expect(r.right).toBeLessThanOrEqual(vw)
    expect(new Set(rects.map((r) => Math.round(r.top))).size).toBe(1)
    const actionsOverflow = await page.locator('.selbar__actions')
      .evaluate((el) => el.scrollWidth - el.clientWidth)
    expect(actionsOverflow).toBeLessThanOrEqual(1)

    await page.getByTestId('vault-selbar-copy').click()
    await expect(page.getByText('复制到…')).toBeVisible()
    await page.getByRole('button', { name: '取消' }).last().click()

    await page.keyboard.press('Escape')
    await expect(page.getByTestId('selbar')).toHaveCount(0)
  })

  test('按大小排序 / 升降序切换 / 搜索清空后恢复全部条目', async ({ page, setupMock }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await setupMock(page, { scenario: 'normal-user' })
    await mockFlat(page)
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.goto('/#/vault')
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()
    await page.getByTestId('vault-scope-all').click()
    await expect(page.locator('.vrow')).toHaveCount(3)

    // 工具栏在 1440 下收成图标 + 第二行也不遮挡面包屑
    await page.getByTestId('vault-sort-btn').click()
    await page.getByTestId('vault-sort-size').click()
    await expect(page.locator('.vrow').nth(0)).toContainText('a.mp4')
    await expect(page.locator('.vrow').nth(1)).toContainText('c.jpg')
    await expect(page.locator('.vrow').nth(2)).toContainText('b.txt')

    await page.getByTestId('vault-sort-btn').click()
    await page.getByTestId('vault-sort-dir').click()
    await expect(page.locator('.vrow').nth(0)).toContainText('b.txt')
    await expect(page.locator('.vrow').nth(2)).toContainText('a.mp4')

    await page.getByTestId('vault-search').fill('c.jpg')
    await expect(page.locator('.vrow')).toHaveCount(1)
    await page.locator('.vault__find-clear').click()
    await expect(page.locator('.vrow')).toHaveCount(3)
  })
})
