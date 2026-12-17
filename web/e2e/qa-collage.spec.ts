// QA 独立验证:批 3 R10 文件夹拼贴的模板层行为。
// 批 3 未新增对应 e2e,而方案 §13.8 P0 教训明确「模板/渲染层错误单测与 vue-tsc 捕获不到」,
// 故补这一层实证:覆盖范围限流、一次性 ls、2×2 拼贴、全失败回退图标。
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

const now = Math.floor(Date.now() / 1000)

// 仓库里现成的真实 JPEG(demo-data 缩略图),确保 <img onload> 能触发(自造的极简 JPEG 浏览器解码不了)。
const FAKE_JPEG = readFileSync(
  fileURLToPath(new URL('../../release/linNasPro-demo-data/thumbs/16d95514534e71a9cecc66d31f886feba48093db.jpg', import.meta.url)),
)

/** 4 张可缩略图子项 + 目录 + 文档,验证真实渲染里的过滤与 4 张上限。modTime 是 unix 秒。 */
const COLLAGE_ENTRIES = [
  { name: '1.jpg', isDir: false, size: 10, modTime: now },
  { name: '2.mp4', isDir: false, size: 10, modTime: now },
  { name: '3.png', isDir: false, size: 10, modTime: now },
  { name: '4.webp', isDir: false, size: 10, modTime: now },
  { name: '5.jpeg', isDir: false, size: 10, modTime: now },
  { name: '子目录', isDir: true, size: 0, modTime: now },
  { name: '说明.txt', isDir: false, size: 10, modTime: now },
]

async function mockFolderFavorite(page: Page, onLs?: () => void) {
  await page.route('**/api/ls*', async (route) => {
    onLs?.()
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        lib: { id: 'lib1', name: '家庭影音', path: '/lib1', readOnly: false },
        path: '/lib1/相册',
        exists: true,
        entries: COLLAGE_ENTRIES,
      }),
    })
  })
  await page.route('**/api/favorites*', async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ items: [{ vpath: '/lib1/相册', name: '相册', isDir: true, addedAt: now }] }),    })
  })
}

test.describe('QA 独立验证: R10 文件夹拼贴', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('分享/回收站 scope 不发封面与抽帧请求', async ({ page }) => {
    const cover: string[] = []
    page.on('request', (req) => {
      const u = req.url()
      if (u.includes('/api/thumb') || u.includes('/api/video/frame')) cover.push(u)
    })
    await page.goto('/#/browse?scope=shares')
    await expect(page.locator('.aggcard').first()).toBeVisible()
    await page.goto('/#/browse?scope=trash')
    await expect(page.locator('.trash__row').first()).toBeVisible()
    expect(cover).toEqual([])
  })

  // 回归用例:当前实现会失败——pickCollageChildren 返回的是 /api/thumb?... URL,
  // 而 useCover.urls 又对这些 URL 调 coverUrlOf(),isThumbablePath() 把查询串当文件名,
  // 扩展名解析成 "jpg&token=..." 而过滤掉全部拼贴图,最终只显示文件夹图标。
  test('收藏里的文件夹只 ls 一次,渲染 2×2 拼贴,离开再回来不重复请求', async ({ page }) => {
    let folderLs = 0
    await mockFolderFavorite(page, () => { folderLs += 1 })
    await page.route('**/api/thumb*', async (route) =>
      route.fulfill({ status: 200, contentType: 'image/jpeg', body: FAKE_JPEG }),
    )

    await page.goto('/#/browse?scope=favorites')
    await expect(page.locator('.aggcard__img--tile')).toHaveCount(4)
    await expect(page.locator('.aggcard__thumb')).toHaveAttribute('data-collage', '1')
    expect(folderLs).toBe(1)
    // 目录自身不应被当作缩略图请求(服务端目录返回 404)。
    await expect(page.locator('.aggcard__img:not(.aggcard__img--tile)')).toHaveCount(0)

    // SPA 内离开再回来:拼贴应恢复,且不允许请求风暴(最多补一次 ls)。
    await page.evaluate(() => { location.hash = '#/overview' })
    await expect(page.locator('.aggcard__img--tile')).toHaveCount(0)
    await page.evaluate(() => { location.hash = '#/browse?scope=favorites' })
    await expect(page.locator('.aggcard__img--tile')).toHaveCount(4)
    expect(folderLs).toBeLessThanOrEqual(2)
  })

  test('拼贴全部失败后回退文件夹图标,且不对同一 URL 反复重试', async ({ page }) => {
    let thumbCalls = 0
    await page.route('**/api/thumb*', async (route) => {
      thumbCalls += 1
      await route.fulfill({ status: 404, contentType: 'application/json', body: '{}' })
    })
    await mockFolderFavorite(page)

    await page.goto('/#/browse?scope=favorites')
    // 等 ls → 渲染拼贴 → 图片 onerror 走完,再断言回退结果。
    await expect.poll(() => thumbCalls).toBeGreaterThan(0)
    await expect(page.locator('.aggcard__img')).toHaveCount(0)
    await expect(page.locator('.aggcard__thumb .ln-ic')).toBeVisible()
    const afterFirst = thumbCalls
    await page.waitForTimeout(400)
    // failed Set 记住相对 URL:不因 DOM src 被浏览器绝对化而永久重试。
    expect(thumbCalls).toBe(afterFirst)
  })
})
