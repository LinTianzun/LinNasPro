// E2E:分块上传 → 统一任务中心出现该任务 → 任务完成。
// 全部 API mock 返回成功,不依赖真实服务端。
import { test, expect } from './fixtures'
import { taskRegistry } from './mock/server'

test.describe('文件上传', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
  })

  test('登录后进浏览页能看到"上传"按钮', async ({ page }) => {
    // 登录
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登 录' }).click()
    await expect(page).toHaveURL(/#\/overview/)

    // 导航到浏览页
    await goBrowseLib1(page)
    await expect(page).toHaveURL(/#\/browse/)

    // 工具栏上传按钮可见
    await expect(page.getByRole('button', { name: '上传' })).toBeVisible()
  })

  test('选择文件上传 → 上传面板出现 → 任务完成', async ({ page }) => {
    // 登录 → 进浏览页
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登 录' }).click()
    await goBrowseLib1(page)

    // 构造一个真实的 File 对象(用 Buffer)塞进 hidden <input type="file">
    // Playwright 的 fileInput 选择器:BrowseView.vue 第 668 行
    const input = page.locator('input[type="file"]')
    await input.setInputFiles({
      name: 'e2e-test.txt',
      mimeType: 'text/plain',
      buffer: Buffer.from('Hello LinNasPro E2E upload test\n'.repeat(100)), // ~3KB
    })

    // 统一任务中心应自动展开(upload.store.addFiles → 任务中心 panelOpen = true)
    await expect(page.locator('.tcpanel')).toBeVisible()
    await expect(page.getByText('任务中心').first()).toBeVisible()

    // 等待任务完成:mock 全部返回成功,UploadEngine 应该快速跑完
    await expect(page.locator('.tctask')).toHaveCount(1, { timeout: 10_000 })
    // 状态变成 done(UploadPanel 模板里显示 "已完成")
    await expect(page.locator('.tctask__stat--done')).toBeVisible({ timeout: 10_000 })
  })

  test('上传过程点暂停 → 已暂停', async ({ page, setupMock }) => {
    // 登录 → 进浏览页
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登 录' }).click()
    await goBrowseLib1(page)

    // 覆盖 init:返回 received=0 让 UploadEngine 进入 chunk 循环
    // 覆盖 chunk:延迟 300ms,给暂停按钮留出点击窗口
    await setupMock(page, {
      scenario: 'normal-user',
      extraRoutes: [
        async (p) => {
          // 把本次上传登记进 mock 任务表:合并 UploadPanel 后,任务只出现在统一任务中心。
          taskRegistry?.add({
            id: 'tk-e2e-pause',
            kind: 'upload',
            state: 'running',
            title: 'large-e2e.bin',
            totalBytes: 6 * 1024 * 1024,
          })
          await p.route('**/api/upload/init', async (r) => {
            const u = new URL(r.request().url())
            if (!u.pathname.startsWith('/api/')) { await r.continue(); return }
            const body = JSON.parse((await r.request().postData()) ?? '{}')
            await r.fulfill({
              status: 200,
              contentType: 'application/json',
              body: JSON.stringify({
                uploadId: 'up-pause-test',
                received: 0,
                chunkSize: 5 << 20,
                taskId: 'tk-e2e-pause',
              }),
            })
          })
          await p.route('**/api/upload/chunk*', async (r) => {
            const u = new URL(r.request().url())
            if (!u.pathname.startsWith('/api/')) { await r.continue(); return }
            await new Promise((res) => setTimeout(res, 300))
            // 从 query 读 offset,返回 offset + 5MiB(假装收了一块)
            const offset = parseInt(u.searchParams.get('offset') ?? '0', 10)
            await r.fulfill({
              status: 200,
              contentType: 'application/json',
              body: JSON.stringify({ received: offset + 5 * 1024 * 1024 }),
            })
          })
        },
      ],
    })

    // 注入大文件触发 chunk 循环(6MB = 2 块,至少 600ms 窗口)
    const input = page.locator('input[type="file"]')
    await input.setInputFiles({
      name: 'large-e2e.bin',
      mimeType: 'application/octet-stream',
      buffer: Buffer.alloc(6 * 1024 * 1024, 0x42),
    })

    // 统一任务中心自动展开,并出现该上传任务(等 SSE 重连后的全量快照)
    await expect(page.locator('.tcpanel')).toBeVisible()
    await expect(page.locator('.tctask')).toHaveCount(1, { timeout: 10_000 })

    // 点暂停:任务中心 → POST /api/tasks/pause → 重拉列表 → 行状态变成「已暂停」
    await page.locator('.tctask__op[title="暂停"]').first().click()
    await expect(page.locator('.tctask__stat--paused')).toBeVisible({ timeout: 10_000 })
  })
})

/** 改版后侧栏不再直接挂库链接:用深链进入某库。 */
async function goBrowseLib1(page: import('@playwright/test').Page) {
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('upload')).toBeVisible()
}
