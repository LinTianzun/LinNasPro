// E2E:竞态场景(T-25)——切页重入、断网、双端同文件。
// 这三个场景历史上都出过「旧响应覆盖新状态 / hang 假死 / 双端状态撕裂」类回归,
// 修复(store.refreshPromise、client 超时、loadSeq)后需要 e2e 钉住。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

/** 进入 lib1 目录(浏览页初始是库卡片,双击库卡片才出文件列表)。 */
async function enterLib1(page: import('./fixtures').Page) {
  await page.goto('/#/browse')
  await page.getByTestId('lib-card-lib1').dblclick()
  await expect(page.getByTestId('file-entry')).toHaveCount(3)
}

test.describe('竞态场景', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('切页竞态:列表请求未返回时离开再回来,列表一致且无重复行', async ({ page }) => {
    const errors: string[] = []
    page.on('pageerror', (e) => errors.push(String(e)))

    // 让 /api/ls 慢 600ms:制造「请求在途时用户已经切走」的窗口。
    // 响应体与 mock/data.ts 的 /api/ls 保持同构(lib 字段缺失会让 store 初始化失败)。
    await page.route('**/api/ls*', async (route) => {
      await new Promise((r) => setTimeout(r, 600))
      const url = new URL(route.request().url())
      if (!url.pathname.startsWith('/api/')) {
        await route.continue()
        return
      }
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          lib: { id: 'lib1', name: '家庭影音', path: 'D:\\Media', readOnly: false },
          path: '/lib1',
          exists: true,
          entries: [
            { name: '视频', isDir: true, size: 0 },
            { name: '图片', isDir: true, size: 0 },
            { name: '文档', isDir: true, size: 0 },
          ],
        }),
      })
    })

    await page.goto('/#/browse')
    await page.getByTestId('lib-card-lib1').dblclick()
    // 请求还在途时立刻切到媒体页再切回来
    await page.goto('/#/media')
    await page.goto('/#/browse')
    await page.getByTestId('lib-card-lib1').dblclick()
    await expect(page.getByTestId('file-entry')).toHaveCount(3)
    // 同一目录不应出现重复条目(旧响应覆盖新状态的症状)
    const names = await page.locator('[data-testid="file-entry"]').allTextContents()
    expect(new Set(names).size).toBe(3)
    expect(errors, `页面不应抛 JS 错误:${errors.join(' | ')}`).toEqual([])
  })

  test('断网竞态:/api/ls 中断时显示错误态而不是无限挂起,恢复后可重试', async ({ page }) => {
    await page.route('**/api/ls*', (route) => route.abort('failed'))

    await page.goto('/#/browse')
    await page.getByTestId('lib-card-lib1').dblclick()
    // T-08:客户端有超时,断网应快速落到错误态(LnErrorState 带重试),
    // 而不是永远停在加载中。
    await expect(page.getByText('目录读取失败')).toBeVisible({ timeout: 15_000 })
    const retry = page.getByRole('button', { name: '重试' })
    await expect(retry).toBeVisible()

    // 恢复网络:重新注册 mock 路由(后注册者胜,覆盖 abort 路由),
    // 点重试应正常出列表。注意不能 page.unroute——那会把 mock 自己的
    // /api/ls 处理器一并摘掉。
    await setupDataMock(page)
    await retry.click()
    await expect(page.getByTestId('file-entry')).toHaveCount(3)
  })

  test('双端同文件:一端删除后,另一端的详情面板不崩、可正常关闭', async ({ page, setupMock }) => {
    const browser = page.context().browser()!
    const ctxB = await browser.newContext()
    const pageB = await ctxB.newPage()
    const errorsB: string[] = []
    pageB.on('pageerror', (e) => errorsB.push(String(e)))

    await setupMock(pageB, { scenario: 'normal-user' })
    await setupDataMock(pageB)
    await login(pageB)

    await enterLib1(page)
    await enterLib1(pageB)

    // B 端先打开同一文件的详情(单文件点击开详情)
    await pageB.getByTestId('file-entry').first().click()
    await expect(pageB.getByTestId('detail')).toBeVisible()

    // A 端勾选该文件 → 选中条出现 → 删除(mock 接管 POST /api/delete)
    await page.getByTestId('file-entry').first().getByTestId('entry-check').click()
    await expect(page.getByTestId('selbar')).toBeVisible()
    await page.route('**/api/delete*', async (route) => {
      await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true }) })
    })
    await page.getByTestId('selbar').getByRole('button', { name: '删除' }).click()
    await page.getByTestId('delete-confirm').click()

    // B 端:详情面板仍开着(A 的删除不应击垮 B),页面保持可用,
    // 且能正常关闭详情回到列表。
    await expect(pageB.getByTestId('detail')).toBeVisible()
    await pageB.getByTestId('detail-close').click()
    await expect(pageB.getByTestId('detail')).toHaveCount(0)
    expect(errorsB, `B 端不应抛 JS 错误:${errorsB.join(' | ')}`).toEqual([])
    await ctxB.close()
  })
})
