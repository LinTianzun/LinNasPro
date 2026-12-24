// E2E:任务中心 v2 —— 统计卡联动筛选 / 状态胶囊 / 搜索 / 排序与分组 / 清空筛选。
import { test, expect } from './fixtures'
import { taskRegistry } from './mock/server'

async function loginToTasks(page: import('@playwright/test').Page) {
  await page.goto('/')
  await page.getByPlaceholder('输入用户名').fill('admin')
  await page.getByPlaceholder('输入密码').fill('admin')
  await page.getByRole('button', { name: '登录' }).click()
  await expect(page).toHaveURL(/#\/overview/)
  await page.goto('/#/tasks')
  await expect(page.locator('.tk__h1')).toHaveText('任务中心')
}

test.describe('任务中心 v2', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    taskRegistry?.add({ id: 'tk-run', kind: 'upload', state: 'running', title: 'a.mkv', totalBytes: 100, doneBytes: 40 })
    taskRegistry?.add({ id: 'tk-pause', kind: 'download', state: 'paused', title: '打包.zip', totalBytes: 10, doneBytes: 4 })
    taskRegistry?.add({ id: 'tk-done', kind: 'photo_backup', state: 'done', title: '手机备份', totalBytes: 20, doneBytes: 20 })
  })

  test('统计卡与状态胶囊联动筛选,再点恢复全部', async ({ page }) => {
    await loginToTasks(page)
    await expect(page.locator('.tk__body .tctask')).toHaveCount(3, { timeout: 10_000 })

    // 统计卡:进行中 1 / 已暂停 1 / 已完成 1
    await expect(page.getByTestId('tasks-stat-active')).toContainText('进行中')
    await expect(page.getByTestId('tasks-stat-active').locator('b')).toHaveText('1')
    await expect(page.getByTestId('tasks-stat-paused').locator('b')).toHaveText('1')
    await expect(page.getByTestId('tasks-stat-done').locator('b')).toHaveText('1')

    // 点「进行中」统计卡 → 列表只剩运行中的那一条,并打上选中态
    await page.getByTestId('tasks-stat-active').click()
    await expect(page.getByTestId('tasks-stat-active')).toHaveAttribute('aria-pressed', 'true')
    await expect(page.locator('.tk__body .tctask')).toHaveCount(1)
    await expect(page.locator('.tk__body .tctask__name')).toHaveText('a.mkv')

    // 再点一次恢复全部
    await page.getByTestId('tasks-stat-active').click()
    await expect(page.locator('.tk__body .tctask')).toHaveCount(3)

    // 状态胶囊「已暂停」→ 只剩打包.zip
    await page.getByTestId('tasks-state-paused').click()
    await expect(page.locator('.tk__body .tctask')).toHaveCount(1)
    await expect(page.locator('.tk__body .tctask__name')).toHaveText('打包.zip')
  })

  test('关键词搜索 + 组合筛选空态 + 清除筛选', async ({ page }) => {
    await loginToTasks(page)
    await expect(page.locator('.tk__body .tctask')).toHaveCount(3, { timeout: 10_000 })

    // 搜索「打包」
    await page.getByTestId('tasks-search').fill('打包')
    await expect(page.locator('.tk__body .tctask')).toHaveCount(1)
    await expect(page.locator('.tk__body .tctask__name')).toHaveText('打包.zip')

    // 叠加「进行中」状态 → 无结果,空态给出清除筛选
    await page.getByTestId('tasks-state-running').click()
    await expect(page.locator('.tk__body .tctask')).toHaveCount(0)
    await expect(page.locator('.tk__body .tcpanel__empty')).toBeVisible()
    await page.getByTestId('tasks-empty-clear').click()
    await expect(page.locator('.tk__body .tctask')).toHaveCount(3)
    await expect(page.getByTestId('tasks-search')).toHaveValue('')
    await expect(page.getByTestId('tasks-state-all')).toHaveClass(/tcstate--on/)
  })

  test('已结束超过 20 条默认折叠,点击分组头展开', async ({ page }) => {
    for (let i = 0; i < 20; i++) {
      taskRegistry?.add({ id: `tk-more-done-${i}`, kind: 'upload', state: 'done', title: `旧任务-${i}.bin`, totalBytes: 10, doneBytes: 10 })
    }
    await loginToTasks(page)
    // 进行中 1 + 已暂停 1 仍然展开;已结束 21 条默认收起
    await expect(page.locator('.tk__body .tctask')).toHaveCount(2, { timeout: 10_000 })
    const finished = page.locator('.tcgroup__toggle', { hasText: '已结束' })
    await expect(finished).toContainText('21')
    await expect(finished).toHaveAttribute('aria-expanded', 'false')

    await finished.click()
    await expect(finished).toHaveAttribute('aria-expanded', 'true')
    await expect(page.locator('.tk__body .tctask')).toHaveCount(23)
    // 已完成行只显示总量,不再出现「大小/大小」重复文案
    await expect(page.getByTestId('task-tk-done').locator('.tctask__meta')).toHaveText('20 张')
  })

  test('展开大量已结束任务时头部/筛选条/任务行不被压扁,列表内部滚动', async ({ page }) => {
    for (let i = 0; i < 40; i++) {
      taskRegistry?.add({ id: `tk-many-${i}`, kind: 'upload', state: 'done', title: `归档任务-${i}.bin`, totalBytes: 10, doneBytes: 10 })
    }
    await loginToTasks(page)
    await page.locator('.tcgroup__toggle', { hasText: '已结束' }).click()
    await expect(page.locator('.tk__body .tctask')).toHaveCount(43)

    const tabs = await page.locator('.tk__body .tcpanel__tabs').boundingBox()
    const search = await page.locator('.tk__body .tcpanel__search').boundingBox()
    const firstDone = await page.locator('.tk__body .tctask--done').first().boundingBox()
    expect(tabs?.height ?? 0).toBeGreaterThanOrEqual(38)
    expect(search?.height ?? 0).toBeGreaterThanOrEqual(38)
    expect(firstDone?.height ?? 0).toBeGreaterThanOrEqual(44)
    const listBox = await page.locator('.tk__body .tcpanel__list').evaluate((el) => ({
      scroll: el.scrollHeight,
      client: el.clientHeight,
    }))
    expect(listBox.scroll).toBeGreaterThan(listBox.client)
  })

  test('保险箱失败任务不显示重试且可移除,移除后列表刷新', async ({ page }) => {
    taskRegistry?.add({ id: 'tk-vault-fail', kind: 'vault', state: 'failed', title: '移入保险箱 · 1 项', error: '文件被占用' })
    await loginToTasks(page)
    const row = page.getByTestId('task-tk-vault-fail')
    await expect(row).toBeVisible({ timeout: 10_000 })
    await expect(row.locator('.tctask__ops')).not.toContainText('重试')
    await expect(row.locator('.tctask__ops')).toContainText('移除')
    await row.locator('.tctask__ops button', { hasText: '移除' }).click()
    await expect(page.getByTestId('task-tk-vault-fail')).toHaveCount(0)
  })

  test('智能排序按状态分组,切「按名称」变单列表', async ({ page }) => {
    await loginToTasks(page)
    await expect(page.locator('.tk__body .tctask')).toHaveCount(3, { timeout: 10_000 })

    // 默认智能排序:进行中 / 已暂停 / 已结束 三组标题
    const groups = page.locator('.tk__body .tcgroup__label')
    await expect(groups).toHaveText(['进行中', '已暂停', '已结束'])

    // 切换为按名称排序 → 分组消失,任务按名称排成单列表
    await page.locator('.tcpanel__sort .ln-select__btn').click()
    await page.locator('.ln-select__opt', { hasText: '按名称' }).click()
    await expect(page.locator('.tk__body .tcgroup')).toHaveCount(0)
    await expect(page.locator('.tk__body .tctask__name')).toHaveText(['打包.zip', '手机备份', 'a.mkv'])
  })
})