// E2E:统一任务中心 —— 悬浮球 / 过滤 Tab / 暂停恢复 / 移除 / 打包下载触发浏览器下载。
// 全部 API 走 mock,任务数据来自 mock 的 stateful 任务登记表(mock/server.ts)。
import { test, expect } from './fixtures'
import { taskRegistry } from './mock/server'

/** 登录并进入浏览页,返回后任务中心悬浮球可见。 */
async function login(page: import('@playwright/test').Page) {
  await page.goto('/')
  await page.getByPlaceholder('输入用户名').fill('admin')
  await page.getByPlaceholder('输入密码').fill('admin')
  await page.getByRole('button', { name: '登录' }).click()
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
    await expect(page.locator('.tctask__meta')).toContainText('5/20 张')
  })

  test('任务行信息完整:类型图标 / 进度 / 速度 / 剩余时间 / 常显操作', async ({ page }) => {
    // 2.5 MB/s、总量 10 MB、已传 2.5 MB → 剩 7.5 MB ≈ 3 秒
    taskRegistry?.add({
      id: 'tk-meta',
      kind: 'upload',
      state: 'running',
      title: '旅行照片_2024.zip',
      totalBytes: 10 * 1024 * 1024,
      doneBytes: 2.5 * 1024 * 1024,
      speedBps: 2.5 * 1024 * 1024,
    })
    taskRegistry?.add({ id: 'tk-done', kind: 'download', state: 'done', title: '打包.zip', totalBytes: 1024, doneBytes: 1024 })

    await login(page)
    await page.locator('.tcfab').click()
    await expect(page.locator('.tctask')).toHaveCount(2, { timeout: 10_000 })

    const row = page.getByTestId('task-tk-meta')
    // 类型图标底板 + 名称
    await expect(row.locator('.tctask__ic')).toHaveAttribute('data-kind', 'upload')
    await expect(row.locator('.tctask__name')).toHaveText('旅行照片_2024.zip')
    // 进度 / 速度 / 剩余时间同一行
    await expect(row.locator('.tctask__pct')).toHaveText('25%')
    await expect(row.locator('.tctask__speed')).toContainText('MB/s')
    await expect(row.locator('.tctask__meta')).toContainText('剩余 3 秒')
    // 状态徽标
    await expect(row.locator('.tctask__badge')).toHaveText('进行中')
    // 操作按钮不需要 hover 就可见(手机上没有 hover)
    await expect(row.locator('.tctask__ops button').first()).toBeVisible()
    // 已完成行:绿色进度 + 大小文案
    const doneRow = page.getByTestId('task-tk-done')
    await expect(doneRow.locator('.tctask__badge')).toHaveText('已完成')
    await expect(doneRow.locator('.tctask__fill')).toHaveClass(/tctask__fill--done/)
  })

  test('暂停运行中任务 → 行状态变已暂停;恢复 → 回到等待/进行中', async ({ page }) => {
    taskRegistry?.add({ id: 'tk-p', kind: 'upload', state: 'running', title: 'p.bin', totalBytes: 9, doneBytes: 3 })
    await login(page)
    await page.locator('.tcfab').click()
    await expect(page.locator('.tctask')).toHaveCount(1, { timeout: 10_000 })

    await page.locator('.tctask__ops button').filter({ hasText: '暂停' }).click()
    await expect(page.locator('.tctask--paused')).toBeVisible({ timeout: 10_000 })

    await page.locator('.tctask__ops button').filter({ hasText: '继续' }).click()
    // resume 后服务端置 pending,前端重新拉列表
    await expect(page.locator('.tctask--pending')).toBeVisible({ timeout: 10_000 })
  })

  test('移除已结束任务 → 列表清空', async ({ page }) => {
    taskRegistry?.add({ id: 'tk-done', kind: 'download', state: 'done', title: 'old.zip', totalBytes: 1, doneBytes: 1 })
    await login(page)
    await page.locator('.tcfab').click()
    await expect(page.locator('.tctask')).toHaveCount(1, { timeout: 10_000 })

    await page.locator('.tctask__ops button').filter({ hasText: '移除' }).click()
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
    await expect(page.locator('.tctask--done').first()).toBeVisible({ timeout: 10_000 })
  })
})

/** 改版后侧栏不再直接挂库链接:用深链进入某库。 */
async function goBrowseLib1(page: import('@playwright/test').Page) {
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('upload')).toBeVisible()
}
