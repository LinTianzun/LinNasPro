// E2E:统一任务中心 —— 悬浮球 / 过滤 Tab / 暂停恢复 / 移除 / 打包下载触发浏览器下载。
// 全部 API 走 mock,任务数据来自 mock 的 stateful 任务登记表(mock/server.ts)。
import { test, expect } from './fixtures'
import { taskRegistry } from './mock/server'

/** 登录并进入浏览页,返回后任务中心悬浮球可见。 */
async function login(page: import('@playwright/test').Page) {
  await page.goto('/')
  await page.getByPlaceholder('输入用户名').fill('admin')
  await page.getByPlaceholder('输入密码').fill('admin')
  await page.getByRole('button', { name: '登 录' }).click()
  await expect(page).toHaveURL(/#\/overview/)
  await goBrowseLib1(page)
  await expect(page).toHaveURL(/#\/browse/)
}

test.describe('统一任务中心', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
  })

  test('悬浮球是唯一任务入口,点开显示过滤 Tab 与三类任务', async ({ page }) => {
    taskRegistry?.add({ kind: 'upload', state: 'running', title: 'a.mkv', totalBytes: 100, doneBytes: 40 })
    taskRegistry?.add({ kind: 'download', state: 'done', title: '打包.zip', totalBytes: 10, doneBytes: 10 })
    taskRegistry?.add({ kind: 'photo_backup', state: 'running', title: '手机', totalBytes: 20, doneBytes: 5 })

    await login(page)

    // 只有一个悬浮球(合并 UploadPanel 后不再有独立上传球)
    const fab = page.locator('.tcfab')
    await expect(fab).toBeVisible()
    await expect(page.locator('.upfab')).toHaveCount(0)

    await fab.click()
    await expect(page.locator('.tcpanel')).toBeVisible()

    // 四个 Tab:全部 / 上传 / 下载 / 备份
    for (const label of ['全部', '上传', '下载', '备份']) {
      await expect(page.locator('.tcpanel__tab', { hasText: label })).toBeVisible()
    }

    // 等 SSE 重连后的全量快照带来 3 条任务
    await expect(page.locator('.tctask')).toHaveCount(3, { timeout: 10_000 })

    // 过滤到「下载」只剩 1 条
    await page.locator('.tcpanel__tab', { hasText: '下载' }).click()
    await expect(page.locator('.tctask')).toHaveCount(1)
    await expect(page.locator('.tctask__name')).toHaveText('打包.zip')

    // 过滤到「备份」:按张数展示
    await page.locator('.tcpanel__tab', { hasText: '备份' }).click()
    await expect(page.locator('.tctask')).toHaveCount(1)
    await expect(page.locator('.tctask__stat')).toContainText('5/20 张')
  })

  test('暂停运行中任务 → 行状态变已暂停;恢复 → 回到等待/进行中', async ({ page }) => {
    taskRegistry?.add({ id: 'tk-p', kind: 'upload', state: 'running', title: 'p.bin', totalBytes: 9, doneBytes: 3 })
    await login(page)
    await page.locator('.tcfab').click()
    await expect(page.locator('.tctask')).toHaveCount(1, { timeout: 10_000 })

    await page.locator('.tctask__op[title="暂停"]').click()
    await expect(page.locator('.tctask__stat--paused')).toBeVisible({ timeout: 10_000 })

    await page.locator('.tctask__op[title="继续"]').click()
    // resume 后服务端置 pending,前端重新拉列表
    await expect(page.locator('.tctask__stat--pending')).toBeVisible({ timeout: 10_000 })
  })

  test('移除已结束任务 → 列表清空', async ({ page }) => {
    taskRegistry?.add({ id: 'tk-done', kind: 'download', state: 'done', title: 'old.zip', totalBytes: 1, doneBytes: 1 })
    await login(page)
    await page.locator('.tcfab').click()
    await expect(page.locator('.tctask')).toHaveCount(1, { timeout: 10_000 })

    await page.locator('.tctask__op[title="移除"]').click()
    await expect(page.locator('.tctask')).toHaveCount(0, { timeout: 10_000 })
    await expect(page.locator('.tcpanel__empty')).toBeVisible()
  })

  test('文件夹下载:创建下载任务 → 完成后自动触发浏览器下载', async ({ page }) => {
    await login(page)

    // 触发多选/单条 zip 下载走的是 zipUrl 分支之外的新链路:直接调 store action
    const download = page.waitForEvent('download', { timeout: 20_000 })
    await page.evaluate(async () => {
      const url = '/ui/src/stores/tasks.ts'
      const mod = (await import(/* @vite-ignore */ url)) as {
        useTaskStore: () => { downloadZip: (vpaths: string[], name: string) => Promise<void> }
      }
      await mod.useTaskStore().downloadZip(['/lib1/家庭照片'], '家庭照片')
    })

    const d = await download
    expect(d.suggestedFilename()).toBeTruthy()
    // 任务中心应登记一条 download 任务(已完成)
    await page.locator('.tcfab').click()
    await expect(page.locator('.tctask__stat--done').first()).toBeVisible({ timeout: 10_000 })
  })
})

/** 改版后侧栏不再直接挂库链接:用深链进入某库。 */
async function goBrowseLib1(page: import('@playwright/test').Page) {
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('upload')).toBeVisible()
}
