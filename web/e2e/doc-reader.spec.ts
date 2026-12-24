// 文档阅读器目录 / 滚动门禁：卷名、章节名与按索引跳转高亮。
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

const HIT = {
  libId: 'lib1',
  path: '/lib1/docs/测试小说.txt',
  name: '测试小说.txt',
  size: 4096,
  modTime: 1707000000,
  kind: 'doc',
}

function chapterText(no: number): string {
  return Array.from(
    { length: 30 },
    (_, i) => `第${no}章第${i + 1}段：风从山谷吹来，旧书页在灯下轻轻翻动，记录着这一段旅程。`,
  ).join('\n')
}

async function mockDoc(page: Page): Promise<void> {
  await page.route(/\/api\/media\?/, (route) => {
    const u = new URL(route.request().url())
    const t = u.searchParams.get('type')
    const offset = Number(u.searchParams.get('offset') || 0)
    const limit = Number(u.searchParams.get('limit') || 50)
    const body = t === 'doc' ? [HIT].slice(offset, offset + limit) : []
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
  await page.route('**/api/media/doc*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        name: HIT.name,
        supported: true,
        format: 'txt',
        size: HIT.size,
        modTime: HIT.modTime,
        words: 2400,
        text: '',
        chapters: [
          { title: '第一卷 风起', text: '', level: 1 },
          { title: '第一章 初见', text: chapterText(1), level: 2 },
          { title: '第二章 重逢', text: chapterText(2), level: 2 },
        ],
      }),
    }),
  )
}

test.describe('媒体库文档阅读器', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('卷项样式与点击章节按索引跳转高亮,页码随之变化', async ({ page }) => {
    await mockDoc(page)
    await page.goto('/#/media?type=doc')
    await page.getByTestId('media-card').first().click()
    await expect(page.getByTestId('media-doc-reader')).toBeVisible()
    // 宽屏默认展开左侧目录(不再需要每次点开)。
    await expect(page.getByTestId('doc-toc')).toBeVisible()

    // 卷项(level=1)走专属样式;章项仍为普通目录项。
    const vol = page.getByTestId('doc-toc-item-0')
    await expect(vol).toHaveClass(/dr__toc-item--vol/)
    const ch1 = page.getByTestId('doc-toc-item-1')
    const ch2 = page.getByTestId('doc-toc-item-2')
    await expect(ch1).toHaveClass(/dr__toc-item--on/)

    // 切到分页模式后目录点击应按索引跳页并同步高亮。
    await page.getByRole('button', { name: '分页', exact: true }).click()
    await expect(page.getByTestId('doc-paged')).toBeVisible()
    const ind = page.getByTestId('doc-page-indicator')
    await expect(ind).toContainText('1 / 2')
    // 目录保持展开时,键盘左右键仍可翻页。
    await page.keyboard.press('ArrowRight')
    await expect(ind).toContainText('2 / 2')
    await ch1.click()
    await expect(ind).toContainText('1 / 2')
    await ch2.click()
    await expect(ch2).toHaveClass(/dr__toc-item--on/)
    await expect(ch1).not.toHaveClass(/dr__toc-item--on/)
    await expect(ind).toContainText('2 / 2')

    // 阅读区本身不能出现横向溢出。
    const overflow = await page.getByTestId('doc-stage').evaluate((el) => el.scrollWidth - el.clientWidth)
    expect(overflow).toBeLessThanOrEqual(1)
  })
})