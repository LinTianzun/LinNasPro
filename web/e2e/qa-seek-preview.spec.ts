// QA 独立验证:批 3 R20 进度条悬停预览的模板层行为。
// 工程师只覆盖 seekPreview 纯函数;按方案 §13.8 教训,模板/请求生命周期必须 e2e 实证。
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

// 仓库里现成的真实 JPEG 缩略图(demo-data 缩略图),确保浏览器 <img onload> 一定能触发。
const FAKE_JPEG = readFileSync(
  fileURLToPath(new URL('../../release/linNasPro-demo-data/thumbs/16d95514534e71a9cecc66d31f886feba48093db.jpg', import.meta.url)),
)

async function openVideoPlayer(page: import('@playwright/test').Page) {
  await page.route('**/api/favorites*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        items: [{ vpath: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', isDir: false, addedAt: 1 }],
      }),
    }),
  )
  await page.goto('/#/browse?scope=favorites')
  await expect(page.locator('.aggcard').first()).toBeVisible()
  await page.locator('.aggcard__main', { hasText: '2024年春节.mp4' }).dblclick()
  await expect(page.locator('.pl__wrap')).toBeVisible()
  await expect(page.getByTestId('pl-seek')).toBeVisible()
}

/** 在进度条内连续移动,返回各次停点(用于触发 150ms 防抖)。 */
async function hoverSeek(page: import('@playwright/test').Page, fractions: number[]) {
  const box = (await page.getByTestId('pl-seek').boundingBox())!
  for (const f of fractions) {
    await page.mouse.move(box.x + box.width * f, box.y + box.height / 2)
  }
}

test.describe('QA 独立验证: R20 悬停预览', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('抽帧失败(503/404)时静默降级:只有 mm:ss 文字,不弹错', async ({ page }) => {
    await page.route('**/api/video/frame*', (route) =>
      route.fulfill({ status: 503, contentType: 'application/json', body: '{"error":"no ffmpeg"}' }),
    )
    await openVideoPlayer(page)
    await hoverSeek(page, [0.25, 0.5])
    const tip = page.getByTestId('pl-seek-preview')
    await expect(tip).toBeVisible()
    await expect(tip.locator('.pl__preview-time')).toBeVisible()
    await expect(tip.locator('.pl__preview-img')).toHaveCount(0)
    await expect(page.locator('.ln-toast')).toHaveCount(0)
  })

  test('抽帧成功叠加画面;150ms 防抖使连续移动只发一次请求', async ({ page }) => {
    let frameCalls = 0
    await page.route('**/api/video/frame*', async (route) => {
      frameCalls += 1
      await route.fulfill({ status: 200, contentType: 'image/jpeg', body: FAKE_JPEG })
    })
    await openVideoPlayer(page)

    // 快速连续移动:每次 mousemove 都重置 150ms 定时器,稳定后应只有一次抽帧。
    await hoverSeek(page, [0.2, 0.3, 0.4, 0.5, 0.6, 0.7])
    await expect.poll(() => frameCalls).toBeGreaterThan(0)
    await expect(page.getByTestId('pl-seek-preview').locator('.pl__preview-img')).toBeVisible()
    await page.waitForTimeout(250)
    expect(frameCalls).toBe(1)

    // 移出进度条后 tooltip 消失,不再保留旧帧。
    const box = (await page.getByTestId('pl-seek').boundingBox())!
    await page.mouse.move(box.x + box.width / 2, box.y - 40)
    await expect(page.getByTestId('pl-seek-preview')).toHaveCount(0)
  })
})
